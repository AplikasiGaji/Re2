package ch.plum.re2recomp;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

import ch.plum.re2recomp.hud.BatteryPower;
import ch.plum.re2recomp.hud.HudItem;
import ch.plum.re2recomp.hud.HudSettings;
import ch.plum.re2recomp.hud.HudSettingsKt;
import ch.plum.re2recomp.hud.PerformanceHud;
import ch.plum.re2recomp.hud.PowerPlan;

/**
 * The menu over a running game, after Orion's: a pane of glass in the upper left corner with the game seen around it.
 * Pages: Display (Colour, Frame rate, resolution and graphics at next start), Orion-style HUD, Power, Touch controls.
 * Everything but resolution and graphics preset applies at once and is remembered.
 */
final class GameMenu extends FrameLayout {
    enum Page { MAIN, DISPLAY, COLOUR, FRAMES, HUD, POWER, CONTROLS, FRAMEGEN, SKIP }

    private final Re2Activity game;
    private final SharedPreferences prefs;
    private final LinearLayout panel;
    private final LinearLayout body;
    private final TextView title;
    private final TextView back;
    private Page page = Page.MAIN;
    private final Handler ticker = new Handler(Looper.getMainLooper());
    private Runnable tick;
    private BatteryPower battery;

    GameMenu(Re2Activity game, SharedPreferences prefs) {
        super(game);
        this.game = game;
        this.prefs = prefs;
        Context c = game;
        setVisibility(GONE);

        // the scrim: a tap outside the pane goes back to the game
        View scrim = new View(c);
        scrim.setBackgroundColor(0x59000000);
        scrim.setOnClickListener(v -> close());
        addView(scrim, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(Orion.pill((Orion.NIGHT & 0x00FFFFFF) | 0xF0000000, Orion.HAIRLINE, 24, c));
        panel.setPadding(Orion.dp(c, 12), Orion.dp(c, 8), Orion.dp(c, 12), Orion.dp(c, 10));
        panel.setClickable(true); // swallows taps so the scrim does not close the menu

        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        back = Orion.round(c, "‹", 32, () -> open(parentOf(page)));
        title = Orion.text(c, "", 17, Orion.INK, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView close = Orion.round(c, "✕", 32, this::close);
        head.addView(back);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams tp = (LinearLayout.LayoutParams) title.getLayoutParams();
        tp.leftMargin = Orion.dp(c, 10);
        tp.rightMargin = Orion.dp(c, 8);
        head.addView(close);
        panel.addView(head, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Orion.dp(c, 44)));

        body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(body);
        panel.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        int width = Math.min(Orion.dp(c, 348), c.getResources().getDisplayMetrics().widthPixels / 2 + Orion.dp(c, 40));
        LayoutParams pl = new LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START | Gravity.TOP);
        pl.setMargins(Orion.dp(c, 10), Orion.dp(c, 10), 0, Orion.dp(c, 10));
        addView(panel, pl);
    }

    boolean isOpen() { return getVisibility() == VISIBLE; }

    void open(Page p) {
        page = p;
        setVisibility(VISIBLE);
        stopTick();
        body.removeAllViews();
        Context c = game;
        back.setVisibility(p == Page.MAIN ? GONE : VISIBLE);
        title.setText(titleOf(p));
        switch (p) {
            case MAIN: main(c); break;
            case DISPLAY: display(c); break;
            case COLOUR: colour(c); break;
            case FRAMES: frames(c); break;
            case HUD: hud(c); break;
            case POWER: power(c); break;
            case CONTROLS: controls(c); break;
            case FRAMEGEN: frameGen(c); break;
            case SKIP: skip(c); break;
        }
    }

    void close() {
        stopTick();
        setVisibility(GONE);
        game.menuClosed();
    }

    private Page parentOf(Page p) {
        return (p == Page.COLOUR || p == Page.FRAMES) ? Page.DISPLAY : Page.MAIN;
    }

    /** Back key / B button inside the menu: one page up, or out. */
    void back() {
        if (page == Page.MAIN) close(); else open(parentOf(page));
    }

    private String titleOf(Page p) {
        switch (p) {
            case DISPLAY: return game.getString(R.string.o_display);
            case COLOUR: return game.getString(R.string.o_colour);
            case FRAMES: return game.getString(R.string.o_frame_rate);
            case HUD: return game.getString(R.string.o_hud);
            case POWER: return game.getString(R.string.o_power);
            case CONTROLS: return game.getString(R.string.o_touch_controls);
            case FRAMEGEN: return game.getString(R.string.fg_title);
            case SKIP: return game.getString(R.string.skip_title);
            default: return game.getString(R.string.app_name);
        }
    }

