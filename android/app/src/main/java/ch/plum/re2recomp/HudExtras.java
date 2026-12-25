package ch.plum.re2recomp;

import android.content.SharedPreferences;

import ch.plum.re2recomp.hud.PerformanceHud;

/** The HUD choices beside HudSettings: opacity, lock and the place it was dragged to. */
final class HudExtras {
    private HudExtras() {}

    static final String OPACITY = "hud_opacity", LOCKED = "hud_locked", X = "hud_x", Y = "hud_y";

    static float opacity(SharedPreferences p) { return p.getFloat(OPACITY, 0.9f); }

    static void apply(SharedPreferences p, PerformanceHud hud) {
        hud.setAlpha(opacity(p));
        hud.setLocked(p.getBoolean(LOCKED, false));
        hud.moveTo(p.getFloat(X, -1f), p.getFloat(Y, -1f));
    }

    static void resetPlace(SharedPreferences p) { p.edit().remove(X).remove(Y).apply(); }
}
