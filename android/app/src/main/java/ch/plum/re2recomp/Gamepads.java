package ch.plum.re2recomp;

import android.content.Context;
import android.view.InputDevice;
import android.view.KeyEvent;

import java.util.ArrayList;
import java.util.List;

/** Connected gamepads and the player's choices about their buttons in the launcher (as Machlator's). */
final class Gamepads {
    static final int XBOX = 0, PLAYSTATION = 1, NINTENDO = 2;
    static final String[] STYLES = { "Xbox", "PlayStation", "Nintendo" };
    private static final String STYLE = "pad_style";     // -1 = by the pad itself
    private static final String CHOOSE = "pad_choose";   // -1 = by the style, 0 = lower button, 1 = right button
    private static final String HINTS = "pad_hints";

    private Gamepads() {}

    /** Real hardware with a gamepad's buttons or a joystick: system "uinput" devices are not controllers. */
    static boolean isController(InputDevice d) {
        if (d == null || d.isVirtual()) return false;
        int s = d.getSources();
        if ((s & InputDevice.SOURCE_GAMEPAD) != InputDevice.SOURCE_GAMEPAD
                && (s & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK) return false;
        String n = d.getName() == null ? "" : d.getName().toLowerCase(java.util.Locale.ROOT);
        if (n.equals("uinput") || n.startsWith("uinput-") || n.startsWith("uinput_")) return false;
        return !(d.getVendorId() == 0x0666 && d.getProductId() == 0x0888);
    }

    static List<InputDevice> connected() {
        List<InputDevice> out = new ArrayList<>();
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (isController(d)) out.add(d);
        }
        return out;
    }

    static String summary(Context c) {
        StringBuilder s = new StringBuilder();
        for (InputDevice d : connected()) s.append(s.length() == 0 ? "" : ", ").append(d.getName());
        return s.length() == 0 ? c.getString(R.string.gp_none) : s.toString();
    }

    static int styleChoice(Context c) { return Look.prefs(c).getInt(STYLE, -1); }
    static void setStyle(Context c, int v) { Look.prefs(c).edit().putInt(STYLE, v).apply(); }

    /** The chosen style, or the maker of the first pad (USB ids: 054c Sony, 057e Nintendo). */
    static int style(Context c) {
        int v = styleChoice(c);
        if (v >= 0) return v;
        List<InputDevice> pads = connected();
        int maker = pads.isEmpty() ? 0 : pads.get(0).getVendorId();
        return maker == 0x054c ? PLAYSTATION : maker == 0x057e ? NINTENDO : XBOX;
    }

    static boolean eastChooses(Context c) {
        int v = Look.prefs(c).getInt(CHOOSE, -1);
        return v < 0 ? style(c) == NINTENDO : v == 1;
    }

    static void setEastChooses(Context c, boolean east) {
        Look.prefs(c).edit().putInt(CHOOSE, east == (style(c) == NINTENDO) ? -1 : east ? 1 : 0).apply();
    }

    static boolean hints(Context c) { return Look.prefs(c).getBoolean(HINTS, true); }
    static void setHints(Context c, boolean on) { Look.prefs(c).edit().putBoolean(HINTS, on).apply(); }

    static int selectKey(Context c) { return eastChooses(c) ? KeyEvent.KEYCODE_BUTTON_B : KeyEvent.KEYCODE_BUTTON_A; }
    static int backKey(Context c) { return eastChooses(c) ? KeyEvent.KEYCODE_BUTTON_A : KeyEvent.KEYCODE_BUTTON_B; }

    /** The sign on the lower (0), right (1), left (2) and upper (3) button. */
    static String sign(int style, int place) {
        String all = style == PLAYSTATION ? "✕○□△" : style == NINTENDO ? "BAYX" : "ABXY";
        return all.substring(place, place + 1);
    }

    /** Signs of: move, select, back, play, add, menu, sections, filters. */
    static String[][] signs(Context c) {
        int s = style(c);
        int east = eastChooses(c) ? 1 : 0;
        return new String[][] {
                { "✥" }, { sign(s, east) }, { sign(s, 1 - east) }, { sign(s, 2) }, { sign(s, 3) },
                { s == NINTENDO ? "+" : "≡" },
                s == PLAYSTATION ? new String[] { "L1", "R1" } : s == NINTENDO ? new String[] { "L", "R" } : new String[] { "LB", "RB" },
                s == PLAYSTATION ? new String[] { "L2", "R2" } : s == NINTENDO ? new String[] { "ZL", "ZR" } : new String[] { "LT", "RT" },
        };
    }

    static final int[] ACTIONS = { R.string.gp_move, R.string.gp_select, R.string.gp_back, R.string.home_play,
            R.string.gp_add, R.string.gp_menu, R.string.gp_sections, R.string.gp_filters };
}
