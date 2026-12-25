package ch.plum.re2recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The destinations bar: floating at the bottom, or fixed as a bottom bar (portrait) or a side rail (landscape). */
final class NavBar {
    static final int GAMES = 0, DOWNLOADS = 1, SETTINGS = 2;

    private NavBar() {}

    interface Pick { void on(int destination); }

    static LinearLayout make(Context c, int selected, boolean vertical, boolean floating, int from, Pick pick) {
        final float[] at0 = { from == selected ? 1f : 0f };
        final Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        LinearLayout bar = new LinearLayout(c) {
            @Override protected void dispatchDraw(Canvas canvas) {
                View a = getChildAt(from), b = getChildAt(selected);
                if (a != null && b != null) {
                    float k = at0[0], r = Orion.dp(getContext(), 22);
                    float x = a.getLeft() + (b.getLeft() - a.getLeft()) * k;
                    float y = a.getTop() + (b.getTop() - a.getTop()) * k;
                    pill.setColor(Orion.ACCENT_SOFT);
                    canvas.drawRoundRect(x, y, x + b.getWidth(), y + b.getHeight(), r, r, pill);
                }
                super.dispatchDraw(canvas);
            }
        };
        if (from != selected) {
            android.animation.ValueAnimator move = android.animation.ValueAnimator.ofFloat(0f, 1f);
            move.setDuration(320);
            move.setInterpolator(new android.view.animation.OvershootInterpolator(1.1f));
            move.addUpdateListener(v -> { at0[0] = (float) v.getAnimatedValue(); bar.invalidate(); });
            move.start();
        }
        bar.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER);
        bar.setBackground(Orion.glass(c, floating ? 28 : 0));
        int pad = Orion.dp(c, 6);
        bar.setPadding(pad, pad, pad, pad);
        
        int[] labels = { R.string.nav_games, R.string.nav_downloads, R.string.nav_settings };
        for (int i = 0; i < labels.length; i++) {
            final int at = i;
            boolean on = i == selected;
            LinearLayout item = new LinearLayout(c);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setFocusable(true);
            item.setPadding(Orion.dp(c, 4), Orion.dp(c, 6), Orion.dp(c, 4), Orion.dp(c, 6));
            Orion.press(item, 0, 0, 22);
            Icon icon = new Icon(c, i, on ? Orion.AMBER : Orion.INK_SOFT);
            item.addView(icon, new LinearLayout.LayoutParams(Orion.dp(c, 22), Orion.dp(c, 22)));
            TextView t = Orion.text(c, c.getString(labels[i]), 11, on ? Orion.INK : Orion.INK_SOFT, on);
            t.setSingleLine(true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Orion.dp(c, 3), 0, 0);
            item.addView(t);
            item.setContentDescription(c.getString(labels[i]));
            item.setOnClickListener(v -> pick.on(at));
            LinearLayout.LayoutParams lp = vertical
                    ? new LinearLayout.LayoutParams(Orion.dp(c, 76), -2)
                    : new LinearLayout.LayoutParams(Orion.dp(c, 104), -2);
            if (vertical) lp.setMargins(0, Orion.dp(c, 4), 0, Orion.dp(c, 4));
            else lp.setMargins(Orion.dp(c, 2), 0, Orion.dp(c, 2), 0);
            bar.addView(item, lp);
        }
        return bar;
    }

    /** Gamepad, download arrow and sliders, drawn so that no icon font is needed. */
    private static final class Icon extends View {
        private final int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Icon(Context c, int kind, int color) {
            super(c);
            this.kind = kind;
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override protected void onDraw(Canvas c) {
            float u = getWidth() / 24f;
            p.setStrokeWidth(1.9f * u);
            if (kind == GAMES) {
                c.drawRoundRect(2 * u, 6 * u, 22 * u, 18 * u, 6 * u, 6 * u, p);
                c.drawLine(6 * u, 12 * u, 10 * u, 12 * u, p);
                c.drawLine(8 * u, 10 * u, 8 * u, 14 * u, p);
                c.drawPoint(15.5f * u, 13 * u, p);
                c.drawPoint(18 * u, 11 * u, p);
            } else if (kind == DOWNLOADS) {
                Path a = new Path();
                a.moveTo(12 * u, 3 * u);
                a.lineTo(12 * u, 15 * u);
                a.moveTo(7 * u, 10 * u);
                a.lineTo(12 * u, 15 * u);
                a.lineTo(17 * u, 10 * u);
                a.moveTo(4 * u, 20 * u);
                a.lineTo(20 * u, 20 * u);
                c.drawPath(a, p);
            } else {
                for (int i = 0; i < 3; i++) {
                    float y = (6 + i * 6) * u, x = (i == 1 ? 8 : 15) * u;
                    c.drawLine(3 * u, y, 21 * u, y, p);
                    c.drawCircle(x, y, 2.2f * u, p);
                }
            }
        }
    }
}
