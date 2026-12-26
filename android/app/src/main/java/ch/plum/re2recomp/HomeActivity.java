package ch.plum.re2recomp;

import android.widget.Toast;
import android.view.MotionEvent;
import android.view.InputDevice;
import android.hardware.input.InputManager;
import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.annotation.SuppressLint;
import android.content.res.AssetFileDescriptor;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.view.Surface;
import android.view.TextureView;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The library: last played game on top, a cover grid or list, and the Downloads and Settings destinations. */
public class HomeActivity extends Activity {
    private static final String[] IDS = GameLibrary.GAMES;
    private static final String[] TITLES = { "Resident Evil 2", "Resident Evil 3", "Resident Evil 7", "Resident Evil 4" };
    private static final String[] THUMBS = { "zgAZILkUaME", null, "W1OUs3HwIuo", null };
    private static final int[] TINT = { 0xFF7A1016, 0xFF123A63, 0xFF3D4A1E, 0xFF5A4A2A };
    private static final String PREF_NET = "trailer_net";   // 0 off, 1 Wi-Fi only, 2 Wi-Fi and mobile data
    private static final String PREF_SOUND = "trailer_sound";
    private static final String PREF_SORT = "library_sort"; // 0 default, 1 name, 2 last played
    private static final String PREF_REPORT = "last_import_report";
    private static final int PICK_FOLDER = 11, PICK_PACK = 12, PICK_DLC = 13, ASK_READ = 14,
            PICK_COVER = 15, PICK_LSFG = 16, EXPORT_SAVE = 17;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final View[] cards = new View[IDS.length];
    private FrameLayout root, overlay, player;
    private LinearLayout page;
    private WebView web;
    private MediaPlayer video;
    private boolean resumed;
    private final Runnable startTrailer = this::startTrailer;
    private int selected, destination = NavBar.GAMES, filter, coverGame, exportGame;
    private int subPage = SubPages.NONE;
    private int section = -1;            // the settings category that is open
    private boolean padUsed;
    private final boolean[] triggerHeld = new boolean[2];
    private final android.util.SparseArray<String> pads = new android.util.SparseArray<>();
    private View hintBar, floatingNav;
    private boolean waitingForAccess;
    private GameLibrary.Job job;
    private final List<ParcelFileDescriptor> fds = new ArrayList<>();

