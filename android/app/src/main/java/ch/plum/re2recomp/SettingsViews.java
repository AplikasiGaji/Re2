package ch.plum.re2recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The drawn pieces of the settings: theme previews, colour circles and category icons (after Machlator, MIT). */
final class SettingsViews {
    private SettingsViews() {}

    /** Dark, black, light and "as in the system" as small pictures of the app, the chosen one ringed. */
    static LinearLayout themes(Context c, String[] names, int chosen, Orion.Change<Integer> pick) {
        LinearLayout row = new LinearLayout(c);
        for (int i = 0; i < names.length; i++) {
            final int at = i;
            LinearLayout cell = cell(c, names[i], i == chosen, () -> pick.on(at));
            cell.addView(new Preview(c, i, i == chosen), 0, new LinearLayout.LayoutParams(-1, Orion.dp(c, 76)));
            row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        return row;
    }

    /** The colours as named circles, four to a line. */
    static LinearLayout accents(Context c, String[] names, int chosen, Orion.Change<Integer> pick) {
        LinearLayout all = new LinearLayout(c);
        all.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = null;
        for (int i = 0; i < Look.ACCENT_COUNT; i++) {
            if (i % 4 == 0) {
                row = new LinearLayout(c);
                all.addView(row, Orion.stack(c, i == 0 ? 0 : 8));
            }
            final int at = i;
            LinearLayout cell = cell(c, names[i], i == chosen, () -> pick.on(at));
            cell.addView(new Swatch(c, Look.accent(c, i, Look.light(c)), i == chosen), 0,
                    new LinearLayout.LayoutParams(Orion.dp(c, 46), Orion.dp(c, 46)));
            row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        return all;
    }

    private static LinearLayout cell(Context c, String name, boolean on, Runnable click) {
        LinearLayout cell = new LinearLayout(c);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(Orion.dp(c, 4), Orion.dp(c, 6), Orion.dp(c, 4), Orion.dp(c, 6));
        TextView t = Orion.text(c, name, 12, on ? Orion.INK : Orion.INK_SOFT, on);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Orion.dp(c, 7), 0, 0);
        cell.addView(t);
        cell.setFocusable(true);
        cell.setContentDescription(name);
        cell.setSelected(on);
        Orion.press(cell, 0, 0, 16);
        cell.setOnClickListener(v -> click.run());
        return cell;
    }

    private static final class Preview extends View {
        private final int theme;
        private final boolean on;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Preview(Context c, int theme, boolean on) { super(c); this.theme = theme; this.on = on; }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), d = Orion.dp(getContext(), 1), r = 12 * d;
            Path clip = new Path();
            RectF box = new RectF(2 * d, 2 * d, w - 2 * d, h - 2 * d);
            clip.addRoundRect(box, r, r, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            if (theme == 3) {
                part(c, 2, 0, w / 2);
                part(c, 0, w / 2, w);
            } else part(c, theme, 0, w);
            c.restore();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth((on ? 2.5f : 1.5f) * d);
            p.setColor(on ? Orion.AMBER : Orion.HAIRLINE);
            c.drawRoundRect(box, r, r, p);
            p.setStyle(Paint.Style.FILL);
        }

        private void part(Canvas c, int theme, float left, float right) {
            float d = Orion.dp(getContext(), 1), width = right - left, x = left + 10 * d;
            boolean light = theme == 2;
            p.setColor(light ? 0xFFF3F4F7 : theme == 1 ? 0xFF000000 : 0xFF101216);
            c.drawRect(left, 0, right, getHeight(), p);
            line(c, x, 12 * d, width * 0.5f, light ? 0xFF565E6C : 0xFFA7AFBD);
            line(c, x, 27 * d, width - 20 * d, light ? 0xFFE7E9EE : 0xFF242830);
            line(c, x, 42 * d, width * 0.38f, Look.accent(getContext(),
                    Look.prefs(getContext()).getInt(Look.PREF_ACCENT, 0), light));
        }

        private void line(Canvas c, float x, float y, float width, int color) {
            float d = Orion.dp(getContext(), 1);
            p.setColor(color);
            c.drawRoundRect(x, y, x + width, y + 8 * d, 4 * d, 4 * d, p);
        }
    }

