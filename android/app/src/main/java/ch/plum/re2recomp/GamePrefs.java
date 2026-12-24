package ch.plum.re2recomp;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Map;
import java.util.Set;

/**
 * A game's settings. Every game follows the shared settings unless "own settings" is switched on for it; then it has its
 * own file, which starts as a copy of the shared one.
 */
final class GamePrefs {
    private GamePrefs() {}

    private static String flag(String game) { return "own_settings_" + game; }

    static boolean own(Context c, String game) { return Look.prefs(c).getBoolean(flag(game), false); }

    @SuppressWarnings("deprecation")
    private static SharedPreferences file(Context c, String game) {
        return c.getSharedPreferences(Launcher.PREFS + "_" + game, Context.MODE_PRIVATE | Context.MODE_MULTI_PROCESS);
    }

    static SharedPreferences of(Context c, String game) {
        return own(c, game) ? file(c, game) : Look.prefs(c);
    }

    @SuppressWarnings("unchecked")
    static void setOwn(Context c, String game, boolean on) {
        if (on) {
            SharedPreferences.Editor e = file(c, game).edit().clear();
            for (Map.Entry<String, ?> x : Look.prefs(c).getAll().entrySet()) {
                Object v = x.getValue();
                String k = x.getKey();
                if (v instanceof Boolean) e.putBoolean(k, (Boolean) v);
                else if (v instanceof Integer) e.putInt(k, (Integer) v);
                else if (v instanceof Long) e.putLong(k, (Long) v);
                else if (v instanceof Float) e.putFloat(k, (Float) v);
                else if (v instanceof String) e.putString(k, (String) v);
                else if (v instanceof Set) e.putStringSet(k, (Set<String>) v);
            }
            e.commit();
        }
        Look.prefs(c).edit().putBoolean(flag(game), on).commit();
    }
}
