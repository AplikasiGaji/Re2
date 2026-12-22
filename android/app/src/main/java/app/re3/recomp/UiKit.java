package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Styling helpers for the launcher: OLED black, frosted "glass" surfaces, warm orange accent.
 * Everything returned is a stock android.widget view (Button, Switch, TextView, LinearLayout).
 */
final class UiKit {
    static final int BG = 0xFF000000, SHEET = 0xFF141417;
    static final int GLASS = 0x17FFFFFF, GLASS_HI = 0x26FFFFFF, STROKE = 0x24FFFFFF, DIVIDER = 0x14FFFFFF;
    static final int ACCENT = 0xFFF59E0B, ACCENT_LIGHT = 0xFFFFB866, ON_ACCENT = 0xFF1B1209;
    static final int TEXT = 0xFFF5F5F7, MUTED = 0xFF9C9CA6, OK = 0xFF5BD68A, DANGER = 0xFFFF6B6B;

    private final Context ctx;
    private final float density;
    UiKit(Context c) { ctx = c; density = c.getResources().getDisplayMetrics().density; }

    int dp(int v) { return Math.round(v * density); }

    // ---- surfaces ----------------------------------------------------------------------------
    GradientDrawable fill(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    GradientDrawable glass(int radiusDp) {
        GradientDrawable g = fill(GLASS, radiusDp);
        g.setStroke(Math.max(1, dp(1)), STROKE);
        return g;
    }

    Drawable ripple(Drawable content, int radiusDp) {
        GradientDrawable mask = fill(Color.WHITE, radiusDp);
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, mask);
    }

