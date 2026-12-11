package com.cartracker.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * CarLink server (v1.9.0) — the head-unit side of the phone link.
 * A standalone module: it owns the TCP control channel (port
 * 50002), the UDP PCM audio channel (port 50001) and the
 * AudioTrack playback, and reports everything to the UI through
 * CarLinkListener on the main thread. The service (CarLinkService)
 * owns the hotspot, Bluetooth and A-GPS around it.
 *
 * Audio: raw PCM16 44.1 kHz stereo from the phone, through a
 * jitter buffer (drop-oldest when full, ~350 ms at 5.8 ms
 * per packet), played with AudioTrack MODE_STREAM and a
 * large buffer — no LOW_LATENCY: that mode gives the
 * FastMixer a tiny buffer and underruns on the first
 * network jitter, while ~200 ms of latency is inaudible
 * in a car. AUDIOFOCUS_GAIN is requested before playback
 * starts.
 */
public class CarLinkServer {

    /** UI callbacks — always delivered on the main thread. */
    public interface CarLinkListener {
        void onDeviceConnected(String name);
        void onDeviceDisconnected();
        void onMetadataUpdated(String title, String artist, long durationMs);
        void onAlbumArtUpdated(Bitmap art);
        void onPlaybackStateChanged(boolean isPlaying, long positionMs);
        /** (v1.10.8) incoming-call event: state is "ringing",
         * "offhook" or "idle"; name is the contact display name
         * ("" when unknown), number the caller's number. */
        void onCallEvent(String state, String name, String number);
    }

    private static final String TAG = "CarLinkServer";
    // (v1.10.26) ~104 ms prebuffer (18 x 5.8 ms packets)
    // and ~350 ms total capacity (60 x 5.8 ms): the old
    // 3/12 (~17/~70 ms) underran on the first 2.4 GHz
    // jitter spike and never recovered.
    private static final int PREBUFFER_PACKETS = 18;
    private static final int JITTER_CAPACITY = 60;

    private final Context ctx;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile CarLinkListener listener;

    // ---- Connection / playback state (read by the UI bridge) ----
    private volatile boolean connected;
    private volatile String deviceName = "";
    private volatile String title = "";
    private volatile String artist = "";
    private volatile long durationMs;
    private volatile long positionMs;
    private volatile double speed = 1.0;
    private volatile boolean playing;
    /** (v1.10.7) whether the phone's player accepts seek —
     * carried inside the 0x02 metadata JSON. */
    private volatile boolean canSeek = true;
    /** (v1.10.8) incoming call, from the 0x06 frame: state is
     * "" (no call), "ringing" or "offhook". */
    private volatile String callState = "";
    private volatile String callName = "";
    private volatile String callNumber = "";
    /** (v1.10.10) music queue, from the 0x08 frame: the list
     * the phone's player exposes (empty when it exposes none).
     * Guarded by queueLock; version bumps on every replace so
     * the WebView music page knows when to re-render. */
    private final Object queueLock = new Object();
    private List<QueueCodec.Item> queueItems =
            new ArrayList<QueueCodec.Item>();
    private long queueActiveId = -1;
    private int queueVersion;
    /** Bumped on every 0x09 art arrival, so the WebView page
     * re-renders (and fetches the new thumbnail) even when the
     * list itself did not change. */
    private int queueArtTotalVersion;
    private final Map<Long, Bitmap> queueArt =
            new LinkedHashMap<Long, Bitmap>();
    private final Map<Long, Integer> queueArtVersion =
            new HashMap<Long, Integer>();
    /** (v1.10.23) content signature per queue thumbnail
     * (hash*31 + length): an identical 0x09 re-send is
     * ignored instead of bumping the versions. Guarded by
     * queueLock; entries are dropped with their item. */
    private final Map<Long, Integer> queueArtSig =
            new HashMap<Long, Integer>();
    /** (v1.10.23) paging state for the phone queue: how
     * many the player has in total, whether more pages
     * exist, and the last offset we asked for (debounced in
     * requestMoreQueue). Guarded by queueLock. */
    private int queueTotal;
    private boolean queueHasMore;
    private int lastRequestedOffset = -1;
    private long lastQueueRequestMs;
    /** (v1.10.54) music sync session (frames 0x0E..0x12):
     * copies the phone's library into the app-private
     * sync folder. Created here so the TCP reader can
     * hand it 0x0F/0x11/0x12 frames directly. */
    private final SyncManager syncManager;
    private volatile int artVersion;
    private final Object artLock = new Object();
    private Bitmap art;
    private String artBase64 = "";
    /** (v1.10.23) last cover payload, for the dedup in
     * TYPE_ALBUM_ART: the phone re-sends the cover on
     * every repick, and without this every re-send bumped
     * artVersion and the page re-fetched the cover every
     * second. Reset in clearState. Guarded by artLock. */
    private byte[] lastArtPayload;
    /** (v1.10.14) phone status, from the 0x0B frame: battery,
     * charging, signal level, operator name. Guarded by
     * phoneStatusLock; version bumps only when the status
     * actually changes, so the WebView chip re-renders only
     * then. Reset on disconnect (see clearState). */
    private final Object phoneStatusLock = new Object();
    private PhoneStatus phoneStatus = PhoneStatus.unknown();
    private int phoneStatusVersion;

    // ---- Network ----
    private volatile boolean running;
    private ServerSocket tcpServer;
    private volatile Socket client;
    private volatile OutputStream clientOut;
    /** (v1.10.20) background TCP writer — the same Main-Thread
     * NetworkOnMainThreadException root cause as the phone
     * side: MainActivity button handlers called sendFrame()
     * synchronously. Single thread = FIFO order. Left alive
     * across start()/stop(); when stopped, clientOut == null
     * makes queued tasks no-ops. */
    private final ExecutorService tcpWriter =
            Executors.newSingleThreadExecutor();
    /** (v1.10.64) file-chunk work runs HERE, not on the
     * TCP reader thread: onFileChunk writes every 32 KB
     * chunk to flash under the SyncManager monitor, and a
     * slow flash stall on the reader thread delayed the
     * next frame — including the 0x0D ping, so the pong
     * went out late. Single thread = chunks stay in
     * order; the reader stays free to answer pings at
     * once. Left alive across start()/stop() like
     * tcpWriter; queued chunks after a drop are no-ops
     * (onFileChunk returns unless TRANSFERRING). */
    private final ExecutorService syncChunkExecutor =
            Executors.newSingleThreadExecutor();
    /** (v1.10.64) why the current link dropped, for the
     * diagnostics log and the sync error: set by the
     * phone's 0x14 reason frame, or by the readLoop
     * outcome when no 0x14 arrived. Cleared on every
     * new handshake, so a stale reason can never win
     * for the next drop. */
    private volatile String lastDisconnectReason = "";
    private DatagramSocket udpSocket;
    private Thread acceptThread;
    private Thread udpThread;
    private Thread playThread;
    /** (v1.10.25) LAN discovery beacon: broadcasts our address
     * every 3 s while the server runs, so the phone learns the
     * exact server IP instead of guessing the gateway. */
    private DatagramSocket beaconSocket;
    private Thread beaconThread;
    /** (v1.10.26) the interface IP the beacon socket is
     * currently bound to (null = unbound); re-bound when
     * the hotspot IP changes. */
    private InetAddress beaconIfaceIp;
    /** (v1.10.9) phone GPS over UDP 50003: one datagram per
     * second from the phone while linked. */
    private DatagramSocket gpsSocket;
    private Thread gpsThread;
    /** (v1.10.9) whether the phone's GPS fixes are wanted —
     * the Settings checkbox, default ON. Read from prefs on
     * start, updated live by setPhoneGpsWanted. */
    private volatile boolean phoneGpsWanted = true;

