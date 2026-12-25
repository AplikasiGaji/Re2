package ch.plum.re2recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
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


/**
 * The widgets of the launcher and the in-game menu: flat rounded cards in one of several themes with a chosen accent.
 * Plain Views, so that the app needs no Compose.
 */
final class Orion {
    /* The palette, set by theme() before a screen is built. The names are from the first (amber) look. */
    static int NIGHT = 0xFF101216;          // page
    static int CARD = 0xFF191C22;           // surface
    static int SURFACE_HI = 0xFF242830;
    static int HAIRLINE = 0xFF2D323C;
    static int INK = 0xFFF3F5F8;
    static int INK_SOFT = 0xFFA7AFBD;
    static int INK_FAINT = 0xFF7F8796;
    static int AMBER = 0xFF9A8CFF;          // accent
    static int AMBER_LIGHT = 0xFF9A8CFF;
    static int AMBER_DEEP = 0xFF9A8CFF;
    static int ACCENT_SOFT = 0xFF35324F;
    static int ON_AMBER = 0xFF101116;
    static int DANGER = 0xFFFF7482;
    static int OK = 0xFF4FD59A;
    static int WARN = 0xFFFFBE5C;

    static void theme(Context c) {
        boolean light = Look.light(c);
        int base = Look.prefs(c).getInt(Look.PREF_THEME, 0);
        if (light) {
            NIGHT = 0xFFF3F4F7; CARD = 0xFFFFFFFF; SURFACE_HI = 0xFFE7E9EE; HAIRLINE = 0xFFDADDE4;
            INK = 0xFF14161B; INK_SOFT = 0xFF565E6C; INK_FAINT = 0xFF6F7785;
            OK = 0xFF0B7A4B; WARN = 0xFF8D5A00; DANGER = 0xFFC22338;
        } else {
            boolean black = base == 1;
            NIGHT = black ? 0xFF000000 : 0xFF101216; CARD = black ? 0xFF101114 : 0xFF191C22;
            SURFACE_HI = black ? 0xFF1C1E23 : 0xFF242830; HAIRLINE = black ? 0xFF26292F : 0xFF2D323C;
            INK = 0xFFF3F5F8; INK_SOFT = 0xFFA7AFBD; INK_FAINT = 0xFF7F8796;
            OK = 0xFF4FD59A; WARN = 0xFFFFBE5C; DANGER = 0xFFFF7482;
        }
        AMBER = AMBER_DEEP = AMBER_LIGHT = Look.accent(c, Look.prefs(c).getInt(Look.PREF_ACCENT, 0), light);
        ACCENT_SOFT = mix(AMBER, CARD, light ? 0.16f : 0.22f);
        ON_AMBER = (Color.red(AMBER) * 299 + Color.green(AMBER) * 587 + Color.blue(AMBER) * 114) / 1000 > 140
                ? 0xFF101116 : 0xFFFFFFFF;
    }

    static int mix(int top, int under, float k) {
        return Color.rgb(Math.round(Color.red(top) * k + Color.red(under) * (1 - k)),
                Math.round(Color.green(top) * k + Color.green(under) * (1 - k)),
                Math.round(Color.blue(top) * k + Color.blue(under) * (1 - k)));
    }

    private Orion() {}

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    static TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(face(c, bold));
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

