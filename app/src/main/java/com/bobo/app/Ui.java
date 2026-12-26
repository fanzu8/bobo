package com.bobo.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

final class Ui {

    private Ui() {
    }

    static final int BG_TOP = 0xFF0C1521;
    static final int BG_BOTTOM = 0xFF070C13;
    static final int SURFACE = 0xFF111B29;
    static final int SURFACE_2 = 0xFF1A283A;
    static final int SURFACE_3 = 0xFF24364C;
    static final int STROKE = 0xFF213149;

    static final int TEXT = 0xFFF2F6FB;
    static final int MUTED = 0xFF93A3B8;
    static final int DIM = 0xFF63758C;

    static final int TX = 0xFF2DD4BF;
    static final int TX_DARK = 0xFF042A27;
    static final int TX_SOFT = 0xFF103B3A;
    static final int TX_PRESSED = 0xFF25B8A6;

    static final int RX = 0xFFFFB454;
    static final int RX_DARK = 0xFF2B1B02;
    static final int RX_SOFT = 0xFF3C2D12;
    static final int RX_PRESSED = 0xFFE89F3E;

    static final int DANGER = 0xFFFF6B6B;
    static final int DANGER_SOFT = 0xFF3A1D24;
    static final int GOOD = 0xFF4ADE80;
    static final int DELTA_COLOR = 0xFFFF4D4F;
    static final int BASELINE_COLOR = 0xFF94A3B8;
    static final int GOOD_SOFT = 0xFF123222;
    static final int STOP_BG = 0xFF2A1C21;
    static final int STOP_PRESSED = 0xFF3A242C;
    static final int STOP_TEXT = 0xFFFF8A8A;

    static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    static float sp(Context c, float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value,
                c.getResources().getDisplayMetrics());
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    static GradientDrawable rounded(Context c, int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    static GradientDrawable roundedStroke(Context c, int color, float radiusDp,
                                          int strokeColor, float strokeDp) {
        GradientDrawable d = rounded(c, color, radiusDp);
        d.setStroke(dp(c, strokeDp), strokeColor);
        return d;
    }

    static GradientDrawable gradient(Context c, int startColor, int endColor, float radiusDp) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{startColor, endColor});
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    static StateListDrawable gradientSelector(Context c, int startColor, int endColor,
                                              int startPressed, int endPressed, float radiusDp) {
        StateListDrawable d = new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_pressed},
                gradient(c, startPressed, endPressed, radiusDp));
        d.addState(new int[]{}, gradient(c, startColor, endColor, radiusDp));
        return d;
    }

    static StateListDrawable selector(Context c, int normal, int pressed, float radiusDp) {
        return selector(c, normal, pressed, radiusDp, 0, 0f);
    }

    static StateListDrawable selector(Context c, int normal, int pressed, float radiusDp,
                                      int strokeColor, float strokeDp) {
        StateListDrawable d = new StateListDrawable();
        GradientDrawable p = strokeColor != 0
                ? roundedStroke(c, pressed, radiusDp, strokeColor, strokeDp)
                : rounded(c, pressed, radiusDp);
        GradientDrawable n = strokeColor != 0
                ? roundedStroke(c, normal, radiusDp, strokeColor, strokeDp)
                : rounded(c, normal, radiusDp);
        d.addState(new int[]{android.R.attr.state_pressed}, p);
        d.addState(new int[]{}, n);
        return d;
    }

    static TextView textView(Context c, CharSequence text, float sizeSp, int color, boolean medium) {
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tv.setTextColor(color);
        tv.setIncludeFontPadding(false);
        if (medium) {
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        return tv;
    }

    static TextView lightText(Context c, CharSequence text, float sizeSp, int color) {
        TextView tv = textView(c, text, sizeSp, color, false);
        tv.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        return tv;
    }

    static LinearLayout.LayoutParams lp(int width, int height) {
        return new LinearLayout.LayoutParams(width, height);
    }

    static LinearLayout.LayoutParams lp(int width, int height, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width, height);
        p.setMargins(left, top, right, bottom);
        return p;
    }

    static LinearLayout.LayoutParams lpWeight(float weight, int height) {
        return new LinearLayout.LayoutParams(0, height, weight);
    }

    static LinearLayout.LayoutParams lpWeight(float weight, int height, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, height, weight);
        p.setMargins(left, top, right, bottom);
        return p;
    }

    static View space(Context c, int heightDp) {
        View v = new View(c);
        v.setLayoutParams(lp(1, dp(c, heightDp)));
        return v;
    }

    static void tintSeekBar(SeekBar sb, int accent, int trackColor) {
        sb.setSplitTrack(false);
        sb.setProgressTintList(ColorStateList.valueOf(accent));
        sb.setThumbTintList(ColorStateList.valueOf(accent));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(trackColor));
    }

    static TextView center(TextView tv) {
        tv.setGravity(Gravity.CENTER);
        return tv;
    }
}