    // ---- Audio ----
    private final LinkedBlockingQueue<byte[]> jitter =
            new LinkedBlockingQueue<>(JITTER_CAPACITY);
    private volatile AudioTrack track;
    private volatile boolean audioStarted;
    /** (v1.10.36) elapsedRealtime() of the last UDP audio
     * datagram received (0 = none yet). The phone only sends
     * PCM while audio is playing, so this is the ground truth
     * for "music is actually streaming" — unlike the metadata
     * "playing" flag, which follows the phone's MediaSession
     * and stays false for apps without a usable session. */
    private volatile long lastAudioPacketMs;
    /** (v1.10.39) real levels of the PCM actually written
     * to the AudioTrack (AudioLevel): the island EQ follows
     * the sound, not a sine, and goes flat when the sound
     * stops. Fed in playLoop, read on the UI thread. */
    private final AudioLevel audioLevel = new AudioLevel();
    /** (v1.10.49) the TRUE 16-band FFT spectrum of the same
     * PCM: the light dance follows it, one level per band.
     * The island EQ keeps AudioLevel's 3 bands; this feeds
     * the dance only. Fed in playLoop next to audioLevel. */
    private final SpectrumAnalyzer spectrumAnalyzer =
            new SpectrumAnalyzer();
    private AudioFocusRequest focusRequest;
    private AudioManager.OnAudioFocusChangeListener focusListener;

    public CarLinkServer(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.syncManager = new SyncManager(ctx, this);
    }

    /** (v1.10.54) The music-sync session (frames
     * 0x0E..0x12) — the bridge drives it through here. */
    public SyncManager getSyncManager() {
        return syncManager;
    }

    /** (v1.10.64) why the current link dropped ("" when
     * it never dropped or the new link has not dropped
     * yet) — the diagnostics log line and the sync
     * error carry the same text. */
    public String getLastDisconnectReason() {
        return lastDisconnectReason;
    }

    public void setListener(CarLinkListener l) {
        listener = l;
    }

    public boolean isConnected() {
        return connected;
    }

    // ---- Direct state getters (PlayerRouter's Java snapshot;
    // the bridge uses getStateJson instead) ----
    public String getDeviceName() {
        return deviceName;
    }

    public String getTitle() {
        return title;
    }

    public String getArtist() {
        return artist;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public long getPositionMs() {
        return positionMs;
    }

    public double getSpeed() {
        return speed;
    }

    public boolean isPlaying() {
        return playing;
    }

    public boolean canSeek() {
        return canSeek;
    }

    /** (v1.10.8) incoming-call state: "" (no call), "ringing"
     * or "offhook". */
    public String getCallState() {
        return callState;
    }

    public String getCallName() {
        return callName;
    }

    public String getCallNumber() {
        return callNumber;
    }

    public boolean isCallActive() {
        return "ringing".equals(callState)
                || "offhook".equals(callState);
    }

    public int getArtVersion() {
        return artVersion;
    }

    public Bitmap getArt() {
        synchronized (artLock) {
            return art;
        }
    }

    /** Idempotent start: TCP accept loop + UDP receiver + GPS
     * receiver. */
    public synchronized void start() {
        if (running) return;
        running = true;
        phoneGpsWanted = MainActivity.getPhoneGpsEnabled(ctx);
        acceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "carlink-tcp");
        acceptThread.start();
        udpThread = new Thread(new Runnable() {
            @Override
            public void run() {
                udpLoop();
            }
        }, "carlink-udp");
        udpThread.start();
        gpsThread = new Thread(new Runnable() {
            @Override
            public void run() {
                gpsLoop();
            }
        }, "carlink-gps");
        gpsThread.start();
        beaconThread = new Thread(new Runnable() {
            @Override
            public void run() {
                beaconLoop();
            }
        }, "carlink-beacon");
        beaconThread.start();
    }

    public synchronized void stop() {
        running = false;
        try {
            if (tcpServer != null) tcpServer.close();
        } catch (Exception ignored) {
        }
        closeClient();
        try {
            if (udpSocket != null) udpSocket.close();
        } catch (Exception ignored) {
        }
        try {
            if (gpsSocket != null) gpsSocket.close();
        } catch (Exception ignored) {
        }
        try {
            if (beaconSocket != null) beaconSocket.close();
        } catch (Exception ignored) {
        }
        beaconIfaceIp = null;
        stopAudio();
        if (acceptThread != null) acceptThread.interrupt();
        if (udpThread != null) udpThread.interrupt();
        if (gpsThread != null) gpsThread.interrupt();
        if (beaconThread != null) beaconThread.interrupt();
        if (playThread != null) playThread.interrupt();
        clearState();
    }

