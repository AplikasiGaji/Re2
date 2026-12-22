package ch.plum.re2recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/**
 * The colour presets of Orion's game menu (Vivid, Punchy, Cinema, Warm, Cool, Night, Soft, Bright, Retro, Sepia, Noir) with
 * the same names and the same 0 to 100 % strength.
 *
 * Orion grades the picture on the GPU. RE2 draws through a SurfaceView, whose frames Android composites outside the app's
 * reach, so here a preset is a see-through layer over the picture: a tint, lifted or deepened blacks, a vignette and
 * scanlines. That gives the mood of every preset, but not a true change of saturation or contrast.
 */
final class ColorGrade {
    static final class Preset {
        final String id; final int labelRes;
        final int tint; final float tintA, lift, dark, vignette, scan;
        Preset(String id, int labelRes, int tint, float tintA, float lift, float dark, float vignette, float scan) {
            this.id = id; this.labelRes = labelRes; this.tint = tint; this.tintA = tintA;
            this.lift = lift; this.dark = dark; this.vignette = vignette; this.scan = scan;
        }
    }

    static final Preset[] ALL = {
        new Preset("vivid",  R.string.cg_vivid,  0xFFFF8A3C, 0.04f, 0f,    0.03f, 0.06f, 0f),
        new Preset("punchy", R.string.cg_punchy, 0xFF000000, 0f,    0f,    0.07f, 0.10f, 0f),
        new Preset("cinema", R.string.cg_cinema, 0xFF1E4A5A, 0.13f, 0f,    0.04f, 0.22f, 0f),
        new Preset("warm",   R.string.cg_warm,   0xFFFF9A3C, 0.15f, 0f,    0f,    0f,    0f),
        new Preset("cool",   R.string.cg_cool,   0xFF3C8CFF, 0.13f, 0f,    0f,    0f,    0f),
        new Preset("night",  R.string.cg_night,  0xFFFF8C28, 0.28f, 0f,    0.14f, 0.08f, 0f),
        new Preset("soft",   R.string.cg_soft,   0xFFFFFFFF, 0f,    0.11f, 0f,    0f,    0f),
        new Preset("bright", R.string.cg_bright, 0xFFFFFFFF, 0f,    0.15f, 0f,    0f,    0f),
        new Preset("retro",  R.string.cg_retro,  0xFFFFB060, 0.06f, 0f,    0.02f, 0.30f, 0.22f),
        new Preset("sepia",  R.string.cg_sepia,  0xFFB07A3A, 0.34f, 0f,    0.02f, 0f,    0f),
        new Preset("noir",   R.string.cg_noir,   0xFF808080, 0.48f, 0f,    0.10f, 0.26f, 0f),
    };
    static final int DEFAULT_STRENGTH = 70;

    static int indexOf(String id) {
        for (int i = 0; i < ALL.length; i++) if (ALL[i].id.equals(id)) return i;
        return -1;
    }

    /** The layer itself; it never takes touches. */
    static final class Layer extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Preset preset;
        private float strength;

        Layer(Context c) {
            super(c);
            setClickable(false);
            setFocusable(false);
            setWillNotDraw(false);
        }

        void set(String id, int strengthPercent) {
            int i = indexOf(id);
            preset = i < 0 ? null : ALL[i];
            strength = Math.max(0, Math.min(100, strengthPercent)) / 100f;
            invalidate();
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent e) { return false; }

        @Override protected void onDraw(Canvas c) {
            if (preset == null || strength <= 0f) return;
            int w = getWidth(), h = getHeight();
            Preset q = preset;
            float s = strength;
            if (q.tintA > 0f) c.drawColor(Color.argb((int) (255 * q.tintA * s), Color.red(q.tint), Color.green(q.tint), Color.blue(q.tint)));
            if (q.lift > 0f) c.drawColor(Color.argb((int) (255 * q.lift * s), 255, 255, 255));
            if (q.dark > 0f) c.drawColor(Color.argb((int) (255 * q.dark * s), 0, 0, 0));
            if (q.vignette > 0f) {
                float r = (float) Math.hypot(w, h) * 0.5f;
                p.setShader(new RadialGradient(w / 2f, h / 2f, r,
                        new int[]{0x00000000, 0x00000000, Color.argb((int) (255 * Math.min(1f, q.vignette * 2.4f) * s), 0, 0, 0)},
                        new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, p);
                p.setShader(null);
            }
            if (q.scan > 0f) {
                p.setColor(Color.argb((int) (255 * q.scan * s), 0, 0, 0));
                float step = Math.max(3f, 3f * getResources().getDisplayMetrics().density);
                float thick = Math.max(1f, step / 3f);
                for (float y = 0; y < h; y += step) c.drawRect(0, y, w, y + thick, p);
            }
        }
    }
}
