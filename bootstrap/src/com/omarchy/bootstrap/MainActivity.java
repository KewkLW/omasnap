package com.omarchy.bootstrap;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStreamReader;

public class MainActivity extends Activity {
    // Active Omarchy colors.toml palette
    private static final int BG       = Color.parseColor("#05182e");
    private static final int SURFACE  = Color.parseColor("#031222");
    private static final int FG       = Color.parseColor("#f6dcac");
    private static final int ACCENT   = Color.parseColor("#faa968");
    private static final int MUTED    = Color.parseColor("#2a6b78");
    private static final int GREEN    = Color.parseColor("#028391");
    private static final int RED      = Color.parseColor("#f85525");

    private TextView statusBadge;
    private TextView logView;
    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // Top Omarchy Bar
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(SURFACE);
        bar.setPadding(dp(18), dp(14), dp(18), dp(14));
        bar.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = monoText("⊞  OMARCHY // BOOTSTRAP", 16, ACCENT, true);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bar.addView(title, titleLp);

        statusBadge = monoText("INIT...", 13, FG, true);
        bar.addView(statusBadge);
        root.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Hairline divider
        View div = new View(this);
        div.setBackgroundColor(MUTED);
        root.addView(div, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        // Content container
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(16), dp(18), dp(16));

        // Log card
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(cardBg(SURFACE, ACCENT, 1.5f));
        scroll.setPadding(dp(14), dp(12), dp(14), dp(12));
        logView = monoText("Enabling Wi-Fi ADB via /system/xbin/su...\n", 13, FG, false);
        scroll.addView(logView);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.bottomMargin = dp(14);
        body.addView(scroll, scrollLp);

        // Action buttons row
        body.addView(makeButton("RE-ENABLE WI-FI ADB (5555)", GREEN, FG, v -> enableWifiAdb()), btnLp());
        body.addView(makeButton("OPEN STOCK FABSCREEN", SURFACE, ACCENT, v -> openFabScreen()), btnLp());
        body.addView(makeButton("ANDROID SETTINGS", SURFACE, FG, v -> {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Exception e) {
                appendLog("Settings error: " + e.getMessage());
            }
        }), btnLp());

        root.addView(body, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom strip
        TextView footer = monoText("SM2-A350 · ZERO-BRICK SIDE-BY-SIDE · /system UNTOUCHED", 11, MUTED, false);
        footer.setPadding(dp(18), dp(8), dp(18), dp(10));
        root.addView(footer);

        setContentView(root);
        enableWifiAdb();
    }

    private void enableWifiAdb() {
        setBadge("RUNNING SU...", ACCENT);
        new Thread(() -> {
            String cmd =
                "setprop service.adb.tcp.port 5555\n" +
                "stop adbd\n" +
                "start adbd\n" +
                "echo '--- ID ---'\n" +
                "id\n" +
                "echo '--- ADB PORT ---'\n" +
                "getprop service.adb.tcp.port\n" +
                "echo '--- IP ---'\n" +
                "ip addr show wlan0 | grep 'inet '\n" +
                "echo '--- DEVICES ---'\n" +
                "ls -l /dev/ttyHSL1 /dev/uinput 2>&1\n";
            String out = runSu(cmd);
            boolean ok = out.contains("5555") && out.contains("uid=0");
            ui.post(() -> {
                logView.setText(out);
                if (ok) {
                    setBadge("ADB READY :5555", GREEN);
                } else {
                    setBadge("CHECK LOG", RED);
                }
            });
        }).start();
    }

    private String runSu(String script) {
        StringBuilder sb = new StringBuilder();
        try {
            Process p = Runtime.getRuntime().exec("/system/xbin/su");
            DataOutputStream os = new DataOutputStream(p.getOutputStream());
            os.writeBytes(script);
            os.writeBytes("\nexit\n");
            os.flush();
            os.close();
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            BufferedReader er = new BufferedReader(new InputStreamReader(p.getErrorStream()));
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            while ((line = er.readLine()) != null) sb.append("[err] ").append(line).append('\n');
            int code = p.waitFor();
            sb.append("\nexit=").append(code).append('\n');
        } catch (Exception e) {
            sb.append("EXCEPTION: ").append(e.toString()).append('\n');
        }
        return sb.toString();
    }

    private void openFabScreen() {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage("com.snapmaker.fabscreen");
            if (i != null) {
                startActivity(i);
            } else {
                appendLog("com.snapmaker.fabscreen launch intent not found.");
            }
        } catch (Exception e) {
            appendLog("Launch error: " + e.getMessage());
        }
    }

    private void setBadge(String text, int color) {
        statusBadge.setText(text);
        statusBadge.setTextColor(color);
    }

    private void appendLog(String msg) {
        logView.append("\n" + msg);
    }

    private TextView monoText(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        return tv;
    }

    private Button makeButton(String label, int fill, int textColor, View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        b.setBackground(cardBg(fill, fill == GREEN ? GREEN : MUTED, 1.5f));
        b.setPadding(dp(16), dp(14), dp(16), dp(14));
        b.setOnClickListener(onClick);
        return b;
    }

    private LinearLayout.LayoutParams btnLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        return lp;
    }

    private GradientDrawable cardBg(int fill, int stroke, float strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(8));
        d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }
}