    private void add(View v, int topDp) { body.addView(v, Orion.stack(game, topDp)); }

    // ---- skip cutscene ----------------------------------------------------------------------------------------

    private void skip(Context c) {
        LinearLayout g = Orion.group(c, null);
        int[] speeds = { 2, 4, 8 };
        int now = prefs.getInt(Re2Activity.PREF_SKIP_SPEED, 4);
        g.addView(Orion.segmented(c, new String[] { "2×", "4×", "8×" }, now == 2 ? 0 : now == 8 ? 2 : 1, i -> {
            prefs.edit().putInt(Re2Activity.PREF_SKIP_SPEED, speeds[i]).apply();
            game.setSkipping(game.isSkipping());
        }), withMargin(c, 8, 8, 8, 8));
        g.addView(Orion.switchRow(c, c.getString(R.string.skip_now), c.getString(R.string.skip_note), game.isSkipping(),
                game::setSkipping).view);
        g.addView(Orion.switchRow(c, c.getString(R.string.skip_button), c.getString(R.string.skip_button_note),
                prefs.getBoolean(Re2Activity.PREF_SKIP_BUTTON, true), on -> {
                    prefs.edit().putBoolean(Re2Activity.PREF_SKIP_BUTTON, on).apply();
                    game.updateSkipButton();
                }).view);
        add(g, 2);
    }

    // ---- main -------------------------------------------------------------------------------------------------

    private void main(Context c) {
        LinearLayout g = Orion.group(c, null);
        g.addView(Orion.row(c, c.getString(R.string.skip_title), null,
                c.getString(game.isSkipping() ? R.string.o_on : R.string.o_off), chevron(c), () -> open(Page.SKIP)).view);
        g.addView(Orion.row(c, c.getString(R.string.o_display), null, null, chevron(c), () -> open(Page.DISPLAY)).view);
        g.addView(Orion.row(c, c.getString(R.string.fg_title), null, frameGenSummary(c), chevron(c), () -> open(Page.FRAMEGEN)).view);
        g.addView(Orion.row(c, c.getString(R.string.o_hud), null, hudSummary(c), chevron(c), () -> open(Page.HUD)).view);
        g.addView(Orion.row(c, c.getString(R.string.o_power), null, null, chevron(c), () -> open(Page.POWER)).view);
        g.addView(Orion.row(c, c.getString(R.string.o_touch_controls), null, touchLabel(c, game.touchMode()), chevron(c), () -> open(Page.CONTROLS)).view);
        g.addView(Orion.row(c, c.getString(R.string.set_snow), null, c.getString(SnowView.enabled(c) ? R.string.o_on : R.string.o_off), null, () -> {
            SnowView.setEnabled(c, !SnowView.enabled(c));
            open(Page.MAIN);
        }).view);
        add(g, 2);
        add(Orion.button(c, c.getString(R.string.o_resume), true, this::close), 12);
        add(Orion.button(c, c.getString(R.string.o_quit), false, game::quitToLauncher), 8);
    }

    private TextView chevron(Context c) { return Orion.text(c, "›", 20, Orion.INK_FAINT, false); }

    private String hudSummary(Context c) {
        HudSettings s = game.hudSettings();
        return s.getStyle() == PerformanceHud.Style.OFF ? c.getString(R.string.o_off) : s.getStyle().getLabel();
    }

    private String touchLabel(Context c, String mode) {
        return "on".equals(mode) ? c.getString(R.string.o_on) : "off".equals(mode) ? c.getString(R.string.o_off) : c.getString(R.string.o_auto);
    }

    // ---- display ----------------------------------------------------------------------------------------------