    View roundClip(View v, int radiusDp) {
        final int r = dp(radiusDp);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) { o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r); }
        });
        v.setClipToOutline(true);
        return v;
    }

    // ---- text --------------------------------------------------------------------------------
    TextView text(CharSequence s, int sp, int color, boolean bold) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        return t;
    }

    TextView chip(CharSequence s) {
        TextView t = text(s, 12, TEXT, false);
        t.setPadding(dp(11), dp(6), dp(11), dp(6));
        GradientDrawable g = fill(0x14FFFFFF, 20);
        g.setStroke(Math.max(1, dp(1)), 0x33FFFFFF);
        t.setBackground(g);
        return t;
    }

    TextView sectionLabel(CharSequence s) {
        TextView t = text(s.toString().toUpperCase(java.util.Locale.ROOT), 12, MUTED, true);
        t.setLetterSpacing(0.12f);
        t.setPadding(dp(6), dp(22), dp(6), dp(8));
        return t;
    }

    // ---- buttons (all real android.widget.Button) ---------------------------------------------
    private Button baseButton(CharSequence text) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setMinHeight(0); b.setMinimumHeight(0); b.setMinWidth(0); b.setMinimumWidth(0);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        return b;
    }

    /** Peach-to-orange pill, dark label. */
    Button primaryButton(CharSequence text) {
        Button b = baseButton(text);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[] { ACCENT_LIGHT, ACCENT });
        g.setCornerRadius(dp(40));
        b.setBackground(ripple(g, 40));
        b.setTextColor(ON_ACCENT);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        b.setPadding(dp(22), dp(16), dp(22), dp(16));
        return b;
    }

    /** Frosted pill with light label. */
    Button glassButton(CharSequence text) {
        Button b = baseButton(text);
        b.setBackground(ripple(glass(40), 40));
        b.setTextColor(TEXT);
        b.setPadding(dp(18), dp(13), dp(18), dp(13));
        return b;
    }

    Button textButton(CharSequence text, int color) {
        Button b = baseButton(text);
        b.setBackground(ripple(fill(0x00000000, 40), 40));
        b.setTextColor(color);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        return b;
    }

    Button iconButton(Glyph.Type type, CharSequence description) {
        Button b = baseButton("");
        b.setContentDescription(description);
        b.setBackground(ripple(glass(40), 40));
        b.setCompoundDrawablesRelativeWithIntrinsicBounds(icon(type, TEXT, 22), null, null, null);
        b.setPadding(dp(13), dp(13), dp(13), dp(13));
        b.setCompoundDrawablePadding(0);
        return b;
    }

    // ---- icons -------------------------------------------------------------------------------
    Drawable icon(Glyph.Type t, int color, int sizeDp) {
        Glyph g = new Glyph(t, color);
        g.setBounds(0, 0, dp(sizeDp), dp(sizeDp));
        return g;
    }

    View iconTile(Glyph.Type t, int tileDp) {
        ImageView v = new ImageView(ctx);
        v.setImageDrawable(new Glyph(t, TEXT));
        int pad = dp(tileDp / 4);
        v.setPadding(pad, pad, pad, pad);
        v.setBackground(fill(0x1FFFFFFF, 14));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(tileDp), dp(tileDp)));
        return v;
    }

    // ---- containers --------------------------------------------------------------------------
    LinearLayout group() {
        LinearLayout g = new LinearLayout(ctx);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setBackground(glass(24));
        roundClip(g, 24);
        return g;
    }

    View divider() {
        View v = new View(ctx);
        v.setBackgroundColor(DIVIDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
        lp.leftMargin = dp(70);
        v.setLayoutParams(lp);
        return v;
    }

    /** Settings-style list row: icon tile, title + optional subtitle, optional value, optional chevron. */
    LinearLayout row(Glyph.Type icon, CharSequence title, CharSequence subtitle, CharSequence value, boolean chevron, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(ctx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(12), dp(14), dp(12));
        r.addView(iconTile(icon, 40));
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 16, TEXT, false);
        col.addView(t);
        if (subtitle != null && subtitle.length() > 0) {
            TextView s = text(subtitle, 12, MUTED, false);
            s.setPadding(0, dp(3), 0, 0);
            col.addView(s);
        }
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1f);
        cl.leftMargin = dp(14);
        r.addView(col, cl);
        if (value != null && value.length() > 0) {
            TextView v = text(value, 14, MUTED, false);
            v.setGravity(Gravity.END);
            v.setMaxWidth(dp(150));
            v.setMaxLines(2);
            v.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams vl = new LinearLayout.LayoutParams(-2, -2);
            vl.leftMargin = dp(8);
            r.addView(v, vl);
        }
        if (chevron) {
            ImageView c = new ImageView(ctx);
            c.setImageDrawable(new Glyph(Glyph.Type.CHEVRON, MUTED));
            LinearLayout.LayoutParams chl = new LinearLayout.LayoutParams(dp(18), dp(18));
            chl.leftMargin = dp(6);
            r.addView(c, chl);
        }
        if (click != null) {
            r.setClickable(true);
            r.setFocusable(true);
            r.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), null, new ColorDrawable(Color.WHITE)));
            r.setOnClickListener(click);
        }
        return r;
    }

    LinearLayout switchRow(Glyph.Type icon, CharSequence title, CharSequence subtitle, boolean checked, CompoundButton.OnCheckedChangeListener l) {
        LinearLayout r = row(icon, title, subtitle, null, false, null);
        Switch sw = new Switch(ctx);
        sw.setChecked(checked);
        sw.setThumbTintList(new ColorStateList(new int[][] { { android.R.attr.state_checked }, {} }, new int[] { ACCENT_LIGHT, 0xFFBDBDC6 }));
        sw.setTrackTintList(new ColorStateList(new int[][] { { android.R.attr.state_checked }, {} }, new int[] { 0x88F59E0B, 0x44FFFFFF }));
        sw.setOnCheckedChangeListener(l);
        r.addView(sw);
        r.setClickable(true);
        r.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF), null, new ColorDrawable(Color.WHITE)));
        r.setOnClickListener(v -> sw.toggle());
        return r;
    }

    LinearLayout.LayoutParams lp(int w, int h, float weight, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }

    // ---- imagery -----------------------------------------------------------------------------
    /** Cheap, allocation-light blur (repeated down/up-scaling) used for the soft hero backdrops. */
    static Bitmap blur(Bitmap src, int outW, int outH, int dim) {
        Bitmap small = Bitmap.createScaledBitmap(src, Math.max(8, outW / 28), Math.max(8, outH / 28), true);
        Bitmap mid = Bitmap.createScaledBitmap(small, Math.max(16, outW / 8), Math.max(16, outH / 8), true);
        Bitmap big = Bitmap.createScaledBitmap(mid, outW, outH, true);
        Canvas c = new Canvas(big);
        Paint p = new Paint();
        p.setColor(Color.argb(dim, 0, 0, 0));
        c.drawRect(0, 0, outW, outH, p);
        return big;
    }

    static ViewGroup.LayoutParams match() { return new ViewGroup.LayoutParams(-1, -1); }
}
