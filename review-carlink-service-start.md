# CarTracker — why the CarLink service does not start (code + permissions review)

- App: `com.cartracker.app`, v1.10.28 (versionCode 53), `targetSdkVersion 34`, running on API 29 (K2401P, Android 10)
- Scope: head-unit project only (`~/workspace/projects/car-tracker-android/`). No code was changed, nothing was built or published.
- Method: read the actual code (manifest, `CarLinkService`, `AutoHotspot`, `HotspotCreds`, `BootReceiver`, `WatchdogScheduler`/`WatchdogJobService`/`WatchdogDecider`, `MainActivity.onCreate` + permission flow, `CarLinkServer` start/beacon loops, `DiscoveryBeacon`). No git history exists in the project, so the v1.10.27 → v1.10.28 regression check is done from the v1.10.27 release notes plus code comments.
- Ground truth taken from the parent (not re-verified): the RFCOMM UUID is identical in both apps; the phone-side fetcher swallows the failure reason; the v1.10.28 dex contains `AutoHotspot`, `HotspotCreds`, the UUID and `CarLinkCreds`.

## 0. The three symptoms, restated as testable claims

| # | Symptom | What it proves / does not prove |
|---|---------|---------------------------------|
| S1 | No CarLink notification on the head unit after restart, car on or off, never even briefly | Either `onStartCommand` never ran, or the service started and was destroyed, or the notification was posted but is invisible on this ROM. See §B/§D. |
| S2 | Phone BT trigger fires; RFCOMM fetch fails in < 1 s, twice | The failure is fast, so it is **not** the 10 s read timeout. It is either "connect refused (no listen socket)" or "server accepted then closed without sending (no credentials)". See §C. |
| S3 | Phone discovered the head unit via broadcast once at 16:21, address `10.142.125.179` | The beacon only runs while `CarLinkServer.running` is true, so **the server WAS running at 16:21**. And `DiscoveryBeacon.hotspotScore("10.142.125.179") == 0` (only `192.168.43.x` scores 2, other `192.168.x.x` scores 1), so **no hotspot interface existed on the head unit at 16:21** — the beacon went out via the `255.255.255.255` fallback from the head unit's Wi-Fi-client interface. I.e. at 16:21: **server up, hotspot down**. The two devices were on a shared non-hotspot network at that moment (most likely home Wi-Fi). This also means the later absence of beacon reception (16:25–16:27) does **not** prove the server died — the phone was probably on a different network by then and could not hear the beacon at all. |

---

## A. Permissions — complete audit

Manifest: `app/src/main/AndroidManifest.xml`.

### A1. Declared permissions vs what the code needs

