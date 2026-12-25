package ch.plum.re2recomp;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;

import ch.plum.re2recomp.hud.HudItem;
import ch.plum.re2recomp.hud.HudSettings;
import ch.plum.re2recomp.hud.HudSettingsKt;
import ch.plum.re2recomp.hud.PerformanceHud;

/**
 * The app-wide settings, laid out as in Machlator: a searchable list of categories and the chosen category beside it
 * (on a narrow screen, on a page of its own).
 */
final class SettingsPage {
    private SettingsPage() {}

    static final int APPEARANCE = 0, HUD = 1, CONTROLS = 2, COMPONENTS = 3, LIBRARY = 4, LANGUAGE = 5, UPDATES = 6,
            ABOUT = 7;
    static final int SECTIONS = 8;

    private static final int[] TITLES = { R.string.set_appearance, R.string.set_hud, R.string.o_group_controls,
            R.string.set_components, R.string.set_library, R.string.set_language, R.string.set_updates,
            R.string.hub_cat_info };

    private static String summary(Context c, int section) {
        SharedPreferences p = Look.prefs(c);
        switch (section) {
            case APPEARANCE: {
                int[] themes = { R.string.theme_dark, R.string.theme_black, R.string.theme_light, R.string.theme_system };
                String[] accents = c.getResources().getStringArray(R.array.accent_names);
                return c.getString(themes[p.getInt(Look.PREF_THEME, 0)]) + " · " + accents[p.getInt(Look.PREF_ACCENT, 0)];
            }
            case HUD: {
                HudSettings h = HudSettings.Companion.load(p, true);
                return h.getStyle() == PerformanceHud.Style.OFF ? c.getString(R.string.o_off) : layoutName(c, h.getStyle());
            }
            case CONTROLS: return Gamepads.summary(c);
            case COMPONENTS: return c.getString(R.string.set_vulkan);
            case LIBRARY: return c.getString(R.string.set_trailer_net);
            case LANGUAGE: {
                String now = p.getString(Look.PREF_LANG, "");
                return "en".equals(now) ? "English" : "de".equals(now) ? "Deutsch" : "id".equals(now) ? "Indonesia"
                        : c.getString(R.string.theme_system);
            }
            case UPDATES: return version();
            default: return DeviceInfo.phone();
        }
    }

    private static String version() { return BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")"; }

    // ---- the list of categories -------------------------------------------------------------------------------

