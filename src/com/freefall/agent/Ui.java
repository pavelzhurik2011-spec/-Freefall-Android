package com.freefall.agent;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.TextView;

public class Ui {
    public static final int BG = 0xFF0D0E11;
    public static final int CARD = 0xFF17191E;
    public static final int CARD2 = 0xFF22252C;
    public static final int TEXT = 0xFFECEDEF;
    public static final int SUB = 0xFF8B909A;
    public static final int ACCENT = 0xFF4F7DFF;
    public static final int ACTION = 0xFF9DB4FF;
    public static final int RED = 0xFFFF5A5F;
    public static final int GREEN = 0xFF3DD68C;
    public static final int AMBER = 0xFFFFC24B;
    public static final int LINE = 0xFF2A2D35;

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    public static GradientDrawable roundStroke(int color, int strokeColor, int strokePx, float radiusPx) {
        GradientDrawable g = round(color, radiusPx);
        g.setStroke(strokePx, strokeColor);
        return g;
    }

    public static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    public static TextView bold(Context c, String s, float sp, int color) {
        TextView t = text(c, s, sp, color);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    public static TextView button(Context c, String s, int bg, int fg) {
        TextView t = text(c, s, 14, fg);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 14), dp(c, 9), dp(c, 14), dp(c, 9));
        t.setBackground(round(bg, dp(c, 20)));
        t.setClickable(true);
        t.setFocusable(true);
        return t;
    }

    /** Like cut() but keeps line breaks. */
    public static String cut2(String s, int n) {
        if (s == null) return "";
        return s.length() > n ? s.substring(0, n) + "…" : s;
    }

    public static String cut(String s, int n) {
        if (s == null) return "";
        s = s.replace('\n', ' ').trim();
        return s.length() > n ? s.substring(0, n) + "…" : s;
    }
}
