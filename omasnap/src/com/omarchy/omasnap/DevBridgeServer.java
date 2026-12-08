package com.omarchy.omasnap;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.util.DisplayMetrics;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public class DevBridgeServer {
    public interface Listener {
        void onThemeUpdated(ThemeStore theme);
        void onLog(String line);
        void onFocusRequested();
        void onScreensaverUpdated();
    }

    private final Context ctx;
    private final SstpClient sstp;
    private final PrintRunner runner;
    private final Listener listener;
    private ServerSocket server;
    private volatile boolean running;

    public DevBridgeServer(Context ctx, SstpClient sstp, PrintRunner runner, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.sstp = sstp;
        this.runner = runner;
        this.listener = listener;
    }

    public void start(int port) {
        if (running) return;
        running = true;
        new Thread(() -> {
            try {
                server = new ServerSocket(port);
                listener.onLog("API & DevBridge listening on :" + port);
                while (running) {
                    Socket sock = server.accept();
                    new Thread(() -> handle(sock)).start();
                }
            } catch (Exception e) {
                if (running) listener.onLog("DevBridge err: " + e.getMessage());
            }
        }, "DevBridge").start();
    }

    public void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Exception ignored) {}
    }

    private void handle(Socket sock) {
        try {
            sock.setSoTimeout(15000);
            BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
            OutputStream out = sock.getOutputStream();

            String reqLine = readLine(in);
            if (reqLine == null || reqLine.isEmpty()) return;
            String[] parts = reqLine.split(" ");
            if (parts.length < 2) return;
            String method = parts[0];
            String path = parts[1];

            int contentLength = 0;
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int idx = line.indexOf(':');
                if (idx > 0) {
                    String k = line.substring(0, idx).trim().toLowerCase();
                    String v = line.substring(idx + 1).trim();
                    if ("content-length".equals(k)) {
                        try { contentLength = Integer.parseInt(v); } catch (Exception ignored) {}
                    }
                }
            }

            if ("GET".equals(method) && "/ping".equals(path)) {
                send(out, 200, "application/json", "{\"ok\":true,\"app\":\"OmaSnap\",\"version\":\"0.6.4\"}\n");
            } else if ("POST".equals(method) && path.startsWith("/zoffset")) {
                int qi = path.indexOf("v=");
                if (qi > 0) {
                    try {
                        float v = Float.parseFloat(path.substring(qi + 2));
                        runner.setZOffset(v);
                        ctx.getSharedPreferences("omasnap_prefs", Context.MODE_PRIVATE)
                                .edit().putFloat("z_offset", runner.getZOffset()).apply();
                    } catch (Exception ignored) {}
                }
                send(out, 200, "application/json", String.format(Locale.US, "{\"ok\":true,\"zOffset\":%.3f}\n", runner.getZOffset()));
            } else if ("POST".equals(method) && path.startsWith("/print/start")) {
                String fname = "";
                int qi = path.indexOf("name=");
                if (qi > 0) fname = path.substring(qi + 5).replaceAll("[^a-zA-Z0-9._-]", "_");
                File dir = ctx.getExternalFilesDir("gcode");
                if (dir == null) dir = new File(ctx.getFilesDir(), "gcode");
                File f = new File(dir, fname);
                boolean started = runner.start(f);
                send(out, started ? 200 : 400, "application/json",
                        "{\"ok\":" + started + ",\"file\":\"" + fname + "\"}\n");
            } else if ("POST".equals(method) && "/print/pause".equals(path)) {
                runner.pause();
                send(out, 200, "application/json", "{\"ok\":true,\"state\":\"PAUSED\"}\n");
            } else if ("POST".equals(method) && "/print/resume".equals(path)) {
                runner.resume();
                send(out, 200, "application/json", "{\"ok\":true,\"state\":\"PRINTING\"}\n");
            } else if ("POST".equals(method) && "/print/stop".equals(path)) {
                runner.stop();
                send(out, 200, "application/json", "{\"ok\":true,\"state\":\"IDLE\"}\n");
            } else if ("POST".equals(method) && path.startsWith("/upload")) {
                String fname = "upload.gcode";
                int qi = path.indexOf("name=");
                if (qi > 0) {
                    fname = path.substring(qi + 5).replaceAll("[^a-zA-Z0-9._-]", "_");
                }
                File dir = ctx.getExternalFilesDir("gcode");
                if (dir == null) dir = new File(ctx.getFilesDir(), "gcode");
                dir.mkdirs();
                File target = new File(dir, fname);
                try (FileOutputStream fos = new FileOutputStream(target)) {
                    copyBytes(in, fos, contentLength);
                }
                listener.onLog("Uploaded " + fname + " (" + target.length() + " B)");
                send(out, 200, "application/json", "{\"ok\":true,\"file\":\"" + fname + "\",\"bytes\":" + target.length() + "}\n");
            } else if ("POST".equals(method) && "/focus".equals(path)) {
                listener.onFocusRequested();
                send(out, 200, "application/json", "{\"ok\":true}\n");
            } else if ("POST".equals(method) && "/screensaver".equals(path)) {
                File dir = ctx.getExternalCacheDir();
                if (dir == null) dir = ctx.getCacheDir();
                File f = new File(dir, "custom-saver.ttfx.gz");
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    copyBytes(in, fos, contentLength);
                }
                listener.onLog("Custom ttfx screensaver pushed (" + f.length() + " B)");
                listener.onScreensaverUpdated();
                send(out, 200, "application/json", "{\"ok\":true,\"bytes\":" + f.length() + "}\n");
            } else if ("GET".equals(method) && "/status".equals(path)) {
                SstpClient.Status s = sstp.getStatus();
                String json = String.format(Locale.US,
                    "{\"connected\":%s,\"nozzle\":%d,\"nozzleTarget\":%d,\"bed\":%d,\"bedTarget\":%d,\"x\":%.3f,\"y\":%.3f,\"z\":%.3f,\"zOffset\":%.3f,\"printerStatus\":%d,\"printState\":\"%s\",\"printFile\":\"%s\",\"printLine\":%d,\"printTotal\":%d,\"printPercent\":%.1f,\"printElapsedSec\":%d,\"lastUpdateMs\":%d}\n",
                    s.connected, s.nozzleTemp, s.nozzleTarget, s.bedTemp, s.bedTarget, s.x, s.y, s.z, runner.getZOffset(), s.printerStatus,
                    runner.getState().name(), runner.getFileName(), runner.getCurrentLine(), runner.getTotalLines(),
                    runner.getPercent(), runner.getElapsedSec(), s.lastUpdateMs);
                send(out, 200, "application/json", json);
            } else if ("POST".equals(method) && "/gcode".equals(path)) {
                String body = new String(readBody(in, contentLength), StandardCharsets.UTF_8);
                for (String cmd : body.split("\n")) {
                    String t = cmd.trim();
                    if (!t.isEmpty()) sstp.sendGcode(t);
                }
                send(out, 200, "application/json", "{\"ok\":true}\n");
            } else if ("GET".equals(method) && "/diag".equals(path)) {
                send(out, 200, "text/plain", runDiag());
            } else if ("POST".equals(method) && "/theme".equals(path)) {
                String json = new String(readBody(in, contentLength), StandardCharsets.UTF_8);
                ThemeStore t = ThemeStore.saveFromJson(ctx, json);
                listener.onThemeUpdated(t);
                listener.onLog("Theme synced: " + t.name);
                send(out, 200, "application/json", "{\"ok\":true,\"theme\":\"" + t.name + "\"}\n");
            } else if ("POST".equals(method) && "/install".equals(path)) {
                File dir = ctx.getExternalCacheDir();
                if (dir == null) dir = ctx.getCacheDir();
                File apk = new File(dir, "omasnap-update.apk");
                try (FileOutputStream fos = new FileOutputStream(apk)) {
                    copyBytes(in, fos, contentLength);
                }
                apk.setReadable(true, false);
                listener.onLog("OTA APK received (" + apk.length() + " B)");
                Intent intent = new Intent(Intent.ACTION_VIEW);
                intent.setDataAndType(Uri.fromFile(apk), "application/vnd.android.package-archive");
                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
                send(out, 200, "application/json", "{\"ok\":true,\"bytes\":" + apk.length() + "}\n");
            } else {
                send(out, 404, "text/plain", "Not found\n");
            }
        } catch (Exception e) {
            listener.onLog("HTTP err: " + e.getMessage());
        } finally {
            try { sock.close(); } catch (Exception ignored) {}
        }
    }

    private String runDiag() {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        StringBuilder sb = new StringBuilder();
        sb.append("=== OMASNAP 0.5.0 STAGE-0 DIAG ===\n");
        sb.append("display: ").append(dm.widthPixels).append("x").append(dm.heightPixels)
          .append(" density=").append(dm.density).append("\n");
        sb.append("serialConnected: ").append(sstp.getStatus().connected).append("\n");
        sb.append("--- VERITY & BOOT ---\n");
        sb.append(sh("getprop ro.boot.veritymode; getprop ro.boot.verifiedbootstate; getprop ro.boot.flash.locked; cat /proc/cmdline 2>&1"));
        sb.append("--- PARTITIONS & MOUNTS ---\n");
        sb.append(sh("cat /proc/partitions 2>&1; echo '--- MOUNTS ---'; grep -E ' /system | /data | /persist ' /proc/mounts 2>&1"));
        sb.append("--- INIT & SYSTEM ---\n");
        sb.append(sh("ls -la /system/etc/init /system/etc/init.qcom.post_boot.sh 2>&1"));
        sb.append("--- FB0 & TOUCH I2C ---\n");
        sb.append(sh("cat /sys/class/graphics/fb0/virtual_size /sys/class/graphics/fb0/bits_per_pixel /sys/class/graphics/fb0/modes 2>&1; echo '--- I2C ---'; head -n 1 /sys/bus/i2c/devices/*/name 2>&1; ls -la /dev/graphics/fb0 /dev/input/event* /dev/ttyHSL1 /dev/uinput 2>&1"));
        return sb.toString();
    }

    private String sh(String cmd) {
        StringBuilder sb = new StringBuilder();
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"/system/bin/sh", "-c", cmd});
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            p.waitFor();
        } catch (Exception e) {
            sb.append("sh err: ").append(e.getMessage()).append('\n');
        }
        return sb.toString();
    }

    private String readLine(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') bos.write(b);
        }
        if (b == -1 && bos.size() == 0) return null;
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private byte[] readBody(InputStream in, int len) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        copyBytes(in, bos, len);
        return bos.toByteArray();
    }

    private void copyBytes(InputStream in, OutputStream out, int len) throws Exception {
        byte[] buf = new byte[8192];
        int rem = len;
        while (rem > 0) {
            int n = in.read(buf, 0, Math.min(buf.length, rem));
            if (n < 0) break;
            out.write(buf, 0, n);
            rem -= n;
        }
    }

    private void send(OutputStream out, int code, String ctype, String body) throws Exception {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        String hdr = "HTTP/1.1 " + code + " OK\r\n" +
                "Content-Type: " + ctype + "\r\n" +
                "Content-Length: " + b.length + "\r\n" +
                "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
    }
}
