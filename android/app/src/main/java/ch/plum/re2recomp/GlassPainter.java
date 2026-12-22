package ch.plum.re2recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

/**
 * The glass look of Orion Emu (after Madeira's iOS-style controls), reduced to what RE2 needs: a dark tinted pane that is
 * lighter toward the rim like a lens, a highlight near the upper left and a rim that catches the light. Panes are drawn
 * into cached bitmaps by the HUD, and as a {@link Drawable} for the views of the launcher and the game menu.
 */
public final class GlassPainter {
    private static Typeface[] faces = new Typeface[2];

    private GlassPainter() {}

    /** Inter (SIL OFL, assets/fonts), the face of Orion; weight 500 for text, 700 for headings. */
    public static Typeface inter(Context ctx, boolean bold) {
        int i = bold ? 1 : 0;
        if (faces[i] == null) {
            try {
                faces[i] = new Typeface.Builder(ctx.getAssets(), "fonts/Inter.ttf")
                        .setFontVariationSettings("'wght' " + (bold ? 700 : 500)).build();
            } catch (Throwable e) { /* fall through */ }
            if (faces[i] == null) faces[i] = Typeface.create("sans-serif-medium", bold ? Typeface.BOLD : Typeface.NORMAL);
        }
        return faces[i];
    }

    /** The glass as a pane behind words. backing is 0 (nothing) to 1. */
    public static void panel(Canvas c, RectF rect, float radius, float backing, float density) {
        float b = Math.max(0f, Math.min(1f, backing));
        if (b <= 0f) return;
        float k = Math.min(1f, 0.25f + b);
        float w = rect.width(), h = rect.height();
        if (!(w > 0f) || !(h > 0f)) return;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Path shape = new Path();
        shape.addRoundRect(rect, radius, radius, Path.Direction.CW);
        c.save();
        c.clipPath(shape);
        p.setColor(Color.argb((int) (255 * b), 16, 18, 24));
        c.drawRect(rect, p);
        p.setShader(new RadialGradient(rect.centerX(), rect.centerY(), Math.max(w, h) * 0.62f,
                new int[]{Color.argb((int) (255 * k * 0.015f), 255, 255, 255), Color.argb((int) (255 * k * 0.04f), 255, 255, 255),
                        Color.argb((int) (255 * k * 0.12f), 255, 255, 255)},
                new float[]{0f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(rect, p);
        p.setShader(new RadialGradient(rect.left + w * 0.2f, rect.top, Math.max(1f, Math.min(w, h) * 1.1f),
                new int[]{Color.argb((int) (255 * k * 0.13f), 255, 255, 255), Color.argb(0, 255, 255, 255)},
                null, Shader.TileMode.CLAMP));
        c.drawRect(rect, p);
        p.setShader(null);
        c.restore();
        float rim = density * 1.1f;
        float[] rimAlpha = {0.18f, 0.45f, 0.20f, 0.28f, 0.80f, 0.50f, 0.18f};
        float[] rimStops = {0f, 0.125f, 0.25f, 0.5f, 0.625f, 0.75f, 1f};
        int[] rimColors = new int[rimAlpha.length];
        for (int i = 0; i < rimAlpha.length; i++) rimColors[i] = Color.argb((int) (255 * k * rimAlpha[i]), 255, 255, 255);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(rim);
        p.setShader(new SweepGradient(rect.centerX(), rect.centerY(), rimColors, rimStops));
        RectF inner = new RectF(rect.left + rim * 0.5f, rect.top + rim * 0.5f, rect.right - rim * 0.5f, rect.bottom - rim * 0.5f);
        float r = Math.max(0, radius - rim * 0.5f);
        c.drawRoundRect(inner, r, r, p);
    }

    /** A glass pane as a background drawable; it paints itself again for each size it is given. */
    public static Drawable drawable(float radiusDp, float backing, float density) {
        return new Drawable() {
            private final RectF box = new RectF();
            @Override public void draw(Canvas canvas) {
                box.set(getBounds());
                panel(canvas, box, radiusDp * density, backing, density);
            }
            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter cf) {}
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }
}
