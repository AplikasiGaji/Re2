package ch.plum.re2recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Random;

/**
 * The look of Orion Emu for RE2's launcher and in-game menu: black night, amber accent, Inter type and dark glass panes.
 * Colours are Orion's own (ui/Glass.kt); the widgets are plain Views so that the app needs no Compose.
 */
final class Orion {
    static final int NIGHT = 0xFF000000;
    static final int AMBER = 0xFFFFAD66;
    static final int AMBER_LIGHT = 0xFFFFD093;
    static final int AMBER_DEEP = 0xFFFF9747;
    static final int ON_AMBER = 0xFF241204;
    static final int INK = 0xFFF5F5F7;
    static final int INK_SOFT = 0xADEBEBF0;
    static final int INK_FAINT = 0x75EBEBF0;
    static final int DANGER = 0xFFFF7B72;
    static final int CARD = 0xF20A0A0C;
    static final int HAIRLINE = 0x1FFFFFFF;

    private Orion() {}

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    static TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(GlassPainter.inter(c, bold));
        t.setIncludeFontPadding(false);
        return t;
    }

    static GradientDrawable pill(int fill, int stroke, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(c, 1)), stroke);
        return g;
    }

    static void press(View v, int fill, int stroke, float radiusDp) {
        Context c = v.getContext();
        GradientDrawable shape = pill(fill, stroke, radiusDp, c);
        GradientDrawable mask = pill(Color.WHITE, 0, radiusDp, c);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape, mask));
    }

    /** Black, with the faint stars of Orion's night sky behind the screens. */
    static View backdrop(Context c) {
        return new View(c) {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            private float[] xs, ys, rs;
            @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
                Random r = new Random(7);
                int n = 90;
                xs = new float[n]; ys = new float[n]; rs = new float[n];
                for (int i = 0; i < n; i++) {
                    xs[i] = r.nextFloat() * w; ys[i] = r.nextFloat() * h;
                    rs[i] = (0.4f + r.nextFloat() * 1.1f) * getResources().getDisplayMetrics().density;
                }
            }
            @Override protected void onDraw(Canvas canvas) {
                canvas.drawColor(NIGHT);
                p.setShader(new RadialGradient(getWidth() * 0.82f, 0f, Math.max(getWidth(), getHeight()) * 0.75f,
                        new int[]{0x2EFFAD66, 0x00FFAD66}, null, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, getWidth(), getHeight(), p);
                p.setShader(null);
                if (xs == null) return;
                for (int i = 0; i < xs.length; i++) {
                    p.setColor(Color.argb(40 + (i * 37) % 120, 255, 255, 255));
                    canvas.drawCircle(xs[i], ys[i], rs[i], p);
                }
            }
        };
    }

    /** A titled group of rows on a card, as Orion's SettingsGroup. */
    static LinearLayout group(Context c, CharSequence title) {
        LinearLayout g = new LinearLayout(c);
        g.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0x2BFFFFFF, 0x12FFFFFF, 0x1AFFAD66});
        glass.setCornerRadius(dp(c, 22));
        glass.setStroke(Math.max(1, dp(c, 1)), 0x38FFFFFF);
        g.setBackground(glass);
        g.setPadding(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
        if (title != null) {
            TextView t = text(c, title.toString().toUpperCase(), 11, INK_FAINT, true);
            t.setLetterSpacing(0.08f);
            t.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 4));
            g.addView(t);
        }
        return g;
    }

    /** One setting: title, optional detail, a value or a trailing view, tappable when [onClick] is given. */
    static final class Row {
        final LinearLayout view;
        final TextView value;
        Row(LinearLayout v, TextView value) { this.view = v; this.value = value; }
        void set(CharSequence s) { if (value != null) value.setText(s); }
    }

    static Row row(Context c, CharSequence title, CharSequence detail, CharSequence value, View trailing, Runnable onClick) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(c, 14), dp(c, 11), dp(c, 14), dp(c, 11));
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(c, title, 15, INK, false));
        if (detail != null && detail.length() > 0) {
            TextView d = text(c, detail, 12, INK_SOFT, false);
            d.setPadding(0, dp(c, 3), 0, 0);
            col.addView(d);
        }
        r.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView val = null;
        if (value != null) {
            val = text(c, value, 14, AMBER, false);
            val.setGravity(Gravity.END);
            val.setPadding(dp(c, 10), 0, 0, 0);
            r.addView(val);
        }
        if (trailing != null) r.addView(trailing);
        if (onClick != null) {
            press(r, 0, 0, 14);
            r.setOnClickListener(v -> onClick.run());
        }
        return new Row(r, val);
    }

    interface Change<T> { void on(T v); }

    /** Orion's switch: an amber track when on. */
    static final class Toggle extends View {
        private boolean on;
        private Change<Boolean> cb;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        Toggle(Context c, boolean on, Change<Boolean> cb) {
            super(c);
            this.on = on; this.cb = cb;
            setClickable(true);
            setOnClickListener(v -> { this.on = !this.on; invalidate(); if (this.cb != null) this.cb.on(this.on); });
        }
        void setChecked(boolean v) { on = v; invalidate(); }
        boolean isChecked() { return on; }
        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(dp(getContext(), 48), dp(getContext(), 28)); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            p.setColor(on ? AMBER_DEEP : 0x33FFFFFF);
            box.set(0, 0, w, h);
            c.drawRoundRect(box, h / 2, h / 2, p);
            p.setColor(Color.WHITE);
            float r = h / 2 - dp(getContext(), 3);
            c.drawCircle(on ? w - h / 2 : h / 2, h / 2, r, p);
        }
    }

    static Row switchRow(Context c, CharSequence title, CharSequence detail, boolean on, Change<Boolean> cb) {
        Toggle t = new Toggle(c, on, cb);
        Row r = row(c, title, detail, null, t, null);
        press(r.view, 0, 0, 14);
        r.view.setOnClickListener(v -> t.performClick());
        return r;
    }

    /** A pill of choices, one lit, as Orion's Segmented. */
    static LinearLayout segmented(Context c, String[] labels, int selected, Change<Integer> cb) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setBackground(pill(0x40000000, HAIRLINE, 19, c));
        l.setPadding(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        final TextView[] cells = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            TextView t = text(c, labels[i], 13, i == selected ? ON_AMBER : INK, true);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setPadding(dp(c, 6), dp(c, 8), dp(c, 6), dp(c, 8));
            t.setBackground(i == selected ? pill(AMBER, 0, 16, c) : null);
            final int at = i;
            t.setOnClickListener(v -> {
                for (int k = 0; k < cells.length; k++) {
                    cells[k].setBackground(k == at ? pill(AMBER, 0, 16, c) : null);
                    cells[k].setTextColor(k == at ? ON_AMBER : INK);
                }
                if (cb != null) cb.on(at);
            });
            cells[i] = t;
            l.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        return l;
    }

    /** A grid of tiles to pick one from (the colour presets), [perRow] to a row. */
    static LinearLayout tiles(Context c, String[] labels, int selected, int perRow, Change<Integer> cb) {
        LinearLayout all = new LinearLayout(c);
        all.setOrientation(LinearLayout.VERTICAL);
        final TextView[] cells = new TextView[labels.length];
        LinearLayout row = null;
        for (int i = 0; i < labels.length; i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rp.topMargin = dp(c, i == 0 ? 0 : 6);
                all.addView(row, rp);
            }
            TextView t = text(c, labels[i], 13, i == selected ? ON_AMBER : INK, true);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setPadding(dp(c, 4), dp(c, 10), dp(c, 4), dp(c, 10));
            t.setBackground(i == selected ? pill(AMBER, 0, 12, c) : pill(0x14FFFFFF, HAIRLINE, 12, c));
            final int at = i;
            t.setOnClickListener(v -> {
                for (int k = 0; k < cells.length; k++) {
                    cells[k].setBackground(k == at ? pill(AMBER, 0, 12, c) : pill(0x14FFFFFF, HAIRLINE, 12, c));
                    cells[k].setTextColor(k == at ? ON_AMBER : INK);
                }
                if (cb != null) cb.on(at);
            });
            cells[i] = t;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = dp(c, 6);
            row.addView(t, lp);
        }
        // empty cells keep the last row's tiles the same width as the others
        if (row != null) for (int k = row.getChildCount(); k < perRow; k++) {
            View filler = new View(c);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, 1f);
            lp.rightMargin = dp(c, 6);
            row.addView(filler, lp);
        }
        return all;
    }

    /** A labelled slider over 0..steps with an amber thumb. */
    static LinearLayout slider(Context c, CharSequence label, String initialValue, int steps, int at, Change<Integer> cb, Change<Integer> format) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(c, 6), dp(c, 4), dp(c, 6), dp(c, 2));
        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        TextView name = text(c, label, 13, INK_SOFT, false);
        final TextView val = text(c, initialValue, 13, AMBER, true);
        head.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(val);
        l.addView(head);
        SeekBar bar = new SeekBar(c);
        bar.setMax(steps);
        bar.setProgress(at);
        bar.setProgressTintList(ColorStateList.valueOf(AMBER));
        bar.setThumbTintList(ColorStateList.valueOf(AMBER_LIGHT));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(0x33FFFFFF));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (format != null) format.on(v);
                if (user && cb != null) cb.on(v);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        l.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 32)));
        l.setTag(val);
        return l;
    }

    static TextView sliderValue(LinearLayout slider) { return (TextView) slider.getTag(); }

    /** Orion's buttons: amber for the main thing, glass for the rest. */
    /** A TextView that dims itself while disabled. */
    static TextView dimmable(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c) {
            @Override public void setEnabled(boolean e) { super.setEnabled(e); setAlpha(e ? 1f : 0.4f); }
        };
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(GlassPainter.inter(c, bold));
        t.setIncludeFontPadding(false);
        return t;
    }

    static TextView button(Context c, CharSequence label, boolean primary, Runnable onClick) {
        TextView b = dimmable(c, label, 15, primary ? ON_AMBER : INK, true);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setPadding(dp(c, 18), dp(c, 13), dp(c, 18), dp(c, 13));
        if (primary) press(b, AMBER, 0, 24); else press(b, 0x1AFFFFFF, 0x38FFFFFF, 24);
        b.setOnClickListener(v -> { if (b.isEnabled() && onClick != null) onClick.run(); });
        return b;
    }

    static void enable(TextView b, boolean on, boolean primary) {
        b.setEnabled(on);
        b.setAlpha(on ? 1f : 0.4f);
    }

    /** A round glass button with one glyph, for back and close. */
    static TextView round(Context c, String glyph, int sizeDp, Runnable onClick) {
        TextView b = text(c, glyph, 16, INK, true);
        b.setGravity(Gravity.CENTER);
        press(b, 0x73000000, 0x38FFFFFF, sizeDp / 2f);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    static LinearLayout.LayoutParams stack(Context c, int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(c, topDp);
        return p;
    }

    static FrameLayout.LayoutParams frame(int w, int h, int gravity) {
        return new FrameLayout.LayoutParams(w, h, gravity);
    }

    static Typeface face(Context c, boolean bold) { return GlassPainter.inter(c, bold); }

}
