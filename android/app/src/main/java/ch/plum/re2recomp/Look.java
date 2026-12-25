package ch.plum.re2recomp;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;

import java.util.Locale;

/** App-wide appearance choices (theme, accent, rotation, library look, language), shared by every screen and process. */
final class Look {
    static final String PREF_THEME = "ui_theme";          // 0 dark, 1 black, 2 light, 3 system
    static final String PREF_ACCENT = "ui_accent";        // index into ACCENTS
    static final String PREF_ROTATION = "ui_rotation";    // 0 auto, 1 portrait, 2 landscape
    static final String PREF_SMALL = "ui_small_covers";
    static final String PREF_LIST = "ui_list_view";
    static final String PREF_FIXED = "ui_fixed_nav";
    static final String PREF_LANG = "ui_lang";            // "", en, de, id

    /** dark-theme colour, light-theme colour; the last accent follows the phone's own palette. */
    private static final int[][] ACCENTS = {
            {0xFF9A8CFF, 0xFF5A48D8}, {0xFF5CB0FF, 0xFF1766C0}, {0xFF45D3C2, 0xFF0B756A}, {0xFF74D98F, 0xFF1F7A3D},
            {0xFFFFC05A, 0xFF8A5600}, {0xFFFF8A78, 0xFFB83A26}, {0xFFECEEF2, 0xFF1B1D22},
    };
    static final int ACCENT_COUNT = ACCENTS.length + 1;

    private Look() {}

    @SuppressWarnings("deprecation")
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(Launcher.PREFS, Context.MODE_PRIVATE | Context.MODE_MULTI_PROCESS);
    }

    static boolean light(Context c) {
        int theme = prefs(c).getInt(PREF_THEME, 0);
        if (theme != 3) return theme == 2;
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                != Configuration.UI_MODE_NIGHT_YES;
    }

    static int accent(Context c, int index, boolean light) {
        if (index >= 0 && index < ACCENTS.length) return ACCENTS[index][light ? 1 : 0];
        if (Build.VERSION.SDK_INT >= 31)
            return c.getColor(light ? android.R.color.system_accent1_600 : android.R.color.system_accent1_200);
        return ACCENTS[0][light ? 1 : 0];
    }

    /** The chosen language for this activity's resources; call from attachBaseContext. */
    static Context wrap(Context base) {
        String lang = prefs(base).getString(PREF_LANG, "");
        if (lang == null || lang.isEmpty()) return base;
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        cfg.setLocale(Locale.forLanguageTag(lang));
        return base.createConfigurationContext(cfg);
    }

    /** Colours and window for a menu screen; call in onCreate before any view is made. */
    static void apply(Activity a) {
        a.setTheme(light(a) ? android.R.style.Theme_DeviceDefault_Light_NoActionBar
                : android.R.style.Theme_DeviceDefault_NoActionBar);
        Orion.theme(a);
        a.getWindow().setBackgroundDrawable(new ColorDrawable(Orion.NIGHT));
        if (Build.VERSION.SDK_INT >= 28) {
            android.view.WindowManager.LayoutParams lp = a.getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            a.getWindow().setAttributes(lp);
        }
        rotate(a);
    }

    static void rotate(Activity a) {
        int r = prefs(a).getInt(PREF_ROTATION, 0);
        if (r == 0 && a instanceof Re2Activity) r = 2;   // the game itself stays in landscape
        a.setRequestedOrientation(r == 1 ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : r == 2 ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
    }
}
