package com.omarchy.omasnap;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

import org.json.JSONObject;

public class ThemeStore {
    public int background;
    public int surface;
    public int foreground;
    public int accent;
    public int muted;
    public int selection;
    public int urgent;
    public int green;
    public String name;

    private static final String PREFS = "omasnap_theme";

    public static ThemeStore load(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        ThemeStore t = new ThemeStore();
        t.name       = p.getString("name", "retro-82");
        t.background = parse(p.getString("background", "#05182e"), 0xFF05182E);
        t.surface    = parse(p.getString("surface", "#031222"), 0xFF031222);
        t.foreground = parse(p.getString("foreground", "#f6dcac"), 0xFFF6DCAC);
        t.accent     = parse(p.getString("accent", "#faa968"), 0xFFFAA968);
        t.muted      = parse(p.getString("muted", "#2a6b78"), 0xFF2A6B78);
        t.selection  = parse(p.getString("selection", "#134e5a"), 0xFF134E5A);
        t.urgent     = parse(p.getString("red", "#f85525"), 0xFFF85525);
        t.green      = parse(p.getString("green", "#028391"), 0xFF028391);
        return t;
    }

    public static ThemeStore saveFromJson(Context ctx, String jsonStr) throws Exception {
        JSONObject j = new JSONObject(jsonStr);
        SharedPreferences.Editor e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        String[] keys = {"name", "background", "surface", "foreground", "accent", "muted", "selection", "red", "green"};
        for (String k : keys) {
            if (j.has(k)) e.putString(k, j.getString(k));
        }
        e.apply();
        return load(ctx);
    }

    public int alphaColor(int color, float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color));
    }

    public int blend(int base, int over, float ratio) {
        int r = Math.round(Color.red(base) * (1f - ratio) + Color.red(over) * ratio);
        int g = Math.round(Color.green(base) * (1f - ratio) + Color.green(over) * ratio);
        int b = Math.round(Color.blue(base) * (1f - ratio) + Color.blue(over) * ratio);
        return Color.rgb(r, g, b);
    }

    public static java.util.List<ThemeStore> loadBundled(Context ctx) {
        java.util.List<ThemeStore> list = new java.util.ArrayList<>();
        try {
            java.io.InputStream is = ctx.getAssets().open("themes.json");
            byte[] buf = new byte[is.available()];
            int n = is.read(buf);
            is.close();
            org.json.JSONArray arr = new org.json.JSONArray(new String(buf, 0, n, "UTF-8"));
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject j = arr.getJSONObject(i);
                ThemeStore t = new ThemeStore();
                t.name       = j.optString("name", "omarchy");
                t.background = parse(j.optString("background", "#05182e"), 0xFF05182E);
                t.surface    = parse(j.optString("surface", "#031222"), 0xFF031222);
                t.foreground = parse(j.optString("foreground", "#f6dcac"), 0xFFF6DCAC);
                t.accent     = parse(j.optString("accent", "#faa968"), 0xFFFAA968);
                t.muted      = parse(j.optString("muted", "#2a6b78"), 0xFF2A6B78);
                t.selection  = parse(j.optString("selection", "#134e5a"), 0xFF134E5A);
                t.urgent     = parse(j.optString("red", "#f85525"), 0xFFF85525);
                t.green      = parse(j.optString("green", "#028391"), 0xFF028391);
                list.add(t);
            }
        } catch (Exception ignored) {}
        return list;
    }

    public static void saveTheme(Context ctx, ThemeStore t) {
        SharedPreferences.Editor e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        e.putString("name", t.name);
        e.putString("background", toHex(t.background));
        e.putString("surface", toHex(t.surface));
        e.putString("foreground", toHex(t.foreground));
        e.putString("accent", toHex(t.accent));
        e.putString("muted", toHex(t.muted));
        e.putString("selection", toHex(t.selection));
        e.putString("red", toHex(t.urgent));
        e.putString("green", toHex(t.green));
        e.apply();
    }

    private static String toHex(int c) {
        return String.format("#%06x", c & 0xFFFFFF);
    }

    private static int parse(String hex, int fallback) {
        try { return Color.parseColor(hex); } catch (Exception e) { return fallback; }
    }
}