    private void display(Context c) {
        String preset = game.gradePreset();
        int pi = ColorGrade.indexOf(preset);
        String colourValue = pi < 0 ? c.getString(R.string.o_off) : c.getString(ColorGrade.ALL[pi].labelRes) + " " + game.gradeStrength() + " %";
        int fps = game.fpsLimit();
        perfSwitch(c, () -> postDelayed(() -> { if (page == Page.DISPLAY) open(Page.DISPLAY); }, 250));
        LinearLayout g = Orion.group(c, null);
        g.addView(Orion.row(c, c.getString(R.string.o_colour), null, colourValue, chevron(c), () -> open(Page.COLOUR)).view);
        g.addView(Orion.row(c, c.getString(R.string.o_frame_rate), null, fps > 0 ? fps + " FPS" : c.getString(R.string.o_no_limit), chevron(c), () -> open(Page.FRAMES)).view);
        add(g, 2);

        // what the render surface and the DXVK settings take only at the next start
        LinearLayout next = Orion.group(c, c.getString(R.string.o_next_start));
        String res = prefs.getString(Launcher.PREF_RES, "720");
        String[] resNames = {"540p", "720p", "900p", "1080p", c.getString(R.string.o_native)};
        String[] resKeys = {"540", "720", "900", "1080", "native"};
        int ri = 1;
        for (int i = 0; i < resKeys.length; i++) if (resKeys[i].equals(res)) ri = i;
        TextView rl = Orion.text(c, c.getString(R.string.o_resolution), 13, Orion.INK_SOFT, false);
        rl.setPadding(Orion.dp(c, 14), Orion.dp(c, 8), 0, Orion.dp(c, 4));
        next.addView(rl);
        LinearLayout rs = Orion.segmented(c, resNames, ri, i -> prefs.edit().putString(Launcher.PREF_RES, resKeys[i]).apply());
        next.addView(rs, withMargin(c, 8, 0, 8, 6));
        String preset2 = prefs.getString(Launcher.PREF_PRESET, "balanced");
        String[] gp = {"low", "balanced", "high"};
        int gi = 1;
        for (int i = 0; i < gp.length; i++) if (gp[i].equals(preset2)) gi = i;
        TextView gl = Orion.text(c, c.getString(R.string.o_graphics), 13, Orion.INK_SOFT, false);
        gl.setPadding(Orion.dp(c, 14), Orion.dp(c, 6), 0, Orion.dp(c, 4));
        next.addView(gl);
        next.addView(Orion.segmented(c, new String[]{c.getString(R.string.o_low), c.getString(R.string.o_balanced), c.getString(R.string.o_high)}, gi,
                i -> prefs.edit().putString(Launcher.PREF_PRESET, gp[i]).apply()), withMargin(c, 8, 0, 8, 8));
        add(next, 10);
    }

    // ---- frame generation -------------------------------------------------------------------------------------

    private String frameGenSummary(Context c) {
        int m = FrameGen.multiplier(prefs);
        return m < 2 ? c.getString(R.string.o_off) : m + "×";
    }

    /** LSFG changes at once; win-fg is put into Vulkan when the game starts, so its choice waits for the next start. */
    private void frameGen(Context c) {
        boolean live = game.lsfgRun();
        int fg = FrameGen.multiplier(prefs);
        LinearLayout g = Orion.group(c, live ? null : c.getString(R.string.o_next_start));
        TextView fl = Orion.text(c, c.getString(R.string.fg_frames), 13, Orion.INK_SOFT, false);
        fl.setPadding(Orion.dp(c, 14), Orion.dp(c, 8), 0, Orion.dp(c, 4));
        g.addView(fl);
        g.addView(Orion.segmented(c, new String[]{c.getString(R.string.o_off), "2×", "3×", "4×"}, fg < 2 ? 0 : Math.min(3, fg - 1), i -> {
            int m = i == 0 ? 0 : i + 1;
            if (live) game.setFrameGen(m, FrameGen.flow(prefs), FrameGen.light(prefs));
            else prefs.edit().putInt(Launcher.PREF_FRAMEGEN, m).apply();
        }), withMargin(c, 8, 0, 8, 8));
        if (live) {
            String[] flows = {"25 %", "50 %", "75 %", "100 %"};
            TextView tl = Orion.text(c, c.getString(R.string.fg_flow_title), 13, Orion.INK_SOFT, false);
            tl.setPadding(Orion.dp(c, 14), Orion.dp(c, 6), 0, Orion.dp(c, 4));
            g.addView(tl);
            g.addView(Orion.segmented(c, flows, Math.max(0, Math.min(3, FrameGen.flow(prefs) / 25 - 1)),
                    i -> game.setFrameGen(FrameGen.multiplier(prefs), (i + 1) * 25, FrameGen.light(prefs))),
                    withMargin(c, 8, 0, 8, 8));
            g.addView(Orion.switchRow(c, c.getString(R.string.fg_light_title), c.getString(R.string.fg_light_desc),
                    FrameGen.light(prefs), on -> game.setFrameGen(FrameGen.multiplier(prefs), FrameGen.flow(prefs), on)).view);
        }
        add(g, 2);
        TextView note = Orion.text(c, c.getString(live ? R.string.fg_note : R.string.fg_note_winfg), 11, Orion.INK_FAINT, false);
        note.setPadding(Orion.dp(c, 6), Orion.dp(c, 4), Orion.dp(c, 6), 0);
        add(note, 8);
        if (live) {
            Orion.Row state = Orion.row(c, c.getString(R.string.fg_state), null, game.frameGenStatus(), null, null);
            add(state.view, 6);
            tick = new Runnable() {
                @Override public void run() {
                    state.set(game.frameGenStatus());
                    ticker.postDelayed(this, 500);
                }
            };
            ticker.post(tick);
        }
    }

