package ch.plum.re2recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;
import java.io.File;
import java.util.Random;

/** Orion's snowfall. Takes no touches; off in battery saver. The switch is a file, so both processes see it. */
final class SnowView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[][] f = new float[58][5];

    SnowView(Context c) {
        super(c);
        Random r = new Random(1224);
        for (float[] k : f) for (int i = 0; i < 5; i++) k[i] = r.nextFloat();
    }

    private static File off(Context c) { return new File(c.getFilesDir(), "snow_off"); }
    static boolean enabled(Context c) { return !off(c).exists(); }

    static void setEnabled(Context c, boolean on) {
        try {
            if (on) off(c).delete(); else off(c).createNewFile();
        } catch (java.io.IOException ignored) { }
    }

    @Override protected void onDraw(Canvas cv) {
        PowerManager pm = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
        if (!enabled(getContext()) || pm.isPowerSaveMode()) return;
        float t = SystemClock.uptimeMillis() % 1_000_000L / 1000f, d = getResources().getDisplayMetrics().density;
        for (float[] k : f) {
            float depth = k[2], fall = (k[1] + t * (0.022f + depth * 0.05f)) % 1f;
            float x = k[0] * getWidth() + (float) Math.sin(t * (0.4f + k[3]) + k[4] * 6.28f) * (4 + depth * 14) * d;
            float y = fall * (getHeight() + 24 * d) - 12 * d, radius = (0.7f + depth * 2f) * d;
            p.setColor(0x28F2F7FF);
            cv.drawCircle(x, y, radius * 2.2f, p);
            p.setColor(((int) (100 + depth * 130) << 24) | 0xF2F7FF);
            cv.drawCircle(x, y, radius, p);
        }
        postInvalidateOnAnimation();
    }
}
