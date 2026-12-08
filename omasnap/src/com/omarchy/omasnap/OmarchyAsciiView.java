package com.omarchy.omasnap;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

/**
 * Native 60fps Omarchy ASCII canvas:
 *  - Mode SPLASH: "OMASNAP" draws in -> snaps in half (OMA ⚡ SNAP) -> morphs into ASCII Snapmaker A350!
 *  - Mode SCREENSAVER: Traditional Omarchy floating/sweeping ASCII screensaver with subtle corner temps.
 */
public class OmarchyAsciiView extends View {
    public enum Mode { SPLASH, SCREENSAVER }

    private static final String[] LOGO_LEFT = {
        " ██████╗ ███╗   ███╗ █████╗ ",
        "██╔═══██╗████╗ ████║██╔══██╗",
        "██║   ██║██╔████╔██║███████║",
        "██║   ██║██║╚██╔╝██║██╔══██║",
        "╚██████╔╝██║ ╚═╝ ██║██║  ██║",
        " ╚═════╝ ╚═╝     ╚═╝╚═╝  ╚═╝"
    };
    private static final String[] LOGO_RIGHT = {
        "███████╗███╗   ██╗ █████╗ ██████╗ ",
        "██╔════╝████╗  ██║██╔══██╗██╔══██╗",
        "███████╗██╔██╗ ██║███████║██████╔╝",
        "╚════██║██║╚██╗██║██╔══██║██╔═══╝ ",
        "███████║██║ ╚████║██║  ██║██║     ",
        "╚══════╝╚═╝  ╚═══╝╚═╝  ╚═╝╚═╝     "
    };

    private static final String[] PRINTER_ART = {
        "      ┌──────────────────────────┐",
        "      │  ╔════════════════════╗  │",
        "      │  ║   OMASNAP // A350  ║  │",
        "      │  ╚════════════════════╝  │",
        "      │         ┌────┐           │",
        "      │═════════┤ ██ ├═══════════│",
        "      │         └─┬──┘           │",
        "      │           ▼              │",
        "      │      ░░░░░░░░░░░░        │",
        "      │    ┌──────────────┐      │",
        "      │  ══╧══════════════╧══    │",
        "      └──────────────────────────┘"
    };

    private ThemeStore theme;
    private Mode mode;
    private final Runnable onFinish;
    private long startMs;
    private String cornerStatus = "";

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public OmarchyAsciiView(Context ctx, ThemeStore theme, Mode mode, Runnable onFinish) {
        super(ctx);
        this.theme = theme;
        this.mode = mode;
        this.onFinish = onFinish;
        this.startMs = SystemClock.uptimeMillis();

        paint.setTypeface(OmarchyFonts.regular());
        paint.setTextAlign(Paint.Align.CENTER);

        subPaint.setTypeface(OmarchyFonts.bold());
        subPaint.setTextAlign(Paint.Align.CENTER);

        setOnClickListener(v -> {
            if (onFinish != null) onFinish.run();
        });
    }

    public void setTheme(ThemeStore t) { this.theme = t; invalidate(); }
    public void setCornerStatus(String s) { this.cornerStatus = s; }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        canvas.drawColor(theme.background);

        long elapsed = SystemClock.uptimeMillis() - startMs;

