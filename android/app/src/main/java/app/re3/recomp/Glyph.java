package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** Small line icons drawn with Canvas (no vector data to get wrong, scales to any size). */
final class Glyph extends Drawable {
    enum Type { HOME, DISK, GEAR, PLUS, BACK, CHEVRON, PLAY, BOX, PAD, BOLT, IMAGE, TUNE, LAYERS, DOC, CHIP, SHARE, CHECK }

    private final Type type;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    Glyph(Type t, int color) {
        type = t;
        p.setColor(color);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
    }

    void setColor(int c) { p.setColor(c); invalidateSelf(); }

    @Override public void draw(Canvas c) {
        Rect b = getBounds();
        float s = Math.min(b.width(), b.height());
        float ox = b.left + (b.width() - s) / 2f, oy = b.top + (b.height() - s) / 2f;
        c.save();
        c.translate(ox, oy);
        c.scale(s, s);
        float sw = 0.085f;
        p.setStrokeWidth(sw);
        p.setStyle(Paint.Style.STROKE);
        switch (type) {
            case HOME: {
                Path r = new Path();
                r.moveTo(0.14f, 0.50f); r.lineTo(0.50f, 0.18f); r.lineTo(0.86f, 0.50f);
                c.drawPath(r, p);
                Path bd = new Path();
                bd.moveTo(0.24f, 0.44f); bd.lineTo(0.24f, 0.82f); bd.lineTo(0.76f, 0.82f); bd.lineTo(0.76f, 0.44f);
                c.drawPath(bd, p);
                c.drawLine(0.44f, 0.82f, 0.44f, 0.62f, p); c.drawLine(0.56f, 0.82f, 0.56f, 0.62f, p);
                c.drawLine(0.44f, 0.62f, 0.56f, 0.62f, p);
                break;
            }
            case DISK: {
                c.drawRoundRect(new RectF(0.18f, 0.18f, 0.82f, 0.82f), 0.08f, 0.08f, p);
                c.drawRect(0.32f, 0.18f, 0.62f, 0.38f, p);
                c.drawRect(0.30f, 0.56f, 0.70f, 0.82f, p);
                break;
            }
            case GEAR: {
                c.drawCircle(0.5f, 0.5f, 0.15f, p);
                c.drawCircle(0.5f, 0.5f, 0.28f, p);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i;
                    c.drawLine(0.5f + (float) Math.cos(a) * 0.28f, 0.5f + (float) Math.sin(a) * 0.28f,
                            0.5f + (float) Math.cos(a) * 0.39f, 0.5f + (float) Math.sin(a) * 0.39f, p);
                }
                break;
            }
            case PLUS: c.drawLine(0.5f, 0.2f, 0.5f, 0.8f, p); c.drawLine(0.2f, 0.5f, 0.8f, 0.5f, p); break;
            case BACK: {
                Path a = new Path();
                a.moveTo(0.58f, 0.2f); a.lineTo(0.28f, 0.5f); a.lineTo(0.58f, 0.8f);
                c.drawPath(a, p);
                c.drawLine(0.28f, 0.5f, 0.82f, 0.5f, p);
                break;
            }
            case CHEVRON: {
                Path a = new Path();
                a.moveTo(0.38f, 0.22f); a.lineTo(0.66f, 0.5f); a.lineTo(0.38f, 0.78f);
                c.drawPath(a, p);
                break;
            }
            case PLAY: {
                p.setStyle(Paint.Style.FILL);
                Path a = new Path();
                a.moveTo(0.30f, 0.18f); a.lineTo(0.80f, 0.5f); a.lineTo(0.30f, 0.82f); a.close();
                c.drawPath(a, p);
                break;
            }
            case BOX: {
                c.drawRect(0.20f, 0.42f, 0.80f, 0.82f, p);
                c.drawRect(0.14f, 0.28f, 0.86f, 0.42f, p);
                c.drawLine(0.5f, 0.28f, 0.5f, 0.82f, p);
                break;
            }
            case PAD: {
                c.drawRoundRect(new RectF(0.10f, 0.28f, 0.90f, 0.72f), 0.18f, 0.18f, p);
                c.drawLine(0.28f, 0.42f, 0.28f, 0.58f, p); c.drawLine(0.20f, 0.50f, 0.36f, 0.50f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(0.64f, 0.5f, 0.04f, p); c.drawCircle(0.76f, 0.43f, 0.04f, p);
                break;
            }
            case BOLT: {
                Path a = new Path();
                a.moveTo(0.56f, 0.10f); a.lineTo(0.28f, 0.55f); a.lineTo(0.48f, 0.55f);
                a.lineTo(0.42f, 0.90f); a.lineTo(0.72f, 0.42f); a.lineTo(0.52f, 0.42f); a.close();
                c.drawPath(a, p);
                break;
            }
            case IMAGE: {
                c.drawRoundRect(new RectF(0.14f, 0.20f, 0.86f, 0.80f), 0.08f, 0.08f, p);
                Path a = new Path();
                a.moveTo(0.14f, 0.68f); a.lineTo(0.38f, 0.46f); a.lineTo(0.56f, 0.64f);
                a.lineTo(0.68f, 0.54f); a.lineTo(0.86f, 0.70f);
                c.drawPath(a, p);
                c.drawCircle(0.68f, 0.36f, 0.05f, p);
                break;
            }
            case TUNE: {
                c.drawLine(0.16f, 0.30f, 0.84f, 0.30f, p); c.drawLine(0.16f, 0.50f, 0.84f, 0.50f, p); c.drawLine(0.16f, 0.70f, 0.84f, 0.70f, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(0.34f, 0.30f, 0.075f, p); c.drawCircle(0.66f, 0.50f, 0.075f, p); c.drawCircle(0.44f, 0.70f, 0.075f, p);
                break;
            }
            case LAYERS: {
                Path a = new Path();
                a.moveTo(0.5f, 0.16f); a.lineTo(0.86f, 0.36f); a.lineTo(0.5f, 0.56f); a.lineTo(0.14f, 0.36f); a.close();
                c.drawPath(a, p);
                Path b2 = new Path();
                b2.moveTo(0.14f, 0.54f); b2.lineTo(0.5f, 0.74f); b2.lineTo(0.86f, 0.54f);
                c.drawPath(b2, p);
                Path b3 = new Path();
                b3.moveTo(0.14f, 0.70f); b3.lineTo(0.5f, 0.90f); b3.lineTo(0.86f, 0.70f);
                c.drawPath(b3, p);
                break;
            }
            case DOC: {
                c.drawRoundRect(new RectF(0.22f, 0.14f, 0.78f, 0.86f), 0.07f, 0.07f, p);
                c.drawLine(0.34f, 0.36f, 0.66f, 0.36f, p); c.drawLine(0.34f, 0.52f, 0.66f, 0.52f, p); c.drawLine(0.34f, 0.68f, 0.54f, 0.68f, p);
                break;
            }
            case CHIP: {
                c.drawRoundRect(new RectF(0.28f, 0.28f, 0.72f, 0.72f), 0.06f, 0.06f, p);
                for (int i = 0; i < 3; i++) {
                    float v = 0.38f + i * 0.12f;
                    c.drawLine(v, 0.14f, v, 0.28f, p); c.drawLine(v, 0.72f, v, 0.86f, p);
                    c.drawLine(0.14f, v, 0.28f, v, p); c.drawLine(0.72f, v, 0.86f, v, p);
                }
                break;
            }
            case SHARE: {
                c.drawRoundRect(new RectF(0.16f, 0.30f, 0.70f, 0.84f), 0.08f, 0.08f, p);
                c.drawLine(0.50f, 0.50f, 0.84f, 0.16f, p);
                Path a = new Path();
                a.moveTo(0.60f, 0.16f); a.lineTo(0.84f, 0.16f); a.lineTo(0.84f, 0.40f);
                c.drawPath(a, p);
                break;
            }
            case CHECK: {
                Path a = new Path();
                a.moveTo(0.22f, 0.54f); a.lineTo(0.43f, 0.74f); a.lineTo(0.80f, 0.28f);
                c.drawPath(a, p);
                break;
            }
        }
        c.restore();
    }

    @Override public void setAlpha(int a) { p.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
