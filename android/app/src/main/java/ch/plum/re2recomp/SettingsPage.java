package ch.plum.re2recomp;

import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The app-wide settings: appearance, controls, components, language, updates, logs and about. */
final class SettingsPage {
    private SettingsPage() {}

    static void build(HomeActivity a, LinearLayout into) {
        screen(a, into);
        appearance(a, into);
        library(a, into);
        components(a, into);
        controls(a, into);
        language(a, into);
        app(a, into);
    }

    private static TextView label(Context c, int text) {
        TextView t = Orion.text(c, c.getString(text), 13, Orion.INK_SOFT, false);
        t.setPadding(Orion.dp(c, 14), Orion.dp(c, 10), Orion.dp(c, 14), Orion.dp(c, 6));
        return t;
    }

    private static void pad(Context c, LinearLayout group, View v) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(Orion.dp(c, 10), 0, Orion.dp(c, 10), Orion.dp(c, 8));
        group.addView(v, p);
    }

    private static void add(Context c, LinearLayout into, View v) { into.addView(v, Orion.stack(c, 12)); }

    private static void appearance(HomeActivity a, LinearLayout into) {
        LinearLayout g = Orion.group(a, a.getString(R.string.set_appearance));
        g.addView(label(a, R.string.set_theme));
        pad(a, g, Orion.segmented(a, new String[] { a.getString(R.string.theme_dark), a.getString(R.string.theme_black),
                        a.getString(R.string.theme_light), a.getString(R.string.theme_system) },
                Look.prefs(a).getInt(Look.PREF_THEME, 0), i -> put(a, Look.PREF_THEME, i)));

        g.addView(label(a, R.string.set_accent));
        LinearLayout swatches = new LinearLayout(a);
        swatches.setGravity(Gravity.CENTER_VERTICAL);
        int now = Look.prefs(a).getInt(Look.PREF_ACCENT, 0);
        String[] names = a.getResources().getStringArray(R.array.accent_names);
        for (int i = 0; i < Look.ACCENT_COUNT; i++) {
            final int at = i;
            View s = new View(a);
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            d.setColor(Look.accent(a, i, Look.light(a)));
            if (i == now) d.setStroke(Orion.dp(a, 3), Orion.INK);
            s.setBackground(d);
            s.setFocusable(true);
            s.setContentDescription(names[i]);
            s.setOnClickListener(v -> put(a, Look.PREF_ACCENT, at));
            LinearLayout cell = new LinearLayout(a);
            cell.setGravity(Gravity.CENTER);
            cell.addView(s, new LinearLayout.LayoutParams(Orion.dp(a, 30), Orion.dp(a, 30)));
            swatches.addView(cell, new LinearLayout.LayoutParams(0, Orion.dp(a, 40), 1f));
        }
        pad(a, g, swatches);

        g.addView(Orion.switchRow(a, a.getString(R.string.set_fixed_nav), null,
                Look.prefs(a).getBoolean(Look.PREF_FIXED, false), on -> put(a, Look.PREF_FIXED, on)).view);
        g.addView(Orion.switchRow(a, a.getString(R.string.set_snow), null, SnowView.enabled(a), on -> {
            SnowView.setEnabled(a, on);
            a.rebuild();
        }).view);
        add(a, into, g);
    }

    private static void library(HomeActivity a, LinearLayout into) {
        LinearLayout g = Orion.group(a, a.getString(R.string.set_library));
        g.addView(Orion.switchRow(a, a.getString(R.string.set_small_covers), null,
                Look.prefs(a).getBoolean(Look.PREF_SMALL, false),
                on -> Look.prefs(a).edit().putBoolean(Look.PREF_SMALL, on).apply()).view);
        g.addView(label(a, R.string.set_trailer_net));
        pad(a, g, Orion.segmented(a, new String[] { a.getString(R.string.o_off), "Wi-Fi", a.getString(R.string.net_any) },
                a.trailerNetwork(), a::setTrailerNetwork));
        g.addView(Orion.switchRow(a, a.getString(R.string.set_trailer_sound), null, a.trailerSound(),
                a::setTrailerSound).view);
        add(a, into, g);
    }

    private static void components(HomeActivity a, LinearLayout into) {
        LinearLayout g = Orion.group(a, a.getString(R.string.set_components));
        g.addView(Orion.row(a, a.getString(R.string.set_vulkan), a.getString(R.string.set_vulkan_desc), "›", null,
                () -> a.openGame(Launcher.TAB_DRIVER)).view);
        boolean dll = FrameGen.hasDll(a);
        g.addView(Orion.row(a, "Lossless.dll", a.getString(R.string.fg_dll_desc),
                a.getString(dll ? R.string.fg_dll_ready : R.string.fg_dll_pick), null, a::pickDll).view);
        if (dll) g.addView(Orion.row(a, a.getString(R.string.fg_dll_remove), null, null, null, () -> {
            FrameGen.remove(a);
            a.rebuild();
        }).view);
        g.addView(Orion.row(a, a.getString(R.string.fg_title), a.getString(R.string.fg_settings_desc), "›", null,
                () -> a.openGame(Launcher.TAB_FRAMEGEN)).view);
        add(a, into, g);
    }

    private static void screen(HomeActivity a, LinearLayout into) {
        LinearLayout g = Orion.group(a, a.getString(R.string.set_rotation));
        pad(a, g, Orion.segmented(a, new String[] { a.getString(R.string.o_auto), a.getString(R.string.rot_portrait),
                        a.getString(R.string.rot_landscape) },
                Look.prefs(a).getInt(Look.PREF_ROTATION, 2), i -> {
                    Look.prefs(a).edit().putInt(Look.PREF_ROTATION, i).apply();
                    Look.rotate(a);
                }));
        g.addView(label(a, R.string.rot_note));
        add(a, into, g);
    }

    private static void controls(HomeActivity a, LinearLayout into) {
        LinearLayout g = Orion.group(a, a.getString(R.string.o_group_controls));
        g.addView(Orion.row(a, a.getString(R.string.gp_title), Gamepads.summary(a), "›", null,
                () -> a.openPage(SubPages.GAMEPAD)).view);
        g.addView(Orion.row(a, a.getString(R.string.set_controls), a.getString(R.string.set_controls_desc), "›", null,
                () -> a.openGame(Launcher.TAB_CONTROLS)).view);
        add(a, into, g);
    }

    private static void language(HomeActivity a, LinearLayout into) {
        LinearLayout g = Orion.group(a, a.getString(R.string.set_language));
        String[] codes = { "", "en", "de", "id" };
        String now = Look.prefs(a).getString(Look.PREF_LANG, "");
        int at = 0;
        for (int i = 0; i < codes.length; i++) if (codes[i].equals(now)) at = i;
        View s = Orion.segmented(a, new String[] { a.getString(R.string.theme_system), "English", "Deutsch",
                "Indonesia" }, at, i -> {
            Look.prefs(a).edit().putString(Look.PREF_LANG, codes[i]).apply();
            a.recreate();
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(Orion.dp(a, 10), Orion.dp(a, 8), Orion.dp(a, 10), Orion.dp(a, 8));
        g.addView(s, p);
        add(a, into, g);
    }

    private static void app(HomeActivity a, LinearLayout into) {
        LinearLayout g = Orion.group(a, a.getString(R.string.hub_cat_info));
        Orion.Row[] update = new Orion.Row[1];
        update[0] = Orion.row(a, a.getString(R.string.set_update), "Build " + BuildConfig.VERSION_CODE, "›", null,
                () -> Updater.check(a, true, s -> update[0].set(s)));
        g.addView(update[0].view);
        g.addView(Orion.row(a, a.getString(R.string.set_logs), a.getString(R.string.set_logs_desc), "›", null,
                () -> a.openGame(Launcher.TAB_TOOLS)).view);
        g.addView(Orion.row(a, a.getString(R.string.home_mods), null, "›", null,
                () -> a.startActivity(new Intent(a, ModsActivity.class).putExtra("game", Launcher.selected(a)))).view);
        g.addView(Orion.row(a, a.getString(R.string.about_title), DeviceInfo.phone() + " · " + BuildConfig.VERSION_NAME,
                "›", null, () -> a.openPage(SubPages.ABOUT)).view);
        add(a, into, g);
    }

    private static void put(HomeActivity a, String key, int value) {
        Look.prefs(a).edit().putInt(key, value).apply();
        a.recreate();
    }

    private static void put(HomeActivity a, String key, boolean value) {
        Look.prefs(a).edit().putBoolean(key, value).apply();
        a.rebuild();
    }
}
