package com.cartracker.app;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;

/**
 * A tiny HTTP server on the head unit (port 8080) that serves one
 * export file at a time (GPX or KML). The phone scans the QR code,
 * which holds the file's URL on the local hotspot network — no
 * internet is involved in the transfer. Runs only while the export
 * screen is open.
 */
public class HttpServer {

    public interface FileProvider {
        /** File to serve for this path (null = 404). */
        File fileFor(String path);
        /** HTML index for "/". */
        String indexHtml();
    }

    private final int port;
    private final FileProvider provider;
    private ServerSocket server;
    private Thread acceptThread;
    private volatile boolean running;

    public HttpServer(int port, FileProvider provider) {
        this.port = port;
        this.provider = provider;
    }

    public void start() throws IOException {
        // v1.7.8: SO_REUSEADDR — reopening the export screen
        // quickly used to fail with "Address already in use"
        // on port 8080.
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(port));
        running = true;
        acceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (running) {
                    try {
                        Socket s = server.accept();
                        handle(s);
                    } catch (IOException e) {
                        if (running) {
                            try { Thread.sleep(50); } catch (InterruptedException ignored) {}
                        }
                    }
                }
            }
        }, "CarTrackerHttp");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public void stop() {
        running = false;
        try {
            if (server != null) server.close();
        } catch (IOException ignored) {
        }
    }

    public int port() {
        return port;
    }

    private void handle(Socket s) {
        try {
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(s.getInputStream(), "UTF-8"));
            OutputStream out = s.getOutputStream();
            String line = in.readLine();
            if (line == null) return;
            String[] parts = line.split(" ");
            String path = parts.length > 1 ? parts[1] : "/";
            int q = path.indexOf('?');
            if (q >= 0) path = path.substring(0, q);
            try {
                path = URLDecoder.decode(path, "UTF-8");
            } catch (Exception ignored) {
            }
            // Consume the request headers.
            while ((line = in.readLine()) != null && !line.isEmpty()) {
            }
            if ("/".equals(path)) {
                byte[] body = provider.indexHtml().getBytes("UTF-8");
                write(out, 200, "text/html; charset=utf-8", body, null);
                return;
            }
            File f = provider.fileFor(path);
            if (f == null || !f.exists()) {
                byte[] body = "Not found".getBytes("UTF-8");
                write(out, 404, "text/plain", body, null);
                return;
            }
            String name = f.getName();
            String type = name.endsWith(".kml")
                    ? "application/vnd.google-earth.kml+xml"
                    : "application/gpx+xml";
            // v1.7.8: stream the file straight to the socket with
            // its real Content-Length — the old code loaded the
            // whole file into a ByteArrayOutputStream (~4x the
            // file size in heap) and OOMed on 300k-point exports.
            writeHeader(out, 200, type, f.length(),
                    "attachment; filename=\"" + name + "\"");
            FileInputStream fis = new FileInputStream(f);
            byte[] tmp = new byte[8192];
            int n;
            while ((n = fis.read(tmp)) != -1) out.write(tmp, 0, n);
            fis.close();
            out.flush();
        } catch (Exception ignored) {
        } finally {
            try { s.close(); } catch (IOException ignored) {}
        }
    }

    private void write(OutputStream out, int code, String type,
                       byte[] body, String disposition) throws IOException {
        writeHeader(out, code, type, body.length, disposition);
        out.write(body);
        out.flush();
    }

    private void writeHeader(OutputStream out, int code, String type,
                             long length, String disposition) throws IOException {
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(code).append(code == 200 ? " OK" : " Not Found").append("\r\n");
        h.append("Content-Type: ").append(type).append("\r\n");
        h.append("Content-Length: ").append(length).append("\r\n");
        if (disposition != null) {
            h.append("Content-Disposition: ").append(disposition).append("\r\n");
        }
        h.append("Connection: close\r\n\r\n");
        out.write(h.toString().getBytes("UTF-8"));
    }

    /** A one-file provider: serves a single export file at /<name>. */
    public static FileProvider singleFile(final File file) {
        return new FileProvider() {
            @Override
            public File fileFor(String path) {
                if (("/" + file.getName()).equals(path)) return file;
                return null;
            }

            @Override
            public String indexHtml() {
                List<String> rows = new ArrayList<String>();
                rows.add("<a href=\"/" + file.getName() + "\">" + file.getName() + "</a>");
                StringBuilder b = new StringBuilder();
                b.append("<html><head><meta charset=\"utf-8\"></head><body>");
                for (String r : rows) b.append(r).append("<br>");
                b.append("</body></html>");
                return b.toString();
            }
        };
    }
}