    private LinearLayout.LayoutParams withMargin(Context c, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(Orion.dp(c, l), Orion.dp(c, t), Orion.dp(c, r), Orion.dp(c, b));
        return p;
    }

    // ---- colour -----------------------------------------------------------------------------------------------

    private void colour(Context c) {
        String[] labels = new String[ColorGrade.ALL.length + 1];
        labels[0] = c.getString(R.string.o_off);
        for (int i = 0; i < ColorGrade.ALL.length; i++) labels[i + 1] = c.getString(ColorGrade.ALL[i].labelRes);
        int at = ColorGrade.indexOf(game.gradePreset()) + 1;
        final LinearLayout[] strength = new LinearLayout[1];
        add(Orion.tiles(c, labels, at, 3, i -> {
            game.setGrade(i == 0 ? "off" : ColorGrade.ALL[i - 1].id, game.gradeStrength());
            strength[0].setVisibility(i == 0 ? GONE : VISIBLE);
        }), 2);
        int s = game.gradeStrength();
        strength[0] = Orion.slider(c, c.getString(R.string.o_strength), s + " %", 20, s / 5, v -> game.setGrade(game.gradePreset(), v * 5), null);
        final TextView val = Orion.sliderValue(strength[0]);
        // the label follows the thumb
        ((android.widget.SeekBar) strength[0].getChildAt(1)).setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int v, boolean user) {
                val.setText(v * 5 + " %");
                if (user) game.setGrade(game.gradePreset(), v * 5);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {}
        });
        strength[0].setVisibility(at == 0 ? GONE : VISIBLE);
        add(strength[0], 10);
        TextView note = Orion.text(c, c.getString(R.string.o_colour_note), 11, Orion.INK_FAINT, false);
        note.setPadding(Orion.dp(c, 6), Orion.dp(c, 4), Orion.dp(c, 6), 0);
        add(note, 8);
    }

    // ---- frame rate -------------------------------------------------------------------------------------------

    private static final int[] CHOICES = {30, 45, 60, 90, 120};

    private void frames(Context c) {
        int limit = game.fpsLimit();
        LinearLayout g = Orion.group(c, null);
        final int[] choice = {limit > 0 ? limit : game.lastFpsChoice()};
        final LinearLayout[] slider = new LinearLayout[1];
        final LinearLayout[] tiles = new LinearLayout[1];
        Orion.Row sw = Orion.switchRow(c, c.getString(R.string.o_limit_fps), c.getString(R.string.o_limit_fps_detail), limit > 0, on -> {
            game.setFpsLimit(on ? choice[0] : 0);
            slider[0].setVisibility(on ? VISIBLE : GONE);
            tiles[0].setVisibility(on ? VISIBLE : GONE);
        });
        g.addView(sw.view);
        add(g, 2);
        slider[0] = Orion.slider(c, c.getString(R.string.o_fps), String.valueOf(choice[0]), 45, (choice[0] - 15) / 5, null, null);
        final TextView val = Orion.sliderValue(slider[0]);
        ((android.widget.SeekBar) slider[0].getChildAt(1)).setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int v, boolean user) {
                int f = 15 + v * 5;
                val.setText(String.valueOf(f));
                if (user) { choice[0] = f; game.setFpsLimit(f); }
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {}
        });
        add(slider[0], 10);
        String[] names = new String[CHOICES.length];
        int sel = -1;
        for (int i = 0; i < CHOICES.length; i++) { names[i] = String.valueOf(CHOICES[i]); if (CHOICES[i] == choice[0]) sel = i; }
        tiles[0] = Orion.tiles(c, names, sel, 5, i -> {
            choice[0] = CHOICES[i];
            game.setFpsLimit(CHOICES[i]);
            android.widget.SeekBar sb = (android.widget.SeekBar) slider[0].getChildAt(1);
            sb.setProgress((CHOICES[i] - 15) / 5);
        });
        add(tiles[0], 8);
        slider[0].setVisibility(limit > 0 ? VISIBLE : GONE);
        tiles[0].setVisibility(limit > 0 ? VISIBLE : GONE);
    }

    // ---- HUD --------------------------------------------------------------------------------------------------

    private void perfSwitch(Context c, Runnable after) {
        LinearLayout g = Orion.group(c, null);
        g.addView(Orion.switchRow(c, c.getString(R.string.perf_mode), c.getString(R.string.o_perf_detail),
                game.perfMode(), on -> { game.setPerfMode(on); if (after != null) after.run(); }).view);
        add(g, 2);
    }

    private void hud(Context c) {
        perfSwitch(c, null);
        HudSettings s = game.hudSettings();
        PerformanceHud.Style[] styles = PerformanceHud.Style.values();
        String[] sl = new String[styles.length];
        for (int i = 0; i < styles.length; i++) sl[i] = styles[i].getLabel();
        int si = 0;
        for (int i = 0; i < styles.length; i++) if (styles[i] == s.getStyle()) si = i;
        add(Orion.segmented(c, sl, si, i -> game.setHud(game.hudSettings().copy(styles[i], game.hudSettings().getCorner(),
                game.hudSettings().getBacking(), game.hudSettings().getScale(), game.hudSettings().getItems()))), 2);

        PerformanceHud.Corner[] corners = PerformanceHud.Corner.values();
        String[] cl = new String[corners.length];
        int ci = 0;
        for (int i = 0; i < corners.length; i++) { cl[i] = corners[i].getMark(); if (corners[i] == s.getCorner()) ci = i; }
        TextView cap = Orion.text(c, c.getString(R.string.o_position), 13, Orion.INK_SOFT, false);
        cap.setPadding(Orion.dp(c, 6), 0, 0, 0);
        add(cap, 12);
        add(Orion.segmented(c, cl, ci, i -> {
            game.resetHudPlace();
            game.setHud(game.hudSettings().copy(game.hudSettings().getStyle(), corners[i],
                    game.hudSettings().getBacking(), game.hudSettings().getScale(), game.hudSettings().getItems()));
        }), 4);
        LinearLayout lock = Orion.group(c, null);
        lock.addView(Orion.switchRow(c, c.getString(R.string.hud_lock), c.getString(R.string.hud_lock_desc),
                game.hudLocked(), game::setHudLocked).view);
        add(lock, 10);

        int backing = Math.round(s.getBacking() * 100);
        LinearLayout bs = Orion.slider(c, c.getString(R.string.o_backing), backing + " %", 20, backing / 5, null, null);
        final TextView bv = Orion.sliderValue(bs);
        ((android.widget.SeekBar) bs.getChildAt(1)).setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int v, boolean user) {
                bv.setText(v * 5 + " %");
                if (user) { HudSettings h = game.hudSettings(); game.setHud(h.copy(h.getStyle(), h.getCorner(), v * 5 / 100f, h.getScale(), h.getItems())); }
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {}
        });
        add(bs, 10);

        // scale 0.6 .. 2.0 in steps of 0.1
        int sc = Math.round((s.getScale() - HudSettings.SMALLEST) * 10);
        LinearLayout ss = Orion.slider(c, c.getString(R.string.o_size), String.format(Locale.US, "%.1f×", s.getScale()), 14, sc, null, null);
        final TextView sv = Orion.sliderValue(ss);
        ((android.widget.SeekBar) ss.getChildAt(1)).setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int v, boolean user) {
                float f = HudSettings.SMALLEST + v / 10f;
                sv.setText(String.format(Locale.US, "%.1f×", f));
                if (user) { HudSettings h = game.hudSettings(); game.setHud(h.copy(h.getStyle(), h.getCorner(), h.getBacking(), f, h.getItems())); }
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {}
        });
        add(ss, 4);

        LinearLayout items = Orion.group(c, c.getString(R.string.o_hud_items));
        for (HudItem item : HudItem.values()) {
            if (!HudSettingsKt.getAvailable(item)) continue;
            boolean on = s.getItems().contains(item);
            items.addView(Orion.switchRow(c, item.getLabel(), null, on, v -> {
                HudSettings h = game.hudSettings();
                game.setHud(h.toggled(item));
            }).view);
        }
        add(items, 12);
    }

    // ---- power ------------------------------------------------------------------------------------------------

    private void power(Context c) {
        if (battery == null) battery = new BatteryPower(c);
        LinearLayout g = Orion.group(c, null);
        Orion.Row now = Orion.row(c, c.getString(R.string.o_power_now), null, c.getString(R.string.o_measuring), null, null);
        Orion.Row session = Orion.row(c, c.getString(R.string.o_battery_lasts), null, "–", null, null);
        g.addView(now.view);
        g.addView(session.view);
        add(g, 2);
        tick = new Runnable() {
            @Override public void run() {
                try {
                    BatteryPower.Reading r = battery.read();
                    if (r.getCharging()) now.set(c.getString(R.string.o_charging));
                    else if (r.getWatts() != null) now.set(String.format(Locale.US, "%.1f W", r.getWatts()));
                    else now.set(c.getString(R.string.o_not_given));
                    Integer left = (r.getWhLeft() != null && r.getWatts() != null) ? PowerPlan.INSTANCE.minutesLeft(r.getWhLeft(), r.getWatts()) : null;
                    session.set(left == null ? "–" : duration(left) + (r.getPercent() != null ? " · " + r.getPercent() + " %" : ""));
                } catch (Throwable ignored) { }
                ticker.postDelayed(this, 1000);
            }
        };
        ticker.post(tick);

        TextView cap = Orion.text(c, c.getString(R.string.o_battery_target), 13, Orion.INK_SOFT, false);
        cap.setPadding(Orion.dp(c, 6), 0, 0, 0);
        add(cap, 12);
        String[] names = {c.getString(R.string.o_target_battery), c.getString(R.string.o_target_balanced), c.getString(R.string.o_target_max)};
        add(Orion.segmented(c, names, game.powerPreset(), i -> game.setPowerPreset(i)), 4);

        int[] goals = PowerPlan.INSTANCE.getGOALS();
        int at = 0;
        for (int i = 0; i < goals.length; i++) if (goals[i] == game.goalMinutes()) at = i;
        LinearLayout gs = Orion.slider(c, c.getString(R.string.o_play_for), at == 0 ? c.getString(R.string.o_off) : duration(goals[at]), goals.length - 1, at, null, null);
        final TextView gv = Orion.sliderValue(gs);
        ((android.widget.SeekBar) gs.getChildAt(1)).setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int v, boolean user) {
                gv.setText(v == 0 ? c.getString(R.string.o_off) : duration(goals[v]));
                if (user) game.setGoalMinutes(goals[v]);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) {}
        });
        add(gs, 10);
        TextView note = Orion.text(c, c.getString(R.string.o_power_note), 11, Orion.INK_FAINT, false);
        note.setPadding(Orion.dp(c, 6), Orion.dp(c, 4), Orion.dp(c, 6), 0);
        add(note, 8);
    }

    private static String duration(int minutes) {
        if (minutes < 60) return minutes + " min";
        if (minutes % 60 == 0) return (minutes / 60) + " h";
        return (minutes / 60) + " h " + (minutes % 60) + " min";
    }

    private void stopTick() {
        if (tick != null) { ticker.removeCallbacks(tick); tick = null; }
    }

    // ---- touch controls ---------------------------------------------------------------------------------------

    private void controls(Context c) {
        String[] modes = {"auto", "on", "off"};
        int at = 0;
        for (int i = 0; i < modes.length; i++) if (modes[i].equals(game.touchMode())) at = i;
        TextView cap = Orion.text(c, c.getString(R.string.o_touch_pad), 13, Orion.INK_SOFT, false);
        cap.setPadding(Orion.dp(c, 6), 0, 0, 0);
        add(cap, 2);
        add(Orion.segmented(c, new String[]{c.getString(R.string.o_auto), c.getString(R.string.o_on), c.getString(R.string.o_off)}, at, i -> game.setTouchMode(modes[i])), 4);
        TextView note = Orion.text(c, c.getString(R.string.o_touch_note), 11, Orion.INK_FAINT, false);
        note.setPadding(Orion.dp(c, 6), Orion.dp(c, 4), Orion.dp(c, 6), 0);
        add(note, 8);
    }
}