    /** The game runs in its own process and writes settings there: reload the file when it changed. */
    @SuppressWarnings("deprecation")
    @Override public SharedPreferences getSharedPreferences(String name, int mode) {
        return super.getSharedPreferences(name, mode | MODE_MULTI_PROCESS);
    }

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(Look.wrap(base)); }

    @Override protected void onCreate(Bundle b) {
        Look.apply(this);
        super.onCreate(b);
        if (!isTaskRoot() && Intent.ACTION_MAIN.equals(getIntent().getAction())
                && getIntent().hasCategory(Intent.CATEGORY_LAUNCHER)) {
            finish();
            return;
        }
        if (b != null) {
            destination = b.getInt("destination", NavBar.GAMES);
            subPage = b.getInt("subPage");
            section = b.getInt("section", -1);
            coverGame = b.getInt("coverGame");
            exportGame = b.getInt("exportGame");
        }
        for (File d : Launcher.allImportDirs(this)) d.mkdirs();
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(Launcher.selected(this))) selected = i;
        build();
        GamepadFocus.attach(this);
        for (int i = 0; i < IDS.length; i++) loadCover(i);
        if (b == null) {
            Splash.show(this);
            Updater.offerAtStart(this);
        }
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putInt("destination", destination);
        b.putInt("subPage", subPage);
        b.putInt("section", section);
        b.putInt("coverGame", coverGame);
        b.putInt("exportGame", exportGame);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        // an open sheet (a running import) stays as it is; the page follows when it closes
        if (overlay == null) rebuild();
        else root.requestLayout();
    }

    // ---- widgets ----------------------------------------------------------------------------------------------

    private int dp(float v) { return Orion.dp(this, v); }

    private TextView text(CharSequence s, float sp, int color, boolean bold) {
        return Orion.text(this, s, sp, color, bold);
    }

    private GradientDrawable shape(int fill, int stroke, float radius) {
        return Orion.pill(fill, stroke, radius, this);
    }

    private TextView button(CharSequence label, boolean primary, Runnable action) {
        TextView t = Orion.button(this, label, primary, action);
        t.setTextSize(14);
        t.setFocusable(true);
        return t;
    }

    private static LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }

    private LinearLayout.LayoutParams margin(int w, int h, int left, int top) {
        LinearLayout.LayoutParams p = lp(w, h);
        p.setMargins(dp(left), dp(top), 0, 0);
        return p;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setClipChildren(false);
        l.setClipToPadding(false);
        return l;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setClipChildren(false);
        return l;
    }

    // ---- pages ------------------------------------------------------------------------------------------------

    /** Makes the current page again, after a setting or the game files changed. */
    void rebuild() {
        if (root == null) return;
        stopTrailer();
        Orion.theme(this);          // the system may have switched between light and dark
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Orion.NIGHT));
        ScrollView old = root.findViewWithTag("scroll");
        int y = old == null ? 0 : old.getScrollY();
        ScrollView oldList = root.findViewWithTag("list");
        int listY = oldList == null ? 0 : oldList.getScrollY();
        overlay = null;
        build();
        ScrollView now = root.findViewWithTag("scroll");
        if (now != null) now.post(() -> now.scrollTo(0, y));
        ScrollView list = root.findViewWithTag("list");
        if (list != null) list.post(() -> list.scrollTo(0, listY));
        if (resumed) ui.postDelayed(startTrailer, 500);
    }

    private boolean landscape() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        return dm.widthPixels > dm.heightPixels;
    }

    private void build() {
        root = new FrameLayout(this);
        root.setBackground(Orion.aurora(this));
        boolean fixed = Look.prefs(this).getBoolean(Look.PREF_FIXED, false);
        boolean rail = landscape();
        page = new LinearLayout(this);
        page.setOrientation(rail ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));

        ScrollView scroll = new ScrollView(this);
        scroll.setTag("scroll");
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout content = column();
        // wide screens: settings stay a readable column in the middle instead of stretching across
        int side = destination == NavBar.SETTINGS && !rail
                ? Math.max(20, (getResources().getConfiguration().screenWidthDp - 720) / 2) : 20;
        content.setPadding(dp(side), dp(14), dp(side), dp(fixed || rail ? 16 : 96));
        scroll.addView(content);
        player = null;
        Arrays.fill(cards, null);
        if (destination == NavBar.GAMES) games(content);
        else if (destination == NavBar.DOWNLOADS) downloads(content);
        else if (subPage == SubPages.GAMEPAD) SubPages.gamepad(this, content);
        else if (subPage == SubPages.ABOUT) SubPages.about(this, content);
        else if (twoPanes()) SettingsPage.section(this, content, Math.max(0, section), false);
        else if (section >= 0) SettingsPage.section(this, content, section, true);
        else SettingsPage.list(this, content, -1);

        LinearLayout nav = NavBar.make(this, destination, rail, !fixed, navFrom, this::go);
        navFrom = destination;
        if (rail) {
            LinearLayout.LayoutParams side_ = lp(-2, fixed ? -1 : -2);
            side_.gravity = Gravity.CENTER_VERTICAL;
            if (!fixed) side_.setMargins(dp(12), dp(12), 0, dp(12));
            page.addView(nav, side_);
            if (destination == NavBar.SETTINGS && subPage == SubPages.NONE && twoPanes()) addSettingsList(fixed);
            page.addView(scroll, new LinearLayout.LayoutParams(0, -1, 1));
        } else {
            page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
            if (fixed) page.addView(nav, lp(-1, -2));
            else {
                FrameLayout.LayoutParams f = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                f.bottomMargin = dp(14);
                root.addView(nav, f);
            }
        }
        // keep the rail and the page clear of a camera cut-out on either side
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.view.DisplayCutout cut = insets.getDisplayCutout();
            if (cut != null) page.setPadding(cut.getSafeInsetLeft(), cut.getSafeInsetTop(),
                    cut.getSafeInsetRight(), 0);
            return insets;
        });
        root.addView(new SnowView(this), new FrameLayout.LayoutParams(-1, -1));
        floatingNav = fixed || rail ? null : nav;
        hintBar = hintBar();
        root.addView(hintBar, new FrameLayout.LayoutParams(-1, dp(40), Gravity.BOTTOM));
        showHints();
        setContentView(root);
    }

    private int navFrom = NavBar.GAMES;

    /** Wide screens show the list of settings and one category side by side. */
    private boolean twoPanes() {
        return landscape() && getResources().getConfiguration().screenWidthDp >= 640;
    }

    private void addSettingsList(boolean fixed) {
        ScrollView scroll = new ScrollView(this);
        scroll.setTag("list");
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = column();
        list.setPadding(dp(16), dp(14), dp(12), dp(fixed ? 16 : 44));
        SettingsPage.list(this, list, Math.max(0, section));
        scroll.addView(list);
        page.addView(scroll, new LinearLayout.LayoutParams(0, -1, 0.72f));
        View line = new View(this);
        line.setBackgroundColor(Orion.HAIRLINE);
        page.addView(line, lp(dp(1), -1));
    }

    /** A finished update check redraws the settings, but never under an open sheet. */
    void refreshSettings() {
        if (overlay == null && destination == NavBar.SETTINGS) rebuild();
    }

    void openSection(int to) {
        section = to;
        rebuild();
        ScrollView scroll = root.findViewWithTag("scroll");
        if (scroll != null) scroll.post(() -> scroll.scrollTo(0, 0));
    }

    private void go(int to) {
        if (to == destination) {
            if (subPage != SubPages.NONE) openPage(SubPages.NONE);
            else if (section >= 0 && !twoPanes()) openSection(-1);
            return;
        }
        subPage = SubPages.NONE;
        int from = destination;
        destination = to;
        rebuild();
        // page transition as in Machlator: the new page slides in from the side of its tab and fades up
        View scroll = root.findViewWithTag("scroll");
        if (scroll == null) return;
        scroll.setAlpha(0f);
        scroll.setTranslationX(to > from ? dp(32) : -dp(32));
        scroll.animate().alpha(1f).translationX(0f).setDuration(280)
                .setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)).start();
        Orion.enter((ViewGroup) ((ScrollView) scroll).getChildAt(0));
    }

    private LinearLayout header(LinearLayout into, String heading, String sub) {
        LinearLayout head = row();
        LinearLayout names = column();
        names.addView(text(heading, landscape() ? 28 : 22, Orion.INK, true));
        if (sub != null) names.addView(text(sub, 13, Orion.INK_SOFT, false), margin(-2, -2, 0, 4));
        head.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        into.addView(head, lp(-1, -2));
        return head;
    }

    private void games(LinearLayout content) {
        int installed = 0;
        for (int i = 0; i < IDS.length; i++) if (ready(i)) installed++;
        LinearLayout head = header(content, getString(R.string.nav_games), getString(R.string.hub_my_games, installed));
        boolean list = Look.prefs(this).getBoolean(Look.PREF_LIST, false);
        head.addView(button(getString(list ? R.string.view_grid : R.string.view_list), false, () -> {
            Look.prefs(this).edit().putBoolean(Look.PREF_LIST, !list).apply();
            rebuild();
        }));
        head.addView(button("＋  " + getString(R.string.hub_add), true, this::showAddSheet), margin(-2, -2, 8, 0));

        content.addView(hero(), margin(-1, -2, 0, 14));

        int sort = prefs().getInt(PREF_SORT, 0);
        LinearLayout chips = row();
        int[] filters = { R.string.filter_all, R.string.filter_installed, R.string.filter_missing };
        for (int i = 0; i < filters.length; i++) {
            final int at = i;
            chips.addView(chip(getString(filters[i]), i == filter, () -> { filter = at; rebuild(); }),
                    margin(-2, -2, i == 0 ? 0 : 8, 0));
        }
        int[] sorts = { R.string.sort_default, R.string.sort_name, R.string.sort_recent };
        chips.addView(chip("⇅  " + getString(sorts[sort]), false, () -> {
            prefs().edit().putInt(PREF_SORT, (sort + 1) % sorts.length).apply();
            rebuild();
        }), margin(-2, -2, 16, 0));
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.addView(chips);
        content.addView(chipScroll, margin(-1, -2, 0, 14));

        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < IDS.length; i++)
            if (filter == 0 || (filter == 1) == ready(i)) order.add(i);
        if (sort == 1) order.sort((x, y) -> TITLES[x].compareTo(TITLES[y]));
        if (sort == 2) order.sort((x, y) -> Long.compare(prefs().getLong("played_" + IDS[y], 0),
                prefs().getLong("played_" + IDS[x], 0)));
        if (order.isEmpty()) {
            content.addView(text(getString(R.string.library_empty), 14, Orion.INK_SOFT, false), margin(-1, -2, 0, 24));
            return;
        }
        if (list) {
            for (int i : order) content.addView(listItem(i), margin(-1, -2, 0, 10));
            return;
        }
        boolean small = Look.prefs(this).getBoolean(Look.PREF_SMALL, false);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int room = dm.widthPixels - dp(40) - (landscape() ? dp(110) : 0);
        int columns = Math.max(2, room / dp(small ? 120 : 160));
        int width = (room - dp(12) * (columns - 1)) / columns;
        LinearLayout line = null;
        for (int n = 0; n < order.size(); n++) {
            if (n % columns == 0) {
                line = row();
                line.setGravity(Gravity.TOP);
                content.addView(line, margin(-1, -2, 0, n == 0 ? 0 : 14));
            }
            LinearLayout.LayoutParams p = lp(width, -2);
            if (n % columns != 0) p.leftMargin = dp(12);
            line.addView(gridItem(order.get(n), width), p);
        }
    }

    private TextView chip(String label, boolean on, Runnable action) {
        TextView t = text(label, 13, on ? Orion.ON_AMBER : Orion.INK, on);
        t.setPadding(dp(14), dp(8), dp(14), dp(8));
        t.setFocusable(true);
        Orion.press(t, on ? Orion.AMBER : Orion.CARD, on ? 0 : Orion.HAIRLINE, 18);
        t.setOnClickListener(v -> action.run());
        return t;
    }

    private String dlcLine(int i) {
        String id = IDS[i];
        boolean ok = ready(i);
        StringBuilder s = new StringBuilder(getString(ok ? R.string.home_ready : R.string.home_missing));
        List<Integer> dlc = GameContent.installedDlc(dirFor(id));
        s.append("  •  DLC ").append(dlc.size());
        // RE4's id list includes packs most installs never have, so a total would read as "missing"
        if (!id.equals("re4")) s.append('/').append(GameLibrary.dlcNames(id).size());
        return s.toString();
    }

    private FrameLayout art(int i) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] { TINT[i], 0xFF14151A }));
        ((GradientDrawable) f.getBackground()).setCornerRadius(dp(18));
        f.setClipToOutline(true);
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImageBitmap(cover(i));
        f.addView(image, new FrameLayout.LayoutParams(-1, -1));
        return f;
    }

    /** The last played game, large, with Play; the trailer sits beside it where there is room. */
    private View hero() {
        boolean wide = landscape();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        card.setBackground(Orion.glass(this, 24));
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout left = row();
        FrameLayout art = art(selected);
        left.addView(art, lp(dp(wide ? 104 : 76), dp(wide ? 138 : 101)));
        LinearLayout info = column();
        info.addView(text(getString(R.string.hero_continue).toUpperCase(), 11, Orion.AMBER, true));
        info.addView(text(TITLES[selected], wide ? 24 : 19, Orion.INK, true), margin(-2, -2, 0, 4));
        info.addView(text(dlcLine(selected), 12, Orion.INK_SOFT, false), margin(-2, -2, 0, 4));
        LinearLayout actions = row();
        TextView play = button(getString(ready(selected) ? R.string.home_play : R.string.hub_add), true, this::playOrAdd);
        actions.addView(play);
        actions.addView(button(getString(R.string.hero_details), false, () -> openGame(0)), margin(-2, -2, 8, 0));
        info.addView(actions, margin(-2, -2, 0, 10));
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0, -2, 1);
        ip.leftMargin = dp(14);
        left.addView(info, ip);
        card.addView(left, wide ? new LinearLayout.LayoutParams(0, -2, 1) : lp(-1, -2));
        player = new FrameLayout(this);
        player.setBackground(shape(0xFF000000, 0, 16));
        player.setClipToOutline(true);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int width = wide ? Math.min(dp(260), dm.widthPixels / 3) : dm.widthPixels - dp(64);
        card.addView(player, margin(width, width * 9 / 16, wide ? 12 : 0, wide ? 0 : 12));
        if (prefs().getInt(PREF_NET, 1) == 0 && THUMBS[selected] != null) player.setVisibility(View.GONE);
        play.post(play::requestFocus);
        return card;
    }

    private void tap(View v, int i) {
        v.setFocusable(true);
        v.setOnClickListener(x -> {
            select(i);
            if (ready(i)) openGame(0); else showAddSheet();
        });
        v.setOnLongClickListener(x -> { gameMenu(i); return true; });
        cards[i] = v;
    }

    private View gridItem(int i, int width) {
        LinearLayout item = column();
        item.setPadding(dp(4), dp(4), dp(4), dp(4));
        item.setClipToPadding(false);
        FrameLayout art = art(i);
        if (!ready(i)) art.setAlpha(0.45f);
        item.addView(art, lp(-1, (width - dp(8)) * 4 / 3));
        TextView name = text(TITLES[i], 14, Orion.INK, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        item.addView(name, margin(-2, -2, 2, 8));
        item.addView(text(getString(ready(i) ? R.string.home_ready : R.string.hub_not_added), 11, Orion.INK_FAINT, false),
                margin(-2, -2, 2, 3));
        Orion.press(item, 0, 0, 20);
        tap(item, i);
        return item;
    }

    private View listItem(int i) {
        LinearLayout item = row();
        item.setPadding(dp(10), dp(10), dp(14), dp(10));
        item.addView(art(i), lp(dp(48), dp(64)));
        LinearLayout info = column();
        info.addView(text(TITLES[i], 15, Orion.INK, true));
        info.addView(text(dlcLine(i), 12, Orion.INK_SOFT, false), margin(-2, -2, 0, 4));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.leftMargin = dp(14);
        item.addView(info, p);
        TextView more = Orion.round(this, "⋮", 36, () -> gameMenu(i));
        item.addView(more);
        Orion.press(item, Orion.CARD, Orion.HAIRLINE, 20);
        tap(item, i);
        return item;
    }

    /** The long-press menu of a game. */
    private void gameMenu(int i) {
        select(i);
        LinearLayout p = sheet(TITLES[i]);
        List<Runnable> actions = new ArrayList<>();
        List<Integer> names = new ArrayList<>();
        if (ready(i)) { names.add(R.string.home_play); actions.add(() -> { dismiss(); startNow(); }); }
        names.add(R.string.menu_settings); actions.add(() -> { dismiss(); openGame(0); });
        names.add(R.string.home_mods);
        actions.add(() -> { dismiss(); startActivity(new Intent(this, ModsActivity.class).putExtra("game", IDS[i])); });
        names.add(R.string.hub_import_dlc); actions.add(this::pickDlc);
        names.add(R.string.menu_cover); actions.add(() -> { dismiss(); coverGame = i; pickDocuments(PICK_COVER, false); });
        if (coverFile(i).isFile()) {
            names.add(R.string.menu_cover_reset);
            actions.add(() -> { coverFile(i).delete(); dismiss(); rebuild(); });
        }
        names.add(R.string.menu_export_save); actions.add(() -> { dismiss(); exportSave(i); });
        for (int n = 0; n < names.size(); n++) {
            TextView t = button(getString(names.get(n)), false, actions.get(n));
            p.addView(t, margin(-1, -2, 0, 8));
            if (n == 0) t.requestFocus();
        }
        p.addView(button(getString(R.string.btn_cancel), false, this::dismiss), margin(-2, -2, 0, 12));
    }

    private void downloads(LinearLayout content) {
        header(content, getString(R.string.nav_downloads), getString(R.string.downloads_sub));
        LinearLayout g = Orion.group(this, getString(R.string.downloads_games));
        g.addView(Orion.row(this, getString(R.string.hub_scan), getString(R.string.hub_scan_desc), "›", null, this::startScan).view);
        g.addView(Orion.row(this, getString(R.string.hub_folder), getString(R.string.hub_folder_desc), "›", null, this::pickFolder).view);
        g.addView(Orion.row(this, getString(R.string.hub_pack), getString(R.string.hub_pack_desc), "›", null, this::pickPack).view);
        g.addView(Orion.row(this, getString(R.string.hub_import_dlc), getString(R.string.hub_dlc_desc), "›", null, this::pickDlc).view);
        content.addView(g, margin(-1, -2, 0, 14));
        LinearLayout d = Orion.group(this, getString(R.string.o_group_driver));
        d.addView(Orion.row(this, getString(R.string.downloads_driver), getString(R.string.downloads_driver_desc), "›", null,
                () -> DriverDownloader.show(this, drv -> GamePrefs.of(this, IDS[selected]).edit()
                        .putString(VulkanDriverManager.PREF_DRIVER_MODE, "custom:" + drv.id).apply())).view);
        d.addView(Orion.row(this, "Unduh vkd3d-proton (RE4)", "Build Android dari HansKristian-Work/vkd3d-proton", "›", null,
                () -> RuntimeDownloader.show(this)).view);
        content.addView(d, margin(-1, -2, 0, 12));
        String report = prefs().getString(PREF_REPORT, "");
        if (!report.isEmpty()) {
            LinearLayout h = Orion.group(this, getString(R.string.downloads_last));
            TextView t = text(report, 13, Orion.INK_SOFT, false);
            t.setPadding(dp(14), dp(8), dp(14), dp(12));
            h.addView(t);
            content.addView(h, margin(-1, -2, 0, 12));
        }
    }

    // ---- actions used by the settings page --------------------------------------------------------------------

    int trailerNetwork() { return prefs().getInt(PREF_NET, 1); }

    void setTrailerNetwork(int mode) {
        prefs().edit().putInt(PREF_NET, mode).apply();
        for (int i = 0; i < IDS.length; i++) loadCover(i);
    }

    boolean trailerSound() { return prefs().getBoolean(PREF_SOUND, true); }

    void setTrailerSound(boolean on) { prefs().edit().putBoolean(PREF_SOUND, on).apply(); }

    void pickDll() { pickDocuments(PICK_LSFG, false); }

    void openGame(int tab) {
        startActivity(new Intent(this, Launcher.class).putExtra("tab", tab));
    }

    // ---- state ------------------------------------------------------------------------------------------------

    private File dirFor(String game) {
        GameImporter.MAIN_EXE = game + ".exe";
        File d = game.equals("re2") ? Launcher.re2Dir(this) : GameSlots.folder(this, game);
        GameImporter.MAIN_EXE = IDS[selected] + ".exe";
        return d;
    }

    private boolean ready(int i) {
        File d = dirFor(IDS[i]);
        GameImporter.MAIN_EXE = IDS[i] + ".exe";
        boolean ok = GameImporter.installed(d);
        GameImporter.MAIN_EXE = IDS[selected] + ".exe";
        return ok;
    }

    private void select(int i) {
        selected = i;
        prefs().edit().putString("selected_game", IDS[i]).apply();
        GameImporter.MAIN_EXE = IDS[i] + ".exe";
    }

    private void playOrAdd() {
        if (ready(selected)) startNow();
        else showAddSheet();
    }

    /** Play goes through the game screen's own start path, so drivers, mods and options apply as before. */
    private void startNow() {
        startActivity(new Intent(this, Launcher.class).putExtra("autostart", true));
    }

    // ---- covers -----------------------------------------------------------------------------------------------

    private File coverFile(int i) { return new File(getExternalFilesDir(null), "covers/" + IDS[i] + ".jpg"); }

    /** A cover the player put in the covers folder wins; RE3's is built in; the others come from YouTube once. */
    private Bitmap cover(int i) {
        File f = coverFile(i);
        if (f.isFile()) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            o.inSampleSize = Math.max(1, Math.max(o.outWidth, o.outHeight) / 1280);
            o.inJustDecodeBounds = false;
            return BitmapFactory.decodeFile(f.getPath(), o);
        }
        return i == 1 ? BitmapFactory.decodeResource(getResources(), R.drawable.cover_re3) : null;
    }

    private void loadCover(int i) {
        if (cover(i) != null || THUMBS[i] == null || !online()) return;
        new Thread(() -> {
            File out = coverFile(i), part = new File(out.getPath() + ".part");
            File dir = out.getParentFile();
            if (dir != null) dir.mkdirs();
            try {
                HttpURLConnection c = (HttpURLConnection)
                        new URL("https://img.youtube.com/vi/" + THUMBS[i] + "/hqdefault.jpg").openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                try (InputStream in = c.getInputStream(); OutputStream os = new FileOutputStream(part)) {
                    byte[] buf = new byte[16384];
                    for (int n; (n = in.read(buf)) > 0; ) os.write(buf, 0, n);
                }
                if (part.renameTo(out)) ui.post(() -> { if (overlay == null && !isDestroyed()) rebuild(); });
            } catch (IOException e) {
                part.delete();
            }
        }).start();
    }

    /** A picture the player picked becomes the game's cover. */
    private void importCover(Uri uri, int game) {
        new Thread(() -> {
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (InputStream in = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, o); }
                o.inSampleSize = Math.max(1, Math.max(o.outWidth, o.outHeight) / 1280);
                o.inJustDecodeBounds = false;
                Bitmap b;
                try (InputStream in = getContentResolver().openInputStream(uri)) { b = BitmapFactory.decodeStream(in, null, o); }
                if (b == null) return;
                File out = coverFile(game), dir = out.getParentFile();
                if (dir != null) dir.mkdirs();
                try (OutputStream os = new FileOutputStream(out)) { b.compress(Bitmap.CompressFormat.JPEG, 90, os); }
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("RE2Recomp", "cover: " + e);
            }
            ui.post(() -> { if (overlay == null) rebuild(); });
        }, "cover").start();
    }

    private void exportSave(int game) {
        exportGame = game;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/zip");
        i.putExtra(Intent.EXTRA_TITLE, IDS[game] + "-save.zip");
        startActivityForResult(i, EXPORT_SAVE);
    }

    // ---- trailer ------------------------------------------------------------------------------------------

    private SharedPreferences prefs() { return getSharedPreferences(Launcher.PREFS, MODE_PRIVATE); }

    private boolean online() {
        int mode = prefs().getInt(PREF_NET, 1);
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (mode == 0 || cm == null || cm.getActiveNetwork() == null) return false;
        return mode == 2 || !cm.isActiveNetworkMetered();
    }

    private void note(int res) {
        TextView note = Orion.text(this, getString(res), 13, 0xFFC9CDD6, false);
        note.setGravity(Gravity.CENTER);
        player.addView(note, new FrameLayout.LayoutParams(-1, -1));
    }

    private void startTrailer() {
        ui.removeCallbacks(startTrailer);
        if (!resumed || overlay != null || player == null || player.getVisibility() != View.VISIBLE) return;
        releasePlayer();
        if (THUMBS[selected] == null) startLocal();
        else if (online()) startYouTube(THUMBS[selected]);
        else note(R.string.home_trailer_offline);
    }

    private void startLocal() {
        TextureView view = new TextureView(this);
        view.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) {
                if (!resumed || view.getParent() == null) return;
                MediaPlayer mp = new MediaPlayer();
                Surface surface = new Surface(t);
                try (AssetFileDescriptor fd = getResources().openRawResourceFd(R.raw.trailer_re3)) {
                    mp.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
                    mp.setSurface(surface);
                    mp.setLooping(true);
                    float volume = prefs().getBoolean(PREF_SOUND, true) ? 1f : 0f;
                    mp.setVolume(volume, volume);
                    mp.setOnPreparedListener(MediaPlayer::start);
                    mp.prepareAsync();
                    video = mp;
                } catch (java.io.IOException | RuntimeException e) {
                    mp.release();
                } finally {
                    surface.release();
                }
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture t) { }
        });
        player.addView(view, new FrameLayout.LayoutParams(-1, -1));
    }

    /** YouTube's own embedded player, left uncovered. */
    @SuppressLint("SetJavaScriptEnabled")
    private void startYouTube(String id) {
        try {
            web = new WebView(this);
        } catch (RuntimeException e) {            // no usable WebView on this device
            note(R.string.home_trailer_offline);
            return;
        }
        web.setBackgroundColor(Color.BLACK);
        web.setFocusable(false);                  // the gamepad stays in the menu
        web.setFocusableInTouchMode(false);
        web.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return r.isForMainFrame(); }
        });
        String origin = "https://" + getPackageName();
        String src = "https://www.youtube.com/embed/" + id + "?autoplay=1&playsinline=1&rel=0&enablejsapi=1&loop=1&playlist="
                + id + "&mute=" + (prefs().getBoolean(PREF_SOUND, true) ? 0 : 1) + "&origin=" + origin;
        String html = "<html><body style='margin:0;background:#000'><iframe id='p' width='100%' height='100%' frameborder='0'"
                + " allow='autoplay; encrypted-media' referrerpolicy='strict-origin-when-cross-origin' src='" + src
                + "'></iframe></body></html>";
        player.addView(web, new FrameLayout.LayoutParams(-1, -1));
        web.loadDataWithBaseURL(origin, html, "text/html", "utf-8", null);
    }

    private void releasePlayer() {
        if (video != null) {
            video.release();
            video = null;
        }
        if (player != null) player.removeAllViews();
        if (web != null) {
            web.destroy();
            web = null;
        }
    }

    private void stopTrailer() {
        ui.removeCallbacks(startTrailer);
        releasePlayer();
    }

    // ---- sheets -----------------------------------------------------------------------------------------------

    /** A panel above the library, in the same window so the gamepad keeps working. */
    private LinearLayout sheet(String heading) {
        if (overlay != null) root.removeView(overlay);
        overlay = null;
        stopTrailer();
        page.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0xCC000000);
        overlay.setClickable(true);
        LinearLayout panel = column();
        panel.setPadding(dp(20), dp(16), dp(20), dp(16));
        panel.setBackground(Orion.glass(this, 24));
        panel.setAlpha(0f);
        panel.setScaleX(0.94f);
        panel.setScaleY(0.94f);
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200).start();
        panel.addView(text(heading, 18, Orion.INK, true), margin(-2, -2, 0, 0));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        int w = Math.min(dp(520), getResources().getDisplayMetrics().widthPixels - dp(48));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, -2, Gravity.CENTER);
        p.setMargins(0, dp(14), 0, dp(14));
        overlay.addView(scroll, p);
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        return panel;
    }

    private void dismiss() {
        if (overlay == null) return;
        root.removeView(overlay);
        overlay = null;
        page.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        rebuild();
    }

    private TextView option(LinearLayout into, String name, String detail, Runnable action) {
        TextView t = button(name + "\n" + detail, false, action);
        t.setGravity(Gravity.START);
        t.setTextSize(13);
        into.addView(t, margin(-1, -2, 0, 8));
        return t;
    }

    private void showAddSheet() {
        LinearLayout p = sheet(getString(R.string.hub_add));
        option(p, "⟳  " + getString(R.string.hub_scan) + "  ★", getString(R.string.hub_scan_desc), this::startScan)
                .requestFocus();
        option(p, "💾  " + getString(R.string.ext_add), getString(R.string.ext_add_desc), this::startExternalScan);
        option(p, "📁  " + getString(R.string.hub_folder), getString(R.string.hub_folder_desc), this::pickFolder);
        option(p, "🗜  " + getString(R.string.hub_pack), getString(R.string.hub_pack_desc), this::pickPack);
        option(p, "➕  " + getString(R.string.hub_import_dlc), getString(R.string.hub_dlc_desc), this::pickDlc);
        p.addView(button(getString(R.string.btn_cancel), false, this::dismiss), margin(-2, -2, 0, 12));
    }

    private void message(String heading, String body) {
        LinearLayout p = sheet(heading);
        p.addView(text(body, 13, Orion.INK_SOFT, false), margin(-1, -2, 0, 10));
        TextView ok = button("OK", true, this::dismiss);
        p.addView(ok, margin(-2, -2, 0, 14));
        ok.requestFocus();
    }

    // ---- scanning ---------------------------------------------------------------------------------------------

    private boolean canRead() {
        return Build.VERSION.SDK_INT >= 30 ? Environment.isExternalStorageManager()
                : checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    /** Downloads needs a permission from Android 10 on; without it only the app's own folder can be scanned. */
    private void startScan() {
        externalWanted = false;
        if (canRead()) { scan(); return; }
        LinearLayout p = sheet(getString(R.string.hub_access));
        p.addView(text(getString(R.string.hub_access_desc), 13, Orion.INK_SOFT, false), margin(-1, -2, 0, 10));
        TextView allow = button(getString(R.string.hub_allow), true, this::askAccess);
        p.addView(allow, margin(-2, -2, 0, 14));
        p.addView(button(getString(R.string.hub_app_only), false, this::scan), margin(-2, -2, 0, 8));
        allow.requestFocus();
    }

    // ---- USB / HDD / SSD / SD card ----------------------------------------------------------------------------

    private boolean externalWanted;    // what to scan once access is granted

    private void startExternalScan() {
        if (canRead()) { scanExternal(); return; }
        externalWanted = true;
        LinearLayout p = sheet(getString(R.string.hub_access));
        p.addView(text(getString(R.string.ext_access_desc), 13, Orion.INK_SOFT, false), margin(-1, -2, 0, 10));
        TextView allow = button(getString(R.string.hub_allow), true, this::askAccess);
        p.addView(allow, margin(-2, -2, 0, 14));
        p.addView(button(getString(R.string.btn_cancel), false, () -> { externalWanted = false; dismiss(); }),
                margin(-2, -2, 0, 8));
        allow.requestFocus();
    }

    private void accessGranted() {
        waitingForAccess = false;
        if (externalWanted) { externalWanted = false; scanExternal(); }
        else scan();
    }

    private void scanExternal() {
        java.util.Map<File, String> volumes = ExternalStore.volumes(this);
        if (volumes.isEmpty()) { message(getString(R.string.ext_add), getString(R.string.ext_none)); return; }
        LinearLayout p = sheet(getString(R.string.hub_scanning));
        TextView stage = text("", 13, Orion.INK_SOFT, false);
        p.addView(stage, margin(-1, -2, 0, 10));
        p.addView(new ProgressBar(this), margin(-2, -2, 0, 10));
        View mine = overlay;
        new Thread(() -> {
            List<Found> found = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            for (java.util.Map.Entry<File, String> v : volumes.entrySet()) {
                ui.post(() -> stage.setText(v.getValue() + "\n" + v.getKey().getPath()));
                for (GameLibrary.Pack k : GameLibrary.analyze(GameLibrary.walk(v.getKey()), v.getValue(), errors))
                    found.add(new Found(k, false));
            }
            ui.post(() -> { if (overlay == mine) externalResults(found, errors); });
        }, "scan-external").start();
    }

    private void externalResults(List<Found> found, List<String> errors) {
        LinearLayout p = sheet(getString(R.string.hub_found, found.size()));
        if (!found.isEmpty())
            p.addView(text(getString(R.string.ext_note), 12, Orion.WARN, false), margin(-1, -2, 0, 6));
        if (found.stream().anyMatch(f -> f.pack.game.equals("re4")))
            p.addView(text(getString(R.string.re4_note), 12, Orion.WARN, false), margin(-1, -2, 0, 6));
        List<CheckBox> boxes = new ArrayList<>();
        List<String> ticked = new ArrayList<>();    // one copy of each game
        for (Found f : found) {
            GameLibrary.Pack k = f.pack;
            StringBuilder s = new StringBuilder("RE ").append(k.game.substring(2)).append("  •  ")
                    .append(k.base ? getString(R.string.hub_game) : "DLC");
            if (!k.dlc.isEmpty()) s.append("  •  DLC ×").append(k.dlc.size());
            s.append(String.format("  •  %.2f GB", k.bytes() / 1e9)).append('\n').append(k.label);
            for (int id : k.dlc) s.append("\n   + ").append(GameLibrary.dlcNames(k.game).get(id));
            CheckBox box = new CheckBox(this);
            box.setText(s);
            box.setTextColor(Orion.INK);
            box.setTextSize(12);
            box.setChecked(!k.base || !ticked.contains(k.game));
            if (k.base) ticked.add(k.game);
            p.addView(box, margin(-1, -2, 0, 6));
            boxes.add(box);
        }
        if (found.isEmpty()) p.addView(text(getString(R.string.hub_nothing), 13, Orion.INK_SOFT, false), margin(-1, -2, 0, 10));
        for (String e : errors) p.addView(text("⚠ " + e, 11, Orion.DANGER, false), margin(-1, -2, 0, 4));
        java.util.function.IntConsumer go = mode -> {
            List<Found> chosen = new ArrayList<>();
            for (int i = 0; i < boxes.size(); i++) if (boxes.get(i).isChecked()) chosen.add(found.get(i));
            if (!chosen.isEmpty()) install(chosen, found, mode);
        };
        if (!found.isEmpty()) {
            option(p, getString(R.string.ext_copy), getString(R.string.ext_copy_desc), () -> go.accept(TO_INTERNAL))
                    .requestFocus();
            option(p, getString(R.string.ext_keep), getString(R.string.ext_keep_desc), () -> go.accept(KEEP_EXTERNAL));
        }
        p.addView(button(getString(R.string.btn_cancel), false, this::dismiss), margin(-2, -2, 0, 12));
    }

    private void askAccess() {
        waitingForAccess = true;
        if (Build.VERSION.SDK_INT < 30) {
            requestPermissions(new String[] { Manifest.permission.READ_EXTERNAL_STORAGE }, ASK_READ);
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException e) {
            startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        }
    }

    @Override public void onRequestPermissionsResult(int req, String[] names, int[] results) {
        if (req == ASK_READ && canRead()) accessGranted();
    }

    /** One pack found by a scan, with where it lies. */
    private static final class Found {
        final GameLibrary.Pack pack;
        final boolean own;      // inside the app's folder
        boolean download;       // from Download: deleted once installed
        Found(GameLibrary.Pack pack, boolean own) { this.pack = pack; this.own = own; }
    }

    /** First Download, then the app's own game folders (Android/data/ch.plum.re2recomp/files/game). */
    private void scan() {
        LinearLayout p = sheet(getString(R.string.hub_scanning));
        TextView stage = text("", 13, Orion.INK_SOFT, false);
        p.addView(stage, margin(-1, -2, 0, 10));
        p.addView(new ProgressBar(this), margin(-2, -2, 0, 10));
        boolean downloads = canRead();
        File download = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        List<File> own = Launcher.allImportDirs(this);
        View mine = overlay;
        new Thread(() -> {
            List<Found> found = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            if (downloads) {
                ui.post(() -> stage.setText(getString(R.string.hub_stage, 1, download.getPath())));
                for (GameLibrary.Pack k : GameLibrary.analyze(GameLibrary.walk(download), "Download", errors))
                    {
                    Found f = new Found(k, false);
                    f.download = true;
                    found.add(f);
                }
            }
            for (File dir : own) {
                ui.post(() -> stage.setText(getString(R.string.hub_stage, 2, dir.getPath())));
                for (GameLibrary.Pack k : GameLibrary.analyze(GameLibrary.walk(dir), "game", errors))
                    found.add(new Found(k, true));
            }
            // cancelled with B / Back while scanning: keep quiet
            ui.post(() -> { if (overlay == mine) results(found, errors, downloads); });
        }, "scan").start();
    }

    private void results(List<Found> found, List<String> errors, boolean downloads) {
        LinearLayout p = sheet(getString(R.string.hub_found, found.size()));
        if (!downloads) p.addView(text(getString(R.string.hub_no_download), 12, Orion.WARN, false), margin(-1, -2, 0, 6));
        if (found.stream().anyMatch(f -> f.pack.game.equals("re4")))
            p.addView(text(getString(R.string.re4_note), 12, Orion.WARN, false), margin(-1, -2, 0, 6));
        if (found.stream().anyMatch(f -> f.download))
            p.addView(text(getString(R.string.hub_delete_note), 12, Orion.WARN, false), margin(-1, -2, 0, 6));
        List<Found> picks = new ArrayList<>();
        List<CheckBox> boxes = new ArrayList<>();
        for (Found f : found) {
            GameLibrary.Pack k = f.pack;
            boolean here = k.installedIn(dirFor(k.game));
            StringBuilder s = new StringBuilder("RE ").append(k.game.substring(2)).append("  •  ")
                    .append(k.base ? getString(R.string.hub_game) : "DLC");
            if (!k.dlc.isEmpty()) s.append("  •  DLC ×").append(k.dlc.size());
            s.append(String.format("  •  %.2f GB", k.bytes() / 1e9)).append('\n').append(k.label);
            for (int id : k.dlc) s.append("\n   + ").append(GameLibrary.dlcNames(k.game).get(id));
            if (here) s.append("\n✓ ").append(getString(f.download ? R.string.hub_installed_delete : R.string.hub_installed));
            CheckBox box = new CheckBox(this);
            box.setText(s);
            box.setTextColor(Orion.INK);
            box.setTextSize(12);
            box.setEnabled(!here || f.download);
            // of two copies of one game only the first is ticked
            box.setChecked(!here && (!k.base || picks.stream().noneMatch(o -> o.pack.base && o.pack.game.equals(k.game))));
            p.addView(box, margin(-1, -2, 0, 6));
            picks.add(f);
            boxes.add(box);
        }
        if (found.isEmpty()) p.addView(text(getString(R.string.hub_nothing), 13, Orion.INK_SOFT, false), margin(-1, -2, 0, 10));
        for (String e : errors) p.addView(text("⚠ " + e, 11, Orion.DANGER, false), margin(-1, -2, 0, 4));
        LinearLayout actions = row();
        if (!found.isEmpty()) actions.addView(button(getString(R.string.hub_import), true, () -> {
            List<Found> chosen = new ArrayList<>();
            for (int i = 0; i < boxes.size(); i++) if (boxes.get(i).isChecked()) chosen.add(picks.get(i));
            if (!chosen.isEmpty()) install(chosen, found);
        }));
        actions.addView(button(getString(R.string.hub_folder), false, this::pickFolder), margin(-2, -2, 8, 0));
        actions.addView(button(getString(R.string.btn_cancel), false, this::dismiss), margin(-2, -2, 8, 0));
        p.addView(actions, margin(-1, -2, 0, 12));
        actions.getChildAt(0).requestFocus();
    }

    // ---- installing -------------------------------------------------------------------------------------------

    private static final int NORMAL = 0, TO_INTERNAL = 1, KEEP_EXTERNAL = 2;

    private void install(List<Found> chosen, List<Found> all) { install(chosen, all, NORMAL); }

    private void install(List<Found> chosen, List<Found> all, int mode) {
        chosen.sort((a, b) -> Boolean.compare(b.pack.base, a.pack.base));     // games before their DLC
        LinearLayout p = sheet(getString(R.string.hub_importing));
        TextView status = text("", 12, Orion.INK_SOFT, false);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        p.addView(status, margin(-1, -2, 0, 10));
        p.addView(bar, margin(-1, -2, 0, 8));
        job = new GameLibrary.Job((file, done, total) -> ui.post(() -> {
            bar.setProgress(total > 0 ? (int) (done * 1000 / total) : 0);
            status.setText(String.format("%s\n%.2f / %.2f GB", file, done / 1e9, total / 1e9));
        }));
        TextView cancel = button(getString(R.string.btn_cancel), false, () -> job.cancelled = true);
        p.addView(cancel, margin(-2, -2, 0, 12));
        cancel.requestFocus();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        GameLibrary.Job running = job;
        new Thread(() -> {
            StringBuilder report = new StringBuilder();
            String last = null;
            java.util.Set<GameLibrary.Pack> ok = new java.util.HashSet<>();
            for (Found f : chosen) {
                GameLibrary.Pack k = f.pack;
                File dest;
                GameLibrary.Pack todo = k;
                if (mode == KEEP_EXTERNAL) {
                    dest = k.base ? ExternalStore.root(k) : ExternalStore.linked(this, k.game);
                    if (dest == null) {     // zipped, or DLC of a game that is not on the drive
                        report.append("✗ ").append(k.label).append(": ").append(getString(R.string.ext_must_copy)).append('\n');
                        continue;
                    }
                    todo = ExternalStore.missing(k, dest);
                } else {
                    if (k.base) ExternalStore.unlink(this, k.game);
                    dest = k.base && mode == TO_INTERNAL ? ExternalStore.internalDir(this, k.game) : dirFor(k.game);
                }
                dest.mkdirs();
                // files already in the app's folder are moved into place instead of stored twice
                boolean move = f.own || f.download;     // imported files leave their old place
                try {
                    running.install(todo, dest, move, GameImporter.freeBytes(dest), f.download);
                    if (mode == KEEP_EXTERNAL && k.base) ExternalStore.link(this, k.game, dest);
                    if (f.download) ok.add(k);
                    last = k.game;
                    report.append("✓ ").append(k.label).append('\n');
                    try {
                        new ModManager(GameSlots.user(this, k.game), dest).apply();
                    } catch (Exception e) {
                        report.append(getString(R.string.imp_mods_failed, String.valueOf(e.getMessage()))).append('\n');
                    }
                } catch (GameLibrary.Cancelled e) {
                    report.append(getString(R.string.imp_cancelled));
                    break;
                } catch (GameLibrary.NoSpace e) {
                    report.append("✗ ").append(k.label).append(": ")
                            .append(getString(R.string.imp_low_space, e.need / 1e9, e.free / 1e9)).append('\n');
                } catch (IOException | RuntimeException | LinkageError e) {
                    report.append("✗ ").append(k.label).append(": ")
                            .append(getString(R.string.imp_failed, String.valueOf(e.getMessage()))).append('\n');
                }
            }
            if (!ok.isEmpty()) {
                List<GameLibrary.Pack> scanned = new ArrayList<>();
                for (Found f : all) if (f.download) scanned.add(f.pack);
                GameLibrary.Cleanup c = GameLibrary.cleanup(scanned, ok,
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS));
                report.append('\n').append(getString(R.string.hub_deleted, (c.freed + running.moved) / 1e9));
                if (!c.kept.isEmpty()) report.append('\n').append(getString(R.string.hub_kept, String.join(", ", c.kept)));
            }
            String done = last;
            ui.post(() -> {
                job = null;
                closeFds();
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (done != null) for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(done)) select(i);
                prefs().edit().putString(PREF_REPORT, report.toString().trim()).apply();
                message(getString(R.string.hub_result), report.toString().trim());
            });
        }, "import").start();
    }

    private void closeFds() {
        for (ParcelFileDescriptor fd : fds) try { fd.close(); } catch (IOException ignored) { }
        fds.clear();
    }

    // ---- choosing by hand -------------------------------------------------------------------------------------

    private void pickFolder() { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_FOLDER); }

    private void pickPack() { pickDocuments(PICK_PACK, false); }

    private void pickDlc() { pickDocuments(PICK_DLC, true); }

    private void pickDocuments(int req, boolean many) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, many);
        startActivityForResult(i, req);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || job != null) return;
        if (req == PICK_COVER) {
            if (data.getData() != null) importCover(data.getData(), coverGame);
            return;
        }
        if (req == EXPORT_SAVE) {
            if (data.getData() != null) SaveData.exportTo(this, data.getData(), IDS[exportGame],
                    s -> message(getString(R.string.menu_export_save), s));
            return;
        }
        if (req == PICK_LSFG) {
            Uri dll = data.getData();
            if (dll != null) new Thread(() -> {
                String error = null;
                try {
                    FrameGen.importDll(this, dll);
                } catch (IOException | RuntimeException e) {
                    error = String.valueOf(e.getMessage());
                }
                String failed = error;
                ui.post(() -> {
                    if (failed != null) message("Lossless.dll", failed);
                    else rebuild();
                });
            }, "lsfg-import").start();
            return;
        }
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null)
            for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        if (uris.isEmpty()) return;
        LinearLayout p = sheet(getString(R.string.hub_scanning));
        p.addView(new ProgressBar(this), margin(-2, -2, 0, 10));
        View mine = overlay;
        new Thread(() -> {
            List<String> errors = new ArrayList<>();
            List<Found> found = new ArrayList<>();
            try {
                List<GameLibrary.Src> files = new ArrayList<>();
                if (req == PICK_FOLDER) {
                    String id = DocumentsContract.getTreeDocumentId(uris.get(0));
                    // the folder's own name stays in the path: it can be a DLC's number
                    listTree(uris.get(0), id, lastName(id) + "/", 0, files);
                } else {
                    for (Uri u : uris) files.add(document(u));
                }
                for (GameLibrary.Pack k : GameLibrary.analyze(files, getString(R.string.hub_chosen), errors))
                    if (req != PICK_DLC || !k.dlc.isEmpty()) found.add(new Found(req == PICK_DLC ? dlcOnly(k) : k, false));
            } catch (Exception e) {
                errors.add(String.valueOf(e.getMessage()));
            }
            ui.post(() -> {
                if (overlay != mine) return;
                if (!found.isEmpty()) results(found, errors, true);
                else message(getString(R.string.hub_nothing), getString(req == PICK_DLC ? R.string.hub_bad_dlc
                        : R.string.hub_bad_game) + (errors.isEmpty() ? "" : "\n\n" + String.join("\n", errors)));
            });
        }, "inspect").start();
    }

    /** "Import DLC" on a full game pack takes only the DLC files out of it. */
    private static GameLibrary.Pack dlcOnly(GameLibrary.Pack k) {
        if (!k.base) return k;
        GameLibrary.Pack only = new GameLibrary.Pack(k.game, k.label, false);
        only.archive = k.archive;
        only.dlc.addAll(k.dlc);
        for (GameLibrary.Item i : k.items)
            for (int id : k.dlc)
                if (i.target.startsWith(id + "/") || i.target.toLowerCase().endsWith("_" + id + ".pak")) {
                    only.items.add(i);
                    break;
                }
        return only;
    }

    private static String lastName(String docId) {
        return docId.substring(Math.max(docId.lastIndexOf('/'), docId.lastIndexOf(':')) + 1);
    }

    private void listTree(Uri tree, String docId, String prefix, int depth, List<GameLibrary.Src> out) throws IOException {
        try (Cursor c = getContentResolver().query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId),
                new String[] { DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE }, null, null, null)) {
            // a folder that cannot be listed must not pass as an empty one
            if (c == null) throw new IOException(prefix);
            while (c.moveToNext()) {
                String name = c.getString(1);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2))) {
                    if (depth < 8) listTree(tree, c.getString(0), prefix + name + "/", depth + 1, out);
                } else {
                    out.add(source(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)),
                            prefix + name, c.getLong(3)));
                }
            }
        }
    }

    private GameLibrary.Src source(Uri uri, String path, long size) {
        return new GameLibrary.Src(path, size, null, () -> getContentResolver().openInputStream(uri), () -> {
            ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(uri, "r");
            if (fd == null) throw new IOException(path);
            synchronized (fds) { fds.add(fd); }
            return new ParcelFileDescriptor.AutoCloseInputStream(fd).getChannel();
        });
    }

    /** A single picked document; a bare re_dlc_000.pak gets its DLC number from the folder it came from. */
    private GameLibrary.Src document(Uri uri) throws IOException {
        try (Cursor c = getContentResolver().query(uri,
                new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE }, null, null, null)) {
            if (c == null || !c.moveToFirst()) throw new IOException(String.valueOf(uri));
            String name = c.getString(0);
            if (name.equalsIgnoreCase("re_dlc_000.pak")) {
                String id = String.valueOf(uri.getLastPathSegment());
                String[] parts = id.split("[/:]");
                if (parts.length > 1) name = parts[parts.length - 2] + "/" + name;
            }
            return source(uri, name, c.getLong(1));
        }
    }

    // ---- lifecycle and gamepad --------------------------------------------------------------------------------

    @Override protected void onResume() {
        super.onResume();
        if (page == null) return;
        resumed = true;
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(Launcher.selected(this))) selected = i;
        for (java.io.File base : Launcher.allImportDirs(this)) new java.io.File(base, "re4").mkdirs();
        if (overlay == null) rebuild();
        if (waitingForAccess && canRead()) accessGranted();
    }

    @Override protected void onPause() {
        resumed = false;
        stopTrailer();
        super.onPause();
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (job != null) job.cancelled = true;
        else if (overlay != null) dismiss();
        else if (subPage != SubPages.NONE) openPage(SubPages.NONE);
        else if (destination == NavBar.SETTINGS && section >= 0 && !twoPanes()) openSection(-1);
        else if (destination != NavBar.GAMES) go(NavBar.GAMES);
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        if (job != null) job.cancelled = true;
        super.onDestroy();
    }

    // ---- gamepad ----------------------------------------------------------------------------------------------

    void openPage(int page) {
        subPage = page;
        rebuild();
        ScrollView scroll = root.findViewWithTag("scroll");
        if (scroll != null) scroll.post(() -> scroll.scrollTo(0, 0));
    }

    private final InputManager.InputDeviceListener padWatch = new InputManager.InputDeviceListener() {
        @Override public void onInputDeviceAdded(int id) {
            InputDevice d = InputDevice.getDevice(id);
            if (!Gamepads.isController(d)) return;
            pads.put(id, d.getName());
            Toast.makeText(HomeActivity.this, getString(R.string.gp_on, d.getName()), Toast.LENGTH_SHORT).show();
            padsChanged();
        }

        @Override public void onInputDeviceRemoved(int id) {
            String name = pads.get(id);
            if (name == null) return;
            pads.remove(id);
            Toast.makeText(HomeActivity.this, getString(R.string.gp_off, name), Toast.LENGTH_SHORT).show();
            if (pads.size() == 0) padUsed = false;
            padsChanged();
        }

        @Override public void onInputDeviceChanged(int id) {}
    };

    private void padsChanged() {
        if (overlay == null) rebuild();
    }

    @Override protected void onStart() {
        super.onStart();
        pads.clear();
        for (InputDevice d : Gamepads.connected()) pads.put(d.getId(), d.getName());
        ((InputManager) getSystemService(INPUT_SERVICE)).registerInputDeviceListener(padWatch, ui);
        if (destination == NavBar.SETTINGS) padsChanged();
    }

    @Override protected void onStop() {
        ((InputManager) getSystemService(INPUT_SERVICE)).unregisterInputDeviceListener(padWatch);
        super.onStop();
    }

    /** The line of button hints at the foot of the screen. */
    private View hintBar() {
        LinearLayout line = row();
        line.setPadding(dp(12), 0, dp(12), 0);
        String[][] signs = Gamepads.signs(this);
        for (int i = 1; i < signs.length; i++) {
            for (String s : signs[i]) line.addView(SubPages.badge(this, s), SubPages.badgeSize(this, s));
            line.addView(text(getString(Gamepads.ACTIONS[i]), 12, Orion.INK_SOFT, false), margin(-2, -2, 2, 0));
            line.addView(new View(this), lp(dp(14), 1));
        }
        HorizontalScrollView bar = new HorizontalScrollView(this);
        bar.setHorizontalScrollBarEnabled(false);
        bar.setFillViewport(true);
        bar.setBackgroundColor(Orion.NIGHT);
        bar.addView(line);
        return bar;
    }

    /** Shown only while a gamepad is the thing in use; a touch puts it away. */
    private void showHints() {
        if (hintBar == null) return;
        boolean on = padUsed && Gamepads.hints(this);
        hintBar.setVisibility(on ? View.VISIBLE : View.GONE);
        page.setPadding(0, 0, 0, on ? dp(40) : 0);
        if (floatingNav != null) floatingNav.setTranslationY(on ? -dp(40) : 0);
    }

    private void usePad(boolean using) {
        if (using == padUsed) return;
        padUsed = using;
        showHints();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) usePad(false);
        return super.dispatchTouchEvent(e);
    }

    /** LT / RT arrive as buttons on some pads and as axes on others; one pull counts once. */
    private void trigger(int side, boolean down) {
        if (down == triggerHeld[side]) return;
        triggerHeld[side] = down;
        if (!down || overlay != null || destination != NavBar.GAMES) return;
        filter = (filter + (side == 1 ? 1 : 2)) % 3;
        rebuild();
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if ((e.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
            float left = Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE));
            float right = Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS));
            if (left > 0.5f || right > 0.5f || Math.abs(e.getAxisValue(MotionEvent.AXIS_X)) > 0.5f
                    || Math.abs(e.getAxisValue(MotionEvent.AXIS_Y)) > 0.5f) usePad(true);
            trigger(0, left > 0.5f);
            trigger(1, right > 0.5f);
        }
        return super.dispatchGenericMotionEvent(e);
    }

    /** Select, back, X play, Y add a game, menu, shoulders switch section, triggers switch the library filter. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean press = e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0;
        if (Gamepads.isController(e.getDevice())) usePad(true);
        if (k == Gamepads.selectKey(this)) {
            View f = getCurrentFocus();
            if (press && f != null) f.performClick();
            return true;
        }
        if (k == Gamepads.backKey(this)) { if (press) onBackPressed(); return true; }
        if (k == KeyEvent.KEYCODE_BUTTON_L2 || k == KeyEvent.KEYCODE_BUTTON_R2) {
            trigger(k == KeyEvent.KEYCODE_BUTTON_L2 ? 0 : 1, e.getAction() == KeyEvent.ACTION_DOWN);
            return true;
        }
        if (overlay != null) return super.dispatchKeyEvent(e);
        if (k == KeyEvent.KEYCODE_BUTTON_L1 || k == KeyEvent.KEYCODE_BUTTON_R1) {
            if (press) go((destination + (k == KeyEvent.KEYCODE_BUTTON_R1 ? 1 : 2)) % 3);
            return true;
        }
        if (k == KeyEvent.KEYCODE_BUTTON_START) {
            View f = getCurrentFocus();
            if (press && f != null) f.performLongClick();
            return true;
        }
        if (k == KeyEvent.KEYCODE_BUTTON_Y) { if (press) showAddSheet(); return true; }
        if (k == KeyEvent.KEYCODE_BUTTON_X) { if (press) playOrAdd(); return true; }
        return super.dispatchKeyEvent(e);
    }

    @SuppressWarnings("deprecation")
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }
}