    /** The smooth press-and-bounce of the glass controls; clicks and focus keep working as before. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    static void bounce(View v) {
        v.setOnTouchListener((view, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN && view.isEnabled())
                view.animate().scaleX(0.93f).scaleY(0.93f).setDuration(90).setInterpolator(null).start();
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL)
                GamepadFocus.scale(view, view.isFocused() ? 1.05f : 1f);
            return false;
        });
    }

    static void press(View v, int fill, int stroke, float radiusDp) {
        bounce(v);
        Context c = v.getContext();
        GradientDrawable shape = pill(fill, stroke, radiusDp, c);
        GradientDrawable mask = pill(Color.WHITE, 0, radiusDp, c);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf((INK & 0x00FFFFFF) | 0x26000000), shape, mask));
    }

    /** A translucent pane with a light rim, readable in the light and the dark themes. */
    static android.graphics.drawable.Drawable glass(Context c, float radiusDp) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {
                (mix(INK, CARD, 0.10f) & 0x00FFFFFF) | 0xE0000000, (CARD & 0x00FFFFFF) | 0xB8000000 });
        g.setCornerRadius(dp(c, radiusDp));
        g.setStroke(Math.max(1, dp(c, 1)), (INK & 0x00FFFFFF) | 0x2E000000);
        return g;
    }

    /** Two soft glows of the accent behind the page, so that the glass has something to let through. */
    static android.graphics.drawable.Drawable aurora(Context c) {
        return new android.graphics.drawable.Drawable() {
            private final android.graphics.Paint p = new android.graphics.Paint();
            @Override public void draw(android.graphics.Canvas canvas) {
                android.graphics.Rect b = getBounds();
                canvas.drawColor(NIGHT);
                float r = Math.max(1, Math.max(b.width(), b.height()) * 0.6f);
                glow(canvas, b.left, b.top, r, 0x38000000);
                glow(canvas, b.right, b.bottom, r, 0x22000000);
            }
            private void glow(android.graphics.Canvas canvas, float x, float y, float r, int alpha) {
                p.setShader(new android.graphics.RadialGradient(x, y, r, (AMBER & 0x00FFFFFF) | alpha,
                        AMBER & 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP));
                canvas.drawRect(getBounds(), p);
            }
            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(android.graphics.ColorFilter f) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
        };
    }

    /** The children rise into place one after another. */
    static void enter(android.view.ViewGroup group) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View v = group.getChildAt(i);
            v.setAlpha(0f);
            v.setTranslationY(dp(group.getContext(), 18));
            v.animate().alpha(1f).translationY(0f).setStartDelay(Math.min(i, 8) * 45L).setDuration(260)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
    }

    /** The page behind the other screens: the flat background colour of the theme. */
    static View backdrop(Context c) {
        View v = new View(c);
        v.setBackgroundColor(NIGHT);
        return v;
    }

    /** A titled group of rows on a card, as Orion's SettingsGroup. */
    static LinearLayout group(Context c, CharSequence title) {
        LinearLayout g = new LinearLayout(c);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setBackground(glass(c, 20));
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
            p.setColor(on ? AMBER : SURFACE_HI);
            box.set(0, 0, w, h);
            c.drawRoundRect(box, h / 2, h / 2, p);
            p.setColor(on ? ON_AMBER : INK_FAINT);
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
        l.setBackground(pill(SURFACE_HI, 0, 19, c));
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
            t.setBackground(i == selected ? pill(AMBER, 0, 12, c) : pill(SURFACE_HI, 0, 12, c));
            final int at = i;
            t.setOnClickListener(v -> {
                for (int k = 0; k < cells.length; k++) {
                    cells[k].setBackground(k == at ? pill(AMBER, 0, 12, c) : pill(SURFACE_HI, 0, 12, c));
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
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(SURFACE_HI));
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
        t.setTypeface(face(c, bold));
        t.setIncludeFontPadding(false);
        return t;
    }

    static TextView button(Context c, CharSequence label, boolean primary, Runnable onClick) {
        TextView b = dimmable(c, label, 15, primary ? ON_AMBER : INK, true);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setPadding(dp(c, 18), dp(c, 13), dp(c, 18), dp(c, 13));
        if (primary) press(b, AMBER, 0, 24); else press(b, SURFACE_HI, 0, 24);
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
        press(b, SURFACE_HI, 0, sizeDp / 2f);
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

    static Typeface face(Context c, boolean bold) {
        return bold ? Typeface.create("sans-serif", Typeface.BOLD) : Typeface.create("sans-serif", Typeface.NORMAL);
    }

}
