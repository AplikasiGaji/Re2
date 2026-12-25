package ch.plum.re2recomp;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.InputDevice;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;

/** The Gamepad and About pages that open from Settings. */
final class SubPages {
    static final int NONE = 0, GAMEPAD = 1, ABOUT = 2;
    private static final String PROJECT = "https://github.com/AplikasiGaji/Re2";

    private SubPages() {}

    private static void header(HomeActivity a, LinearLayout into, int title) {
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Orion.round(a, "‹", 40, a::onBackPressed);
        back.setFocusable(true);
        head.addView(back);
        TextView t = Orion.text(a, a.getString(title), 24, Orion.INK, true);
        t.setPadding(Orion.dp(a, 14), 0, 0, 0);
        head.addView(t);
        into.addView(head, new LinearLayout.LayoutParams(-1, -2));
    }

    private static void add(HomeActivity a, LinearLayout into, android.view.View v) { into.addView(v, Orion.stack(a, 12)); }

    private static TextView note(HomeActivity a, int text) {
        TextView t = Orion.text(a, a.getString(text), 12, Orion.INK_SOFT, false);
        t.setPadding(Orion.dp(a, 10), 0, Orion.dp(a, 10), 0);
        return t;
    }

    // ---- gamepad ----------------------------------------------------------------------------------------------

    static void gamepad(HomeActivity a, LinearLayout into) {
        header(a, into, R.string.gp_title);

        LinearLayout found = Orion.group(a, a.getString(R.string.gp_connected));
        if (Gamepads.connected().isEmpty())
            found.addView(Orion.row(a, a.getString(R.string.gp_none), a.getString(R.string.gp_none_hint), null, null, null).view);
        for (InputDevice d : Gamepads.connected())
            found.addView(Orion.row(a, d.getName(), String.format("VID %04x · PID %04x", d.getVendorId(), d.getProductId()),
                    "✓", null, null).view);
        add(a, into, found);

        LinearLayout g = Orion.group(a, null);
        String automatic = a.getString(R.string.o_auto);
        int chosen = Gamepads.styleChoice(a);
        g.addView(choice(a, R.string.gp_signs, a.getString(R.string.gp_signs_note),
                new String[] { automatic, Gamepads.STYLES[0], Gamepads.STYLES[1], Gamepads.STYLES[2] }, chosen + 1,
                i -> Gamepads.setStyle(a, i - 1)));
        int style = Gamepads.style(a);
        g.addView(choice(a, R.string.gp_choose, null, new String[] { Gamepads.sign(style, 0), Gamepads.sign(style, 1) },
                Gamepads.eastChooses(a) ? 1 : 0, i -> Gamepads.setEastChooses(a, i == 1)));
        g.addView(Orion.switchRow(a, a.getString(R.string.gp_hints), a.getString(R.string.gp_hints_note), Gamepads.hints(a),
                on -> {
                    Gamepads.setHints(a, on);
                    a.rebuild();
                }).view);
        add(a, into, g);

        LinearLayout what = Orion.group(a, a.getString(R.string.gp_what));
        String[][] signs = Gamepads.signs(a);
        for (int i = 0; i < signs.length; i++) {
            LinearLayout line = new LinearLayout(a);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setFocusable(true);
            line.setPadding(Orion.dp(a, 14), Orion.dp(a, 8), Orion.dp(a, 14), Orion.dp(a, 8));
            LinearLayout badges = new LinearLayout(a);
            for (String s : signs[i]) badges.addView(badge(a, s), badgeSize(a, s));
            line.addView(badges, new LinearLayout.LayoutParams(Orion.dp(a, 92), -2));
            line.addView(Orion.text(a, a.getString(Gamepads.ACTIONS[i]), 14, Orion.INK, false),
                    new LinearLayout.LayoutParams(0, -2, 1));
            what.addView(line);
        }
        add(a, into, what);
        add(a, into, note(a, R.string.gp_in_games));
        add(a, into, Orion.button(a, a.getString(R.string.gp_touch_layout), false, () -> a.openGame(Launcher.TAB_CONTROLS)));
    }

