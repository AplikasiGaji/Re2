package ch.plum.re2recomp;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

/** The opening screen: the RE NATIVE logo comes in, breathes, and a red bar fills while the launcher settles. */
final class Splash {
    private static final long STAY_MS = 2000;
    private static boolean shown;       // once per start of the app, not on every return to the screen

    private Splash() {}

    static void show(Activity a) {
        if (shown) return;
        shown = true;
        float dp = a.getResources().getDisplayMetrics().density;
        int screen = Math.min(a.getResources().getDisplayMetrics().widthPixels,
                a.getResources().getDisplayMetrics().heightPixels);

        FrameLayout cover = new FrameLayout(a);
        cover.setBackgroundColor(0xFF000000);
        cover.setClickable(true);       // no touches reach the screen underneath

        LinearLayout column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);

        ImageView logo = new ImageView(a);
        logo.setImageResource(R.drawable.logo_re);
        logo.setAdjustViewBounds(true);
        column.addView(logo, new LinearLayout.LayoutParams((int) (screen * 0.75f), ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout track = new FrameLayout(a);
        track.setBackgroundColor(0x33FFFFFF);
        View fill = new View(a);
        fill.setBackgroundColor(0xFFE0141C);
        int width = (int) (screen * 0.45f);
        track.addView(fill, new FrameLayout.LayoutParams(width, -1));
        fill.setPivotX(0);
        fill.setScaleX(0);
        LinearLayout.LayoutParams t = new LinearLayout.LayoutParams(width, (int) (3 * dp));
        t.topMargin = (int) (28 * dp);
        column.addView(track, t);

        cover.addView(column, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        // on the window itself, so that the launcher rebuilding its content does not remove it
        ViewGroup window = (ViewGroup) a.getWindow().getDecorView();
        window.addView(cover, new ViewGroup.LayoutParams(-1, -1));

        logo.setAlpha(0f);
        logo.setScaleX(0.8f);
        logo.setScaleY(0.8f);
        logo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(600).setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> logo.animate().scaleX(1.05f).scaleY(1.05f).setDuration(STAY_MS - 600).start())
                .start();
        fill.animate().scaleX(1f).setDuration(STAY_MS - 150).setInterpolator(new LinearInterpolator()).start();

        // a timer, not an animation callback: it also ends when the phone has animations turned off
        cover.postDelayed(() -> cover.animate().alpha(0f).setDuration(280)
                .withEndAction(() -> window.removeView(cover)).start(), STAY_MS);
    }
}
