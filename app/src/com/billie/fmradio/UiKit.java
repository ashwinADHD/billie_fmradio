package com.billie.fmradio;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Android 17 / Material 3 Expressive design system with live Monet dynamic color
 * (android.R.color.system_*), tonal surface hierarchy, full-capsule pills, and ripples.
 */
final class UiKit {
    final int bg;
    final int surface;
    final int surfaceHigh;
    final int surfaceHighest;
    final int accent;
    final int onAccent;
    final int accentContainer;
    final int onAccentContainer;
    final int green;
    final int onGreen;
    final int greenContainer;
    final int red;
    final int redContainer;
    final int text;
    final int muted;
    final int ripple;

    private final Context ctx;
    private final float density;

    UiKit(Context ctx) {
        this.ctx = ctx;
        this.density = ctx.getResources().getDisplayMetrics().density;

        if (Build.VERSION.SDK_INT >= 31) {
            bg                = sysColor(ctx, android.R.color.system_neutral1_900, 0xFF0E1116);
            surface           = sysColor(ctx, android.R.color.system_neutral1_800, 0xFF171B22);
            surfaceHigh       = sysColor(ctx, android.R.color.system_neutral2_800, 0xFF1E232C);
            surfaceHighest    = sysColor(ctx, android.R.color.system_neutral2_700, 0xFF2A303C);
            accent            = sysColor(ctx, android.R.color.system_accent1_200, 0xFF7CD4FD);
            onAccent          = sysColor(ctx, android.R.color.system_accent1_800, 0xFF003547);
            accentContainer   = sysColor(ctx, android.R.color.system_accent1_700, 0xFF004D66);
            onAccentContainer = sysColor(ctx, android.R.color.system_accent1_100, 0xFFC4E7FF);
            text              = sysColor(ctx, android.R.color.system_neutral1_50,  0xFFEFF3F8);
            muted             = sysColor(ctx, android.R.color.system_neutral2_300, 0xFFA4AFBF);
        } else {
            bg                = 0xFF0E1116;
            surface           = 0xFF171B22;
            surfaceHigh       = 0xFF1E232C;
            surfaceHighest    = 0xFF2A303C;
            accent            = 0xFF7CD4FD;
            onAccent          = 0xFF003547;
            accentContainer   = 0xFF004D66;
            onAccentContainer = 0xFFC4E7FF;
            text              = 0xFFEFF3F8;
            muted             = 0xFFA4AFBF;
        }
        green          = 0xFF5EE08D;
        onGreen        = 0xFF00391B;
        greenContainer = 0xFF0D3B23;
        red            = 0xFFFF897D;
        redContainer   = 0xFF4F1D1B;
        ripple         = Color.argb(46, Color.red(text), Color.green(text), Color.blue(text));
    }

    private static int sysColor(Context c, int resId, int fallback) {
        try { return c.getColor(resId); } catch (Exception e) { return fallback; }
    }

    int dp(int v) { return Math.round(v * density); }