    static TextView badge(android.content.Context c, String sign) {
        TextView t = Orion.text(c, sign, 13, Orion.INK, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Orion.pill(Orion.SURFACE_HI, 0, sign.length() == 1 ? 15 : 9, c));
        return t;
    }

    static LinearLayout.LayoutParams badgeSize(android.content.Context c, String sign) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Orion.dp(c, sign.length() == 1 ? 30 : 38), Orion.dp(c, 30));
        p.rightMargin = Orion.dp(c, 4);
        return p;
    }

    private static android.view.View choice(HomeActivity a, int title, String detail, String[] options, int now,
                                            Orion.Change<Integer> pick) {
        Orion.Row row = Orion.row(a, a.getString(title), detail, options[now] + "  ▾", null, null);
        Orion.press(row.view, 0, 0, 14);
        row.view.setFocusable(true);
        row.view.setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(a, v, Gravity.END);
            for (int i = 0; i < options.length; i++) menu.getMenu().add(1, i, i, options[i]).setChecked(i == now);
            menu.getMenu().setGroupCheckable(1, true, true);
            menu.setOnMenuItemClickListener(item -> {
                pick.on(item.getItemId());
                a.rebuild();
                return true;
            });
            menu.show();
        });
        return row.view;
    }

    // ---- about ------------------------------------------------------------------------------------------------

    static void about(HomeActivity a, LinearLayout into) {
        header(a, into, R.string.about_title);
        LinearLayout device = Orion.group(a, null);
        fact(a, device, a.getString(R.string.app_name), BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")");
        fact(a, device, a.getString(R.string.about_phone), DeviceInfo.phone());
        fact(a, device, a.getString(R.string.about_cpu), DeviceInfo.processor());
        fact(a, device, "Android", android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")");
        fact(a, device, "RAM", DeviceInfo.memory(a));
        fact(a, device, a.getString(R.string.about_screen), DeviceInfo.screen(a));
        add(a, into, device);

        LinearLayout links = Orion.group(a, null);
        links.addView(Orion.row(a, a.getString(R.string.about_project), "github.com/AplikasiGaji/Re2", "›", null,
                () -> open(a, PROJECT)).view);
        links.addView(Orion.row(a, a.getString(R.string.about_report), null, "›", null,
                () -> open(a, PROJECT + "/issues")).view);
        links.addView(Orion.row(a, a.getString(R.string.about_licences), a.getString(R.string.set_licences), "›", null,
                () -> licences(a)).view);
        add(a, into, links);
    }

    private static void fact(HomeActivity a, LinearLayout g, String name, String value) {
        Orion.Row row = Orion.row(a, name, null, value, null, null);
        row.view.setFocusable(true);
        g.addView(row.view);
    }

    private static void open(HomeActivity a, String url) {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(a, url, Toast.LENGTH_LONG).show();
        }
    }

    private static void licences(HomeActivity a) {
        StringBuilder all = new StringBuilder();
        try {
            String[] files = a.getAssets().list("licenses");
            if (files != null) for (String f : files) {
                try (InputStream in = a.getAssets().open("licenses/" + f);
                     Scanner s = new Scanner(in, StandardCharsets.UTF_8.name()).useDelimiter("\\A")) {
                    all.append(f).append("\n\n").append(s.hasNext() ? s.next() : "").append("\n\n");
                }
            }
        } catch (IOException e) {
            all.append(e.getMessage());
        }
        TextView t = new TextView(a);
        t.setText(all);
        t.setTextSize(11);
        t.setPadding(Orion.dp(a, 18), Orion.dp(a, 12), Orion.dp(a, 18), Orion.dp(a, 12));
        ScrollView scroll = new ScrollView(a);
        scroll.addView(t);
        new AlertDialog.Builder(a).setTitle(R.string.about_licences).setView(scroll)
                .setPositiveButton(android.R.string.ok, null).show();
    }
}
