package ch.plum.re2recomp;

import android.app.Activity;
import android.view.View;
import android.view.animation.OvershootInterpolator;

/** Makes the gamepad's focus visible on any screen: the focused control grows with a small bounce. */
final class GamepadFocus {
    /** Tag of a view that sizes itself. */
    static final Object OWN_SCALE = new Object();

    private GamepadFocus() { }

    static void attach(Activity a) {
        a.getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener((old, now) -> {
            if (old != null && old.getTag() != OWN_SCALE) scale(old, 1f);
            if (now != null && now.isClickable() && now.getTag() != OWN_SCALE) scale(now, 1.05f);
        });
    }

    static void scale(View v, float to) {
        v.animate().scaleX(to).scaleY(to).setDuration(320).setInterpolator(new OvershootInterpolator(3f)).start();
    }
}