    private static final class Swatch extends View {
        private final int color;
        private final boolean on;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Swatch(Context c, int color, boolean on) { super(c); this.color = color; this.on = on; }

        @Override protected void onDraw(Canvas c) {
            float x = getWidth() / 2f, d = Orion.dp(getContext(), 1);
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
            c.drawCircle(x, x, x - 5 * d, p);
            if (!on) return;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2 * d);
            p.setColor(Orion.INK);
            c.drawCircle(x, x, x - 1.5f * d, p);
            // the tick is dark on a light circle and light on a dark one
            p.setColor(android.graphics.Color.luminance(color) > 0.35f ? 0xFF101116 : 0xFFFFFFFF);
            c.drawLine(x - 7 * d, x, x - 2 * d, x + 5 * d, p);
            c.drawLine(x - 2 * d, x + 5 * d, x + 8 * d, x - 5 * d, p);
        }
    }

    /** One icon for each settings category, in the order of SettingsPage.SECTIONS. */
    static final class Icon extends View {
        private final int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Icon(Context c, int kind) {
            super(c);
            this.kind = kind;
            setBackground(Orion.pill(Orion.ACCENT_SOFT, 0, 12, c));
        }

        @Override protected void onDraw(Canvas c) {
            float u = getWidth() / 40f;
            c.translate(8 * u, 8 * u);              // a 24 by 24 drawing in the middle
            p.setColor(Orion.AMBER);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.8f * u);
            p.setStrokeCap(Paint.Cap.ROUND);
            switch (kind) {
                case 0:     // appearance
                    c.drawCircle(12 * u, 12 * u, 9 * u, p);
                    c.drawCircle(8 * u, 10 * u, u, p);
                    c.drawCircle(12 * u, 7.5f * u, u, p);
                    c.drawCircle(16 * u, 10 * u, u, p);
                    break;
                case 1:     // HUD
                    c.drawArc(3 * u, 5 * u, 21 * u, 23 * u, 180, 180, true, p);
                    c.drawLine(12 * u, 14 * u, 16 * u, 10 * u, p);
                    break;
                case 2:     // gamepad
                    c.drawRoundRect(2 * u, 6 * u, 22 * u, 18 * u, 6 * u, 6 * u, p);
                    c.drawLine(6 * u, 12 * u, 10 * u, 12 * u, p);
                    c.drawLine(8 * u, 10 * u, 8 * u, 14 * u, p);
                    c.drawPoint(16 * u, 12 * u, p);
                    break;
                case 3:     // drivers
                    c.drawRoundRect(6 * u, 6 * u, 18 * u, 18 * u, 2 * u, 2 * u, p);
                    for (int i = 9; i <= 15; i += 6) {
                        c.drawLine(i * u, 2 * u, i * u, 6 * u, p);
                        c.drawLine(i * u, 18 * u, i * u, 22 * u, p);
                        c.drawLine(2 * u, i * u, 6 * u, i * u, p);
                        c.drawLine(18 * u, i * u, 22 * u, i * u, p);
                    }
                    break;
                case 4:     // library
                    for (int x = 3; x <= 14; x += 11)
                        for (int y = 3; y <= 14; y += 11)
                            c.drawRoundRect(x * u, y * u, (x + 7) * u, (y + 7) * u, 2 * u, 2 * u, p);
                    break;
                case 5:     // language
                    c.drawCircle(12 * u, 12 * u, 9 * u, p);
                    c.drawOval(8 * u, 3 * u, 16 * u, 21 * u, p);
                    c.drawLine(3 * u, 12 * u, 21 * u, 12 * u, p);
                    break;
                case 6:     // version and updates
                    c.drawArc(4 * u, 4 * u, 20 * u, 20 * u, 30, 300, false, p);
                    c.drawLine(19 * u, 4 * u, 19 * u, 8.5f * u, p);
                    c.drawLine(19 * u, 8.5f * u, 14.5f * u, 8.5f * u, p);
                    break;
                default:    // about
                    c.drawCircle(12 * u, 12 * u, 9 * u, p);
                    c.drawLine(12 * u, 11 * u, 12 * u, 17 * u, p);
                    c.drawPoint(12 * u, 7.5f * u, p);
            }
        }
    }
}
