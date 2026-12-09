package com.omarchy.omasnap;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

public class MainActivity extends Activity implements DevBridgeServer.Listener, SstpClient.Listener, PrintRunner.Listener {
    private static final long SCREENSAVER_IDLE_MS = 90_000L;

    private ThemeStore theme;
    private SstpClient sstp;
    private PrintRunner runner;
    private DevBridgeServer bridge;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private int activeTab = 0; // 0=PRINT, 1=CTRL, 2=FILES, 3=G-CODE, 4=SETTINGS
    private boolean menuOpen = false;
    private boolean showingSplash = true;
    private boolean screensaverActive = false;
    private float jogStep = 1.0f;
    private String lastAction = "Ready";
    private java.io.File selectedGcode = null;

    private FrameLayout rootFrame;
    private TtfxPlayerView ttfxOverlay;
    private GcodeHologramView hologramView;
    private TextView connBadge;
    private TextView nozzleValView, nozzleTgtView, bedValView, bedTgtView, posValView;
    private TextView printProgressView;
    private View goalBarFill;
    private TextView footerStatusView;
    private TextView consoleLog;
    private final StringBuilder logBuf = new StringBuilder("OmaSnap v0.3.0 — Direct SSTP /dev/ttyHSL1\n");

    private final Runnable idleTrigger = () -> {
        if (!showingSplash && !screensaverActive) {
            openScreensaver();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        OmarchyFonts.init(this);
        theme = ThemeStore.load(this);
        rootFrame = new FrameLayout(this);
        setContentView(rootFrame);

        sstp = new SstpClient(this);
        runner = new PrintRunner(sstp, this);
        float savedZ = getSharedPreferences("omasnap_prefs", MODE_PRIVATE).getFloat("z_offset", -0.15f);
        runner.setZOffset(savedZ);
        bridge = new DevBridgeServer(this, sstp, runner, this);

        rebuildUi();
        sstp.start();
        bridge.start(8081);
        resetIdleTimer();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ui.removeCallbacks(idleTrigger);
        if (bridge != null) bridge.stop();
        if (sstp != null) sstp.stop();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        resetIdleTimer();
        return super.dispatchTouchEvent(ev);
    }

    private void resetIdleTimer() {
        ui.removeCallbacks(idleTrigger);
        ui.postDelayed(idleTrigger, SCREENSAVER_IDLE_MS);
    }

    private void openScreensaver() {
        screensaverActive = true;
        menuOpen = false;
        rebuildUi();
    }

    @Override
    public void onPrintProgress(PrintRunner.State state, String fileName, int line, int total, float pct, long elapsedSec) {
        ui.post(() -> {
            if (state != PrintRunner.State.IDLE) {
                if (screensaverActive) {
                    screensaverActive = false;
                    rebuildUi();
                    return;
                }
                // Auto-show the Live 3D Hologram + Goal Card on PRINT tab when a remote/local print starts
                if (activeTab == 0 && (printProgressView == null || hologramView == null)) {
                    rebuildUi();
                    return;
                }
            }
            if (sstp != null) updateGoalBanner(sstp.getStatus());
        });
    }

    @Override
    public void onThemeUpdated(ThemeStore newTheme) {
        ui.post(() -> {
            this.theme = newTheme;
            lastAction = "Theme synced: " + newTheme.name;
            rebuildUi();
        });
    }

    @Override
    public void onStatus(SstpClient.Status s) {
        ui.post(() -> updateLiveReadouts(s));
    }

    @Override
    public void onGcodeResponse(String resp) {
        onLog("RX< " + resp);
    }

    @Override
    public void onScreensaverUpdated() {
        ui.post(() -> {
            screensaverActive = true;
            showingSplash = false;
            menuOpen = false;
            rebuildUi();
        });
    }

    @Override
    public void onFocusRequested() {
        ui.post(() -> {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(i);
        });
    }

    @Override
    public void onLog(String line) {
        ui.post(() -> {
            if (logBuf.length() > 4000) logBuf.delete(0, 1500);
            logBuf.append("› ").append(line).append('\n');
            if (consoleLog != null) consoleLog.setText(logBuf.toString());
        });
    }

    private void updateLiveReadouts(SstpClient.Status s) {
        if (connBadge != null) {
            connBadge.setText(s.connected ? "SERIAL LIVE" : "CONNECTING...");
            connBadge.setTextColor(s.connected ? theme.accent : theme.muted);
        }
        if (nozzleValView != null) nozzleValView.setText(s.nozzleTemp + "°C");
        if (nozzleTgtView != null) nozzleTgtView.setText("target " + s.nozzleTarget + "°C");
        if (bedValView != null) bedValView.setText(s.bedTemp + "°C");
        if (bedTgtView != null) bedTgtView.setText("target " + s.bedTarget + "°C");
        if (posValView != null) {
            posValView.setText(String.format(Locale.US, "X:%.1f   Y:%.1f   Z:%.2f", s.x, s.y, s.z));
        }
        if (ttfxOverlay != null) {
            ttfxOverlay.setFooterText(String.format(Locale.US, "NOZZLE %d°C / BED %d°C", s.nozzleTemp, s.bedTemp));
        }
        if (hologramView != null) {
            hologramView.setNozzle((float) s.x, (float) s.y, (float) s.z);
        }
        updateGoalBanner(s);
    }

    private void updateGoalBanner(SstpClient.Status s) {
        if (printProgressView == null || runner == null) return;
        PrintRunner.State st = runner.getState();
        String txt;
        float ratio;
        if (st == PrintRunner.State.PAUSED) {
            txt = String.format(Locale.US, "PAUSED · %s · %.1f%%", runner.getFileName(), runner.getPercent());
            ratio = runner.getPercent() / 100f;
        } else if (s.bedTarget > 0 && s.bedTemp < s.bedTarget - 2) {
            int pct = Math.min(100, Math.max(0, Math.round((s.bedTemp * 100f) / s.bedTarget)));
            txt = String.format(Locale.US, "HEATING BED: %d° / %d°C (%d%%)", s.bedTemp, s.bedTarget, pct);
            ratio = pct / 100f;
        } else if (s.nozzleTarget > 0 && s.nozzleTemp < s.nozzleTarget - 3) {
            int pct = Math.min(100, Math.max(0, Math.round((s.nozzleTemp * 100f) / s.nozzleTarget)));
            txt = String.format(Locale.US, "HEATING NOZZLE: %d° / %d°C (%d%%)", s.nozzleTemp, s.nozzleTarget, pct);
            ratio = pct / 100f;
        } else if (st == PrintRunner.State.PRINTING) {
            long e = runner.getElapsedSec();
            txt = String.format(Locale.US, "PRINTING · %.1f%% (%d/%d) · %dm%02ds",
                    runner.getPercent(), runner.getCurrentLine(), runner.getTotalLines(), e / 60, e % 60);
            ratio = runner.getPercent() / 100f;
        } else {
            txt = "IDLE · READY";
            ratio = 0f;
        }
        printProgressView.setText(txt);
        if (goalBarFill != null) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) goalBarFill.getLayoutParams();
            lp.weight = Math.max(0.02f, Math.min(1f, ratio));
            goalBarFill.setLayoutParams(lp);
        }
    }

    private void rebuildUi() {
        nozzleValView = nozzleTgtView = bedValView = bedTgtView = posValView = connBadge = consoleLog = footerStatusView = printProgressView = null;
        goalBarFill = null;
        hologramView = null;
        ttfxOverlay = null;
        rootFrame.removeAllViews();
        rootFrame.setBackgroundColor(theme.background);

        if (showingSplash) {
            ttfxOverlay = new TtfxPlayerView(this, theme, "ttfx/splash.ttfx.gz", null, false, () -> {
                showingSplash = false;
                rebuildUi();
            });
            rootFrame.addView(ttfxOverlay, lpMatchMatch());
            return;
        }

        if (screensaverActive) {
            java.io.File custom = new java.io.File(getExternalCacheDir() != null ? getExternalCacheDir() : getCacheDir(), "custom-saver.ttfx.gz");
            ttfxOverlay = new TtfxPlayerView(this, theme, "ttfx/saver.ttfx.gz", custom, true, () -> {
                screensaverActive = false;
                resetIdleTimer();
                rebuildUi();
            });
            if (sstp != null) updateLiveReadouts(sstp.getStatus());
            rootFrame.addView(ttfxOverlay, lpMatchMatch());
            return;
        }

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setPadding(dp(16), dp(14), dp(16), dp(12));

        // 1. Sleek Top Header (exact match to desktop popup: ⊞ OMASNAP // A350   SERIAL LIVE)
        shell.addView(buildHeader(), lpMatchWrap());

        // 2. Clean 4-tab segmented switcher (PRINT | CTRL | FILES | G-CODE)
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.addView(snapBtn("PRINT", activeTab == 0, false, v -> { activeTab = 0; rebuildUi(); }), btnThird());
        tabs.addView(snapBtn("CTRL", activeTab == 1, false, v -> { activeTab = 1; rebuildUi(); }), btnThird());
        tabs.addView(snapBtn("FILES", activeTab == 2, false, v -> { activeTab = 2; rebuildUi(); }), btnThird());
        tabs.addView(snapBtn("G-CODE", activeTab == 3, false, v -> { activeTab = 3; rebuildUi(); }), btnThirdLast());
        shell.addView(tabs, lpTop(12));

        // 3. Scrollable Main Area
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(12), 0, dp(10));

        if (activeTab == 0) buildPrintTab(content);
        else if (activeTab == 1) buildControlTab(content);
        else if (activeTab == 2) buildFilesTab(content);
        else if (activeTab == 3) buildGcodeTab(content);
        else buildSettingsTab(content);

        scroll.addView(content);
        shell.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // 4. Bottom Status Line (exact match to desktop popup)
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(0, dp(6), 0, 0);

        footerStatusView = mono(lastAction + " · " + theme.name + " · :8081", 11, theme.muted, false);
        footer.addView(footerStatusView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView gear = mono("󰒓", 18, activeTab == 4 ? theme.accent : theme.muted, false);
        gear.setPadding(dp(10), dp(2), dp(2), dp(2));
        gear.setOnClickListener(v -> {
            activeTab = (activeTab == 4) ? 0 : 4;
            rebuildUi();
        });
        footer.addView(gear);
        shell.addView(footer, lpMatchWrap());

        rootFrame.addView(shell, lpMatchMatch());

        if (menuOpen) {
            rootFrame.addView(buildMenuOverlay(), lpMatchMatch());
        }

        if (sstp != null) updateLiveReadouts(sstp.getStatus());
    }

    private View buildHeader() {
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);

        TextView menuBtn = mono("󰀻", 19, theme.accent, false);
        menuBtn.setPadding(0, dp(2), dp(10), dp(2));
        menuBtn.setOnClickListener(v -> { menuOpen = !menuOpen; rebuildUi(); });
        hdr.addView(menuBtn);

        TextView title = mono("󰐫 OMASNAP // A350", 15, theme.accent, true);
        hdr.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        connBadge = mono("CONNECTING...", 12, theme.muted, true);
        hdr.addView(connBadge);
        return hdr;
    }

    private void buildPrintTab(LinearLayout parent) {
        // Two side-by-side subtle temp cards (matching desktop popup 1:1)
        LinearLayout temps = new LinearLayout(this);
        temps.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout noz = subtleCard();
        noz.addView(mono("NOZZLE", 11, theme.muted, true));
        nozzleValView = mono("--°C", 26, theme.foreground, true);
        noz.addView(nozzleValView, lpTop(3));
        nozzleTgtView = mono("target 0°C", 12, theme.accent, false);
        noz.addView(nozzleTgtView, lpTop(2));
        LinearLayout.LayoutParams halfL = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        halfL.rightMargin = dp(6);
        temps.addView(noz, halfL);

        LinearLayout bed = subtleCard();
        bed.addView(mono("HEATBED", 11, theme.muted, true));
        bedValView = mono("--°C", 26, theme.foreground, true);
        bed.addView(bedValView, lpTop(3));
        bedTgtView = mono("target 0°C", 12, theme.accent, false);
        bed.addView(bedTgtView, lpTop(2));
        LinearLayout.LayoutParams halfR = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        halfR.leftMargin = dp(6);
        temps.addView(bed, halfR);

        parent.addView(temps, lpMatchWrap());

        // Centered XYZ bar (exact match to desktop popup!)
        LinearLayout posBar = subtleCard();
        posBar.setGravity(Gravity.CENTER);
        posValView = mono("X:--   Y:--   Z:--", 15, theme.foreground, true);
        posValView.setGravity(Gravity.CENTER);
        posBar.addView(posValView);
        parent.addView(posBar, lpTop(12));

        // Active Print Job Banner (Auto-loads Live 3D Hologram + Goal + Progress Bar right on PRINT tab!)
        if (runner != null && runner.getState() != PrintRunner.State.IDLE) {
            LinearLayout jobCard = subtleCard();
            printProgressView = mono("STARTING...", 12, theme.accent, true);
            jobCard.addView(printProgressView);

            // Progress track + accent fill
            LinearLayout track = new LinearLayout(this);
            track.setOrientation(LinearLayout.HORIZONTAL);
            track.setWeightSum(1f);
            track.setBackground(box(theme.blend(theme.background, theme.foreground, 0.12f), 0, 0f, 3));
            goalBarFill = new View(this);
            goalBarFill.setBackground(box(theme.accent, 0, 0f, 3));
            track.addView(goalBarFill, new LinearLayout.LayoutParams(0, dp(6), 0.05f));
            jobCard.addView(track, lpTop(6));

            // Auto-attached Live Growing 3D Hologram of the active print file!
            hologramView = new GcodeHologramView(this, theme);
            java.io.File gdir = getExternalFilesDir("gcode");
            if (gdir == null) gdir = new java.io.File(getFilesDir(), "gcode");
            java.io.File activeFile = new java.io.File(gdir, runner.getFileName());
            if (activeFile.exists()) hologramView.loadFile(activeFile);
            jobCard.addView(hologramView, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(190)));

            LinearLayout jr = new LinearLayout(this);
            jr.setOrientation(LinearLayout.HORIZONTAL);
            if (runner.getState() == PrintRunner.State.PRINTING) {
                jr.addView(snapBtn("PAUSE", true, false, v -> { runner.pause(); rebuildUi(); }), btnHalfL());
            } else {
                jr.addView(snapBtn("RESUME", true, false, v -> { runner.resume(); rebuildUi(); }), btnHalfL());
            }
            jr.addView(snapBtn("STOP PRINT", false, true, v -> { runner.stop(); rebuildUi(); }), btnHalfR());
            jobCard.addView(jr, lpTop(8));
            parent.addView(jobCard, lpTop(10));
        }

        // Action row 1: PREHEAT PETG (accent border) | COOL / STOP (subtle danger tint + red border)
        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.addView(snapBtn("PREHEAT PETG", true, false, v -> {
            sstp.sendGcode("M104 S240");
            sstp.sendGcode("M140 S75");
            setAction("Preheat 240/75");
        }), btnHalfL());
        r1.addView(snapBtn("COOL / STOP", false, true, v -> {
            sstp.sendGcode("M104 S0");
            sstp.sendGcode("M140 S0");
            sstp.sendGcode("M106 S0");
            sstp.sendGcode("M84");
            setAction("Cool & Steppers Off");
        }), btnHalfR());
        parent.addView(r1, lpTop(12));

        // Action row 2: HOME (G28) | SCREENSAVER
        LinearLayout r2 = new LinearLayout(this);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        r2.addView(snapBtn("HOME (G28)", false, false, v -> {
            sstp.sendGcode("G28");
            setAction("Homing G28");
        }), btnHalfL());
        r2.addView(snapBtn("SCREENSAVER", false, false, v -> openScreensaver()), btnHalfR());
        parent.addView(r2, lpTop(10));

        // Action row 3: STOCK FABSCREEN | REPLAY SPLASH
        LinearLayout r3 = new LinearLayout(this);
        r3.setOrientation(LinearLayout.HORIZONTAL);
        r3.addView(snapBtn("STOCK FABSCREEN", false, false, v -> openFabScreen()), btnHalfL());
        r3.addView(snapBtn("REPLAY SPLASH", false, false, v -> {
            showingSplash = true;
            rebuildUi();
        }), btnHalfR());
        parent.addView(r3, lpTop(10));
    }

    private void buildControlTab(LinearLayout parent) {
        // 1. MOTION ARMS & BED JOG
        LinearLayout jogHdr = new LinearLayout(this);
        jogHdr.addView(mono("MOTION ARMS & BED", 11, theme.muted, true));
        parent.addView(jogHdr, lpMatchWrap());

        LinearLayout steps = new LinearLayout(this);
        steps.setOrientation(LinearLayout.HORIZONTAL);
        float[] vals = {0.1f, 1.0f, 10.0f, 50.0f};
        for (int i = 0; i < vals.length; i++) {
            final float v = vals[i];
            boolean sel = Math.abs(jogStep - v) < 0.01f;
            String lbl = (v >= 1f) ? ((int) v + "mm") : (v + "mm");
            steps.addView(snapBtn(lbl, sel, false, x -> { jogStep = v; rebuildUi(); }),
                    i < vals.length - 1 ? btnQuarter() : btnQuarterLast());
        }
        parent.addView(steps, lpTop(6));

        LinearLayout r1 = new LinearLayout(this);
        r1.addView(snapBtn("BED Y+", false, false, v -> jog("Y", jogStep)), btnThird());
        r1.addView(snapBtn("HOME G28", true, false, v -> { sstp.sendGcode("G28"); setAction("Homing G28"); }), btnThird());
        r1.addView(snapBtn("ARM Z+", false, false, v -> jog("Z", jogStep)), btnThirdLast());
        parent.addView(r1, lpTop(8));

        LinearLayout r2 = new LinearLayout(this);
        r2.addView(snapBtn("HEAD X-", false, false, v -> jog("X", -jogStep)), btnThird());
        r2.addView(snapBtn("HEAD X+", false, false, v -> jog("X", jogStep)), btnThird());
        r2.addView(snapBtn("ARM Z-", false, false, v -> jog("Z", -jogStep)), btnThirdLast());
        parent.addView(r2, lpTop(8));

        LinearLayout r3 = new LinearLayout(this);
        r3.addView(snapBtn("BED Y-", false, false, v -> jog("Y", -jogStep)), btnThird());
        r3.addView(snapBtn("Z -0.02", true, false, v -> adjustZOffset(-0.02f)), btnThird());
        r3.addView(snapBtn("Z +0.02", true, false, v -> adjustZOffset(0.02f)), btnThirdLast());
        parent.addView(r3, lpTop(8));

        // Quick positioning presets
        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        presets.addView(snapBtn("PARK BED", false, false, v -> {
            sstp.sendGcode("G90");
            sstp.sendGcode("G0 X0 Y340 F3600");
            setAction("Park bed fwd (Y340)");
        }), btnQuarter());
        presets.addView(snapBtn("CENTER", false, false, v -> {
            sstp.sendGcode("G90");
            sstp.sendGcode("G0 X160 Y175 F3600");
            setAction("Center (160,175)");
        }), btnQuarter());
        presets.addView(snapBtn("LIFT Z150", false, false, v -> {
            sstp.sendGcode("G90");
            sstp.sendGcode("G0 Z150 F1200");
            setAction("Lift Z -> 150mm");
        }), btnQuarter());
        presets.addView(snapBtn("FREE M84", false, false, v -> {
            sstp.sendGcode("M84");
            setAction("Steppers off (M84)");
        }), btnQuarterLast());
        parent.addView(presets, lpTop(8));

        // 2. FILAMENT LOAD / UNLOAD / PURGE
        LinearLayout filCard = subtleCard();
        int curNoz = sstp.getStatus().nozzleTemp;
        filCard.addView(mono("FILAMENT (PETG 240°C · NOW " + curNoz + "°C)", 11, theme.muted, true));

        LinearLayout fRow = new LinearLayout(this);
        fRow.setOrientation(LinearLayout.HORIZONTAL);
        fRow.addView(snapBtn("LOAD", true, false, v -> runFilamentOp("load")), btnThird());
        fRow.addView(snapBtn("UNLOAD", false, true, v -> runFilamentOp("unload")), btnThird());
        fRow.addView(snapBtn("PURGE +15", false, false, v -> runFilamentOp("purge")), btnThirdLast());
        filCard.addView(fRow, lpTop(8));

        LinearLayout hRow = new LinearLayout(this);
        hRow.setOrientation(LinearLayout.HORIZONTAL);
        hRow.addView(snapBtn("HEAT 240°C", false, false, v -> {
            sstp.sendGcode("M104 S240");
            setAction("Heating nozzle -> 240°C");
        }), btnHalfL());
        hRow.addView(snapBtn("COOL NOZZLE", false, false, v -> {
            sstp.sendGcode("M104 S0");
            setAction("Nozzle heater OFF");
        }), btnHalfR());
        filCard.addView(hRow, lpTop(8));
        parent.addView(filCard, lpTop(10));

        LinearLayout zCard = subtleCard();
        zCard.addView(mono(String.format(Locale.US, "LIVE STREAM Z-OFFSET: %+.2f mm (auto-applied to G0/G1 Z)", runner.getZOffset()),
                11, theme.accent, true));
        parent.addView(zCard, lpTop(10));
    }

    public void runFilamentOp(final String op) {
        if (runner.getState() != PrintRunner.State.IDLE) {
            setAction("Busy printing — stop first");
            return;
        }
        final int cur = sstp.getStatus().nozzleTemp;
        final boolean needHeat = cur < 200;
        setAction((needHeat ? "Heating 240°C -> " : "") + op.toUpperCase(Locale.US) + "...");
        new Thread(() -> {
            if (needHeat) {
                sstp.sendGcodeSync("M104 S240", 5000);
                sstp.sendGcodeSync("M109 S240", 300_000L);
            }
            sstp.sendGcodeSync("G91", 5000);
            sstp.sendGcodeSync("M83", 5000);
            if ("load".equals(op)) {
                sstp.sendGcodeSync("G1 E45 F180", 30_000L);
                sstp.sendGcodeSync("G1 E-2 F1800", 5000);
                runOnUiThread(() -> setAction("Loaded +45mm"));
            } else if ("unload".equals(op)) {
                sstp.sendGcodeSync("G1 E5 F180", 10_000L);
                sstp.sendGcodeSync("G1 E-55 F360", 30_000L);
                runOnUiThread(() -> setAction("Unloaded -55mm"));
            } else {
                sstp.sendGcodeSync("G1 E15 F180", 20_000L);
                sstp.sendGcodeSync("G1 E-1.5 F1800", 5000);
                runOnUiThread(() -> setAction("Purged +15mm"));
            }
            sstp.sendGcodeSync("G90", 5000);
        }, "FilamentOp").start();
    }

    private void adjustZOffset(float delta) {
        float nv = Math.round((runner.getZOffset() + delta) * 100f) / 100f;
        runner.setZOffset(nv);
        getSharedPreferences("omasnap_prefs", MODE_PRIVATE).edit().putFloat("z_offset", nv).apply();
        setAction(String.format(Locale.US, "Z-offset %+.2f mm", nv));
        rebuildUi();
    }

    private void buildFilesTab(LinearLayout parent) {
        hologramView = new GcodeHologramView(this, theme);
        LinearLayout holoCard = subtleCard();
        holoCard.setPadding(dp(6), dp(6), dp(6), dp(6));
        holoCard.addView(hologramView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220)));
        parent.addView(holoCard, lpMatchWrap());

        java.io.File dir = getExternalFilesDir("gcode");
        if (dir == null) dir = new java.io.File(getFilesDir(), "gcode");
        java.io.File[] files = dir.listFiles();
        if (selectedGcode == null && files != null && files.length > 0) {
            selectedGcode = files[0];
        }
        if (selectedGcode != null) {
            hologramView.loadFile(selectedGcode);
            LinearLayout runRow = new LinearLayout(this);
            runRow.setOrientation(LinearLayout.HORIZONTAL);
            if (runner.getState() == PrintRunner.State.IDLE) {
                runRow.addView(snapBtn("START PRINT: " + selectedGcode.getName(), true, false, v -> {
                    if (runner.start(selectedGcode)) {
                        setAction("Printing " + selectedGcode.getName());
                        rebuildUi();
                    }
                }), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            } else {
                if (runner.getState() == PrintRunner.State.PRINTING) {
                    runRow.addView(snapBtn("PAUSE", true, false, v -> { runner.pause(); rebuildUi(); }), btnHalfL());
                } else {
                    runRow.addView(snapBtn("RESUME", true, false, v -> { runner.resume(); rebuildUi(); }), btnHalfL());
                }
                runRow.addView(snapBtn("STOP PRINT", false, true, v -> { runner.stop(); rebuildUi(); }), btnHalfR());
            }
            parent.addView(runRow, lpTop(10));

            printProgressView = mono(
                    runner.getState() == PrintRunner.State.IDLE
                            ? "Ready to stream over /dev/ttyHSL1"
                            : String.format(Locale.US, "%s · %.1f%% (%d/%d)",
                            runner.getState().name(), runner.getPercent(), runner.getCurrentLine(), runner.getTotalLines()),
                    11, theme.accent, false);
            parent.addView(printProgressView, lpTop(6));
        }

        LinearLayout listCard = subtleCard();
        listCard.addView(mono("LOCAL G-CODE (:8081/upload)", 11, theme.muted, true));
        if (files == null || files.length == 0) {
            listCard.addView(mono("No .gcode uploaded yet.\nPush via POST :8081/upload?name=part.gcode", 12, theme.foreground, false), lpTop(8));
        } else {
            for (final java.io.File f : files) {
                boolean sel = selectedGcode != null && f.getName().equals(selectedGcode.getName());
                listCard.addView(snapBtn(f.getName() + "  (" + (f.length() / 1024) + " KB)", sel, false, v -> {
                    selectedGcode = f;
                    hologramView.loadFile(f);
                    setAction("Loaded " + f.getName());
                }), lpTop(8));
            }
        }
        parent.addView(listCard, lpTop(12));
    }

    private void buildGcodeTab(LinearLayout parent) {
        LinearLayout r1 = new LinearLayout(this);
        r1.addView(snapBtn("M105 TEMPS", false, false, v -> { sstp.sendGcode("M105"); setAction("M105"); }), btnHalfL());
        r1.addView(snapBtn("M114 POS", false, false, v -> { sstp.sendGcode("M114"); setAction("M114"); }), btnHalfR());
        parent.addView(r1, lpMatchWrap());

        LinearLayout r2 = new LinearLayout(this);
        r2.addView(snapBtn("M420 S1 ON", true, false, v -> { sstp.sendGcode("M420 S1"); setAction("Mesh ON"); }), btnHalfL());
        r2.addView(snapBtn("M420 V MESH", false, false, v -> { sstp.sendGcode("M420 V"); setAction("Mesh Dump"); }), btnHalfR());
        parent.addView(r2, lpTop(10));

        LinearLayout logCard = subtleCard();
        logCard.addView(mono("LIVE SERIAL LOG (/dev/ttyHSL1)", 11, theme.muted, true));
        consoleLog = mono(logBuf.toString(), 11, theme.foreground, false);
        logCard.addView(consoleLog, lpTop(6));
        parent.addView(logCard, lpTop(12));
    }

    private void buildSettingsTab(LinearLayout parent) {
        LinearLayout info = subtleCard();
        info.addView(mono("OMASNAP OS // SYSTEM", 11, theme.muted, true));
        info.addView(mono("Version:  0.6.5 (Motion + Filament Load/Unload)", 12, theme.foreground, false), lpTop(6));
        info.addView(mono("Theme:    " + theme.name, 12, theme.accent, false), lpTop(4));
        info.addView(mono("Serial:   /dev/ttyHSL1 @ 115200", 12, theme.foreground, false), lpTop(4));
        info.addView(mono("API:      http://192.168.1.109:8081", 12, theme.foreground, false), lpTop(4));
        parent.addView(info, lpMatchWrap());

        // Theme Picker Card (all bundled Omarchy themes!)
        LinearLayout themesCard = subtleCard();
        themesCard.addView(mono("STYLE // OMARCHY THEMES", 11, theme.muted, true));
        java.util.List<ThemeStore> allThemes = ThemeStore.loadBundled(this);
        for (final ThemeStore t : allThemes) {
            boolean cur = t.name.equals(theme.name);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(10), dp(10), dp(10));
            row.setBackground(box(
                cur ? theme.blend(theme.background, theme.foreground, 0.10f) : theme.blend(theme.background, theme.foreground, 0.03f),
                cur ? theme.accent : theme.blend(theme.background, theme.muted, 0.4f),
                1f, 6));
            row.setOnClickListener(v -> {
                ThemeStore.saveTheme(this, t);
                this.theme = t;
                setAction("Theme: " + t.name);
                rebuildUi();
            });

            // 3 color swatch dots (background, accent, foreground)
            int[] sw = {t.background, t.accent, t.foreground};
            for (int c : sw) {
                View dot = new View(this);
                dot.setBackground(box(c, t.muted, 1f, 6));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(12), dp(12));
                dlp.rightMargin = dp(5);
                row.addView(dot, dlp);
            }
            TextView lbl = mono((cur ? "▸ " : "  ") + t.name, 13, cur ? theme.accent : theme.foreground, cur);
            row.addView(lbl, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            themesCard.addView(row, lpTop(6));
        }
        parent.addView(themesCard, lpTop(12));

        parent.addView(snapBtn("LAUNCH OMARCHY SCREENSAVER", true, false, v -> openScreensaver()), lpTop(12));
        parent.addView(snapBtn("REPLAY OMA ⚡ SNAP SPLASH", false, false, v -> { showingSplash = true; rebuildUi(); }), lpTop(10));
        parent.addView(snapBtn("OPEN STOCK FABSCREEN", false, false, v -> openFabScreen()), lpTop(10));
        parent.addView(snapBtn("REBOOT PRINTER (M1999)", false, true, v -> {
            sstp.sendGcode("M1999");
            setAction("Rebooting M1999...");
        }), lpTop(10));
        parent.addView(snapBtn("BACK TO PRINT DASHBOARD", false, false, v -> { activeTab = 0; rebuildUi(); }), lpTop(10));
    }

    private View buildMenuOverlay() {
        LinearLayout overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setBackgroundColor(theme.background);

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setBackgroundColor(theme.surface);
        hdr.setPadding(dp(16), dp(14), dp(16), dp(14));
        hdr.setGravity(Gravity.CENTER_VERTICAL);

        hdr.addView(mono("󰀻  Menu", 16, theme.foreground, true), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = mono("✕", 18, theme.foreground, false);
        close.setPadding(dp(12), dp(2), dp(4), dp(2));
        close.setOnClickListener(v -> { menuOpen = false; rebuildUi(); });
        hdr.addView(close);

        overlay.addView(hdr, lpMatchWrap());
        overlay.addView(hairline(), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        addMenuRow(overlay, "Print Dashboard", false, () -> { activeTab = 0; menuOpen = false; rebuildUi(); });
        addMenuRow(overlay, "Jog & Z-Offset", false, () -> { activeTab = 1; menuOpen = false; rebuildUi(); });
        addMenuRow(overlay, "Files & G-code Hologram", false, () -> { activeTab = 2; menuOpen = false; rebuildUi(); });
        addMenuRow(overlay, "G-code Console", false, () -> { activeTab = 3; menuOpen = false; rebuildUi(); });
        addMenuRow(overlay, "Omarchy Screensaver", false, this::openScreensaver);
        addMenuRow(overlay, "Replay OMA ⚡ SNAP Splash", false, () -> { menuOpen = false; showingSplash = true; rebuildUi(); });
        addMenuRow(overlay, "Style & Themes", false, () -> { activeTab = 4; menuOpen = false; rebuildUi(); });
        addMenuRow(overlay, "Open Stock FabScreen", true, this::openFabScreen);
        addMenuRow(overlay, "Android Settings (reboot to exit)", false, () -> {
            menuOpen = false;
            rebuildUi();
            try { startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (Exception ignored) {}
        });

        return overlay;
    }

    private void addMenuRow(LinearLayout parent, String label, boolean accentArrow, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(18), dp(16), dp(18), dp(16));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOnClickListener(v -> action.run());

        row.addView(mono(label, 15, theme.foreground, false), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(mono(accentArrow ? "▸" : "›", 17, accentArrow ? theme.accent : theme.muted, true));

        parent.addView(row, lpMatchWrap());
        parent.addView(hairline(), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
    }

    private void jog(String axis, float delta) {
        int feed = "Z".equals(axis) ? 900 : 3000;
        sstp.sendGcode("G91");
        sstp.sendGcode(String.format(Locale.US, "G0 %s%.2f F%d", axis, delta, feed));
        sstp.sendGcode("G90");
        setAction(String.format(Locale.US, "Jog %s%+.1fmm", axis, delta));
    }

    private LinearLayout.LayoutParams btnQuarter() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = dp(6);
        return lp;
    }

    private LinearLayout.LayoutParams btnQuarterLast() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    private void setAction(String msg) {
        lastAction = msg;
        if (footerStatusView != null) {
            footerStatusView.setText(lastAction + " · " + theme.name + " · :8081");
        }
    }

    private void openFabScreen() {
        menuOpen = false;
        sstp.stop();
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage("com.snapmaker.fabscreen");
            if (i != null) startActivity(i);
        } catch (Exception e) {
            onLog("FabScreen launch err: " + e.getMessage());
        }
    }

    private LinearLayout subtleCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        int fill = theme.blend(theme.background, theme.foreground, 0.045f);
        int stroke = theme.blend(theme.background, theme.accent, 0.35f);
        c.setBackground(box(fill, stroke, 1f, 6));
        c.setPadding(dp(12), dp(10), dp(12), dp(10));
        return c;
    }

    private TextView snapBtn(String label, boolean accentStyle, boolean dangerStyle, View.OnClickListener click) {
        TextView b = mono(label, 12, theme.foreground, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(10), dp(12), dp(10), dp(12));
        int fill;
        int stroke;
        if (dangerStyle) {
            fill = theme.blend(theme.background, theme.urgent, 0.24f);
            stroke = theme.urgent;
        } else if (accentStyle) {
            fill = theme.blend(theme.background, theme.foreground, 0.08f);
            stroke = theme.accent;
        } else {
            fill = theme.blend(theme.background, theme.foreground, 0.045f);
            stroke = theme.blend(theme.background, theme.accent, 0.35f);
        }
        b.setBackground(box(fill, stroke, 1f, 6));
        b.setOnClickListener(click);
        return b;
    }

    private TextView mono(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setTypeface(bold ? OmarchyFonts.bold() : OmarchyFonts.regular());
        return tv;
    }

    private View hairline() {
        View v = new View(this);
        v.setBackgroundColor(theme.blend(theme.background, theme.muted, 0.55f));
        return v;
    }

    private GradientDrawable box(int fill, int stroke, float strokeDp, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    private FrameLayout.LayoutParams lpMatchMatch() {
        return new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
    }

    private LinearLayout.LayoutParams lpMatchWrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams lpTop(int topDp) {
        LinearLayout.LayoutParams lp = lpMatchWrap();
        lp.topMargin = dp(topDp);
        return lp;
    }

    private LinearLayout.LayoutParams btnHalfL() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = dp(5);
        return lp;
    }

    private LinearLayout.LayoutParams btnHalfR() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(5);
        return lp;
    }

    private LinearLayout.LayoutParams btnThird() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = dp(6);
        return lp;
    }

    private LinearLayout.LayoutParams btnThirdLast() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
