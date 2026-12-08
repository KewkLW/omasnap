package com.omarchy.omasnap;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

/**
 * Local native G-code print streamer over /dev/ttyHSL1 with Marlin `ok` handshaking,
 * Pause/Resume, Safe Stop, and live progress reporting.
 */
public class PrintRunner {
    public enum State { IDLE, PRINTING, PAUSED }

    public interface Listener {
        void onPrintProgress(State state, String fileName, int line, int totalLines, float percent, long elapsedSec);
        void onLog(String msg);
    }

    private final SstpClient sstp;
    private final Listener listener;

    private volatile State state = State.IDLE;
    private volatile boolean stopRequested = false;
    private volatile String fileName = "";
    private volatile int currentLine = 0;
    private volatile int totalLines = 0;
    private volatile long startMs = 0;
    private volatile float zOffsetMm = -0.15f;
    private Thread worker;

    public PrintRunner(SstpClient sstp, Listener listener) {
        this.sstp = sstp;
        this.listener = listener;
    }

    public float getZOffset() { return zOffsetMm; }
    public void setZOffset(float mm) {
        this.zOffsetMm = Math.max(-1.0f, Math.min(1.0f, mm));
        listener.onLog(String.format(java.util.Locale.US, "Stream Z-offset set to %+.2f mm", this.zOffsetMm));
    }

    public State getState() { return state; }
    public String getFileName() { return fileName; }
    public int getCurrentLine() { return currentLine; }
    public int getTotalLines() { return totalLines; }
    public float getPercent() { return totalLines > 0 ? Math.min(100f, (currentLine * 100f) / totalLines) : 0f; }
    public long getElapsedSec() { return startMs > 0 && state != State.IDLE ? (System.currentTimeMillis() - startMs) / 1000L : 0L; }

    public synchronized boolean start(File file) {
        if (state != State.IDLE || file == null || !file.exists()) return false;
        stopRequested = false;
        fileName = file.getName();
        currentLine = 0;
        totalLines = 0;
        startMs = System.currentTimeMillis();
        state = State.PRINTING;

        worker = new Thread(() -> runJob(file), "PrintRunner");
        worker.start();
        return true;
    }

    public synchronized void pause() {
        if (state != State.PRINTING) return;
        state = State.PAUSED;
        listener.onLog("PRINT PAUSED — lifting Z +5mm");
        new Thread(() -> {
            sstp.sendGcode("G91");
            sstp.sendGcode("G1 E-2.0 F1800");
            sstp.sendGcode("G0 Z5.0 F600");
            sstp.sendGcode("G90");
        }).start();
        emit();
    }

    public synchronized void resume() {
        if (state != State.PAUSED) return;
        listener.onLog("PRINT RESUMED — restoring Z -5mm");
        new Thread(() -> {
            sstp.sendGcodeSync("G91", 5000);
            sstp.sendGcodeSync("G0 Z-5.0 F600", 5000);
            sstp.sendGcodeSync("G1 E2.0 F1800", 5000);
            sstp.sendGcodeSync("G90", 5000);
            state = State.PRINTING;
            emit();
        }).start();
    }

    public synchronized void stop() {
        if (state == State.IDLE) return;
        stopRequested = true;
        state = State.IDLE;
        listener.onLog("PRINT STOPPED — cooling & parking");
        new Thread(() -> {
            sstp.sendGcode("M104 S0");
            sstp.sendGcode("M140 S0");
            sstp.sendGcode("M106 S0");
            sstp.sendGcode("G91");
            sstp.sendGcode("G0 Z15.0 F600");
            sstp.sendGcode("G90");
            sstp.sendGcode("G0 X0 Y340 F3000");
            sstp.sendGcode("M84");
        }).start();
        emit();
    }

    private void runJob(File file) {
        try {
            // Count executable lines first
            int count = 0;
            try (BufferedReader br = new BufferedReader(new FileReader(file))) {
                String l;
                while ((l = br.readLine()) != null) {
                    if (!cleanLine(l).isEmpty()) count++;
                }
            }
            totalLines = Math.max(1, count);
            listener.onLog("START PRINT: " + file.getName() + " (" + totalLines + " cmds)");
            emit();

            try (BufferedReader br = new BufferedReader(new FileReader(file))) {
                String raw;
                int sent = 0;
                boolean relativeMode = false;
                while ((raw = br.readLine()) != null && !stopRequested) {
                    String cmd = cleanLine(raw);
                    if (cmd.isEmpty()) continue;

                    while (state == State.PAUSED && !stopRequested) {
                        try { Thread.sleep(200); } catch (InterruptedException ignored) {}
                    }
                    if (stopRequested) break;

                    if (cmd.startsWith("G91")) relativeMode = true;
                    else if (cmd.startsWith("G90")) relativeMode = false;

                    // Apply deterministic live Z-offset to absolute G0/G1 Z moves
                    String txCmd = (!relativeMode && Math.abs(zOffsetMm) > 0.001f)
                            ? applyZOffset(cmd, zOffsetMm)
                            : cmd;

                    // Heating/homing commands (M109, M190, G28, M400) can take several minutes
                    boolean slow = txCmd.startsWith("M109") || txCmd.startsWith("M190")
                            || txCmd.startsWith("G28") || txCmd.startsWith("M400");
                    long timeout = slow ? 600_000L : 30_000L;

                    boolean ok = sstp.sendGcodeSync(txCmd, timeout);
                    if (!ok && !stopRequested) {
                        listener.onLog("WARN: timeout/disconnect on line " + sent + ": " + txCmd);
                    }
                    sent++;
                    currentLine = sent;
                    if (sent % 10 == 0 || sent == totalLines) {
                        emit();
                    }
                }
            }

            if (!stopRequested) {
                listener.onLog("PRINT COMPLETE: " + file.getName());
            }
        } catch (Exception e) {
            listener.onLog("PRINT ERROR: " + e.getMessage());
        } finally {
            state = State.IDLE;
            emit();
        }
    }

    private String applyZOffset(String cmd, float offset) {
        if (!(cmd.startsWith("G0 ") || cmd.startsWith("G1 "))) return cmd;
        String[] toks = cmd.split(" ");
        boolean changed = false;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < toks.length; i++) {
            String t = toks[i];
            if (t.length() >= 2 && (t.charAt(0) == 'Z' || t.charAt(0) == 'z')) {
                try {
                    float z = Float.parseFloat(t.substring(1));
                    float nz = Math.max(0.05f, z + offset);
                    t = String.format(java.util.Locale.US, "Z%.3f", nz);
                    changed = true;
                } catch (Exception ignored) {}
            }
            if (i > 0) sb.append(' ');
            sb.append(t);
        }
        return changed ? sb.toString() : cmd;
    }

    private String cleanLine(String raw) {
        int semi = raw.indexOf(';');
        if (semi >= 0) raw = raw.substring(0, semi);
        return raw.trim();
    }

    private void emit() {
        listener.onPrintProgress(state, fileName, currentLine, totalLines, getPercent(), getElapsedSec());
    }
}
