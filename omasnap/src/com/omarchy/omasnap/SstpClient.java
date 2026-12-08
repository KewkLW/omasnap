package com.omarchy.omasnap;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import fabscreen.libraries.legacy.lib.serialport.SerialPort;

public class SstpClient {
    public static final String DEVICE = "/dev/ttyHSL1";
    public static final int BAUD = 115200;

    public static final byte EV_GCODE_REQ    = 0x01;
    public static final byte EV_GCODE_RESP   = 0x02;
    public static final byte EV_STATUS_REQ   = 0x07;
    public static final byte EV_STATUS_RESP  = 0x08;

    public static class Status {
        public boolean connected = false;
        public double x, y, z, e;
        public int bedTemp, bedTarget;
        public int nozzleTemp, nozzleTarget;
        public int printerStatus;
        public long lastUpdateMs;
    }

    public interface Listener {
        void onStatus(Status s);
        void onGcodeResponse(String resp);
        void onLog(String msg);
    }

    private final Listener listener;
    private final Status status = new Status();
    private final AtomicInteger lineSeq = new AtomicInteger(1);
    private final Object okLock = new Object();
    private volatile int ackCounter = 0;
    private volatile String lastAckText = "";

    private SerialPort port;
    private OutputStream out;
    private volatile boolean running;

    public SstpClient(Listener listener) {
        this.listener = listener;
    }

    public Status getStatus() {
        return status;
    }

    public void start() {
        if (running) return;
        running = true;
        new Thread(this::runLoop, "SstpReader").start();
        new Thread(this::pollLoop, "SstpPoller").start();
    }

    public void stop() {
        running = false;
        closePort();
    }

    private synchronized void closePort() {
        try {
            if (port != null) port.close();
        } catch (Exception ignored) {}
        port = null;
        out = null;
        status.connected = false;
    }

    private void runLoop() {
        while (running) {
            try {
                listener.onLog("Opening " + DEVICE + " @ " + BAUD + "...");
                port = new SerialPort(DEVICE, BAUD);
                out = port.getOutputStream();
                InputStream in = port.getInputStream();
                status.connected = true;
                listener.onLog("Serial connected: " + DEVICE);
                listener.onStatus(status);

                readPackets(in);
            } catch (Exception e) {
                listener.onLog("Serial err: " + e.getMessage());
                closePort();
                listener.onStatus(status);
                try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
            }
        }
    }

    private void pollLoop() {
        while (running) {
            try {
                if (status.connected) {
                    sendPacket(EV_STATUS_REQ, new byte[]{0x01});
                }
                Thread.sleep(1000);
            } catch (Exception ignored) {}
        }
    }

    public int sendGcode(String gcode) {
        String cmd = gcode.trim();
        if (cmd.isEmpty()) return -1;
        if (!cmd.endsWith("\n")) cmd = cmd + "\n";
        int seq = lineSeq.getAndIncrement();
        byte[] text = cmd.getBytes(StandardCharsets.UTF_8);
        ByteBuffer bb = ByteBuffer.allocate(4 + text.length).order(ByteOrder.BIG_ENDIAN);
        bb.putInt(seq);
        bb.put(text);
        sendPacket(EV_GCODE_REQ, bb.array());
        listener.onLog("TX> " + gcode.trim());
        return seq;
    }

    public void cancelWaiters() {
        synchronized (okLock) {
            okLock.notifyAll();
        }
    }

    /** Send a single G-code line and wait for Marlin's EV_GCODE_RESP ack (up to timeoutMs). */
    public boolean sendGcodeSync(String gcode, long timeoutMs) {
        return sendGcodeSync(gcode, timeoutMs, null);
    }

    public boolean sendGcodeSync(String gcode, long timeoutMs, java.util.concurrent.atomic.AtomicBoolean cancelled) {
        int prevAck = ackCounter;
        int seq = sendGcode(gcode);
        if (seq < 0) return true;
        long deadline = System.currentTimeMillis() + timeoutMs;
        synchronized (okLock) {
            while (ackCounter == prevAck && status.connected && (cancelled == null || !cancelled.get())) {
                long rem = deadline - System.currentTimeMillis();
                if (rem <= 0) return false;
                try { okLock.wait(Math.min(rem, 500)); } catch (InterruptedException e) { return false; }
            }
        }
        return status.connected && (cancelled == null || !cancelled.get());
    }

