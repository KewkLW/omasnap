package com.omarchy.omasnap;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight isometric G-code wireframe hologram in active Omarchy theme colors.
 * Renders completed layers, glowing active layer, ghosted upcoming silhouette,
 * and a live nozzle cursor tracking (X, Y, Z).
 */
public class GcodeHologramView extends View {
    private static class Seg {
        float x1, y1, x2, y2, z;
        Seg(float x1, float y1, float x2, float y2, float z) {
            this.x1 = x1; this.y1 = y1; this.x2 = x2; this.y2 = y2; this.z = z;
        }
    }

    private ThemeStore theme;
    private final List<Seg> segs = new ArrayList<>();
    private float minX = 0, maxX = 320, minY = 0, maxY = 350, maxZ = 20;
    private float curX = 160, curY = 175, curZ = 0;
    private String label = "NO FILE LOADED";

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint donePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ghostPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nozzlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public GcodeHologramView(Context ctx, ThemeStore theme) {
        super(ctx);
        this.theme = theme;
        applyTheme(theme);
    }

    public void applyTheme(ThemeStore t) {
        this.theme = t;
        gridPaint.setColor(t.blend(t.background, t.muted, 0.35f));
        gridPaint.setStrokeWidth(1.5f);
        donePaint.setColor(t.green);
        donePaint.setStrokeWidth(2.2f);
        activePaint.setColor(t.accent);
        activePaint.setStrokeWidth(3.2f);
        ghostPaint.setColor(t.blend(t.background, t.foreground, 0.16f));
        ghostPaint.setStrokeWidth(1.4f);
        nozzlePaint.setColor(t.accent);
        nozzlePaint.setStyle(Paint.Style.FILL);
        textPaint.setTypeface(OmarchyFonts.regular());
        textPaint.setColor(t.muted);
        textPaint.setTextSize(22f);
        invalidate();
    }

    public void setNozzle(float x, float y, float z) {
        this.curX = x;
        this.curY = y;
        this.curZ = z;
        invalidate();
    }

    public void loadFile(File file) {
        if (file == null || !file.exists()) return;
        label = "PARSING " + file.getName() + "...";
        invalidate();
        new Thread(() -> {
            List<Seg> all = new ArrayList<>();
            float x = 0, y = 0, z = 0, e = 0;
            float bx0 = 9999, bx1 = -9999, by0 = 9999, by1 = -9999, bz1 = 1f;
            try (BufferedReader br = new BufferedReader(new FileReader(file))) {
                String line;
                while ((line = br.readLine()) != null) {
                    int semi = line.indexOf(';');
                    if (semi >= 0) line = line.substring(0, semi);
                    line = line.trim();
                    if (!(line.startsWith("G1 ") || line.startsWith("G0 "))) continue;
                    float nx = x, ny = y, nz = z, ne = e;
                    boolean hasXY = false, extruding = false;
                    for (String tok : line.split(" ")) {
                        if (tok.length() < 2) continue;
                        char c = tok.charAt(0);
                        try {
                            float v = Float.parseFloat(tok.substring(1));
                            if (c == 'X') { nx = v; hasXY = true; }
                            else if (c == 'Y') { ny = v; hasXY = true; }
                            else if (c == 'Z') { nz = v; }
                            else if (c == 'E') { if (v > e) extruding = true; ne = v; }
                        } catch (Exception ignored) {}
                    }
                    if (hasXY && extruding && (Math.abs(nx - x) + Math.abs(ny - y)) > 0.4f) {
                        all.add(new Seg(x, y, nx, ny, nz));
                        if (nx < bx0) bx0 = nx;
                        if (nx > bx1) bx1 = nx;
                        if (ny < by0) by0 = ny;
                        if (ny > by1) by1 = ny;
                        if (nz > bz1) bz1 = nz;
                    }
                    x = nx; y = ny; z = nz; e = ne;
                }
            } catch (Exception ignored) {}

            // Downsample to <= 2400 segments for locked 60fps on MSM8909
            List<Seg> sampled = new ArrayList<>();
            int stride = Math.max(1, all.size() / 2400);
            for (int i = 0; i < all.size(); i += stride) sampled.add(all.get(i));

            final float fMinX = bx0 < bx1 ? bx0 : 0, fMaxX = bx0 < bx1 ? bx1 : 320;
            final float fMinY = by0 < by1 ? by0 : 0, fMaxY = by0 < by1 ? by1 : 350;
            final float fMaxZ = Math.max(2f, bz1);
            final String fLabel = file.getName() + " · " + sampled.size() + " segs · Zmax " + String.format("%.1fmm", fMaxZ);

            post(() -> {
                segs.clear();
                segs.addAll(sampled);
                minX = fMinX; maxX = fMaxX; minY = fMinY; maxY = fMaxY; maxZ = fMaxZ;
                label = fLabel;
                invalidate();
            });
        }, "GcodeParser").start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        canvas.drawColor(theme.blend(theme.background, theme.foreground, 0.03f));

        float cx = w * 0.5f;
        float cy = h * 0.66f;
        float span = Math.max(40f, Math.max(maxX - minX, maxY - minY));
        float scale = (w * 0.42f) / span;
        float midX = (minX + maxX) * 0.5f;
        float midY = (minY + maxY) * 0.5f;

        // Draw isometric baseplate box
        drawIsoLine(canvas, minX, minY, 0, maxX, minY, 0, midX, midY, scale, cx, cy, gridPaint);
        drawIsoLine(canvas, maxX, minY, 0, maxX, maxY, 0, midX, midY, scale, cx, cy, gridPaint);
        drawIsoLine(canvas, maxX, maxY, 0, minX, maxY, 0, midX, midY, scale, cx, cy, gridPaint);
        drawIsoLine(canvas, minX, maxY, 0, minX, minY, 0, midX, midY, scale, cx, cy, gridPaint);

        // Draw hologram segments
        for (int i = 0; i < segs.size(); i++) {
            Seg s = segs.get(i);
            Paint p;
            if (curZ <= 0.05f) {
                // Preview mode when idle: show whole model in green + top layer in accent
                p = (s.z >= maxZ - 0.5f) ? activePaint : donePaint;
            } else if (Math.abs(s.z - curZ) < 0.45f) {
                p = activePaint;
            } else if (s.z < curZ) {
                p = donePaint;
            } else {
                p = ghostPaint;
            }
            drawIsoLine(canvas, s.x1, s.y1, s.z, s.x2, s.y2, s.z, midX, midY, scale, cx, cy, p);
        }

        // Live nozzle dot
        float nx = cx + ((curX - midX) - (curY - midY)) * 0.866f * scale;
        float ny = cy + ((curX - midX) + (curY - midY)) * 0.42f * scale - Math.min(curZ, maxZ * 1.5f) * scale * 0.9f;
        canvas.drawCircle(nx, ny, 7f, nozzlePaint);

        canvas.drawText(label, 16f, h - 14f, textPaint);
    }

    private void drawIsoLine(Canvas c, float x1, float y1, float z1, float x2, float y2, float z2,
                             float midX, float midY, float scale, float cx, float cy, Paint p) {
        float sx1 = cx + ((x1 - midX) - (y1 - midY)) * 0.866f * scale;
        float sy1 = cy + ((x1 - midX) + (y1 - midY)) * 0.42f * scale - z1 * scale * 0.9f;
        float sx2 = cx + ((x2 - midX) - (y2 - midY)) * 0.866f * scale;
        float sy2 = cy + ((x2 - midX) + (y2 - midY)) * 0.42f * scale - z2 * scale * 0.9f;
        c.drawLine(sx1, sy1, sx2, sy2, p);
    }
}
