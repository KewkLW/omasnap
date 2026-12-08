package com.omarchy.omasnap;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

/**
 * Plays back real pre-recorded Omarchy `ttfx` truecolor ANSI frame streams (.ttfx.gz)
 * at locked FPS in JetBrainsMono Nerd Font.
 */
public class TtfxPlayerView extends View {
    private static class Frame {
        byte[] x, y;
        int[] color;
        char[] ch;
    }

    private int cols = 46;
    private int rows = 26;
    private int fps = 24;
    private final List<Frame> frames = new ArrayList<>();
    private final boolean loop;
    private final Runnable onFinish;
    private ThemeStore theme;
    private String footerText = "";
    private long startMs;

    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint footerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public TtfxPlayerView(Context ctx, ThemeStore theme, String assetPath, File overrideFile, boolean loop, Runnable onFinish) {
        super(ctx);
        this.theme = theme;
        this.loop = loop;
        this.onFinish = onFinish;
        this.startMs = SystemClock.uptimeMillis();

        glyphPaint.setTypeface(OmarchyFonts.regular());
        glyphPaint.setTextAlign(Paint.Align.LEFT);

        footerPaint.setTypeface(OmarchyFonts.bold());
        footerPaint.setTextAlign(Paint.Align.CENTER);

        setOnClickListener(v -> {
            if (onFinish != null) onFinish.run();
        });

        loadAsync(ctx, assetPath, overrideFile);
    }

    public void setFooterText(String s) {
        this.footerText = s;
    }

    private void loadAsync(Context ctx, String assetPath, File overrideFile) {
        new Thread(() -> {
            try {
                InputStream raw = (overrideFile != null && overrideFile.exists() && overrideFile.length() > 32)
                        ? new FileInputStream(overrideFile)
                        : ctx.getAssets().open(assetPath);
                DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(raw)));
                byte[] magic = new byte[4];
                in.readFully(magic);
                if (magic[0] != 'O' || magic[1] != 'S' || magic[2] != 'F' || magic[3] != 'X') {
                    in.close();
                    return;
                }
                int c = in.readUnsignedShort();
                int r = in.readUnsignedShort();
                int f = in.readUnsignedShort();
                int count = in.readUnsignedShort();

                List<Frame> loaded = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    int n = in.readUnsignedShort();
                    Frame fr = new Frame();
                    fr.x = new byte[n];
                    fr.y = new byte[n];
                    fr.color = new int[n];
                    fr.ch = new char[n];
                    for (int k = 0; k < n; k++) {
                        fr.x[k] = in.readByte();
                        fr.y[k] = in.readByte();
                        int rr = in.readUnsignedByte();
                        int gg = in.readUnsignedByte();
                        int bb = in.readUnsignedByte();
                        fr.color[k] = Color.rgb(rr, gg, bb);
                        fr.ch[k] = (char) in.readUnsignedShort();
                    }
                    loaded.add(fr);
                }
                in.close();
                post(() -> {
                    cols = c;
                    rows = r;
                    fps = Math.max(1, f);
                    frames.clear();
                    frames.addAll(loaded);
                    startMs = SystemClock.uptimeMillis();
                    invalidate();
                });
            } catch (Exception e) {
                post(() -> {
                    if (!loop && onFinish != null) onFinish.run();
                });
            }
        }, "TtfxLoader").start();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        // Classic omarchy-screensaver pure black backdrop
        canvas.drawColor(Color.BLACK);

        if (frames.isEmpty()) {
            footerPaint.setColor(theme.muted);
            footerPaint.setTextSize(w * 0.032f);
            canvas.drawText("OMASNAP // LOADING TTFX...", w / 2f, h / 2f, footerPaint);
            return;
        }

        long elapsed = SystemClock.uptimeMillis() - startMs;
        int idx = (int) ((elapsed * fps) / 1000L);
        if (idx >= frames.size()) {
            if (loop) {
                idx = idx % frames.size();
            } else {
                if (onFinish != null) onFinish.run();
                return;
            }
        }

        Frame fr = frames.get(idx);
        float marginX = w * 0.04f;
        float usableW = w - 2f * marginX;
        float cellW = usableW / cols;
        // JetBrainsMono aspect ratio (~0.60 width/height)
        float textSize = cellW / 0.60f;
        float cellH = textSize * 1.15f;
        float totalH = cellH * rows;
        float originX = marginX;
        float originY = (h - totalH) * 0.48f + textSize;

        glyphPaint.setTextSize(textSize);
        char[] single = new char[1];
        for (int i = 0; i < fr.ch.length; i++) {
            int cx = fr.x[i] & 0xFF;
            int cy = fr.y[i] & 0xFF;
            glyphPaint.setColor(fr.color[i]);
            single[0] = fr.ch[i];
            canvas.drawText(single, 0, 1, originX + cx * cellW, originY + cy * cellH, glyphPaint);
        }

        postInvalidateDelayed(Math.max(16, 1000 / fps));
    }
}