    public synchronized void sendPacket(byte eventId, byte[] content) {
        if (out == null) return;
        try {
            int length = content.length + 1;
            byte lenVerify = (byte) ((length >> 8) ^ (length & 0xFF));

            byte[] payload = new byte[length];
            payload[0] = eventId;
            System.arraycopy(content, 0, payload, 1, content.length);
            int csum = calcChecksum(payload, 0, length);

            ByteBuffer pkt = ByteBuffer.allocate(8 + length).order(ByteOrder.BIG_ENDIAN);
            pkt.put((byte) 0xAA);
            pkt.put((byte) 0x55);
            pkt.putShort((short) length);
            pkt.put((byte) 0x01);
            pkt.put(lenVerify);
            pkt.putShort((short) csum);
            pkt.put(payload);

            out.write(pkt.array());
            out.flush();
        } catch (IOException e) {
            listener.onLog("TX err: " + e.getMessage());
            closePort();
        }
    }

    private void readPackets(InputStream rawIn) throws IOException {
        DataInputStream in = new DataInputStream(rawIn);
        while (running) {
            int b = in.readUnsignedByte();
            if (b != 0xAA) continue;
            int b2 = in.readUnsignedByte();
            if (b2 != 0x55) continue;

            int length = in.readUnsignedShort();
            int version = in.readUnsignedByte();
            int lenVerify = in.readUnsignedByte();
            int checksum = in.readUnsignedShort();

            if (length <= 0 || length > 4096) continue;
            if ((((length >> 8) ^ (length & 0xFF)) & 0xFF) != lenVerify) continue;

            byte[] payload = new byte[length];
            in.readFully(payload);

            int calc = calcChecksum(payload, 0, length);
            if (calc != checksum) continue;

            byte eventId = payload[0];
            byte[] content = new byte[length - 1];
            System.arraycopy(payload, 1, content, 0, content.length);
            handlePacket(eventId, content);
        }
    }

    private void handlePacket(byte eventId, byte[] content) {
        if (eventId == EV_STATUS_RESP && content.length >= 35 && content[0] == 0x01) {
            ByteBuffer bb = ByteBuffer.wrap(content).order(ByteOrder.BIG_ENDIAN);
            bb.get(); // subevent 0x01
            status.x = bb.getInt() / 1000.0;
            status.y = bb.getInt() / 1000.0;
            status.z = bb.getInt() / 1000.0;
            status.e = bb.getInt() / 1000.0;
            status.bedTemp = bb.getShort();
            status.bedTarget = bb.getShort();
            status.nozzleTemp = bb.getShort();
            status.nozzleTarget = bb.getShort();
            bb.getShort(); // feedRate
            bb.getInt();   // power
            bb.getInt();   // b-axis
            status.printerStatus = bb.get() & 0xFF;
            status.lastUpdateMs = System.currentTimeMillis();
            listener.onStatus(status);
        } else if (eventId == EV_GCODE_RESP || eventId == 0x04) {
            String resp = content.length >= 4
                    ? new String(content, 4, content.length - 4, StandardCharsets.UTF_8).trim()
                    : new String(content, StandardCharsets.UTF_8).trim();
            String low = resp.toLowerCase(java.util.Locale.US);
            boolean isAck = resp.isEmpty() || low.contains("ok");
            if (isAck) {
                synchronized (okLock) {
                    ackCounter++;
                    lastAckText = resp;
                    okLock.notifyAll();
                }
            }
            if (!resp.isEmpty()) {
                listener.onGcodeResponse(resp);
            }
        }
    }

    private static int calcChecksum(byte[] buf, int offset, int length) {
        int sum = 0;
        for (int i = 0; i < length - 1; i += 2) {
            sum += ((buf[offset + i] & 0xFF) << 8) + (buf[offset + i + 1] & 0xFF);
        }
        if ((length & 1) != 0) {
            sum += (buf[offset + length - 1] & 0xFF);
        }
        while ((sum >> 16) > 0) {
            sum = (sum & 0xFFFF) + (sum >> 16);
        }
        return (~sum) & 0xFFFF;
    }
}