    /** (v1.10.25) LAN discovery beacon: while the server runs,
     * broadcast "CARLINK:1:50002" every 3 s on UDP 50004 so the
     * phone learns our exact IP instead of guessing the gateway
     * (which is not stable: .75, then .76, and never .1). A
     * beacon failure never stops the server — every send is
     * guarded and the loop just continues. Start/stop are
     * logged once (tag "Discovery"); individual packets are
     * NOT logged.
     * (v1.10.26) the socket is bound to the hotspot
     * interface's IP (see beaconTarget) and re-bound when
     * that IP changes (hotspot restart), so the beacon
     * always leaves on the hotspot interface. */
    private void beaconLoop() {
        Log.i("Discovery", "beacon started");
        byte[] payload = DiscoveryBeacon.buildPayload(
                CarLinkProtocol.TCP_PORT)
                .getBytes(StandardCharsets.UTF_8);
        while (running) {
            try {
                BeaconTarget t = beaconTarget();
                InetAddress dest = t != null
                        ? t.broadcast : fallbackBroadcast();
                InetAddress bindIp = t != null ? t.ifaceIp : null;
                boolean bindChanged = (bindIp == null)
                        != (beaconIfaceIp == null)
                        || (bindIp != null
                                && !bindIp.equals(beaconIfaceIp));
                if (beaconSocket == null || beaconSocket.isClosed()
                        || bindChanged) {
                    if (beaconSocket != null) {
                        try {
                            beaconSocket.close();
                        } catch (Exception ignored) {
                        }
                    }
                    beaconSocket = bindIp != null
                            ? new DatagramSocket(
                                    new InetSocketAddress(bindIp, 0))
                            : new DatagramSocket();
                    beaconSocket.setBroadcast(true);
                    beaconIfaceIp = bindIp;
                }
                beaconSocket.send(new DatagramPacket(payload,
                        payload.length, dest,
                        CarLinkProtocol.DISCOVERY_PORT));
            } catch (Exception ignored) {
                // Best-effort only: a failed beacon must never
                // kill the server or the accept loop.
            }
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        Log.i("Discovery", "beacon stopped");
    }

    /** (v1.10.26) hotspot interface + its broadcast
     * address, from the live network interfaces. */
    private static final class BeaconTarget {
        final InetAddress ifaceIp;
        final InetAddress broadcast;

        BeaconTarget(InetAddress ifaceIp, InetAddress broadcast) {
            this.ifaceIp = ifaceIp;
            this.broadcast = broadcast;
        }
    }

    /** The hotspot interface: the highest-scoring IPv4
     * interface with a broadcast address (see
     * DiscoveryBeacon.hotspotScore — 192.168.43.x first,
     * then any 192.168.x.x). Null when no interface
     * qualifies. NOT WifiManager.getDhcpInfo(): that
     * describes the Wi-Fi CLIENT (wlan0), not the hotspot
     * (ap0) — in hotspot mode DhcpInfo is empty and the
     * old code always fell back to 255.255.255.255. */
    private BeaconTarget beaconTarget() {
        try {
            java.util.Enumeration<NetworkInterface> ifaces =
                    NetworkInterface.getNetworkInterfaces();
            BeaconTarget best = null;
            int bestScore = 0;
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InterfaceAddress ia
                        : nif.getInterfaceAddresses()) {
                    InetAddress addr = ia.getAddress();
                    InetAddress bcast = ia.getBroadcast();
                    if (!(addr instanceof Inet4Address)
                            || bcast == null) continue;
                    int score = DiscoveryBeacon.hotspotScore(
                            addr.getHostAddress());
                    if (score > bestScore) {
                        bestScore = score;
                        best = new BeaconTarget(addr, bcast);
                    }
                }
            }
            return best;
        } catch (Exception ignored) {
            return null;
        }
    }

    private InetAddress fallbackBroadcast() {
        try {
            return InetAddress.getByName("255.255.255.255");
        } catch (Exception e) {
            return null;
        }
    }

    // ---------- TCP control channel ----------

    private void acceptLoop() {
        try {
            tcpServer = new ServerSocket(CarLinkProtocol.TCP_PORT);
            while (running) {
                Socket s = tcpServer.accept();
                // One phone at a time: a new connection replaces
                // the old one.
                closeClient();
                client = s;
                Thread reader = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        readLoop(s);
                    }
                }, "carlink-tcp-reader");
                reader.start();
            }
        } catch (Exception e) {
            // Server socket closed on stop — expected.
        }
    }

    private void readLoop(Socket s) {
        // (v1.10.64) WHY the link dropped, recorded at
        // the moment it drops: the exact read outcome
        // (clean EOF vs SocketException class/message) is
        // the diagnosis — the old code swallowed it with
        // a bare comment, so a dropped sync could never
        // be explained. Logged always-on (see
        // TrackerLog.logAlways) and handed to the sync
        // session, so the sync UI names it too.
        String dropReason = null;
        try {
            InputStream in = s.getInputStream();
            clientOut = s.getOutputStream();
            CarLinkProtocol.Frame f;
            while (running) {
                try {
                    f = CarLinkProtocol.readFrame(in);
                } catch (CarLinkProtocol.OversizeFrameException e) {
                    // (v1.10.63) A drained oversize frame must
                    // not end the link: the stream is back in
                    // sync, so keep reading.
                    Log.w(TAG, "CarLink oversize frame skipped: " + e);
                    continue;
                }
                if (f == null) {
                    // Clean EOF: the phone closed the socket.
                    dropReason =
                            "phone closed the connection (EOF)";
                    break;
                }
                try {
                    handleFrame(f);
                } catch (Exception e) {
                    // (v1.10.11) one bad frame must not kill the
                    // link: drop it and keep reading. Only a
                    // socket/read error (the outer catch) ends
                    // the loop and disconnects.
                    Log.w(TAG, "CarLink bad frame dropped: " + e);
                }
            }
        } catch (Exception e) {
            // The socket died under us: exact class +
            // message is the diagnosis (reset vs refused
            // vs timeout vs closed).
            String msg = e.getMessage();
            dropReason = "read failed: "
                    + e.getClass().getSimpleName()
                    + (msg == null || msg.isEmpty()
                            ? "" : ": " + msg);
        } finally {
            if (s == client) {
                closeClient();
                onDisconnected(dropReason);
            }
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void handleFrame(CarLinkProtocol.Frame f) throws Exception {
        switch (f.type) {
            case CarLinkProtocol.TYPE_HANDSHAKE: {
                deviceName = CarLinkProtocol.utf8(f.payload);
                connected = true;
                // (v1.10.64) fresh link, fresh drop reason:
                // a stale reason must never win for the
                // next drop.
                lastDisconnectReason = "";
                // (v1.10.21) the hardware-key MediaSession
                // must be live while a phone is linked.
                CarLinkService.refreshMediaSession();
                sendFrame(CarLinkProtocol.TYPE_HANDSHAKE,
                        CarLinkProtocol.utf8(
                                CarLinkProtocol.HANDSHAKE_READY));
                // (v1.10.9) tell the phone right away whether
                // its GPS fixes are wanted.
                sendGpsPreference(phoneGpsWanted);
                // (v1.10.64) a sync interrupted by the last
                // drop resumes here: the phone re-links
                // within seconds (its beacon listener calls
                // checkAndAutoConnect while unlinked), and
                // the mirror rule means only the songs that
                // did not land yet are re-requested.
                try {
                    syncManager.onReconnected();
                } catch (Exception ignored) {
                }
                final String name = deviceName;
                post(new Runnable() {
                    @Override
                    public void run() {
                        if (listener != null) listener.onDeviceConnected(name);
                    }
                });
                break;
            }
            case CarLinkProtocol.TYPE_METADATA: {
                JSONObject j = new JSONObject(CarLinkProtocol.utf8(f.payload));
                title = j.optString("title", "");
                artist = j.optString("artist", "");
                durationMs = j.optLong("duration", 0);
                positionMs = j.optLong("position", 0);
                speed = j.optDouble("speed", 1.0);
                playing = j.optBoolean("playing", false);
                canSeek = j.optBoolean("canSeek", true);
                final String t = title;
                final String a = artist;
                final long d = durationMs;
                final boolean p = playing;
                final long pos = positionMs;
                post(new Runnable() {
                    @Override
                    public void run() {
                        if (listener == null) return;
                        listener.onMetadataUpdated(t, a, d);
                        listener.onPlaybackStateChanged(p, pos);
                    }
                });
                break;
            }
            case CarLinkProtocol.TYPE_ALBUM_ART: {
                // (v1.10.23) dedupe by payload bytes: the phone
                // re-sends the same cover on every repick, and
                // every re-send used to bump artVersion, so the
                // page re-fetched the cover every second. An
                // EMPTY payload clears the cover — a coverless
                // track must not keep the last song's art.
                byte[] payload = f.payload;
                boolean skip = false;
                boolean cleared = false;
                synchronized (artLock) {
                    if (payload != null && java.util.Arrays.equals(
                            payload, lastArtPayload)) {
                        skip = true;
                    } else {
                        lastArtPayload = payload == null
                                ? null : payload.clone();
                        if (payload == null || payload.length == 0) {
                            art = null;
                            artBase64 = "";
                            artVersion++;
                            cleared = true;
                        }
                    }
                }
                if (skip) break;
                if (cleared) {
                    post(new Runnable() {
                        @Override
                        public void run() {
                            if (listener != null) {
                                listener.onAlbumArtUpdated(null);
                            }
                        }
                    });
                    break;
                }
                Bitmap bmp = BitmapFactory.decodeByteArray(
                        payload, 0, payload.length);
                if (bmp == null) break;
                if (bmp.getWidth() > 256 || bmp.getHeight() > 256) {
                    // (v1.10.11) NEVER recycle a bitmap a View
                    // may still hold: the old cover is replaced
                    // below while the island ImageViews can still
                    // be drawing it — recycling it crashed the
                    // app with "Canvas: trying to use a recycled
                    // bitmap". 256x256 bitmaps are tiny; the GC
                    // reclaims the replaced one.
                    bmp = Bitmap.createScaledBitmap(bmp, 256, 256, true);
                }
                final Bitmap artBmp = bmp;
                synchronized (artLock) {
                    art = artBmp;
                    artVersion++;
                    artBase64 = bitmapToBase64(artBmp);
                }
                post(new Runnable() {
                    @Override
                    public void run() {
                        if (listener != null) listener.onAlbumArtUpdated(artBmp);
                    }
                });
                break;
            }
            case CarLinkProtocol.TYPE_CALL: {
                // (v1.10.8) {"state","name","number"} — show the
                // caller in the island until the "idle" event.
                JSONObject j = new JSONObject(CarLinkProtocol.utf8(f.payload));
                String state = j.optString("state", "");
                if ("ringing".equals(state) || "offhook".equals(state)) {
                    callState = state;
                    callName = j.optString("name", "");
                    callNumber = j.optString("number", "");
                } else {
                    callState = "";
                    callName = "";
                    callNumber = "";
                }
                final String cs = callState;
                final String cn = callName;
                final String cnum = callNumber;
                post(new Runnable() {
                    @Override
                    public void run() {
                        if (listener != null) {
                            listener.onCallEvent(cs, cn, cnum);
                        }
                    }
                });
                break;
            }
            case CarLinkProtocol.TYPE_QUEUE: {
                // (v1.10.23) paged queue (item 5): the phone
                // sends the first 50, then more pages on a
                // 0x0C request. offset==0 replaces; offset ==
                // the items we hold appends; anything else is
                // a stale page. An identical page (same
                // id+title+artist prefix, same active id, same
                // length) bumps nothing — the phone re-sends
                // page 0 on every repick, and that used to
                // re-render the list every 3 s (item 7).
                QueueCodec.Queue q =
                        QueueCodec.parseBytes(f.payload);
                synchronized (queueLock) {
                    boolean changed;
                    if (q.offset == 0) {
                        if (QueueCodec.samePrefix(queueItems, q.items)
                                && queueActiveId == q.activeId
                                && queueItems.size() == q.items.size()) {
                            queueTotal = q.total;
                            queueHasMore = q.hasMore;
                            changed = false;
                        } else {
                            queueItems = new ArrayList<QueueCodec.Item>(
                                    q.items);
                            queueActiveId = q.activeId;
                            queueTotal = q.total;
                            queueHasMore = q.hasMore;
                            lastRequestedOffset = -1;
                            queueVersion++;
                            changed = true;
                        }
                    } else if (q.offset == queueItems.size()) {
                        for (QueueCodec.Item it : q.items) {
                            if (queueItems.size()
                                    >= QueueCodec.MAX_MERGED_ITEMS) {
                                break;
                            }
                            queueItems.add(it);
                        }
                        queueActiveId = q.activeId;
                        queueTotal = q.total;
                        queueHasMore = q.hasMore;
                        lastRequestedOffset = -1;
                        queueVersion++;
                        changed = true;
                    } else {
                        // Stale page: neither the start nor the
                        // current end — ignore it.
                        changed = false;
                    }
                    if (changed) {
                        java.util.Set<Long> keep =
                                new java.util.HashSet<Long>();
                        for (QueueCodec.Item it : queueItems) {
                            keep.add(it.id);
                        }
                        java.util.Iterator<Map.Entry<Long, Bitmap>> it =
                                queueArt.entrySet().iterator();
                        while (it.hasNext()) {
                            Map.Entry<Long, Bitmap> e = it.next();
                            if (!keep.contains(e.getKey())) {
                                // (v1.10.11) do not recycle: a
                                // thumbnail may still be drawn by
                                // the WebView page (see album art
                                // above). Dropping the reference is
                                // enough; the GC reclaims it.
                                it.remove();
                                queueArtVersion.remove(e.getKey());
                                queueArtSig.remove(e.getKey());
                            }
                        }
                        // (v1.10.23) QueueDiag: one line per
                        // real queue change, so the user can see
                        // paging happen (`adb logcat -s
                        // QueueDiag`) — identical re-sends of
                        // page 0 (every repick) log nothing.
                        Log.i("QueueDiag", "queue page offset="
                                + q.offset + " loaded="
                                + queueItems.size() + " total="
                                + queueTotal + " hasMore="
                                + queueHasMore);
                    }
                }
                break;
            }
            case CarLinkProtocol.TYPE_QUEUE_ART: {
                // (v1.10.10) 8-byte queue id + JPEG thumbnail.
                long id = QueueCodec.decodeArtId(f.payload);
                if (id < 0) break;
                byte[] jpeg = QueueCodec.decodeArtBytes(f.payload);
                if (jpeg.length == 0) break;
                // (v1.10.23) ignore art for ids that are not in
                // the current queue (off-page items from a
                // stale phone send) and identical JPEG bytes:
                // both used to bump the versions and re-render
                // the list for nothing.
                boolean wantArt;
                synchronized (queueLock) {
                    boolean inQueue = false;
                    for (QueueCodec.Item it : queueItems) {
                        if (it.id == id) {
                            inQueue = true;
                            break;
                        }
                    }
                    int sig = java.util.Arrays.hashCode(jpeg) * 31
                            + jpeg.length;
                    Integer prev = queueArtSig.get(id);
                    wantArt = inQueue
                            && (prev == null || prev.intValue() != sig);
                    if (wantArt) queueArtSig.put(id, sig);
                }
                if (!wantArt) break;
                Bitmap bmp = BitmapFactory.decodeByteArray(
                        jpeg, 0, jpeg.length);
                if (bmp == null) break;
                if (bmp.getWidth() > QueueCodec.THUMB_PX
                        || bmp.getHeight() > QueueCodec.THUMB_PX) {
                    // (v1.10.11) never recycle a bitmap a View
                    // may still hold (see album art above).
                    bmp = Bitmap.createScaledBitmap(bmp,
                            QueueCodec.THUMB_PX,
                            QueueCodec.THUMB_PX, true);
                }
                synchronized (queueLock) {
                    queueArt.put(id, bmp);
                    Integer v = queueArtVersion.get(id);
                    queueArtVersion.put(id, v == null ? 1 : v + 1);
                    queueArtTotalVersion++;
                }
                break;
            }
            case CarLinkProtocol.TYPE_PHONE_STATUS: {
                // (v1.10.14) phone status JSON — battery,
                // charging, signal level, operator name.
                // PhoneStatus.parse never throws; a corrupt
                // frame yields an unknown status.
                PhoneStatus ps = PhoneStatus.parse(
                        CarLinkProtocol.utf8(f.payload));
                synchronized (phoneStatusLock) {
                    if (!ps.build().equals(phoneStatus.build())) {
                        phoneStatus = ps;
                        phoneStatusVersion++;
                    }
                }
                break;
            }
            case CarLinkProtocol.TYPE_HEARTBEAT: {
                // (v1.10.27) 0x0D ping from the phone: answer
                // at once with the same type (pong, empty
                // payload). Nothing else changes here — the
                // dead-detection lives on the phone.
                sendFrame(CarLinkProtocol.TYPE_HEARTBEAT,
                        new byte[0]);
                break;
            }
            case CarLinkProtocol.TYPE_SYNC_LIST: {
                // (v1.10.54) 0x0F: the phone's song list —
                // the sync session computes the plan from
                // it (missing/stale by identity key).
                syncManager.onSyncList(
                        CarLinkProtocol.utf8(f.payload));
                break;
            }
            case CarLinkProtocol.TYPE_SYNC_LIST_CHUNK: {
                // (v1.10.63) 0x13: one page of a big song
                // list — accumulated; the plan is computed
                // only on the final chunk.
                syncManager.onSyncListChunk(
                        CarLinkProtocol.utf8(f.payload));
                break;
            }
            case CarLinkProtocol.TYPE_SYNC_FILE_DATA: {
                // (v1.10.64) one file chunk — off the read
                // thread (see syncChunkExecutor): the disk
                // write must never delay the next frame's
                // pong. Order is kept by the single thread.
                final byte[] payload = f.payload;
                syncChunkExecutor.execute(new Runnable() {
                    @Override
                    public void run() {
                        syncManager.onFileChunk(payload);
                    }
                });
                break;
            }
            case CarLinkProtocol.TYPE_SYNC_FILE_ERROR: {
                // (v1.10.54) 0x12: the phone cannot send
                // this file — discard the partial file and
                // continue with the rest.
                syncManager.onFileError(
                        CarLinkProtocol.utf8(f.payload));
                break;
            }
            case CarLinkProtocol.TYPE_DISCONNECT_REASON: {
                // (v1.10.64) 0x14: the phone is about to
                // tear the link down on purpose and says
                // why (its heartbeat kill). Recorded
                // always-on, so the next test's diagnostics
                // log names the cause even when the engine
                // was off; the sync session picks it up as
                // its error when the socket then closes.
                String reason = "";
                try {
                    reason = new JSONObject(
                            CarLinkProtocol.utf8(f.payload))
                            .optString("reason", "");
                } catch (Exception ignored) {
                }
                if (!reason.isEmpty()) {
                    lastDisconnectReason = "phone: " + reason;
                    TrackerLog.logAlways(ctx, "CarLink قطع شد: "
                            + lastDisconnectReason);
                    try {
                        syncManager.onDisconnectReason(reason);
                    } catch (Exception ignored) {
                    }
                }
                break;
            }
            default:
                // 0x04 / 0x05 are server -> phone only; ignore.
                break;
        }
    }

    private void closeClient() {
        try {
            if (client != null) client.close();
        } catch (Exception ignored) {
        }
        client = null;
        clientOut = null;
    }

    /** (v1.10.64) `reason` is the readLoop outcome
     * (EOF vs socket exception) — a 0x14 reason from
     * the phone wins over it, because it names the
     * phone's own decision (e.g. its heartbeat kill)
     * instead of only the socket close that followed.
     * The reason is logged always-on and handed to the
     * sync session, so the sync UI names it too. A
     * deliberate server stop (running == false) logs
     * nothing: that drop is not a failure. */
    private void onDisconnected(String reason) {
        boolean wasConnected = connected;
        connected = false;
        String why = lastDisconnectReason != null
                && !lastDisconnectReason.isEmpty()
                ? lastDisconnectReason
                : (reason == null || reason.isEmpty()
                        ? "connection lost" : reason);
        lastDisconnectReason = why;
        if (wasConnected && running) {
            TrackerLog.logAlways(ctx, "CarLink قطع شد: " + why);
        }
        // (v1.10.54) a disconnect aborts a running sync
        // (the partial file is discarded) — (v1.10.64)
        // it now INTERRUPTS it instead, so the remaining
        // songs resume when the phone re-links.
        try {
            syncManager.onDisconnected(why);
        } catch (Exception ignored) {
        }
        // (v1.10.21) keep the hardware-key session asserted
        // for the local player after the phone leaves.
        CarLinkService.refreshMediaSession();
        stopAudio();
        // (v1.10.9) no more phone fixes coming — drop the stored
        // one so a stale fix can never win later.
        TrackingService.clearPhoneFix();
        clearState();
        if (wasConnected) {
            post(new Runnable() {
                @Override
                public void run() {
                    if (listener != null) listener.onDeviceDisconnected();
                }
            });
        }
    }

    private void clearState() {
        deviceName = "";
        title = "";
        artist = "";
        durationMs = 0;
        positionMs = 0;
        speed = 1.0;
        playing = false;
        lastAudioPacketMs = 0;
        callState = "";
        callName = "";
        callNumber = "";
        synchronized (queueLock) {
            queueItems = new ArrayList<QueueCodec.Item>();
            queueActiveId = -1;
            queueVersion++;
            // (v1.10.23) paging state resets with the list.
            queueTotal = 0;
            queueHasMore = false;
            lastRequestedOffset = -1;
            // (v1.10.11) do not recycle the thumbnails: the
            // WebView page may still be drawing them (see
            // album art above). Dropping the references is
            // enough.
            queueArt.clear();
            queueArtVersion.clear();
            queueArtSig.clear();
        }
        synchronized (artLock) {
            // (v1.10.11) same: the island ImageViews may
            // still hold the cover; never recycle it.
            // (v1.10.23) bump the version when a cover is
            // actually cleared, so the page drops the stale
            // one; and forget the last payload, so the same
            // cover after a reconnect is not skipped as a
            // duplicate of the previous session's.
            if (art != null) artVersion++;
            art = null;
            artBase64 = "";
            lastArtPayload = null;
        }
        synchronized (phoneStatusLock) {
            // (v1.10.14) no phone, no status — the chip hides
            // (getPhoneStatusJson reports connected:false).
            phoneStatus = PhoneStatus.unknown();
            phoneStatusVersion++;
        }
    }

    /** (v1.10.20) frames are queued on the single-thread TCP
     * writer — never written synchronously here, because
     * callers include the Main Thread (MainActivity buttons)
     * and a socket write there throws
     * NetworkOnMainThreadException. Failures are logged,
     * never swallowed. */
    private void sendFrame(final byte type, final byte[] payload) {
        if (clientOut == null) return;
        tcpWriter.execute(new Runnable() {
            @Override
            public void run() {
                OutputStream out = clientOut;
                if (out == null) return;
                try {
                    CarLinkProtocol.writeFrame(out, type, payload);
                } catch (Exception e) {
                    Log.w(TAG, "CarLink TCP write failed (0x"
                            + Integer.toHexString(type & 0xFF)
                            + "): " + e);
                }
            }
        });
    }

    /** 0x04 media command: 1 = play/pause, 2 = next, 3 = previous. */
    public void sendCommand(int cmd) {
        sendFrame(CarLinkProtocol.TYPE_COMMAND, new byte[]{(byte) cmd});
    }

    /** 0x05 seek command: target position in ms. */
    public void sendSeek(long ms) {
        sendFrame(CarLinkProtocol.TYPE_SEEK, CarLinkProtocol.longBytes(ms));
    }

    /** 0x0A play queue item: jump the phone's player to a
     * queue id from the 0x08 list. */
    public void sendQueuePlay(long id) {
        sendFrame(CarLinkProtocol.TYPE_QUEUE_PLAY,
                CarLinkProtocol.longBytes(id));
    }

    /** (v1.10.54) 0x0E SYNC_LIST_REQUEST: ask the phone
     * for its song list (empty payload — the phone
     * replies with 0x0F). Sent through the existing
     * length-first framing (sendFrame). */
    public void sendSyncListRequest() {
        sendFrame(CarLinkProtocol.TYPE_SYNC_LIST_REQUEST,
                new byte[0]);
    }

    /** (v1.10.54) 0x10 SYNC_FILE_REQUEST: ask the phone
     * for one song by identity key, JSON {"key":"..."}.
     * The phone replies with 0x11 chunks (or 0x12 on
     * failure). Length-first framing via sendFrame. */
    public void sendSyncFileRequest(String key) {
        try {
            JSONObject j = new JSONObject();
            j.put("key", key == null ? "" : key);
            sendFrame(CarLinkProtocol.TYPE_SYNC_FILE_REQUEST,
                    CarLinkProtocol.utf8(j.toString()));
        } catch (Exception e) {
            Log.w(TAG, "CarLink sync file request failed: " + e);
        }
    }

    /** Queue list as JSON for the WebView music page:
     * {"version","artVersion","activeId","total","hasMore",
     * "items":[{"id","title","artist","durationMs",
     * "artVersion"}]}. The page re-renders only when
     * version, artVersion or activeId changes and fetches
     * art per item only when its artVersion changes. total
     * is the player's whole queue, hasMore whether more
     * pages exist after the items shown. */
    public String getQueueJson() {
        try {
            org.json.JSONObject j = new org.json.JSONObject();
            org.json.JSONArray arr = new org.json.JSONArray();
            synchronized (queueLock) {
                j.put("version", queueVersion);
                j.put("artVersion", queueArtTotalVersion);
                j.put("activeId", queueActiveId);
                j.put("total", queueTotal);
                j.put("hasMore", queueHasMore);
                for (QueueCodec.Item it : queueItems) {
                    org.json.JSONObject o = new org.json.JSONObject();
                    o.put("id", it.id);
                    o.put("title", it.title);
                    o.put("artist", it.artist);
                    o.put("durationMs", it.durationMs);
                    Integer av = queueArtVersion.get(it.id);
                    o.put("artVersion", av == null ? 0 : av.intValue());
                    arr.put(o);
                }
            }
            j.put("items", arr);
            return j.toString();
        } catch (Exception e) {
            return "{\"version\":0,\"activeId\":-1,\"items\":[]}";
        }
    }

    /** Base64 JPEG thumbnail for a queue item ("" when none). */
    public String getQueueArtBase64(long id) {
        Bitmap bmp;
        synchronized (queueLock) {
            bmp = queueArt.get(id);
        }
        if (bmp == null) return "";
        return bitmapToBase64(bmp);
    }

    /** (v1.10.74 round 11) True when a queue item has a
     * cached cover (cheap — no re-encode). */
    public boolean hasQueueArt(long id) {
        synchronized (queueLock) {
            return queueArt.get(id) != null;
        }
    }

    /** (v1.10.74 round 11) The phone queue id whose
     * title/artist/duration match a favorite (-1 when
     * the song is not in the phone's list). */
    public long findQueueItemByIdentity(String title,
                                        String artist,
                                        long durationMs) {
        String id = MusicFavorites.identity(title, artist,
                durationMs);
        synchronized (queueLock) {
            for (QueueCodec.Item it : queueItems) {
                if (it != null && id.equals(
                        MusicFavorites.identity(it.title,
                                it.artist, it.durationMs))) {
                    return it.id;
                }
            }
        }
        return -1;
    }

    /** Phone status as JSON for the WebView chip:
     * {"connected","version","bat","chg","sig","op","net"}.
     * connected:false while no phone is linked, so the page
     * hides the chip. The page re-renders only when version
     * changes. */
    public String getPhoneStatusJson() {
        try {
            org.json.JSONObject j = new org.json.JSONObject();
            if (!connected) {
                j.put("connected", false);
                j.put("version", 0);
                j.put("bat", PhoneStatus.BAT_UNKNOWN);
                j.put("chg", false);
                j.put("sig", PhoneStatus.SIG_UNKNOWN);
                j.put("op", "");
                j.put("net", "");
                return j.toString();
            }
            PhoneStatus ps;
            int v;
            synchronized (phoneStatusLock) {
                ps = phoneStatus;
                v = phoneStatusVersion;
            }
            j.put("connected", true);
            j.put("version", v);
            j.put("bat", ps.battery);
            j.put("chg", ps.charging);
            j.put("sig", ps.signal);
            j.put("op", ps.operator);
            j.put("net", ps.net);
            return j.toString();
        } catch (Exception e) {
            return "{\"connected\":false,\"version\":0,"
                    + "\"bat\":-1,\"chg\":false,\"sig\":-1,\"op\":\"\","
                    + "\"net\":\"\"}";
        }
    }

    /** 0x07 GPS preference: tell the phone whether its GPS
     * fixes are wanted (1) or not (0). Sent right after the
     * handshake READY and whenever the setting changes. */
    public void sendGpsPreference(boolean wanted) {
        sendFrame(CarLinkProtocol.TYPE_GPS_PREF,
                new byte[]{(byte) (wanted
                        ? CarLinkProtocol.GPS_PREF_WANTED
                        : CarLinkProtocol.GPS_PREF_NOT_WANTED)});
    }

    /** Live-update the phone-GPS setting (from the Settings
     * checkbox): stops forwarding fixes at once and tells the
     * phone to stop requesting location updates. */
    public void setPhoneGpsWanted(boolean wanted) {
        phoneGpsWanted = wanted;
        if (!wanted) TrackingService.clearPhoneFix();
        if (connected) sendGpsPreference(wanted);
    }

    /** (v1.10.23) whether phone GPS is wanted (the Settings
     * checkbox) — TrackingService asks this before falling
     * back to the head-unit GPS. */
    public boolean isPhoneGpsWanted() {
        return phoneGpsWanted;
    }

    /** (v1.10.23) ask the phone for the next queue page
     * (0x0C with the offset = the items we already hold).
     * Debounced: the same offset is requested at most once
     * every 3 s — the page's scroll listener and the
     * near-the-end check both call this. */
    public void requestMoreQueue() {
        if (!connected) return;
        long now = SystemClock.uptimeMillis();
        int offset;
        synchronized (queueLock) {
            if (!queueHasMore) return;
            offset = queueItems.size();
            if (offset == lastRequestedOffset
                    && now - lastQueueRequestMs < 3000) return;
            lastRequestedOffset = offset;
            lastQueueRequestMs = now;
        }
        // (v1.10.23) QueueDiag: the page request itself, so a
        // missing next page is distinguishable from a page
        // the phone never sent.
        Log.i("QueueDiag", "request more queue offset=" + offset);
        sendFrame(CarLinkProtocol.TYPE_QUEUE_MORE,
                CarLinkProtocol.intBytes(offset));
    }

    // ---------- UDP audio channel ----------

    private void udpLoop() {
        // (v1.10.26) audio priority for the receiver, and a
        // 256 KB kernel receive buffer so bursts are not
        // dropped before the jitter buffer sees them.
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        try {
            udpSocket = new DatagramSocket(CarLinkProtocol.UDP_PORT);
            udpSocket.setReceiveBufferSize(256 * 1024);
            byte[] buf = new byte[2048];
            while (running) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                udpSocket.receive(p);
                // (v1.10.36) stamp every received audio datagram:
                // isAudioActive() reads this, so the island EQ
                // dances while phone audio is really streaming.
                lastAudioPacketMs = SystemClock.elapsedRealtime();
                byte[] data = new byte[p.getLength()];
                System.arraycopy(p.getData(), p.getOffset(), data, 0,
                        p.getLength());
                // Jitter buffer, drop-oldest when full: stale audio
                // is worse than a short gap.
                if (!jitter.offer(data)) {
                    jitter.poll();
                    jitter.offer(data);
                }
                ensurePlayThread();
            }
        } catch (Exception e) {
            // Socket closed on stop — expected.
        }
    }

    // ---------- UDP GPS channel (v1.10.9) ----------

    /** Phone GPS fixes on UDP 50003, one datagram per second.
     * A lost datagram is fine (the next second supersedes it).
     * Fixes are only forwarded while the setting wants phone
     * GPS. (v1.10.23) NO wall-clock freshness wall here: the
     * phone owns the stream while linked, and the 5 s
     * fallback is judged on the monotonic receipt clock in
     * TrackingService — a wall-clock skew (or a fix
     * timestamped in the future) must never drop fixes. */
    private void gpsLoop() {
        try {
            gpsSocket = new DatagramSocket(CarLinkProtocol.GPS_PORT);
            byte[] buf = new byte[1024];
            while (running) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                gpsSocket.receive(p);
                if (!phoneGpsWanted) continue;
                PhoneGps.Fix f = PhoneGps.decode(p.getData(),
                        p.getLength());
                if (f == null) continue;
                TrackingService.injectPhoneFix(f);
            }
        } catch (Exception e) {
            // Socket closed on stop — expected.
        }
    }

    private synchronized void ensurePlayThread() {
        if (playThread != null && playThread.isAlive()) return;
        if (!running) return;
        playThread = new Thread(new Runnable() {
            @Override
            public void run() {
                playLoop();
            }
        }, "carlink-audio");
        playThread.start();
    }

    private void playLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        try {
            // Pre-buffer before the first write so the track
            // does not start starved (v1.10.26: ~104 ms at
            // 5.8 ms/packet, was ~17 ms).
            if (!waitForPrebuffer()) return;
            if (!startTrack()) return;
            int emptyStrikes = 0;
            while (running) {
                // (v1.10.26) blocking poll instead of
                // poll()+sleep(10): the old sleep added
                // 12-18 ms of artificial delay on the weak
                // head unit even when the packet was only a
                // few ms late.
                byte[] data = jitter.poll(40, TimeUnit.MILLISECONDS);
                if (data == null) {
                    emptyStrikes++;
                    // (v1.10.26) re-buffer after a real gap
                    // (~80 ms with no packet): without this
                    // the buffer sat on the zero edge and
                    // every jitter spike cut the sound again.
                    if (emptyStrikes >= 2) {
                        if (!waitForPrebuffer()) break;
                        emptyStrikes = 0;
                    }
                    continue;
                }
                emptyStrikes = 0;
                AudioTrack t = track;
                if (t == null) break;
                try {
                    t.write(data, 0, data.length);
                    // (v1.10.39) the bytes just written are
                    // the ground truth of what the speakers
                    // will play: feed them to the level meter
                    // AFTER the write succeeds, so a failed
                    // write never counts as sound. (v1.10.49)
                    // the same bytes feed the 16-band FFT
                    // spectrum for the light dance.
                    long nowMs = SystemClock.elapsedRealtime();
                    audioLevel.feed(data, data.length, nowMs);
                    spectrumAnalyzer.feed(data, data.length,
                            nowMs);
                } catch (Exception e) {
                    // Track released by stop() mid-write.
                    break;
                }
            }
        } catch (InterruptedException e) {
            // Stopped.
        } finally {
            stopAudio();
        }
    }

    /** Wait until the jitter buffer holds a full prebuffer
     * (or the server stops). Returns false when stopped. */
    private boolean waitForPrebuffer() throws InterruptedException {
        while (running && jitter.size() < PREBUFFER_PACKETS) {
            Thread.sleep(5);
        }
        return running;
    }

    private boolean startTrack() {
        try {
            AudioManager am = (AudioManager)
                    ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && !requestFocus(am)) return false;
            int minBuf = AudioTrack.getMinBufferSize(
                    CarLinkProtocol.SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) minBuf = 8192;
            AudioTrack.Builder b = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(CarLinkProtocol.SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build())
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    // (v1.10.26) 4x min buffer, at least 32 KB
                    // (~185 ms): the old minBuf*2 starved on
                    // the first jitter spike. NO
                    // PERFORMANCE_MODE_LOW_LATENCY — that mode
                    // gives the FastMixer a tiny buffer and
                    // underruns constantly on this weak head
                    // unit; ~200 ms of latency is inaudible
                    // in a car.
                    .setBufferSizeInBytes(Math.max(minBuf * 4, 32768));
            track = b.build();
            track.play();
            audioStarted = true;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean requestFocus(AudioManager am) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusListener = new AudioManager.OnAudioFocusChangeListener() {
                    @Override
                    public void onAudioFocusChange(int focusChange) {
                    }
                };
                focusRequest = new AudioFocusRequest.Builder(
                        AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setOnAudioFocusChangeListener(focusListener)
                        .build();
                return am.requestAudioFocus(focusRequest)
                        == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            } else {
                focusListener = new AudioManager.OnAudioFocusChangeListener() {
                    @Override
                    public void onAudioFocusChange(int focusChange) {
                    }
                };
                return am.requestAudioFocus(focusListener,
                        AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN)
                        == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            }
        } catch (Exception e) {
            return false;
        }
    }

    private void stopAudio() {
        audioStarted = false;
        jitter.clear();
        // (v1.10.39) a stopped track must never leave a
        // stale audible flag behind for the island EQ.
        audioLevel.reset();
        // (v1.10.49) same for the light-dance spectrum.
        spectrumAnalyzer.reset();
        try {
            if (track != null) {
                track.stop();
                track.release();
            }
        } catch (Exception ignored) {
        }
        track = null;
        try {
            AudioManager am = (AudioManager)
                    ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                if (focusRequest != null
                        && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    am.abandonAudioFocusRequest(focusRequest);
                } else if (focusListener != null) {
                    am.abandonAudioFocus(focusListener);
                }
            }
        } catch (Exception ignored) {
        }
        focusRequest = null;
        focusListener = null;
    }

    // ---------- UI bridge state ----------

    /** {"connected","deviceName","title","artist","durationMs",
     *  "positionMs","speed","playing","artVersion"} — the music
     *  page polls this; the progress bar extrapolates locally
     *  from positionMs between polls. */
    public String getStateJson() {
        try {
            JSONObject j = new JSONObject();
            j.put("connected", connected);
            j.put("deviceName", deviceName);
            j.put("title", title);
            j.put("artist", artist);
            j.put("durationMs", durationMs);
            j.put("positionMs", positionMs);
            j.put("speed", speed);
            j.put("playing", playing);
            j.put("artVersion", artVersion);
            // (v1.10.28) automatic hotspot state: the WebView
            // can show the generated SSID (never the password).
            j.put("autoHotspot", CarLinkService.isAutoHotspotOn());
            j.put("autoHotspotSsid",
                    CarLinkService.getAutoHotspotSsid());
            // (v1.10.29, F1) automatic hotspot failure reason
            // ("" when none) — same text the notification
            // shows; never the password.
            j.put("autoHotspotError",
                    CarLinkService.getAutoHotspotError());
            return j.toString();
        } catch (Exception e) {
            return "{\"connected\":false}";
        }
    }

    /** Base64 JPEG of the current cover ("" when none). The page
     * fetches it only when artVersion changes. */
    public String getArtBase64() {
        synchronized (artLock) {
            return artBase64;
        }
    }

    private static String bitmapToBase64(Bitmap bmp) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, out);
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }

    private void post(Runnable r) {
        mainHandler.post(r);
    }

    /** For tests/diagnostics: is the audio track playing? */
    public boolean isAudioStarted() {
        return audioStarted;
    }

    /** (v1.10.36) Is phone audio actually streaming right
     * now (an audio datagram arrived within the last
     * AudioActivity.ACTIVE_WINDOW_MS)? Drives the island EQ
     * when the metadata "playing" flag is unreliable. */
    public boolean isAudioActive() {
        return AudioActivity.isActive(lastAudioPacketMs);
    }

    /** (v1.10.39) Displayed EQ level (0..1) for one bar
     * from the PCM actually written to the AudioTrack:
     * 0 = low band, 1 = overall, 2 = high band. The meter
     * delays the levels by the play-path latency so the
     * bars land on the beat coming out of the speakers. */
    public float eqLevel(int bar) {
        return audioLevel.level(bar,
                SystemClock.elapsedRealtime());
    }

    /** (v1.10.39) True while audible PCM was written to the
     * AudioTrack within the last AudioLevel window — the
     * stop signal for the island EQ on the phone path. */
    public boolean isAudiblyPlaying() {
        return audioLevel.isAudible(
                SystemClock.elapsedRealtime());
    }

    /** (v1.10.48) True for ~80 ms after a beat onset in the
     * PCM just written — the light-dance kick signal. */
    public boolean isOnset() {
        return audioLevel.isOnset(
                SystemClock.elapsedRealtime());
    }

    /** (v1.10.49) Displayed 16-band spectrum (0..1 each)
     * of the PCM actually written to the AudioTrack — the
     * light dance reads this, one level per band. The
     * island EQ keeps eqLevel (AudioLevel, 3 bands). */
    public float[] spectrumBands() {
        return spectrumAnalyzer.bands(
                SystemClock.elapsedRealtime());
    }

    /** (v1.10.49) True for ~80 ms after a beat onset in
     * the FFT spectrum — the light-dance kick signal for
     * the phone path (same rule as AudioLevel.isOnset,
     * stamped on the FFT frame instead of the packet). */
    public boolean isSpectrumOnset() {
        return spectrumAnalyzer.isOnset(
                SystemClock.elapsedRealtime());
    }
}
