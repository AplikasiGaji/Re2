package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

import java.util.Random;

/** Pure-black OLED backdrop with a faint warm glow and slowly twinkling stars. Redraws ~20x/s only while visible. */
final class StarfieldView extends View {
    private static final int N = 80;
    private final float[] x = new float[N], y = new float[N], r = new float[N], ph = new float[N], sp = new float[N];
    private final Paint star = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint();
    private boolean running;

    StarfieldView(Context c) {
        super(c);
        Random rnd = new Random(7);
        float d = c.getResources().getDisplayMetrics().density;
        for (int i = 0; i < N; i++) {
            x[i] = rnd.nextFloat(); y[i] = rnd.nextFloat();
            r[i] = (0.5f + rnd.nextFloat() * 1.1f) * d;
            ph[i] = rnd.nextFloat() * 6.28f;
            sp[i] = 0.4f + rnd.nextFloat() * 1.2f;
        }
        setWillNotDraw(false);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        glow.setShader(new RadialGradient(w * 0.85f, 0, Math.max(w, h) * 0.75f,
                new int[] { 0x33F59E0B, 0x00000000 }, null, Shader.TileMode.CLAMP));
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() { if (!running) return; invalidate(); postDelayed(this, 50); }
    };

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); running = true; post(tick); }
    @Override protected void onDetachedFromWindow() { running = false; super.onDetachedFromWindow(); }
    @Override protected void onVisibilityChanged(View v, int vis) {
        super.onVisibilityChanged(v, vis);
        boolean should = vis == VISIBLE && isAttachedToWindow();
        if (should && !running) { running = true; post(tick); } else if (!should) running = false;
    }

    @Override protected void onDraw(Canvas cv) {
        cv.drawColor(Color.BLACK);
        cv.drawPaint(glow);
        float t = System.nanoTime() / 1e9f;
        int w = getWidth(), h = getHeight();
        for (int i = 0; i < N; i++) {
            float a = 0.25f + 0.55f * (0.5f + 0.5f * (float) Math.sin(t * sp[i] + ph[i]));
            star.setColor(i % 9 == 0 ? Color.argb((int) (a * 255), 255, 190, 110) : Color.argb((int) (a * 200), 255, 255, 255));
            cv.drawCircle(x[i] * w, y[i] * h, r[i], star);
        }
    }
}