    /** [selected] is the category shown beside the list, or -1 when the list is alone on the page. */
    static void list(HomeActivity a, LinearLayout into, int selected) {
        into.addView(Orion.text(a, a.getString(R.string.nav_settings), 26, Orion.INK, true));
        EditText find = new EditText(a);
        find.setHint(R.string.set_find);
        find.setSingleLine(true);
        find.setTextSize(14);
        find.setTextColor(Orion.INK);
        find.setHintTextColor(Orion.INK_FAINT);
        find.setBackground(Orion.pill(Orion.CARD, Orion.HAIRLINE, 24, a));
        find.setPadding(Orion.dp(a, 18), Orion.dp(a, 11), Orion.dp(a, 18), Orion.dp(a, 11));
        find.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        into.addView(find, Orion.stack(a, 12));

        View[] rows = new View[SECTIONS];
        String[] words = new String[SECTIONS];
        for (int i = 0; i < SECTIONS; i++) {
            final int at = i;
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Orion.dp(a, 10), Orion.dp(a, 9), Orion.dp(a, 10), Orion.dp(a, 9));
            row.addView(new SettingsViews.Icon(a, i), new LinearLayout.LayoutParams(Orion.dp(a, 40), Orion.dp(a, 40)));
            LinearLayout names = new LinearLayout(a);
            names.setOrientation(LinearLayout.VERTICAL);
            names.setPadding(Orion.dp(a, 14), 0, 0, 0);
            names.addView(Orion.text(a, a.getString(TITLES[i]), 15, Orion.INK, false));
            String sub = summary(a, i);
            TextView s = Orion.text(a, sub, 12, Orion.INK_SOFT, false);
            s.setSingleLine(true);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            s.setPadding(0, Orion.dp(a, 4), 0, 0);
            names.addView(s);
            row.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
            row.setFocusable(true);
            row.setSelected(i == selected);
            Orion.press(row, i == selected ? Orion.ACCENT_SOFT : 0, 0, 18);
            row.setOnClickListener(v -> a.openSection(at));
            rows[i] = row;
            words[i] = (a.getString(TITLES[i]) + " " + sub + " " + a.getResources().getStringArray(R.array.set_keywords)[i])
                    .toLowerCase(Locale.ROOT);
            into.addView(row, Orion.stack(a, 4));
        }
        find.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                String q = s.toString().trim().toLowerCase(Locale.ROOT);
                for (int i = 0; i < SECTIONS; i++) rows[i].setVisibility(words[i].contains(q) ? View.VISIBLE : View.GONE);
            }
        });
    }

    // ---- one category -----------------------------------------------------------------------------------------

    static void section(HomeActivity a, LinearLayout into, int section, boolean back) {
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        if (back) {
            TextView b = Orion.round(a, "‹", 40, a::onBackPressed);
            b.setFocusable(true);
            head.addView(b);
        }
        TextView t = Orion.text(a, a.getString(TITLES[section]), 24, Orion.INK, true);
        t.setPadding(back ? Orion.dp(a, 14) : 0, 0, 0, 0);
        head.addView(t);
        into.addView(head, new LinearLayout.LayoutParams(-1, -2));
        switch (section) {
            case APPEARANCE: appearance(a, into); screen(a, into); break;
            case HUD: hud(a, into); break;
            case CONTROLS: controls(a, into); break;
            case COMPONENTS: components(a, into); break;
            case LIBRARY: library(a, into); break;
            case LANGUAGE: language(a, into); break;
            case UPDATES: updates(a, into); break;
            default: about(a, into);
        }
    }

    private static TextView label(Context c, int text) {
        TextView t = Orion.text(c, c.getString(text), 13, Orion.INK_SOFT, false);
        t.setPadding(Orion.dp(c, 14), Orion.dp(c, 10), Orion.dp(c, 14), Orion.dp(c, 6));
        return t;
    }

    private static void pad(Context c, LinearLayout group, View v) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(Orion.dp(c, 10), Orion.dp(c, 8), Orion.dp(c, 10), Orion.dp(c, 8));
        group.addView(v, p);
    }

    private static void add(Context c, LinearLayout into, View v) { into.addView(v, Orion.stack(c, 12)); }

    private static void appearance(HomeActivity a, LinearLayout into) {
        add(a, into, label(a, R.string.set_theme));
        LinearLayout themes = Orion.group(a, null);
        pad(a, themes, SettingsViews.themes(a, new String[] { a.getString(R.string.theme_dark),
                        a.getString(R.string.theme_black), a.getString(R.string.theme_light),
                        a.getString(R.string.theme_system) },
                Look.prefs(a).getInt(Look.PREF_THEME, 0), i -> put(a, Look.PREF_THEME, i)));
        into.addView(themes);

        add(a, into, label(a, R.string.set_accent));
        LinearLayout colors = Orion.group(a, null);
        pad(a, colors, SettingsViews.accents(a, a.getResources().getStringArray(R.array.accent_names),
                Look.prefs(a).getInt(Look.PREF_ACCENT, 0), i -> put(a, Look.PREF_ACCENT, i)));
        into.addView(colors);

        LinearLayout g = Orion.group(a, null);
        g.addView(Orion.switchRow(a, a.getString(R.string.set_fixed_nav), null,
                Look.prefs(a).getBoolean(Look.PREF_FIXED, false), on -> put(a, Look.PREF_FIXED, on)).view);
        g.addView(Orion.switchRow(a, a.getString(R.string.set_snow), null, SnowView.enabled(a), on -> {
            SnowView.setEnabled(a, on);
            a.rebuild();
        }).view);
        add(a, into, g);
    }

    // ---- HUD --------------------------------------------------------------------------------------------------

    private static String layoutName(Context c, PerformanceHud.Style s) {
        return c.getString(s == PerformanceHud.Style.FPS ? R.string.hud_layout_fps
                : s == PerformanceHud.Style.PANEL ? R.string.hud_layout_panel : R.string.hud_layout_line);
    }

    private static HudSettings hudNow(Context c) { return HudSettings.Companion.load(Look.prefs(c), true); }

    private static void saveHud(Context c, PerformanceHud.Style style, float backing, float scale) {
        HudSettings h = hudNow(c);
        h.copy(style, h.getCorner(), backing, scale, h.getItems()).save(Look.prefs(c));
    }

    private static void hud(HomeActivity a, LinearLayout into) {
        SharedPreferences p = Look.prefs(a);
        HudSettings s = hudNow(a);
        boolean shown = s.getStyle() != PerformanceHud.Style.OFF;

        LinearLayout g = Orion.group(a, null);
        g.addView(Orion.switchRow(a, a.getString(R.string.hud_over), a.getString(R.string.hud_over_desc), shown, on -> {
            HudSettings h = hudNow(a);
            saveHud(a, on ? PerformanceHud.Style.BAR : PerformanceHud.Style.OFF, h.getBacking(), h.getScale());
            a.rebuild();
        }).view);
        if (shown) {
            PerformanceHud.Style[] layouts = { PerformanceHud.Style.BAR, PerformanceHud.Style.PANEL,
                    PerformanceHud.Style.FPS };
            String[] names = new String[layouts.length];
            int at = 0;
            for (int i = 0; i < layouts.length; i++) {
                names[i] = layoutName(a, layouts[i]);
                if (layouts[i] == s.getStyle()) at = i;
            }
            g.addView(SubPages.choice(a, R.string.hud_layout, null, names, at, i -> {
                HudSettings h = hudNow(a);
                saveHud(a, layouts[i], h.getBacking(), h.getScale());
            }));
        }

        // size 60 to 200 % in steps of 10, opacity 20 to 100 %
        pad(a, g, slider(a, R.string.hud_size, 14, Math.round((s.getScale() - HudSettings.SMALLEST) * 10),
                v -> 60 + v * 10, v -> {
                    HudSettings h = hudNow(a);
                    saveHud(a, h.getStyle(), h.getBacking(), HudSettings.SMALLEST + v / 10f);
                }));
        pad(a, g, slider(a, R.string.hud_opacity, 16, Math.round((HudExtras.opacity(p) - 0.2f) * 20),
                v -> 20 + v * 5, v -> p.edit().putFloat(HudExtras.OPACITY, 0.2f + v * 0.05f).apply()));

        g.addView(Orion.switchRow(a, a.getString(R.string.hud_background), a.getString(R.string.hud_background_desc),
                s.getBacking() > 0f, on -> {
                    HudSettings h = hudNow(a);
                    saveHud(a, h.getStyle(), on ? 0.4f : 0f, h.getScale());
                }).view);
        g.addView(Orion.switchRow(a, a.getString(R.string.hud_lock), a.getString(R.string.hud_lock_desc),
                p.getBoolean(HudExtras.LOCKED, false),
                on -> p.edit().putBoolean(HudExtras.LOCKED, on).apply()).view);
        g.addView(Orion.row(a, a.getString(R.string.hud_reset_place), null, null, null,
                () -> HudExtras.resetPlace(p)).view);
        add(a, into, g);

        add(a, into, label(a, R.string.o_hud_items));
        LinearLayout items = Orion.group(a, null);
        for (HudItem item : HudItem.values()) {
            if (!HudSettingsKt.getAvailable(item)) continue;
            items.addView(Orion.switchRow(a, item.getLabel(), null, s.getItems().contains(item),
                    v -> hudNow(a).toggled(item).save(p)).view);
        }
        into.addView(items);
    }

    private interface Percent { int of(int step); }

    private static LinearLayout slider(Context c, int name, int steps, int at, Percent percent, Orion.Change<Integer> pick) {
        LinearLayout l = Orion.slider(c, c.getString(name), percent.of(at) + " %", steps, at, null, null);
        TextView value = Orion.sliderValue(l);
        ((SeekBar) l.getChildAt(1)).setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) {
                value.setText(percent.of(v) + " %");
                if (user) pick.on(v);
            }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        });
        return l;
    }

    // ---- version and updates ----------------------------------------------------------------------------------

    private static void updates(HomeActivity a, LinearLayout into) {
        SharedPreferences p = Look.prefs(a);
        LinearLayout card = Orion.group(a, null);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Orion.dp(a, 20), Orion.dp(a, 18), Orion.dp(a, 16), Orion.dp(a, 18));
        LinearLayout text = new LinearLayout(a);
        text.setOrientation(LinearLayout.VERTICAL);
        text.addView(Orion.text(a, BuildConfig.VERSION_NAME, 36, Orion.INK, true));
        long at = p.getLong(Updater.PREF_CHECKED, 0);
        String time = at == 0 ? "–" : DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(at));
        String state = Updater.checking ? a.getString(R.string.up_checking)
                : Updater.error != null ? a.getString(R.string.up_check_failed, Updater.error)
                : Updater.latest != null && Updater.latest.newer() ? a.getString(R.string.up_available, Updater.latest.title)
                : at == 0 ? a.getString(R.string.up_never) : a.getString(R.string.up_latest, time);
        TextView line = Orion.text(a, "Build " + BuildConfig.VERSION_CODE + " · " + state, 13, Orion.INK_SOFT, false);
        line.setPadding(0, Orion.dp(a, 8), 0, 0);
        text.addView(line);
        card.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        TextView again = Orion.round(a, "↻", 48, () -> {
            Updater.check(a, a::refreshSettings);
            a.rebuild();
        });
        again.setTextSize(22);
        again.setFocusable(true);
        again.setContentDescription(a.getString(R.string.set_update));
        card.addView(again);
        add(a, into, card);

        if (Updater.latest != null && Updater.latest.newer()) {
            Updater.Release r = Updater.latest;
            add(a, into, Orion.button(a, a.getString(R.string.up_see, Updater.megabytes(r.size)), true,
                    () -> Updater.show(a, r)));
        }

        LinearLayout g = Orion.group(a, null);
        int channel = p.getInt(Updater.PREF_CHANNEL, 0);
        g.addView(SubPages.choice(a, R.string.up_channel,
                a.getString(channel == 0 ? R.string.up_stable_desc : R.string.up_testing_desc),
                new String[] { a.getString(R.string.up_stable), a.getString(R.string.up_testing) }, channel, i -> {
                    p.edit().putInt(Updater.PREF_CHANNEL, i).apply();
                    Updater.check(a, a::refreshSettings);
                }));
        g.addView(Orion.switchRow(a, a.getString(R.string.up_at_start), a.getString(R.string.up_at_start_desc),
                p.getBoolean(Updater.PREF_AUTO, true),
                on -> p.edit().putBoolean(Updater.PREF_AUTO, on).apply()).view);
        add(a, into, g);
        add(a, into, label(a, R.string.up_source));
    }

    // ---- the other categories ---------------------------------------------------------------------------------

    private static void library(HomeActivity a, LinearLayout into) {
        LinearLayout g = Orion.group(a, null);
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
        LinearLayout g = Orion.group(a, null);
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
                Look.prefs(a).getInt(Look.PREF_ROTATION, 0), i -> {
                    Look.prefs(a).edit().putInt(Look.PREF_ROTATION, i).apply();
                    Look.rotate(a);
                }));
        g.addView(label(a, R.string.rot_note));
        add(a, into, g);
    }

    private static void controls(HomeActivity a, LinearLayout into) {
        LinearLayout g = Orion.group(a, null);
        g.addView(Orion.row(a, a.getString(R.string.gp_title), Gamepads.summary(a), "›", null,
                () -> a.openPage(SubPages.GAMEPAD)).view);
        g.addView(Orion.row(a, a.getString(R.string.set_controls), a.getString(R.string.set_controls_desc), "›", null,
                () -> a.openGame(Launcher.TAB_CONTROLS)).view);
        add(a, into, g);
    }

    private static void language(HomeActivity a, LinearLayout into) {
        LinearLayout g = Orion.group(a, null);
        String[] codes = { "", "en", "de", "id" };
        String now = Look.prefs(a).getString(Look.PREF_LANG, "");
        int at = 0;
        for (int i = 0; i < codes.length; i++) if (codes[i].equals(now)) at = i;
        pad(a, g, Orion.segmented(a, new String[] { a.getString(R.string.theme_system), "English", "Deutsch",
                "Indonesia" }, at, i -> {
            Look.prefs(a).edit().putString(Look.PREF_LANG, codes[i]).apply();
            a.recreate();
        }));
        add(a, into, g);
    }

    private static void about(HomeActivity a, LinearLayout into) {
        LinearLayout g = Orion.group(a, null);
        g.addView(Orion.row(a, a.getString(R.string.set_logs), a.getString(R.string.set_logs_desc), "›", null,
                () -> a.openGame(Launcher.TAB_TOOLS)).view);
        g.addView(Orion.row(a, a.getString(R.string.home_mods), null, "›", null,
                () -> a.startActivity(new Intent(a, ModsActivity.class).putExtra("game", Launcher.selected(a)))).view);
        g.addView(Orion.row(a, a.getString(R.string.about_title), DeviceInfo.phone() + " · " + version(),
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