        if (mode == Mode.SPLASH) {
            drawSplash(canvas, w, h, elapsed);
            if (elapsed < 3400) {
                postInvalidateOnAnimation();
            } else if (onFinish != null) {
                onFinish.run();
            }
        } else {
            drawScreensaver(canvas, w, h, elapsed);
            postInvalidateDelayed(33); // ~30fps low-CPU screensaver
        }
    }

    private void drawSplash(Canvas canvas, int w, int h, long ms) {
        float cx = w / 2f;
        float cy = h / 2f;

        if (ms < 1700) {
            // Phase 1 (0..900ms): Type-in OMASNAP, Phase 2 (900..1700ms): SNAP IN HALF!
            float reveal = Math.min(1f, ms / 750f);
            float snapT = ms > 900 ? Math.min(1f, (ms - 900f) / 650f) : 0f;
            float splitPx = snapT * snapT * (w * 0.24f);
            float tilt = snapT * 14f;

            paint.setTextSize(w * 0.029f);
            float lineH = paint.getTextSize() * 1.25f;
            float topY = cy - (LOGO_LEFT.length * lineH) / 2f;

            // Left half (OMA)
            canvas.save();
            canvas.translate(-splitPx, -splitPx * 0.15f);
            canvas.rotate(-tilt, cx - w * 0.12f, cy);
            paint.setColor(theme.accent);
            for (int i = 0; i < LOGO_LEFT.length; i++) {
                String s = LOGO_LEFT[i];
                int n = Math.max(0, Math.min(s.length(), Math.round(s.length() * reveal)));
                canvas.drawText(s.substring(0, n), cx - w * 0.22f, topY + i * lineH, paint);
            }
            canvas.restore();

            // Right half (SNAP)
            canvas.save();
            canvas.translate(splitPx, splitPx * 0.15f);
            canvas.rotate(tilt, cx + w * 0.12f, cy);
            paint.setColor(theme.foreground);
            for (int i = 0; i < LOGO_RIGHT.length; i++) {
                String s = LOGO_RIGHT[i];
                int n = Math.max(0, Math.min(s.length(), Math.round(s.length() * reveal)));
                canvas.drawText(s.substring(0, n), cx + w * 0.22f, topY + i * lineH, paint);
            }
            canvas.restore();

            // Lightning crack line right down the middle during the snap
            if (snapT > 0.05f && snapT < 0.85f) {
                subPaint.setColor(theme.urgent);
                subPaint.setTextSize(w * 0.07f);
                canvas.drawText("⚡", cx, cy + subPaint.getTextSize() * 0.3f, subPaint);
            }
        } else {
            // Phase 3 (1700..3400ms): ASCII Snapmaker A350 sweeps into view!
            float t = Math.min(1f, (ms - 1700f) / 1100f);
            int rows = Math.max(1, Math.min(PRINTER_ART.length, Math.round(PRINTER_ART.length * t)));
            paint.setTextSize(w * 0.036f);
            float lineH = paint.getTextSize() * 1.32f;
            float topY = cy - (PRINTER_ART.length * lineH) / 2f;

            for (int i = 0; i < rows; i++) {
                paint.setColor(i == 2 || i == 7 ? theme.accent : (i == 8 ? theme.green : theme.foreground));
                canvas.drawText(PRINTER_ART[i], cx, topY + i * lineH, paint);
            }
            subPaint.setTextSize(w * 0.032f);
            subPaint.setColor(theme.muted);
            canvas.drawText("SNAPMAKER 2.0 A350 · OMARCHY OS", cx, topY + (PRINTER_ART.length + 1.5f) * lineH, subPaint);
        }
    }

    private void drawScreensaver(Canvas canvas, int w, int h, long ms) {
        // Classic gentle bouncing / drifting Omarchy ASCII block
        double sec = ms / 1000.0;
        float cx = w * 0.5f + (float) Math.sin(sec * 0.45) * (w * 0.06f);
        float cy = h * 0.46f + (float) Math.cos(sec * 0.32) * (h * 0.14f);

        // Animated nozzle sweep across line 5 & 7 of PRINTER_ART
        int sweep = (int) Math.round(Math.sin(sec * 2.2) * 4.0);
        String padL = repeat(' ', Math.max(0, 4 + sweep));
        String padR = repeat(' ', Math.max(0, 4 - sweep));

        paint.setTextSize(w * 0.034f);
        float lineH = paint.getTextSize() * 1.32f;
        float topY = cy - (PRINTER_ART.length * lineH) / 2f;

        for (int i = 0; i < PRINTER_ART.length; i++) {
            String line = PRINTER_ART[i];
            if (i == 5) line = "      │═════" + padL + "┤ ██ ├" + padR + "══════│";
            else if (i == 7) line = "      │       " + padL + "▼" + padR + "          │";
            paint.setColor(i == 2 || i == 7 ? theme.accent : (i == 8 ? theme.green : theme.foreground));
            canvas.drawText(line, cx, topY + i * lineH, paint);
        }

        // Subtle Omarchy footer + live temps
        subPaint.setTextSize(w * 0.030f);
        subPaint.setColor(theme.muted);
        canvas.drawText(cornerStatus.isEmpty() ? "OMASNAP // TAP TO WAKE" : cornerStatus + "  ·  TAP TO WAKE",
                w / 2f, h - w * 0.08f, subPaint);
    }

    private static String repeat(char c, int n) {
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) sb.append(c);
        return sb.toString();
    }
}