    GradientDrawable rounded(int fill, int strokeColor, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) gd.setStroke(dp(1), strokeColor);
        return gd;
    }

    Drawable interactiveRounded(int fill, int strokeColor, int radiusDp) {
        GradientDrawable content = rounded(fill, strokeColor, radiusDp);
        GradientDrawable mask = rounded(0xFFFFFFFF, 0, radiusDp);
        return new RippleDrawable(ColorStateList.valueOf(ripple), content, mask);
    }

    Drawable capsule(int fill, int strokeColor, boolean clickable) {
        return clickable ? interactiveRounded(fill, strokeColor, 999) : rounded(fill, strokeColor, 999);
    }

    TextView label(String str, int color, float sizeSp, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(str);
        tv.setTextColor(color);
        tv.setTextSize(sizeSp);
        if (bold) tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return tv;
    }

    TextView pill(String str, int bgColor, int textColor, int padH, int padV) {
        TextView tv = label(str, textColor, 13, true);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(capsule(bgColor, 0, true));
        if (padH > 0 || padV > 0) tv.setPadding(dp(padH), dp(padV), dp(padH), dp(padV));
        return tv;
    }

    TextView staticChip(String str, int bgColor, int textColor, int padH, int padV) {
        TextView tv = label(str, textColor, 11, true);
        tv.setGravity(Gravity.CENTER);
        tv.setLetterSpacing(0.06f);
        tv.setBackground(capsule(bgColor, 0, false));
        tv.setPadding(dp(padH), dp(padV), dp(padH), dp(padV));
        return tv;
    }

    TextView circleBtn(String str, int sizeDp) {
        TextView tv = label(str, onAccentContainer, 28, false);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(interactiveRounded(surfaceHighest, 0, sizeDp / 2));
        tv.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return tv;
    }

    LinearLayout row(int bottomPadDp) {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        if (bottomPadDp > 0) l.setPadding(0, 0, 0, dp(bottomPadDp));
        return l;
    }

    LinearLayout card(int padH, int padV, int radiusDp, int bottomMarginDp) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(surface, 0, radiusDp));
        card.setPadding(dp(padH), dp(padV), dp(padH), dp(padV));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(bottomMarginDp);
        card.setLayoutParams(lp);
        return card;
    }

    LinearLayout sectionCard(String heading, View rightView) {
        LinearLayout c = card(16, 16, 26, 14);
        LinearLayout h = row(12);
        TextView t = label(heading, text, 16, true);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        h.addView(t);
        if (rightView != null) h.addView(rightView);
        c.addView(h);
        return c;
    }

    LinearLayout.LayoutParams wrapWithRightMargin(int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(rightDp);
        return lp;
    }

    LinearLayout dialogInputBox(EditText et, String hint, String initialText) {
        et.setHint(hint);
        et.setText(initialText);
        et.setSelection(et.getText().length());
        et.setTextColor(text);
        et.setHintTextColor(muted);
        LinearLayout box = new LinearLayout(ctx);
        box.setPadding(dp(22), dp(12), dp(22), 0);
        box.addView(et, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return box;
    }

    /** Expressive 1–5 signal bar indicator for live RF quality. */
    LinearLayout signalBars(int dbm) {
        int bars = 0;
        if (dbm > -128) {
            if (dbm >= -84) bars = 5;
            else if (dbm >= -90) bars = 4;
            else if (dbm >= -96) bars = 3;
            else if (dbm >= -102) bars = 2;
            else bars = 1;
        }
        LinearLayout wrap = new LinearLayout(ctx);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.BOTTOM);
        wrap.setPadding(0, 0, dp(8), 0);
        for (int i = 1; i <= 5; i++) {
            View bar = new View(ctx);
            bar.setBackground(rounded(i <= bars ? accent : surfaceHighest, 0, 2));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(3), dp(4 + i * 2));
            lp.rightMargin = dp(2);
            bar.setLayoutParams(lp);
            wrap.addView(bar);
        }
        return wrap;
    }

    LinearLayout stationRow(
            String title,
            String subtitle,
            int subtitleColor,
            boolean highlighted,
            boolean dangerHighlight,
            boolean showCheckbox,
            boolean checked,
            CheckBox.OnCheckedChangeListener onCheck,
            View... trailingActions) {
        LinearLayout r = new LinearLayout(ctx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        int fill = dangerHighlight ? redContainer : (highlighted ? accentContainer : surfaceHigh);
        int stroke = dangerHighlight ? red : 0;
        r.setBackground(interactiveRounded(fill, stroke, 20));
        r.setPadding(dp(14), dp(12), dp(10), dp(12));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(8);
        r.setLayoutParams(rlp);

        if (showCheckbox) {
            CheckBox cb = new CheckBox(ctx);
            cb.setChecked(checked);
            cb.setButtonTintList(ColorStateList.valueOf(dangerHighlight ? red : accent));
            cb.setOnCheckedChangeListener(onCheck);
            r.addView(cb);
        }

        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(label(title, highlighted && !dangerHighlight ? onAccentContainer : text, 16, true));
        if (subtitle != null && !subtitle.isEmpty()) {
            col.addView(label(subtitle, subtitleColor, 12, false));
        }
        r.addView(col);

        for (int i = 0; i < trailingActions.length; i++) {
            View a = trailingActions[i];
            if (i < trailingActions.length - 1) a.setLayoutParams(wrapWithRightMargin(6));
            r.addView(a);
        }
        return r;
    }

    static String fmtFreq(int khz) {
        return String.format(java.util.Locale.US, "%.1f", khz / 1000.0);
    }
}