| Permission | Declared | Needed by | Verdict |
|---|---|---|---|
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | yes | `AutoHotspot.start()` (LOH gate, `AutoHotspot.java:140`), `maybeInjectAgps()` | **CONFIRMED present in manifest. Runtime grant state is UNKNOWN from code — must be checked on device.** See A4. |
| `ACCESS_BACKGROUND_LOCATION` | yes | Requested together with FINE in `MainActivity.requestLocationPermission()` (`MainActivity.java:2447`) on API ≥ 29 | Present. Note: a foreground-only ("while in use") grant still satisfies `checkSelfPermission(FINE)`, so it does **not** block LOH. Only a full denial blocks it. |
| `RECEIVE_BOOT_COMPLETED` | yes | `BootReceiver` | CONFIRMED. Manifest action strings are correct (`BOOT_COMPLETED`, `ACTION_POWER_CONNECTED`, `ACTION_POWER_DISCONNECTED`). |
| `FOREGROUND_SERVICE` | yes | `startForegroundService()` / `startForeground()` | CONFIRMED. |
| `FOREGROUND_SERVICE_LOCATION` | yes | `TrackingService` (`foregroundServiceType="location"`) | CONFIRMED, consistent. |
| `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | yes | `CarLinkService` (`foregroundServiceType="mediaPlayback"`, `AndroidManifest.xml`) | CONFIRMED, consistent. Code calls the 2-arg `startForeground(id, notification)` (`CarLinkService.java:183`), which is correct on API 29. |
| `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` | **no** | Nothing on the head unit uses a microphone or connected-device FGS type | **RULED OUT as a gap.** (The `FOREGROUND_SERVICE_MICROPHONE` / `LOCATION` errors in the user's pasted log came from the **phone** app, not this app. Do not conflate them.) |
| `INTERNET`, `ACCESS_NETWORK_STATE`, `CHANGE_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE` | yes | Networking / Wi-Fi state | CONFIRMED (all normal permissions on API 29). |
| `POST_NOTIFICATIONS` | yes | Notification posting | Declared; on API 29 it is **not** a runtime permission (API 33+), so declaring it is harmless. **But**: if the user disabled notifications for the app in Settings, the FGS notification is suppressed while the service still runs — see D3. |
| `BLUETOOTH`, `BLUETOOTH_ADMIN` | yes | BT server, `bt.disable()`/`bt.enable()` | CONFIRMED. Normal permissions on API 29 — no runtime grant needed. |
| `BLUETOOTH_CONNECT` | yes (declared) | Nothing on API 29 | Declared but inert on API 29 (the permission does not exist there). Code correctly gates on it only for API ≥ 31 (`AutoHotspot.canUseBluetooth()`, `CarLinkService.canTouchBluetooth()`). **CONFIRMED correct — do not "fix" this.** |
| `WRITE_SECURE_SETTINGS` | yes (declared) | Reflection `startTethering()` in `CarLinkService.ensureHotspot()` | Declared but **NOT granted to a regular app** — it is a signature\|privileged permission. The code knows this (`CarLinkService.java` comment + `hotspotError = "needs system app / root"`). **CONFIRMED: the reflection-tethering fallback can never work on this device as a regular sideloaded app.** The only working hotspot paths are (a) `LocalOnlyHotspot` or (b) the user turning the system hotspot on by hand in Settings. |

### A2. No manifest permission is missing for any reviewed path

**CONFIRMED.** Nothing in the service-start, LOH, BT-server, broadcast, or notification paths needs a permission that is absent from the manifest. The gaps are runtime-grant state and ROM behavior, not declarations.

### A3. Runtime permission requests

- `MainActivity.requestLocationPermission()` (`MainActivity.java:2447`) requests FINE (+ BACKGROUND on API ≥ 29) in `onCreate` (line 664). On permanent denial it shows a Toast telling the user to enable Location in Settings; it does not re-request. **If Location was ever denied (or the dialog dismissed), nothing in the app re-asks** — and `AutoHotspot.start()` will return false forever. There is no in-app surface that links the LOH failure to the missing permission.
- No other runtime permissions are requested by this app (correct on API 29: BT and notifications need none).

### A4. The one permission that decides the whole feature

`AutoHotspot.start()` (`AutoHotspot.java:140-150`) returns `false` — before the BT server is even started — when **neither** FINE nor COARSE location is granted. Whether it is granted on this head unit **cannot be determined from code**. This is the single most important on-device check (§F, check 1).

---

## B. Service start path — complete trace

### B1. Every path that starts `CarLinkService`

| Path | Trigger | Code |
|---|---|---|
| App opened | `MainActivity.onCreate` → `showMain()` → line 671, **unconditional** | `MainActivity.java:671` `CarLinkService.start(this)` |
| Boot / ACC on | `BootReceiver` on `BOOT_COMPLETED` or `ACTION_POWER_CONNECTED` | `BootReceiver.java:41` `CarLinkService.start(ctx)` |
| Watchdog | `WatchdogJobService.onStartJob`, every 15 min, **only if plugged in** | `WatchdogJobService.java` → `WatchdogDecider.shouldStartCarLink(pluggedIn, !running)` |

`CarLinkService.start()` (`CarLinkService.java:91`) calls `startForegroundService()` (API ≥ 26) with action `carlink_start`.

### B2. Every path that stops it

- `BootReceiver` on `ACTION_POWER_DISCONNECTED` → `CarLinkService.stop(ctx)` (`BootReceiver.java:48`). **This is the only in-app stop.** `CarLinkService.stop()` itself is called from nowhere else (verified by grep).
- `onDestroy()` also runs `stopTethering()` + `restoreBluetooth()` and clears the LOH reservation.
- There is **no** start/stop button or toggle for the CarLink server anywhere in the UI (verified: no `CarLink` controls in any layout; `MainActivity` only starts the service in `onCreate`). The parent's earlier instruction to "tap the start button" was wrong — acknowledged here so it is not repeated.

### B3. `onCreate()` — can it throw before `onStartCommand`?

`CarLinkService.onCreate()` (`CarLinkService.java:117-166`) runs, in order: `initMediaSession()`, `createChannel()`, `new CarLinkServer(this)` (trivial constructor, `CarLinkServer.java:198`), `setListener(...)`, `registerReceiver(screenOnReceiver, ...)` (2-arg form on API 29 — fine), `new AutoHotspot(this, listener)` (trivial constructor — stores refs only), `registerAgpsCallback()` (wrapped in try/catch).

- `initMediaSession()` (`CarLinkService.java:220`): `new MediaSession(...)`, `setFlags`, `setCallback`, `setActive(true)`. Present since v1.10.21, not new in v1.10.28. No plausible throw on this device that is not also present in older versions that demonstrably ran (server beaconed at 16:21 — version at that moment unknown, see §E).
- `createChannel()` (`CarLinkService.java:497`): `NotificationManager.createNotificationChannel` — safe.
- **Finding: no unguarded throw was found in `onCreate()`.** RULED OUT as a likely crash site (with the caveat that only logcat can fully exclude a ROM-specific crash, e.g. in `MediaSession` construction).

### B4. `onStartCommand()` — the notification

`onStartCommand()` (`CarLinkService.java:182-189`):

```java
startForeground(NOTIF_ID, buildNotification());
running = true;
ensureAutoHotspot();
if (server != null) server.start();
maybeInjectAgps();
return START_STICKY;
```

- `buildNotification()` (`CarLinkService.java:540`): `R.drawable.ic_notification` **exists** (`res/drawable/ic_notification.xml` — verified); `PendingIntent.FLAG_IMMUTABLE` is valid on API 29; `statusText()` (`CarLinkService.java:520`) parses `getStateJson()` inside try/catch and all other branches are null-safe. **No throw path found.**
- `ensureAutoHotspot()` (`CarLinkService.java:325`) wraps `autoHotspot.start()` in try/catch and falls back to `ensureHotspot()` on `false`. `ensureHotspot()` catches `SecurityException` and generic `Exception` internally.
- `server.start()` (`CarLinkServer.java:275`) only spawns four threads; `MainActivity.getPhoneGpsEnabled(ctx)` is a SharedPreferences read. The loops (`acceptLoop`, `udpLoop`, `gpsLoop`, `beaconLoop`) all catch `Exception` — a thread dying cannot kill the process.
- `maybeInjectAgps()` is fully try/catch-guarded.
- **Finding: if `onStartCommand` runs, the notification IS posted.** Therefore S1 (no notification, never even briefly) means one of:
  1. `onStartCommand` never ran (service never started — §B5), or
  2. the service started and was destroyed afterwards (only `POWER_DISCONNECTED` stops it in-app, or the process was killed), or
  3. the notification was posted but is invisible on this ROM (see §D).

### B5. Why the service can be down even though "the app comes up"

**CONFIRMED mechanism (SUSPECTED as a live cause, ranked #2 in §F): `CarLinkService.start()` is called ONLY from `MainActivity.onCreate` — never from `onResume`/`onStart`.**

- If the head unit wakes from standby, the activity is often **resumed, not created** (process survived, task restored). `onCreate` does not re-run, so a service that was stopped earlier is never re-started by opening the app.
- The boot/wake broadcasts are documented-unreliable on this ROM (`BootReceiver.java` header + `WatchdogDecider.java` header): no `BOOT_COMPLETED` on sleep-wake, no `POWER_CONNECTED` on wake (proven 2026-11-26 16:03 — port 50002 refused after ACC-on).
- The watchdog is the only other safety net, and it is gated on `isPluggedIn()` (`WatchdogJobService.java:71-80`): it reads the sticky `ACTION_BATTERY_CHANGED` intent and treats `EXTRA_PLUGGED == 0` (or a null intent) as **not plugged in → start nothing**. The code itself warns this reading is **unproven on this unit** ("if the log ever shows plugged=false while the car is on, the battery state is not reported and the gate needs revisiting"). A head unit has no battery; if this ROM reports no plugged state, **`isPluggedIn()` returns false forever and the watchdog NEVER starts anything**.
- Net effect: after a sleep-wake where the service was stopped (e.g. by an earlier `POWER_DISCONNECTED`), there may be **no working automatic restart at all** until the user force-stops the app and opens it fresh (cold `onCreate`) — or until the watchdog's plugged-in gate happens to read true.

**Additional contributing fact:** `MainActivity.onCreate` itself is short (`db = new TrackDb(this); showMain();`, `MainActivity.java:334-338`) and `showMain()` has no early return in its main flow before line 671 (the `return`s at ~619/629 are inside listener callbacks). `refresh()` (~line 658) is plain list/DB work. So *if* `onCreate` runs to completion, the service IS started. The failure is therefore upstream of `onCreate` (activity not created) or downstream (service stopped/killed after start) — not inside `onCreate`.

### B6. `screenOnReceiver`

Registered in `onCreate`; on `SCREEN_ON` it calls `ensureAutoHotspot()` + `server.start()`. It only runs while the service exists, so it cannot resurrect a dead service. Not a start path. (Note: it is registered with the 2-arg `registerReceiver` on API 29 — fine.)

---

## C. AutoHotspot + BT server — exact failure mechanics

### C1. `AutoHotspot.start()` — the gate that decides everything

`AutoHotspot.java:126-225`. Order of operations:

1. If a reservation exists or starting → return `true`.
2. `WifiManager == null` → return `false` (never on a real device).
3. **No location permission (neither FINE nor COARSE) → return `false`, `error = "needs location permission"`. The BT server is NEVER started in this branch.**
4. `wifi.startLocalOnlyHotspot(callback, mainHandler)` inside try/catch → `SecurityException`/generic `Exception` → return `false` (BT server never started).
5. Only on success: `startBtServer()` is called, then return `true`.

**CONFIRMED structural fact: the BT credential server exists only if the LOH launch succeeded.** The LOH failure and the BT-server absence share one cause in the early-return branches.

### C2. LOH callback outcomes

- `onStarted`: reads `reservation.getWifiConfiguration()`; if SSID/password are usable, `creds` is set; otherwise `creds = null` with a log line ("auto hotspot started but its config has no usable credentials"). Listener `onAutoHotspotChanged()` → notification refresh.
- `onFailed(reason)`: `creds = null`, `error = "LocalOnlyHotspot failed (N)"`, listener `onAutoHotspotFailed` → service falls back to `ensureHotspot()` (reflection tethering → `SecurityException` → `hotspotError = "needs system app / root"`). **Note: in this branch the BT server IS listening** (it was started in step 5 above), but `handleBtConnection` closes every connection without sending because `creds` is null.
- `onStopped`: `creds = null`.

### C3. BT server (`btAcceptLoop`, `AutoHotspot.java:296-334`)

- Runs on its own thread; waits (2 s sleeps) while `BluetoothAdapter == null || !bt.isEnabled()`.
- `listenUsingRfcommWithServiceRecord("CarLinkCreds", UUID)`; `accept()` loop; every exception is caught, socket dropped, 1 s wait, retry.
- `handleBtConnection`: rejects unbonded devices (`HotspotCreds.isBonded`, `BOND_BONDED == 12`); closes without sending when `creds` is not usable; otherwise writes one `HotspotCreds.encode()` frame and closes.
- `canUseBluetooth()`: on API 29 returns `true` unconditionally (BLUETOOTH_CONNECT is only checked on API ≥ 31). **CONFIRMED correct.**

### C4. Which head-unit states produce the phone's sub-second fetch failure

The phone's fetch (`BtCredentialFetcher.fetch`, parent-verified) does `createRfcommSocketToServiceRecord(UUID)` → `connect()` → read 4-byte length → read body, with a 10 s overall bound, and returns `null` on ANY exception. A failure in **< 1 s** rules out the timeout. The remaining cases:

| Head-unit state | Phone-side effect | Timing |
|---|---|---|
| Service not running (no BT server at all) | `connect()` → `ECONNREFUSED` / `IOException` immediately | < 1 s |
| Service running, LOH launch returned `false` (no location permission / `SecurityException`) → `startBtServer()` never called | Same: connection refused | < 1 s |
| Service running, BT off on head unit (accept loop waiting, no listen socket) | Same: connection refused | < 1 s — **RULED OUT for the 16:27/16:29 attempts**: the phone log shows the BT trigger fired on `00:88:00:C7:31:00`, i.e. the phone connected to the car's BT, so the head-unit BT adapter was on and connectable at those moments. |
| Service running, BT server listening, but `creds == null` (LOH `onFailed`, or `onStarted` with unusable config) | `connect()` succeeds, `handleBtConnection` closes without sending → phone `readFully` returns null (EOF) immediately | < 1 s |
| Service running, BT server listening, phone unbonded | Rejected, closed without sending | < 1 s — **RULED OUT as prime cause**: the phone connected to the saved paired device; bond state is `BOND_BONDED`. (Cannot 100% exclude a stale bond record — see §F check 4.) |
| Wrong BT device picked on the phone | RFCOMM connect goes to a device with no `CarLinkCreds` service → refused | < 1 s — **cannot be ruled out from code**; needs the on-device MAC comparison (§F check 4). The K2401P normally exposes one BT adapter (the Android one the phone pairs with for handsfree), so this is a secondary suspect. |

**Net: the sub-second failure proves "no listen socket OR no credentials", and the phone log cannot distinguish them** (parent-verified: the fetcher swallows the exception). The distinguishing evidence lives on the head unit (`logcat -s AutoHotspot`).

### C5. The BT-off-while-streaming code — a real latent bug, NOT this incident's cause

`CarLinkService.onCarLinkConnected()` (`CarLinkService.java:429`) calls `bt.disable()` while a phone streams (2.4 GHz interference with the hotspot); `onCarLinkDisconnected()` / `onDestroy()` call `restoreBluetooth()`, which re-enables BT **only if the in-memory flag `bluetoothWasOn` is true**.

**CONFIRMED defect:** `bluetoothWasOn` is a `volatile boolean` field — it is lost on process death. If the service/process dies (crash, kill, APK update install) while BT is off, **BT stays off forever** until the user re-enables it manually; nothing ever restores it. The accept loop then waits forever and the phone can never fetch credentials (and the phone's BT trigger never fires either).

**RULED OUT for this incident**: the phone's BT trigger fired at 16:27 and 16:29, so the head-unit BT was on and connectable then. Still, this should be fixed (persist the flag in `SharedPreferences`, see §G F5), because an update install during a streaming session can strand the unit with BT off.

### C6. `HotspotCreds` wire format

`HotspotCreds.java`: UUID `bdf581c5-d1db-4d40-9f2a-5ce8fc479c2f` (matches the phone — parent-verified), frame = 4-byte big-endian length + UTF-8 JSON `{"ssid","password"}`, `MAX_MESSAGE = 4096`, `isUsable` requires both fields non-empty, `stripQuotes` handles the quoted `WifiConfiguration` values. No defect found in the codec. One asymmetry worth noting: `encode()` hand-builds JSON with a minimal escaper while `decode()` uses a minimal scanner — both are tested by the JVM harness (per the release notes) and no mismatch was found in review.

---

## D. Notification — can it exist while the user sees none?

`buildNotification()` (`CarLinkService.java:540`): channel `"carlink"`, `IMPORTANCE_LOW`, `setOngoing(true)`, title `"CarLink"`, text from `statusText()`:
- connected → `"متصل — <title>"`;
- auto-hotspot on → `"هات‌اسپات خودکار: <ssid> — در انتظار گوشی…"`;
- manual-path error → `"هات‌اسپات روشن نشد (<error>) — در انتظار گوشی…"`;
- otherwise → `"در انتظار اتصال گوشی…"`.

Findings:

- **D1. `statusText()` does NOT surface the LOH failure reason.** `AutoHotspot.error` (`"needs location permission"`, `"LocalOnlyHotspot failed (N)"`) is stored in `AutoHotspot` and only written to logcat. The notification only shows `hotspotError`, which is set by the *manual* fallback path. So when LOH fails at launch (the prime suspect), the notification — if it exists — shows the generic `"در انتظار اتصال گوشی…"` (or the manual-path error after the fallback fails), never the actual reason. **CONFIRMED diagnostic gap.**
- **D2. `IMPORTANCE_LOW`**: on API 29 a low-importance notification is posted but shows no status-bar icon on many ROMs and sits collapsed under "silent notifications" in the shade. It is easy to miss, especially on a 1024×600 head-unit shade. **SUSPECTED contributor to S1** — the notification may exist and have been missed.
- **D3. Notifications disabled for the app**: if the user ever turned notifications off for ردیاب خودرو (Settings → Apps → Notifications), the FGS notification is suppressed entirely while the service still runs. Cheap on-device check (§F check 3).
- **D4. No code path deletes the notification except service destruction** (`updateNotification()` only calls `nm.notify`; nothing calls `cancel`). So "notification never appears, not even briefly" + "service runs" is only explainable by D2/D3, not by code. If D2/D3 are excluded on-device, the service genuinely never reached `onStartCommand`.

---

## E. Regression check v1.10.27 → v1.10.28

No git history. From the v1.10.27 release notes (heartbeat frame `0x0D` only; "no new permission, no other changes") and code comments, everything new in the service start path in v1.10.28 is:

| # | Change | Location | Judgement |
|---|---|---|---|
| 1 | `new AutoHotspot(this, listener)` in `onCreate` | `CarLinkService.java:165` | **SAFE** — trivial constructor, cannot throw. |
| 2 | `ensureAutoHotspot()` in `onStartCommand` | `CarLinkService.java:185, 325` | **SAFE against crashing the service** — `autoHotspot.start()` wrapped in try/catch; `false` → `ensureHotspot()` fallback. |
| 3 | LOH callback → `listener.onAutoHotspotChanged()` / `onAutoHotspotFailed()` | `AutoHotspot.java:184-207` | **SAFE** — both targets are guarded (`updateNotification()` has try/catch; `ensureHotspot()` catches internally). Runs on the main thread via the passed `Handler`, so no threading hazard. |
| 4 | BT server thread (`startBtServer`, `btAcceptLoop`, `handleBtConnection`) | `AutoHotspot.java:256-334` | **SAFE against crashing the service** — accept loop catches `Exception`; handler catches `Exception`. No shared-state hazard: `creds`/`reservation` are `volatile`, read fresh per connection. |
| 5 | `statusText()` reads `autoHotspot` state | `CarLinkService.java:520` | **SAFE** — null-safe; `getStateJson()` inside try/catch. |
| 6 | `screenOnReceiver` also calls `ensureAutoHotspot()` | `CarLinkService.java:110` | **SAFE** — guarded by `ensureAutoHotspot()`'s try/catch. |
| 7 | **`startBtServer()` is called ONLY if the LOH launch did not return `false`** (`AutoHotspot.start()`, last lines) | `AutoHotspot.java:221` | **SUSPECT — the key behavioral regression.** In v1.10.27 there was no BT server and the user turned the system hotspot on manually; the phone joined with saved credentials. In v1.10.28 the whole auto-connect chain has a **single point of failure in `LocalOnlyHotspot`**: if LOH cannot even launch (no location permission is the realistic cause), the BT server never exists, the reflection-tethering fallback cannot work (not a system app, §A1), and the phone gets **nothing** — no credentials and no hotspot — while the service keeps running. The user never typed manual credentials (the feature promised no typing), so the phone-side fallback has nothing to fall back to. Total connection failure from one failed call. |
| 8 | `bluetoothWasOn` in-memory flag (pre-existing, v1.9.0) | `CarLinkService.java:429-448` | Pre-existing latent bug, not a v1.10.28 regression — see §C5. |

**Conclusion on regression:** v1.10.28 did not introduce a crash in the service start path (none found; all new code is guarded). It **did** introduce a single-point-of-failure architecture: LOH launch success gates the BT server, and LOH failure leaves the phone with no credentials and no hotspot, with the reason visible only in logcat.

---

## F. Ranked root causes

### 1. (Most probable) LocalOnlyHotspot fails to launch on the head unit — most likely: Location permission not granted to the CarTracker app
- Chain: no location grant → `AutoHotspot.start()` returns `false` at `AutoHotspot.java:140` → `startBtServer()` never called → no listen socket → phone `connect()` refused in < 1 s (S2, mechanism A) → fallback `ensureHotspot()` → reflection `startTethering` throws `SecurityException` (not a system app) → no hotspot at all → phone cannot join → nothing connects.
- Fits S2 exactly, and fits S3: at 16:21 the server was running but no hotspot interface existed (score 0 for `10.142.125.179`), i.e. LOH had already failed while the service ran.
- Does **not** by itself explain S1 (no notification) — it requires the notification to have been missed (D2/D3) or the service to be down for the separate reason in #2. If the service is running, its notification should read the manual-path error (`"هات‌اسپات روشن نشد (needs system app / root)"`).
- Alternative LOH failure modes (same chain, different reason): LOH disallowed/unsupported on this ROM/chip (`onFailed`, reason logged), Wi-Fi off on the head unit, or `startLocalOnlyHotspot` throwing `SecurityException`.

### 2. Service genuinely not running after restart (wake-start failure)
- Chain: sleep-wake delivers neither `BOOT_COMPLETED` nor `POWER_CONNECTED` on this ROM (documented, proven 2026-11-26) → the only safety net is the watchdog, whose `pluggedIn` gate is **unproven on this unit** and returns false when the battery state is not reported (`WatchdogJobService.java:71-80`) → watchdog never starts anything → and `CarLinkService.start()` lives only in `MainActivity.onCreate`, so a resumed (not created) activity never re-arms the service. The only in-app stop is `POWER_DISCONNECTED`, which can strand the service stopped after an ACC cycle.
- Fits S1 directly (no notification because `onStartCommand` never ran) and S2 (no BT server because the service is down).
- Weakness: if the user really did a cold reboot and MainActivity opened fresh, `onCreate` runs and the service starts — so this cause requires the "restart" to have been a sleep/wake, or the activity to have been resumed rather than created. Timeline is fuzzy; logcat (`Watchdog` tag) decides it.

### 3. Notification posted but invisible (IMPORTANCE_LOW / notifications disabled for the app)
- Fits S1 alone; needs cause #1 (or #2's LOH part) to also explain S2. Cheap to exclude on-device (§F checks 2–3).

### 4. Wrong BT device picked on the phone
- The fetch targets the saved device address (`00:88:00:C7:31:00`). If that is the car's factory BT module rather than the head unit's Android BT adapter, the RFCOMM connect is refused. Cannot be ruled out from code; low prior (the K2401P normally exposes one BT adapter). Check 4 decides it.

### 5. LOH launched but failed asynchronously (`onFailed`)
- BT server IS listening but `creds == null` → server closes without sending → phone EOF in < 1 s (S2, mechanism B). Same user-visible result as #1, different logcat line (`"auto hotspot failed, reason=N"`). Check 1 decides it.

**What the evidence already rules out:** UUID mismatch (identical in both codebases); `BLUETOOTH_CONNECT` missing on the head unit (not a runtime permission on API 29; code gates correctly); head-unit BT off at 16:27/16:29 (phone connected to it); unbonded device (phone paired); phone-side 10 s timeout (failure is < 1 s); missing `ic_notification` drawable (exists); unguarded throw in the v1.10.28 service start path (none found); a missing manifest permission (none missing, §A2).

---

## G. Fix list

### Code — CarTracker (head unit)

- **F1 (diagnostics, highest value).** Surface the failure instead of hiding it in logcat:
  - `CarLinkService.statusText()` (`CarLinkService.java:520`): when `autoHotspot != null && autoHotspot.getError() != null`, show it, e.g. `"هات‌اسپات خودکار نشد (<error>)"`. Today the LOH reason is only in `AutoHotspot.error` / logcat.
  - Include `autoHotspotError` in `CarLinkServer.getStateJson()` (currently carries `autoHotspot`/`autoHotspotSsid` only, per the release notes) so the phone/head-unit UI can display it.
- **F2 (remove the single point of failure).** Decouple the BT server from LOH success: call `startBtServer()` even when the LOH launch returns `false`. With no creds the server still closes connections without sending (phone falls back as today), but the phone can then distinguish "server up, no hotspot" from "no server" — and a later LOH success (e.g. after the user grants Location, or on `SCREEN_ON` retry) is immediately usable without a service restart. Alternatively, have the server send a 1-byte error frame instead of a bare close so the phone can tell the cases apart (requires a matching phone-side change).
- **F3 (make the service restart robust).** Call `CarLinkService.start(this)` from `MainActivity.onResume()` as well as `onCreate()` (it is idempotent — `startForegroundService` on an already-running service just re-delivers the intent), so a resumed activity re-arms a dead service. Same for `TrackingService` if desired.
- **F4 (watchdog gate).** Verify `isPluggedIn()` on this unit (`adb logcat -s Watchdog` while the car is on). If it always reads false, change the gate: e.g. treat "plugged state unknown" as plugged when the job runs while the screen is on, or use a different ACC signal. As written, the watchdog can silently never fire.
- **F5 (BT-off stranding).** Persist `bluetoothWasOn` in `SharedPreferences` (set it in `onCarLinkConnected`, clear it in `restoreBluetooth`) and, in `CarLinkService.onCreate()`, restore BT if the persisted flag says it was on. Today a process death while streaming strands the head unit with BT off.
- **F6 (LOH-failed UX).** When LOH fails AND reflection tethering fails, the notification should say exactly what to do (e.g. "Location permission missing — grant it in Settings" / "turn the system hotspot on by hand"). Today it shows a generic "waiting for phone" or the manual-path error only.
- **F7 (defense in depth, optional).** If LOH is unavailable, keep a visible in-app banner on the head-unit driving tab with the LOH error + a button that opens the system hotspot settings, so the fallback (manual hotspot) is one tap instead of a dead end.

### Code — CarLink (phone; parent's project, listed for completeness)

- **F8.** `BtCredentialFetcher.fetch()` should log the failure reason (connect exception class/message vs EOF vs timeout) via `CarLinkLog` instead of returning bare `null`. The current generic log line ("گرفتن مشخصات … نشد") cannot distinguish the two mechanisms in §C4, which is exactly the distinction this incident needed.
- **F9.** When the BT fetch fails, the app should surface which fallback it used and whether any manual credentials exist — today a user with no saved manual credentials silently gets no connection at all.

### Manifest — none

No manifest change is needed: no permission is missing (§A2). Do not add `FOREGROUND_SERVICE_MICROPHONE` / `CONNECTED_DEVICE` to the head-unit manifest — nothing there uses those types.

### User-side steps (on-device checks, in order)

1. **Location permission** (decides cause #1): head unit → Settings → Apps → ردیاب خودرو → Permissions → Location. Must be granted (at least "while in use"). If denied, grant it, then force-stop the app and reopen it.
2. **Notifications** (decides cause #3): same screen → Notifications must be ON. Then pull the head-unit notification shade **fully down** and look under silent/collapsed notifications for a "CarLink" entry.
3. **Wi-Fi on the head unit**: must be ON (LOH needs the Wi-Fi stack; verify on-device).
4. **BT device identity** (decides cause #4): compare the phone's picked device `00:88:00:C7:31:00` with the head unit's BT adapter address (head-unit Settings → Bluetooth → device address). They must be the same adapter.
5. **Cold restart test** (decides cause #2): force-stop ردیاب خودرو, reopen it, and watch whether the CarLink notification appears within seconds. If it appears, the service start path works and the problem is the wake-restart path (cause #2).
6. **System hotspot**: keep OFF (confirmed already) — LOH cannot coexist with it.

### Evidence that would confirm each suspect

| Suspect | Confirming evidence |
|---|---|
| #1 LOH blocked by location permission | `adb logcat -s AutoHotspot` shows `"auto hotspot unavailable: no location permission"`; or Location shows denied in Settings |
| #1-variant LOH disallowed/unsupported | logcat shows `"auto hotspot failed, reason=N"` (`onFailed`) |
| #2 Wake-start failure | `adb logcat -s Watchdog` shows `plugged=false` while the car is on, or no `BootReceiver` lines on wake; force-stop + reopen makes the notification appear |
| #3 Notification invisible | Notification appears in the shade after re-enabling notifications for the app, or under silent notifications |
| #4 Wrong BT device | Picked MAC ≠ head-unit BT adapter address |
| #5 LOH launched but `onFailed` | logcat `"auto hotspot failed, reason=N"` while the BT server log shows `"BT credential server listening"` |

**Note on logcat access:** the app has no in-app log tab (`WatchdogJobService` header notes diagnosis needs `adb logcat -s Watchdog`). All head-unit-side evidence above (`AutoHotspot`, `Watchdog`, `CarLinkServer`, `Discovery` tags) requires adb from a laptop, or the F1 diagnostics fix. Without either, the on-device checks 1–6 are the only way to discriminate the causes.

---

## H. What could not be determined from code alone

- Whether the CarLink service is running right now on the head unit (no logcat access from here).
- Whether Location is granted to the app on the head unit.
- Whether the notification is genuinely absent vs posted-but-invisible (IMPORTANCE_LOW / notifications disabled).
- Whether the 16:21 broadcast came from v1.10.27 or v1.10.28 (update timing unknown) — this decides whether v1.10.28's service has ever been observed running.
- Whether the picked BT device `00:88:00:C7:31:00` is the head unit's Android BT adapter.
- Whether `isPluggedIn()` ever reads true on this unit (watchdog gate effectiveness).
- Whether the K2401P's Wi-Fi chip/ROM supports `LocalOnlyHotspot` at all (`onFailed` reason would tell).
- Whether the user pulled down the **head-unit** notification shade (vs the phone's) when reporting "no notification".
