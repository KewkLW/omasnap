package com.omarchy.omasnap;

import android.content.Context;
import android.graphics.Typeface;

public class OmarchyFonts {
    private static Typeface regular;
    private static Typeface bold;

    public static void init(Context ctx) {
        if (regular == null) {
            try {
                regular = Typeface.createFromAsset(ctx.getAssets(), "fonts/JetBrainsMonoNF-Regular.ttf");
            } catch (Exception e) {
                regular = Typeface.MONOSPACE;
            }
        }
        if (bold == null) {
            try {
                bold = Typeface.createFromAsset(ctx.getAssets(), "fonts/JetBrainsMonoNF-Bold.ttf");
            } catch (Exception e) {
                bold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
            }
        }
    }

    public static Typeface regular() { return regular != null ? regular : Typeface.MONOSPACE; }
    public static Typeface bold() { return bold != null ? bold : Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); }
}
