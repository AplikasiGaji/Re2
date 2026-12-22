package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Start screen for Resident Evil 3 Android: locates or imports PC game data
 * (including removable SD cards via getExternalFilesDirs), manages Vulkan drivers
 * (Auto / Bundled Turnip / System / Custom .zip/.so), saves, presets, and launches the game.
 */
public class Launcher extends Activity {
    private static final int PICK_FOLDER = 1, PICK_PACK = 2, PICK_DRIVER = 3, EXPORT_LOG = 4, PICK_SAVE_FOLDER = 5, PICK_SAVE_ZIP = 6;
    static final String PREFS = "re3recomp";
    static final String PREF_RES = "res_mode";     // 540 | 720 | 900 | native
    static final String PREF_PRESET = "gfx_preset"; // low | balanced | high
    static final String PREF_FPS = "fps_cap";      // 30 | 60
    static final String PREF_TOUCH = "touch_mode"; // auto | on | off
    static final String PREF_STEAMID = "steam_id64"; // SteamID64 of the PC account the imported saves belong to

    private TextView status;
    private ProgressBar bar;
    private Button play, importBtn, packBtn, cancelBtn;
    private android.os.ParcelFileDescriptor packFd;
    private GameImporter importer;
    private final Handler ui = new Handler(Looper.getMainLooper());

    /** All mounted app-specific game directories (internal + removable SD cards). */
    static List<File> allImportDirs(Activity a) {
        List<File> out = new ArrayList<>();
        File[] ext = a.getExternalFilesDirs(null);
        if (ext != null) {
            for (File f : ext) {
                if (f != null && Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(f))) {
                    out.add(new File(f, "game/re3"));
                }
            }
        }
        if (out.isEmpty()) {
            File def = a.getExternalFilesDir(null);
            if (def != null) out.add(new File(def, "game/re3"));
        }
        return out;
    }

    /** All mounted OBB directories (internal + removable SD cards). */
    static List<File> allObbDirs(Activity a) {
        List<File> out = new ArrayList<>();
        File[] obbs = a.getObbDirs();
        if (obbs != null) {
            for (File f : obbs) {
                if (f != null && Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(f))) {
                    File o = new File(f, "re3");
                    o.mkdirs();
                    out.add(o);
                }
            }
        }
        return out;
    }

    /** Preferred import destination: mounted volume with the most free space (prefers SD card for the very large PAK). */
    static File bestImportDir(Activity a) {
        List<File> dirs = allImportDirs(a);
        File best = dirs.get(0);
        long bestFree = GameImporter.freeBytes(best);
        for (int i = 1; i < dirs.size(); i++) {
            File cand = dirs.get(i);
            long free = GameImporter.freeBytes(cand);
            if (free > bestFree) { best = cand; bestFree = free; }
        }
        return best;
    }

    static boolean isSdCard(Activity a, File dir) {
        File[] ext = a.getExternalFilesDirs(null);
        if (ext != null && ext.length > 1) {
            String p = dir.getAbsolutePath();
            for (int i = 1; i < ext.length; i++) {
                if (ext[i] != null && p.startsWith(ext[i].getAbsolutePath())) return true;
            }
        }
        return false;
    }

    /** Locates installed game data across internal storage, removable SD card, and OBB dirs. */
    static File gameDir(Activity a) {
        for (File d : allImportDirs(a)) {
            if (GameImporter.installed(d)) return d;
        }
        for (File o : allObbDirs(a)) {
            if (GameImporter.installed(o)) return o;
        }
        return bestImportDir(a);
    }

    /** Accessible save directory in Android/media/<pkg>/saves with .nomedia (falls back to userDir/steam_saves). */
    @SuppressWarnings("deprecation")
    static File saveDir(Activity a) {
        File[] media = a.getExternalMediaDirs();
        if (media != null && media.length > 0 && media[0] != null
                && Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(media[0]))) {
            File s = new File(media[0], "saves_re3");
            s.mkdirs();
            try { new File(media[0], ".nomedia").createNewFile(); } catch (Exception ignored) { }
            return s;
        }
        File fallback = new File(userDir(a), "steam_saves");
        fallback.mkdirs();
        return fallback;
    }

    static File userDir(Activity a) { return new File(a.getExternalFilesDir(null), "user/games/re3"); }
    static File jitCacheDir(Activity a) { return new File(userDir(a), "jit_cache"); }

    private int dp(int v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    private static long dirSize(File f) {
        if (f == null || !f.exists()) return 0L;
        if (f.isFile()) return f.length();
        File[] list = f.listFiles();
        if (list == null) return 0L;
        long s = 0L;
        for (File c : list) s += dirSize(c);
        return s;
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] list = f.listFiles();
        if (list != null) for (File c : list) deleteRecursive(c);
        f.delete();
    }

    private String driverLabel(SharedPreferences p) {
        String mode = p.getString(VulkanDriverManager.PREF_DRIVER_MODE, "auto");
        if ("turnip".equals(mode)) return getString(R.string.re3_drv_turnip);
        if ("system".equals(mode)) return getString(R.string.re3_drv_system);
        VulkanDriverManager.CustomDriver cd = VulkanDriverManager.findSelected(this, p);
        if (cd != null) return getString(R.string.re3_drv_custom, cd.name);
        return getString(R.string.re3_drv_auto);
    }

    private boolean isLowRamDevice() {
        android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (am == null) return false;
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.totalMem > 0L && mi.totalMem <= (9L << 30);
    }

    private String defaultPreset() { return "balanced"; }
    private int defaultFps() { return isLowRamDevice() ? 30 : 60; }
    private String defaultRes() {
        if (!isLowRamDevice()) return "720";
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        int maxDim = Math.max(dm.widthPixels, dm.heightPixels);
        if (maxDim >= 2400) return "1080";
        if (maxDim >= 1600) return "900";
        return "720";
    }

    private void updateSettingButtons() { render(); }

    private void cycleDriver() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        List<String> modes = new ArrayList<>();
        modes.add("auto");
        modes.add("turnip");
        modes.add("system");
        for (VulkanDriverManager.CustomDriver d : VulkanDriverManager.list(this)) {
            modes.add("custom:" + d.id);
        }
        String cur = p.getString(VulkanDriverManager.PREF_DRIVER_MODE, "auto");
        int idx = modes.indexOf(cur);
        String next = modes.get((idx + 1) % modes.size());
        p.edit().putString(VulkanDriverManager.PREF_DRIVER_MODE, next).apply();
        updateSettingButtons();
    }

    private void updateJitCacheButton() { if (page == PAGE_SETTINGS) render(); }

    private String readSmallFile(File f) {
        if (!f.isFile()) return "";
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] b = new byte[(int) Math.min(f.length(), 4096)];
            int n = fis.read(b);
            return n > 0 ? new String(b, 0, n, StandardCharsets.UTF_8).trim() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private void appendDiagnosticHeader(StringBuilder sb) {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        sb.append("=== Resident Evil 3 Android Diagnostic Header ===\n");
        boolean hasAot = Re2Activity.hasBundledAot(this);
        sb.append("App: v").append(BuildConfig.VERSION_NAME)
          .append(" (code ").append(BuildConfig.VERSION_CODE)
          .append(hasAot ? ", ARM64 AOT + Lazy JIT re2jit-v4" : (BuildConfig.LAZY_JIT ? ", Lazy JIT re2jit-v4" : ", AOT")).append(")\n");
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
          .append(" (Android ").append(Build.VERSION.RELEASE).append(" / API ").append(Build.VERSION.SDK_INT);
        if (Build.VERSION.SDK_INT >= 31 && Build.SOC_MODEL != null && !Build.SOC_MODEL.isEmpty()) {
            sb.append(" / SoC ").append(Build.SOC_MODEL);
        }
        sb.append(")\n");
        sb.append("Launcher Settings: res=").append(p.getString(PREF_RES, defaultRes()))
          .append(" preset=").append(p.getString(PREF_PRESET, defaultPreset()))
          .append(" fps=").append(p.getInt(PREF_FPS, defaultFps()))
          .append(" driver=").append(p.getString(VulkanDriverManager.PREF_DRIVER_MODE, "auto"))
          .append(" touch=").append(p.getString(PREF_TOUCH, "auto")).append('\n');
        VulkanDriverManager.CustomDriver cd = VulkanDriverManager.findSelected(this, p);
        if (cd != null) {
            sb.append("Custom Vulkan Driver: ").append(cd.name).append(" (").append(cd.dirPath).append('/').append(cd.libName).append(")\n");
        }
        String lastDiag = readSmallFile(new File(userDir(this), "last_diag.txt"));
        if (!lastDiag.isEmpty()) {
            sb.append(lastDiag).append('\n');
        } else {
            String gpuModel = readSmallFile(new File("/sys/class/kgsl/kgsl-3d0/gpu_model"));
            if (!gpuModel.isEmpty()) sb.append("GPU: ").append(gpuModel).append('\n');
        }
        sb.append("GameDir: ").append(gameDir(this).getAbsolutePath()).append('\n');
        sb.append("=================================================\n");
    }

    private void appendTailFiltered(StringBuilder sb, File f, long maxBytes, String tag) {
        if (!f.isFile()) { sb.append("(not present)\n"); return; }
        long len = f.length();
        if (len <= 0L) { sb.append("(empty)\n"); return; }
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
            int cap = (int) Math.min(len, maxBytes);
            if (len > cap) {
                raf.seek(len - cap);
                sb.append("[").append(tag).append("] truncated first ").append((len - cap) / 1024L).append(" KB of ").append(f.getName()).append('\n');
            }
            byte[] buf = new byte[cap];
            raf.readFully(buf);
            String text = new String(buf, StandardCharsets.UTF_8);
            String[] lines = text.split("\n");
            int start = len > cap && lines.length > 1 ? 1 : 0;
            int suppressed = 0;
            for (int i = start; i < lines.length; i++) {
                String line = lines[i];
                /* Collapse repetitive teardown/DXGI query spam so real errors stay visible */
                if (line.contains("Unknown interface query") || line.contains("DeleteCriticalSection")
                        || line.contains("VirtualFree") || line.startsWith("warn:  hp: fence sync")) {
                    suppressed++;
                    continue;
                }
                sb.append(line).append('\n');
            }
            if (suppressed > 0) sb.append("[").append(tag).append("] filtered ").append(suppressed).append(" noisy lines\n");
        } catch (Exception e) {
            sb.append("[").append(tag).append("] read error (").append(f.getName()).append("): ").append(e.getMessage()).append('\n');
        }
    }

    private void copyRuntimeLog() {
        StringBuilder sb = new StringBuilder();
        appendDiagnosticHeader(sb);
        File logFile = new File(userDir(this), "runtime.log");
        boolean hasLog = logFile.isFile() && logFile.length() > 0L;
        appendTailFiltered(sb, logFile, 256L * 1024L, "copy-log");
        File errFile = new File(userDir(this), "stderr.log");
        if (errFile.isFile() && errFile.length() > 0L) {
            sb.append("\n--- stderr / JIT ---\n");
            appendTailFiltered(sb, errFile, 64L * 1024L, "copy-log");
        }
        appendAppLogcat(sb);
        String out = sb.toString();
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("re3-runtime.log", out));
            if (hasLog) status.setText(getString(R.string.re3_status_log_copied, Math.max(1, out.length() / 1024)));
            else status.setText(R.string.re3_status_log_empty);
        }
    }

    private String buildExportLog() {
        StringBuilder sb = new StringBuilder(65536);
        appendDiagnosticHeader(sb);
        File u = userDir(this);
        sb.append("\n=== runtime.log ===\n");
        appendTailFiltered(sb, new File(u, "runtime.log"), 2L * 1024L * 1024L, "export-log");

        File errFile = new File(u, "stderr.log");
        if (errFile.isFile() && errFile.length() > 0L) {
            sb.append("\n=== stderr.log ===\n");
            appendTailFiltered(sb, errFile, 512L * 1024L, "export-log");
        }

        File[] extras = u.listFiles((dir, name) -> {
            String lo = name.toLowerCase(Locale.US);
            return lo.startsWith("crash") || lo.startsWith("stopdump") || lo.startsWith("port-last-trap")
                    || lo.endsWith("_d3d11.log") || lo.endsWith(".dmp.txt");
        });
        if (extras != null && extras.length > 0) {
            java.util.Arrays.sort(extras, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            int count = Math.min(extras.length, 4);
            for (int i = 0; i < count; i++) {
                if (!extras[i].isFile() || extras[i].length() <= 0L) continue;
                sb.append("\n=== ").append(extras[i].getName()).append(" ===\n");
                appendTailFiltered(sb, extras[i], 256L * 1024L, "export-log");
            }
        }

        appendAppLogcat(sb);
        return sb.toString();
    }

    // Launcher and :game have different PIDs but share the app UID.
    private void appendAppLogcat(StringBuilder sb) {
        sb.append("\n=== logcat (recent process lines) ===\n");
        try {
            Process proc = new ProcessBuilder("logcat", "-d", "-t", "200", "--uid=" + android.os.Process.myUid())
                    .redirectErrorStream(true).start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                int totalChars = 0;
                while ((line = br.readLine()) != null && totalChars < 65536) {
                    sb.append(line).append('\n');
                    totalChars += line.length() + 1;
                }
            }
            proc.destroy();
        } catch (Exception e) {
            sb.append("(logcat unavailable: ").append(e.getMessage()).append(")\n");
        }
    }

    private void exportRuntimeLog() {
        String ts = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new java.util.Date());
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TITLE, "re3-log-" + ts + ".txt");
        try {
            startActivityForResult(i, EXPORT_LOG);
        } catch (Exception e) {
            status.setText(getString(R.string.re3_status_log_export_failed, String.valueOf(e.getMessage())));
        }
    }

    // ======================================================================================
    //  UI (Orion-style: OLED black, starfield, frosted glass, orange accent). Pages are
    //  stateless: render() rebuilds the visible page from current state.
    // ======================================================================================
    private static final int PAGE_LIBRARY = 0, PAGE_GAME = 1, PAGE_BACKUPS = 2, PAGE_SETTINGS = 3;
    static final String PREF_HUD = "hud_mask";            // bit0 fps, bit1 cpu, bit2 ram, bit3 battery
    static final String PREF_AUTOBACKUP = "auto_backup";  // default on
    private static final int PICK_COVER = 7, PICK_DLC_FILES = 8, PICK_DLC_DIR = 9;
    private boolean bundleChecked;

    private UiKit k;
    private android.widget.FrameLayout rootFrame, contentWrap;
    private LinearLayout content, navBar, statusPanel;
    private ScrollView scroll;
    private View fab;
    private int page = PAGE_LIBRARY, pageBeforeBackups = PAGE_LIBRARY, insetT, insetB, shownPage = -1;
    private boolean busy;
    private String helpText = "";
    private android.graphics.Bitmap coverBitmap, ambientBitmap;
    private boolean coverIsCustom;
    private int ambientW, ambientH;

    /** TextView that shows/hides its glass panel with its text and fades out after a few seconds. */
    static final class StatusText extends TextView {
        View panel; boolean sticky;
        private final Runnable hide = () -> { if (!sticky && panel != null) panel.setVisibility(View.GONE); };
        StatusText(android.content.Context c) { super(c); }
        @Override public void setText(CharSequence t, BufferType type) {
            super.setText(t, type);
            if (panel == null) return;
            removeCallbacks(hide);
            boolean has = t != null && t.length() > 0;
            panel.setVisibility(has ? View.VISIBLE : View.GONE);
            if (has && !sticky) postDelayed(hide, 8000);
        }
    }

    /** Frame whose height follows its width (cover tiles). */
    static final class Ratio extends android.widget.FrameLayout {
        private final float ratio;
        Ratio(android.content.Context c, float ratio) { super(c); this.ratio = ratio; }
        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(Math.round(width * ratio), MeasureSpec.EXACTLY));
        }
    }

    private SharedPreferences prefs() { return getSharedPreferences(PREFS, MODE_PRIVATE); }
    private boolean installed() { return GameImporter.installed(gameDir(this)); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!isTaskRoot() && Intent.ACTION_MAIN.equals(getIntent().getAction())
                && getIntent().hasCategory(Intent.CATEGORY_LAUNCHER)) {
            finish();
            return;
        }
        for (File d : allImportDirs(this)) d.mkdirs();
        userDir(this).mkdirs();
        saveDir(this);
        k = new UiKit(this);

        getWindow().setStatusBarColor(0);
        getWindow().setNavigationBarColor(0);
        getWindow().setNavigationBarContrastEnforced(false);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);

        rootFrame = new android.widget.FrameLayout(this);
        rootFrame.setBackgroundColor(UiKit.BG);
        rootFrame.addView(new StarfieldView(this), UiKit.match());

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setClipToPadding(false);
        contentWrap = new android.widget.FrameLayout(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int maxW = contentWidth();
        contentWrap.addView(content, new android.widget.FrameLayout.LayoutParams(maxW, -2, android.view.Gravity.CENTER_HORIZONTAL));
        scroll.addView(contentWrap, new ViewGroup.LayoutParams(-1, -2));
        rootFrame.addView(scroll, UiKit.match());

        // status / progress panel (floats above the nav bar)
        statusPanel = new LinearLayout(this);
        statusPanel.setOrientation(LinearLayout.VERTICAL);
        statusPanel.setBackground(k.fill(0xEE1B1B20, 22));
        statusPanel.setPadding(k.dp(16), k.dp(12), k.dp(16), k.dp(12));
        statusPanel.setVisibility(View.GONE);
        StatusText st = new StatusText(this);
        st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        st.setTextColor(UiKit.TEXT);
        st.setMaxLines(4);
        st.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        st.panel = statusPanel;
        status = st;
        statusPanel.addView(status);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setVisibility(View.GONE);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(UiKit.ACCENT));
        statusPanel.addView(bar, k.lp(-1, k.dp(6), 0f, 0, 10, 0, 0));
        cancelBtn = k.textButton(getString(R.string.re3_btn_cancel), UiKit.DANGER);
        cancelBtn.setVisibility(View.GONE);
        cancelBtn.setOnClickListener(v -> { if (importer != null) importer.cancel(); });
        statusPanel.addView(cancelBtn, k.lp(-2, -2, 0f, 0, 6, 0, 0));
        android.widget.FrameLayout.LayoutParams spl = new android.widget.FrameLayout.LayoutParams(maxW - k.dp(32), -2,
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        rootFrame.addView(statusPanel, spl);

        // floating glass nav pill + add button
        navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setGravity(android.view.Gravity.CENTER);
        navBar.setBackground(k.fill(0xE61A1A1F, 40));
        navBar.setPadding(k.dp(8), k.dp(8), k.dp(8), k.dp(8));
        rootFrame.addView(navBar, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL));

        Button plus = k.primaryButton("");
        plus.setContentDescription(getString(R.string.re3_add_title));
        plus.setCompoundDrawablesRelativeWithIntrinsicBounds(k.icon(Glyph.Type.PLUS, UiKit.ON_ACCENT, 26), null, null, null);
        plus.setPadding(k.dp(17), k.dp(17), k.dp(17), k.dp(17));
        plus.setCompoundDrawablePadding(0);
        plus.setOnClickListener(v -> showAddSheet());
        fab = plus;
        rootFrame.addView(fab, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM | android.view.Gravity.END));

        rootFrame.setOnApplyWindowInsetsListener((v, in) -> {
            insetT = in.getSystemWindowInsetTop();
            insetB = in.getSystemWindowInsetBottom();
            layoutChrome();
            render();
            return in;
        });
        setContentView(rootFrame);
        layoutChrome();
        buildNav();

        refresh();
        if (getIntent().getBooleanExtra("autostart", false) && installed()) startGame();
    }

    private int contentWidth() { return Math.min(getResources().getDisplayMetrics().widthPixels, k.dp(640)); }

    /** Rotation is handled in place (see manifest) so a running import is never interrupted. */
    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (content == null) return;
        content.getLayoutParams().width = contentWidth();
        statusPanel.getLayoutParams().width = contentWidth() - k.dp(32);
        ambientBitmap = null;
        layoutChrome();
        render();
    }

    private void layoutChrome() {
        int gap = k.dp(16);
        ((android.widget.FrameLayout.LayoutParams) navBar.getLayoutParams()).bottomMargin = insetB + gap;
        android.widget.FrameLayout.LayoutParams fl = (android.widget.FrameLayout.LayoutParams) fab.getLayoutParams();
        fl.bottomMargin = insetB + gap + k.dp(2);
        fl.rightMargin = gap + Math.max(0, (getResources().getDisplayMetrics().widthPixels - Math.min(getResources().getDisplayMetrics().widthPixels, k.dp(640))) / 2);
        ((android.widget.FrameLayout.LayoutParams) statusPanel.getLayoutParams()).bottomMargin = insetB + gap + k.dp(76);
        navBar.requestLayout();
        fab.requestLayout();
    }

    private void buildNav() {
        navBar.removeAllViews();
        addNavButton(Glyph.Type.HOME, R.string.re3_nav_library, PAGE_LIBRARY);
        addNavButton(Glyph.Type.DISK, R.string.re3_nav_saves, PAGE_BACKUPS);
        addNavButton(Glyph.Type.GEAR, R.string.re3_nav_settings, PAGE_SETTINGS);
    }

    private void addNavButton(Glyph.Type t, int desc, int target) {
        boolean sel = page == target || (target == PAGE_LIBRARY && page == PAGE_GAME);
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setMinHeight(0); b.setMinimumHeight(0); b.setMinWidth(0); b.setMinimumWidth(0);
        b.setContentDescription(getString(desc));
        b.setBackground(k.fill(sel ? 0x40F59E0B : 0x00000000, 40));
        b.setCompoundDrawablesRelativeWithIntrinsicBounds(k.icon(t, sel ? UiKit.ACCENT_LIGHT : UiKit.MUTED, 26), null, null, null);
        b.setCompoundDrawablePadding(0);
        b.setPadding(k.dp(20), k.dp(14), k.dp(20), k.dp(14));
        b.setOnClickListener(v -> { if (target == PAGE_BACKUPS) pageBeforeBackups = PAGE_LIBRARY; go(target); });
        navBar.addView(b, k.lp(-2, -2, 0f, 2, 0, 2, 0));
    }

    private void go(int target) {
        page = target;
        buildNav();
        render();
    }

    @Override public void onBackPressed() {
        if (page == PAGE_GAME) go(PAGE_LIBRARY);
        else if (page == PAGE_BACKUPS && pageBeforeBackups == PAGE_GAME) go(PAGE_GAME);
        else if (page != PAGE_LIBRARY) go(PAGE_LIBRARY);
        else super.onBackPressed();
    }

    private void setStatusSticky(boolean sticky) { if (status instanceof StatusText) ((StatusText) status).sticky = sticky; }

    // ---------------------------------------------------------------------------------------
    private void render() {
        if (content == null || k == null) return;
        int keepY = shownPage == page ? scroll.getScrollY() : 0;
        content.removeAllViews();
        boolean gamePage = page == PAGE_GAME && installed();
        if (page == PAGE_GAME && !gamePage) page = PAGE_LIBRARY;
        int side = k.dp(20);
        content.setPadding(side, gamePage ? 0 : insetT + k.dp(18), side, insetB + k.dp(110));
        navBar.setVisibility(page == PAGE_GAME ? View.GONE : View.VISIBLE);
        fab.setVisibility(page == PAGE_LIBRARY ? View.VISIBLE : View.GONE);
        switch (page) {
            case PAGE_GAME: renderGame(); break;
            case PAGE_BACKUPS: renderBackups(); break;
            case PAGE_SETTINGS: renderSettings(); break;
            default: renderLibrary();
        }
        final int y = keepY;
        scroll.post(() -> scroll.scrollTo(0, y));
        shownPage = page;
    }

    private TextView pageTitle(String title, String badge) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        head.addView(k.text(title, 34, UiKit.TEXT, true));
        if (badge != null) {
            TextView c = k.chip(badge);
            c.setTextColor(UiKit.ACCENT_LIGHT);
            head.addView(c, k.lp(-2, -2, 0f, 12, 4, 0, 0));
        }
        content.addView(head, k.lp(-1, -2, 0f, 4, 0, 0, 14));
        return null;
    }

    private Button playButton() {
        Button p = k.primaryButton(getString(R.string.re3_btn_play));
        p.setCompoundDrawablesRelativeWithIntrinsicBounds(k.icon(Glyph.Type.PLAY, UiKit.ON_ACCENT, 18), null, null, null);
        p.setCompoundDrawablePadding(k.dp(10));
        p.setEnabled(!busy && installed());
        p.setAlpha(p.isEnabled() ? 1f : 0.5f);
        p.setOnClickListener(v -> startGame());
        play = p;
        return p;
    }

    private android.graphics.Bitmap ambient(int w, int h) {
        if (coverBitmap == null || w <= 0 || h <= 0) return null;
        if (ambientBitmap == null || ambientW != w || ambientH != h) {
            try { ambientBitmap = UiKit.blur(coverBitmap, w, h, coverIsCustom ? 40 : 90); } catch (Throwable t) { ambientBitmap = null; }
            ambientW = w; ambientH = h;
        }
        return ambientBitmap;
    }

    /** Backdrop: blurred cover (or a warm gradient before a cover exists). */
    private View backdrop(int wDp, int hPx) {
        android.widget.ImageView v = new android.widget.ImageView(this);
        v.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        int w = Math.min(getResources().getDisplayMetrics().widthPixels, k.dp(wDp));
        android.graphics.Bitmap bm = ambient(w, hPx);
        if (bm != null) v.setImageBitmap(bm);
        else v.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                new int[] { 0xFF3A2208, 0xFF0A0604 }));
        return v;
    }

    /** Sharp cover tile: custom image fills it; the game icon floats on its own blurred glow. */
    private View coverTile(int radiusDp) {
        android.widget.FrameLayout f = new android.widget.FrameLayout(this);
        f.setBackground(k.fill(0xFF17120C, radiusDp));
        k.roundClip(f, radiusDp);
        android.widget.ImageView bg = new android.widget.ImageView(this);
        bg.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        android.widget.ImageView fg = new android.widget.ImageView(this);
        if (coverBitmap != null) {
            if (coverIsCustom) {
                bg.setImageBitmap(coverBitmap);
            } else {
                try { bg.setImageBitmap(UiKit.blur(coverBitmap, 96, 128, 70)); } catch (Throwable ignored) { }
                fg.setImageBitmap(coverBitmap);
                fg.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                fg.setPadding(k.dp(10), k.dp(10), k.dp(10), k.dp(10));
            }
        }
        f.addView(bg, UiKit.match());
        f.addView(fg, UiKit.match());
        return f;
    }

    private String lastPlayedText() {
        long last = prefs().getLong(PlayStats.PREF_LAST, 0);
        if (last <= 0) return getString(R.string.re3_never_played);
        CharSequence rel = android.text.format.DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(),
                android.text.format.DateUtils.MINUTE_IN_MILLIS);
        return getString(R.string.re3_last_played, rel);
    }

    private String totalPlayedText() {
        long total = prefs().getLong(PlayStats.PREF_TOTAL, 0);
        if (total <= 0) return "";
        return getString(R.string.re3_total_played, PlayStats.duration(total, getString(R.string.re3_time_hm), getString(R.string.re3_time_m)));
    }

    // ---- Library ------------------------------------------------------------------------
    private void renderLibrary() {
        boolean ok = installed();
        pageTitle(getString(R.string.re3_nav_library), ok ? "1" : "0");
        if (!ok) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            card.setBackground(k.glass(28));
            card.setPadding(k.dp(24), k.dp(32), k.dp(24), k.dp(28));
            android.widget.ImageView ic = new android.widget.ImageView(this);
            ic.setImageDrawable(new Glyph(Glyph.Type.PAD, UiKit.ACCENT_LIGHT));
            card.addView(ic, new LinearLayout.LayoutParams(k.dp(56), k.dp(56)));
            TextView t = k.text(getString(R.string.re3_lib_empty_title), 20, UiKit.TEXT, true);
            t.setGravity(android.view.Gravity.CENTER);
            card.addView(t, k.lp(-2, -2, 0f, 0, 16, 0, 0));
            TextView s = k.text(getString(R.string.re3_lib_empty_text), 14, UiKit.MUTED, false);
            s.setGravity(android.view.Gravity.CENTER);
            s.setLineSpacing(0f, 1.2f);
            card.addView(s, k.lp(-2, -2, 0f, 0, 8, 0, 20));
            importBtn = k.primaryButton(getString(R.string.re3_btn_import_folder));
            importBtn.setEnabled(!busy);
            importBtn.setOnClickListener(v -> pickFolder());
            card.addView(importBtn, k.lp(-1, -2, 0f, 0, 0, 0, 10));
            packBtn = k.glassButton(getString(R.string.re3_btn_import_pack));
            packBtn.setEnabled(!busy);
            packBtn.setOnClickListener(v -> pickPack());
            card.addView(packBtn, k.lp(-1, -2, 0f, 0, 0, 0, 0));
            content.addView(card);
            return;
        }

        // hero: continue playing
        final int heroH = k.dp(210);
        android.widget.FrameLayout hero = new android.widget.FrameLayout(this);
        hero.setBackground(k.glass(30));
        k.roundClip(hero, 30);
        hero.addView(backdrop(640, heroH), UiKit.match());
        View scrim = new View(this);
        scrim.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { 0x00000000, 0xE6000000 }));
        hero.addView(scrim, UiKit.match());
        long last = prefs().getLong(PlayStats.PREF_LAST, 0);
        TextView chip = k.chip(getString(last > 0 ? R.string.re3_chip_continue : R.string.re3_chip_ready_play));
        chip.setBackground(k.fill(0x66000000, 20));
        hero.addView(chip, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP | android.view.Gravity.START) {{ setMargins(k.dp(16), k.dp(16), 0, 0); }});
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.addView(k.text(getString(R.string.re3_app_name), 22, UiKit.TEXT, true));
        TextView lp = k.text(lastPlayedText(), 13, 0xFFC9C9D1, false);
        lp.setPadding(0, k.dp(4), 0, 0);
        info.addView(lp);
        hero.addView(info, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM | android.view.Gravity.START) {{ setMargins(k.dp(18), 0, 0, k.dp(18)); }});
        Button hp = playButton();
        hp.setPadding(k.dp(22), k.dp(13), k.dp(26), k.dp(13));
        hero.addView(hp, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM | android.view.Gravity.END) {{ setMargins(0, 0, k.dp(16), k.dp(16)); }});
        hero.setClickable(true);
        hero.setOnClickListener(v -> go(PAGE_GAME));
        content.addView(hero, new LinearLayout.LayoutParams(-1, heroH));

        content.addView(k.sectionLabel(getString(R.string.re3_section_games)));
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.HORIZONTAL);
        grid.setBaselineAligned(false);

        LinearLayout gameCol = new LinearLayout(this);
        gameCol.setOrientation(LinearLayout.VERTICAL);
        Ratio tile = new Ratio(this, 1.33f);
        tile.addView(coverTile(26), UiKit.match());
        tile.setClickable(true);
        tile.setOnClickListener(v -> go(PAGE_GAME));
        gameCol.addView(tile);
        TextView gt = k.text(getString(R.string.re3_app_name), 15, UiKit.TEXT, true);
        gt.setPadding(k.dp(4), k.dp(10), 0, 0);
        gameCol.addView(gt);
        TextView gs = k.text("64-bit · Direct3D 11", 12, UiKit.MUTED, false);
        gs.setPadding(k.dp(4), k.dp(3), 0, 0);
        gameCol.addView(gs);
        grid.addView(gameCol, k.lp(0, -2, 1f, 0, 0, 7, 0));

        LinearLayout addCol = new LinearLayout(this);
        addCol.setOrientation(LinearLayout.VERTICAL);
        Ratio addTile = new Ratio(this, 1.33f);
        addTile.setBackground(k.glass(26));
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setGravity(android.view.Gravity.CENTER);
        android.widget.ImageView pi = new android.widget.ImageView(this);
        pi.setImageDrawable(new Glyph(Glyph.Type.PLUS, UiKit.ACCENT_LIGHT));
        inner.addView(pi, new LinearLayout.LayoutParams(k.dp(36), k.dp(36)));
        TextView at = k.text(getString(R.string.re3_add_title), 14, UiKit.TEXT, true);
        inner.addView(at, k.lp(-2, -2, 0f, 0, 8, 0, 0));
        TextView as = k.text(getString(R.string.re3_tile_add_sub), 12, UiKit.MUTED, false);
        inner.addView(as, k.lp(-2, -2, 0f, 0, 3, 0, 0));
        addTile.addView(inner, UiKit.match());
        addTile.setClickable(true);
        addTile.setOnClickListener(v -> showAddSheet());
        addCol.addView(addTile);
        grid.addView(addCol, k.lp(0, -2, 1f, 7, 0, 0, 0));
        content.addView(grid);
    }

    // ---- Game page ----------------------------------------------------------------------
    private void renderGame() {
        final int heroH = k.dp(250) + insetT;
        android.widget.FrameLayout hero = new android.widget.FrameLayout(this);
        hero.addView(backdrop(640, heroH), UiKit.match());
        View fade = new View(this);
        fade.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { 0x66000000, 0x00000000, 0xFF000000 }));
        hero.addView(fade, UiKit.match());
        Button back = k.iconButton(Glyph.Type.BACK, getString(R.string.re3_back));
        back.setBackground(k.ripple(k.fill(0x88000000, 40), 40));
        back.setOnClickListener(v -> go(PAGE_LIBRARY));
        hero.addView(back, new android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP | android.view.Gravity.START) {{ setMargins(0, insetT + k.dp(14), 0, 0); }});
        content.addView(hero, new LinearLayout.LayoutParams(-1, heroH));
        ((LinearLayout.LayoutParams) hero.getLayoutParams()).setMargins(-k.dp(20), 0, -k.dp(20), 0);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        Ratio cover = new Ratio(this, 1.33f);
        cover.addView(coverTile(18), UiKit.match());
        head.addView(cover, new LinearLayout.LayoutParams(k.dp(96), -2));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(android.view.Gravity.CENTER_VERTICAL);
        col.addView(k.text(getString(R.string.re3_app_name), 24, UiKit.TEXT, true));
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.addView(k.chip("2020"));
        chips.addView(k.chip("64-bit"), k.lp(-2, -2, 0f, 6, 0, 0, 0));
        chips.addView(k.chip("DX11"), k.lp(-2, -2, 0f, 6, 0, 0, 0));
        col.addView(chips, k.lp(-2, -2, 0f, 0, 10, 0, 0));
        String total = totalPlayedText();
        TextView pl = k.text(lastPlayedText() + (total.isEmpty() ? "" : " · " + total), 12, UiKit.MUTED, false);
        col.addView(pl, k.lp(-2, -2, 0f, 0, 10, 0, 0));
        head.addView(col, k.lp(0, -2, 1f, 14, 0, 0, 0));
        content.addView(head, k.lp(-1, -2, 0f, 0, -52, 0, 16));

        content.addView(playButton(), new LinearLayout.LayoutParams(-1, -2));

        SharedPreferences p = prefs();
        DlcScanner.Report dlc = DlcScanner.scan(gameDir(this));
        int saves = SaveImporter.countSaves(saveDir(this));
        int backups = new SaveBackups(saveDir(this), SaveBackups.defaultBackupDir(saveDir(this))).list().size();

        content.addView(k.sectionLabel(getString(R.string.re3_section_game)));
        LinearLayout g1 = k.group();
        g1.addView(k.row(Glyph.Type.BOX, getString(R.string.re3_row_dlc), getString(R.string.re3_row_dlc_sub, dlc.dlc.size(), dlc.patches), null, true, v -> showDlcSheet(dlc)));
        g1.addView(k.divider());
        g1.addView(k.row(Glyph.Type.DISK, getString(R.string.re3_row_saves), saves == 0 ? getString(R.string.re3_saves_none) : getString(R.string.re3_saves_count, saves), null, true, v -> showSavesSheet()));
        g1.addView(k.divider());
        g1.addView(k.row(Glyph.Type.SHARE, getString(R.string.re3_row_backups), null, String.valueOf(backups), true, v -> { pageBeforeBackups = PAGE_GAME; go(PAGE_BACKUPS); }));
        g1.addView(k.divider());
        g1.addView(k.row(Glyph.Type.LAYERS, getString(R.string.re3_btn_mods), null, null, true, v -> startActivity(new Intent(this, ModsActivity.class))));
        g1.addView(k.divider());
        g1.addView(k.row(Glyph.Type.IMAGE, getString(R.string.re3_row_cover), null, getString(coverIsCustom ? R.string.re3_cover_custom : R.string.re3_cover_from_game), true, v -> showCoverSheet()));
        g1.addView(k.divider());
        g1.addView(k.row(Glyph.Type.HOME, getString(R.string.re3_btn_shortcut), null, null, true, v -> addShortcut()));
        content.addView(g1);

        content.addView(k.sectionLabel(getString(R.string.re3_section_graphics)));
        LinearLayout g2 = k.group();
        String preset = p.getString(PREF_PRESET, defaultPreset());
        int pStr = "balanced".equals(preset) ? R.string.re3_preset_balanced : "high".equals(preset) ? R.string.re3_preset_high : R.string.re3_preset_low;
        g2.addView(k.row(Glyph.Type.TUNE, getString(R.string.re3_row_preset), null, getString(pStr), false, v -> {
            String cur = p.getString(PREF_PRESET, defaultPreset());
            p.edit().putString(PREF_PRESET, "low".equals(cur) ? "balanced" : "balanced".equals(cur) ? "high" : "low").apply();
            render();
        }));
        g2.addView(k.divider());
        String res = p.getString(PREF_RES, defaultRes());
        int rStr = "540".equals(res) ? R.string.re3_res_540p : "900".equals(res) ? R.string.re3_res_900p : "1080".equals(res) ? R.string.re3_res_1080p : "native".equals(res) ? R.string.re3_res_native : R.string.re3_res_720p;
        g2.addView(k.row(Glyph.Type.CHIP, getString(R.string.re3_row_res), null, getString(rStr), false, v -> {
            String cur = p.getString(PREF_RES, defaultRes());
            String next = "720".equals(cur) ? "900" : "900".equals(cur) ? "1080" : "1080".equals(cur) ? "native" : "native".equals(cur) ? "540" : "720";
            p.edit().putString(PREF_RES, next).apply();
            render();
        }));
        g2.addView(k.divider());
        int fps = p.getInt(PREF_FPS, defaultFps());
        g2.addView(k.row(Glyph.Type.BOLT, getString(R.string.re3_row_fps), null, getString(fps == 30 ? R.string.re3_fps_30 : R.string.re3_fps_60), false, v -> {
            p.edit().putInt(PREF_FPS, p.getInt(PREF_FPS, defaultFps()) == 60 ? 30 : 60).apply();
            render();
        }));
        g2.addView(k.divider());
        String touch = p.getString(PREF_TOUCH, "auto");
        int tStr = "on".equals(touch) ? R.string.re3_touch_on : "off".equals(touch) ? R.string.re3_touch_off : R.string.re3_touch_auto;
        g2.addView(k.row(Glyph.Type.PAD, getString(R.string.re3_row_touch), null, getString(tStr), false, v -> {
            String cur = p.getString(PREF_TOUCH, "auto");
            p.edit().putString(PREF_TOUCH, "auto".equals(cur) ? "on" : "on".equals(cur) ? "off" : "auto").apply();
            render();
        }));
        g2.addView(k.divider());
        g2.addView(k.row(Glyph.Type.TUNE, getString(R.string.re3_pad_edit), null, null, true, v -> editShoulders()));
        content.addView(g2);
    }

    // ---- Save backups page --------------------------------------------------------------
    private SaveBackups backups() { return new SaveBackups(saveDir(this), SaveBackups.defaultBackupDir(saveDir(this))); }

    private String fmtBytes(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(Locale.ROOT, "%.0f KB", b / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", b / 1048576.0);
    }

    private void renderBackups() {
        pageTitle(getString(R.string.re3_bk_title), null);
        SaveBackups sb = backups();
        int n = sb.saveCount();

        LinearLayout cur = new LinearLayout(this);
        cur.setOrientation(LinearLayout.VERTICAL);
        cur.setBackground(k.glass(26));
        cur.setPadding(k.dp(20), k.dp(18), k.dp(20), k.dp(18));
        cur.addView(k.text(getString(R.string.re3_bk_current), 12, UiKit.MUTED, true));
        cur.addView(k.text(n == 0 ? getString(R.string.re3_bk_current_none) : getString(R.string.re3_bk_current_sub, n, fmtBytes(sb.saveBytes())),
                n == 0 ? 14 : 18, n == 0 ? UiKit.MUTED : UiKit.TEXT, n != 0), k.lp(-2, -2, 0f, 0, 8, 0, 0));
        if (n > 0) {
            long ts = sb.newestSave();
            cur.addView(k.text(android.text.format.DateUtils.formatDateTime(this, ts,
                    android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_SHOW_TIME | android.text.format.DateUtils.FORMAT_ABBREV_ALL),
                    12, UiKit.MUTED, false), k.lp(-2, -2, 0f, 0, 4, 0, 0));
        }
        Button now = k.primaryButton(getString(R.string.re3_bk_create));
        now.setEnabled(n > 0 && !busy);
        now.setAlpha(now.isEnabled() ? 1f : 0.5f);
        now.setOnClickListener(v -> new Thread(() -> {
            try {
                SaveBackups.Backup bk = sb.create(SaveBackups.Kind.MANUAL);
                ui.post(() -> { status.setText(bk == null ? getString(R.string.re3_bk_nothing) : getString(R.string.re3_bk_created)); render(); });
            } catch (Exception e) {
                ui.post(() -> status.setText(getString(R.string.re3_bk_failed, String.valueOf(e.getMessage()))));
            }
        }, "backup").start());
        cur.addView(now, k.lp(-1, -2, 0f, 0, 16, 0, 0));
        content.addView(cur);

        content.addView(k.sectionLabel(getString(R.string.re3_section_backups)));
        LinearLayout opts = k.group();
        opts.addView(k.switchRow(Glyph.Type.SHARE, getString(R.string.re3_bk_auto), getString(R.string.re3_bk_auto_sub),
                prefs().getBoolean(PREF_AUTOBACKUP, true), (b, on) -> prefs().edit().putBoolean(PREF_AUTOBACKUP, on).apply()));
        content.addView(opts);

        content.addView(k.sectionLabel(getString(R.string.re3_bk_list)));
        List<SaveBackups.Backup> all = sb.list();
        if (all.isEmpty()) {
            TextView e = k.text(getString(R.string.re3_bk_empty), 14, UiKit.MUTED, false);
            e.setLineSpacing(0f, 1.2f);
            e.setPadding(k.dp(6), k.dp(4), k.dp(6), 0);
            content.addView(e);
            return;
        }
        for (SaveBackups.Backup bk : all) content.addView(backupCard(sb, bk), k.lp(-1, -2, 0f, 0, 0, 0, 10));
    }

    private View backupCard(SaveBackups sb, SaveBackups.Backup bk) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(k.glass(22));
        card.setPadding(k.dp(16), k.dp(14), k.dp(10), k.dp(8));
        int kindStr = bk.kind == SaveBackups.Kind.MANUAL ? R.string.re3_bk_kind_manual : bk.kind == SaveBackups.Kind.AUTO ? R.string.re3_bk_kind_auto : R.string.re3_bk_kind_safety;
        LinearLayout top = new LinearLayout(this);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView kind = k.chip(getString(kindStr));
        kind.setTextColor(bk.kind == SaveBackups.Kind.MANUAL ? UiKit.ACCENT_LIGHT : UiKit.MUTED);
        top.addView(kind);
        card.addView(top);
        card.addView(k.text(android.text.format.DateUtils.formatDateTime(this, bk.taken,
                android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_SHOW_TIME | android.text.format.DateUtils.FORMAT_ABBREV_MONTH),
                16, UiKit.TEXT, false), k.lp(-2, -2, 0f, 2, 10, 0, 0));
        card.addView(k.text(getString(R.string.re3_bk_files, bk.files, fmtBytes(bk.bytes)), 12, UiKit.MUTED, false), k.lp(-2, -2, 0f, 2, 4, 0, 4));
        LinearLayout acts = new LinearLayout(this);
        acts.setGravity(android.view.Gravity.END);
        Button del = k.textButton(getString(R.string.re3_bk_delete), UiKit.DANGER);
        del.setOnClickListener(v -> confirm(getString(R.string.re3_bk_delete_q), null, getString(R.string.re3_bk_delete), () -> { sb.delete(bk); render(); }));
        Button res = k.textButton(getString(R.string.re3_bk_restore), UiKit.ACCENT_LIGHT);
        res.setOnClickListener(v -> confirm(getString(R.string.re3_bk_restore_q), getString(R.string.re3_bk_restore_msg), getString(R.string.re3_bk_restore), () -> new Thread(() -> {
            try {
                int n = sb.restore(bk);
                ui.post(() -> { status.setText(getString(R.string.re3_bk_restored, n)); render(); });
            } catch (Exception e) {
                ui.post(() -> status.setText(getString(R.string.re3_bk_failed, String.valueOf(e.getMessage()))));
            }
        }, "restore").start()));
        acts.addView(del);
        acts.addView(res);
        card.addView(acts);
        return card;
    }

    private void confirm(String title, String msg, String yes, Runnable action) {
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title).setNegativeButton(R.string.re3_btn_cancel, null)
                .setPositiveButton(yes, (d, w) -> action.run());
        if (msg != null) b.setMessage(msg);
        b.show();
    }

    // ---- Settings page ------------------------------------------------------------------
    private void renderSettings() {
        pageTitle(getString(R.string.re3_nav_settings), null);
        SharedPreferences p = prefs();
        int mask = p.getInt(PREF_HUD, 0);

        content.addView(k.sectionLabel(getString(R.string.re3_section_hud)));
        LinearLayout hud = k.group();
        hud.addView(k.switchRow(Glyph.Type.BOLT, getString(R.string.re3_hud_master), getString(R.string.re3_hud_master_sub), mask != 0, (b, on) -> {
            p.edit().putInt(PREF_HUD, on ? 15 : 0).apply();
            render();
        }));
        if (mask != 0) {
            int[] bits = { 1, 2, 4, 8 };
            int[] names = { R.string.re3_hud_fps, R.string.re3_hud_cpu, R.string.re3_hud_ram, R.string.re3_hud_batt };
            Glyph.Type[] icons = { Glyph.Type.BOLT, Glyph.Type.CHIP, Glyph.Type.LAYERS, Glyph.Type.DISK };
            for (int i = 0; i < bits.length; i++) {
                final int bit = bits[i];
                hud.addView(k.divider());
                hud.addView(k.switchRow(icons[i], getString(names[i]), null, (mask & bit) != 0, (b, on) -> {
                    int m = p.getInt(PREF_HUD, 0);
                    p.edit().putInt(PREF_HUD, on ? (m | bit) : (m & ~bit)).apply();
                }));
            }
        }
        content.addView(hud);

        content.addView(k.sectionLabel(getString(R.string.re3_section_driver)));
        LinearLayout drv = k.group();
        drv.addView(k.row(Glyph.Type.CHIP, getString(R.string.re3_row_driver), null, driverLabel(p), false, v -> cycleDriver()));
        drv.addView(k.divider());
        drv.addView(k.row(Glyph.Type.PLUS, getString(R.string.re3_btn_import_driver), null, null, true, v -> pickDriver()));
        if (VulkanDriverManager.findSelected(this, p) != null) {
            drv.addView(k.divider());
            drv.addView(k.row(Glyph.Type.DOC, getString(R.string.re3_btn_remove_driver), null, null, false, v -> {
                VulkanDriverManager.CustomDriver cd = VulkanDriverManager.findSelected(this, p);
                if (cd != null) {
                    VulkanDriverManager.remove(this, cd.id);
                    p.edit().putString(VulkanDriverManager.PREF_DRIVER_MODE, "auto").apply();
                    status.setText(R.string.re3_drv_removed);
                    render();
                }
            }));
        }
        content.addView(drv);

        content.addView(k.sectionLabel(getString(R.string.re3_section_maint)));
        LinearLayout mt = k.group();
        if (BuildConfig.LAZY_JIT) {
            File u = userDir(this);
            long bytes = dirSize(jitCacheDir(this)) + dirSize(new File(u, "dxvk_cache")) + dirSize(new File(u, "mesa_cache"))
                    + dirSize(new File(getCacheDir(), "mesa_cache")) + dirSize(new File(u, "app_process64.dxvk-cache")) + dirSize(new File(u, "vk_pipeline.cache"));
            String sz = bytes <= 0L ? getString(R.string.re3_status_jit_cache_empty) : String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
            mt.addView(k.row(Glyph.Type.BOLT, getString(R.string.re3_row_jit), null, sz, false, v -> {
                File uu = userDir(this);
                deleteRecursive(jitCacheDir(this));
                deleteRecursive(new File(uu, "dxvk_cache"));
                deleteRecursive(new File(uu, "mesa_cache"));
                deleteRecursive(new File(getCacheDir(), "mesa_cache"));
                new File(uu, "app_process64.dxvk-cache").delete();
                new File(uu, "vk_pipeline.cache").delete();
                status.setText(R.string.re3_status_jit_cache_cleared);
                render();
            }));
            mt.addView(k.divider());
        }
        mt.addView(k.row(Glyph.Type.DOC, getString(R.string.re3_btn_copy_log), null, null, false, v -> copyRuntimeLog()));
        mt.addView(k.divider());
        mt.addView(k.row(Glyph.Type.SHARE, getString(R.string.re3_btn_export_log), null, null, true, v -> exportRuntimeLog()));
        content.addView(mt);

        content.addView(k.sectionLabel(getString(R.string.re3_section_storage)));
        TextView help = k.text(helpText, 12, UiKit.MUTED, false);
        help.setLineSpacing(0f, 1.25f);
        help.setBackground(k.glass(22));
        help.setPadding(k.dp(16), k.dp(14), k.dp(16), k.dp(14));
        content.addView(help);

        content.addView(k.sectionLabel(getString(R.string.re3_section_about)));
        LinearLayout ab = k.group();
        ab.addView(k.row(Glyph.Type.DOC, getString(R.string.re3_row_version), null, BuildConfig.VERSION_NAME, false, null));
        ab.addView(k.divider());
        ab.addView(k.row(Glyph.Type.LAYERS, getString(R.string.re3_row_whatsnew), null, null, true, v -> {
            TextView t = k.text(getString(R.string.re3_whatsnew_body), 14, UiKit.TEXT, false);
            t.setLineSpacing(0f, 1.3f);
            showSheet(getString(R.string.re3_row_whatsnew), t);
        }));
        content.addView(ab);
        TextView note = k.text(getString(R.string.re3_about_note), 12, UiKit.MUTED, false);
        note.setPadding(k.dp(6), k.dp(14), k.dp(6), 0);
        content.addView(note);
    }

    // ---- Sheets -------------------------------------------------------------------------
    private android.app.Dialog showSheet(String title, View body) {
        final android.app.Dialog d = new android.app.Dialog(this);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable bg = k.fill(UiKit.SHEET, 28);
        bg.setCornerRadii(new float[] { k.dp(28), k.dp(28), k.dp(28), k.dp(28), 0, 0, 0, 0 });
        bg.setStroke(Math.max(1, k.dp(1)), UiKit.STROKE);
        sheet.setBackground(bg);
        sheet.setPadding(k.dp(20), k.dp(10), k.dp(20), k.dp(20) + insetB);
        View handle = new View(this);
        handle.setBackground(k.fill(0x44FFFFFF, 4));
        sheet.addView(handle, k.lp(k.dp(40), k.dp(4), 0f, 0, 0, 0, 14));
        ((LinearLayout.LayoutParams) handle.getLayoutParams()).gravity = android.view.Gravity.CENTER_HORIZONTAL;
        sheet.addView(k.text(title, 20, UiKit.TEXT, true), k.lp(-2, -2, 0f, 4, 0, 0, 14));
        ScrollView sv = new ScrollView(this);
        sv.addView(body);
        sheet.addView(sv, new LinearLayout.LayoutParams(-1, -2));
        d.setContentView(sheet);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            w.setGravity(android.view.Gravity.BOTTOM);
            w.setLayout(Math.min(getResources().getDisplayMetrics().widthPixels, k.dp(640)), ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setDimAmount(0.6f);
        }
        d.show();
        return d;
    }

    private void showAddSheet() {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        LinearLayout g = k.group();
        g.addView(k.row(Glyph.Type.BOX, getString(R.string.re3_btn_import_folder), getString(R.string.re3_add_folder_sub), null, true, v -> { dlg[0].dismiss(); if (!busy) pickFolder(); }));
        g.addView(k.divider());
        g.addView(k.row(Glyph.Type.LAYERS, getString(R.string.re3_btn_import_pack), getString(R.string.re3_add_zip_sub), null, true, v -> { dlg[0].dismiss(); if (!busy) pickPack(); }));
        b.addView(g);
        dlg[0] = showSheet(getString(R.string.re3_add_title), b);
    }

    private void showDlcSheet(DlcScanner.Report r) {
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.re3_dlc_patches, r.patches)).append("\n\n");
        if (r.dlc.isEmpty()) sb.append(getString(R.string.re3_dlc_none));
        else {
            sb.append(getString(R.string.re3_dlc_found, r.dlc.size(), r.dlcBytes / 1e9));
            for (DlcScanner.Item it : r.dlc)
                sb.append("\n  \u2713 ").append(it.file).append("  (").append(String.format(Locale.ROOT, "%.0f MB", it.size / 1048576.0)).append(')');
        }
        sb.append("\n\n").append(getString(R.string.re3_dlc_note));
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        TextView t = k.text(sb.toString(), 14, UiKit.TEXT, false);
        t.setLineSpacing(0f, 1.25f);
        b.addView(t, k.lp(-1, -2, 0f, 0, 0, 0, 16));
        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        Button files = k.primaryButton(getString(R.string.re3_dlc_add_files));
        files.setOnClickListener(v -> { dlg[0].dismiss(); if (!busy) pickDlc(PICK_DLC_FILES); });
        Button dir = k.glassButton(getString(R.string.re3_dlc_add_folder));
        dir.setOnClickListener(v -> { dlg[0].dismiss(); if (!busy) pickDlc(PICK_DLC_DIR); });
        b.addView(files, k.lp(-1, -2, 0f, 0, 0, 0, 10));
        b.addView(dir, k.lp(-1, -2, 0f, 0, 0, 0, 0));
        dlg[0] = showSheet(getString(R.string.re3_row_dlc), b);
    }

    private void pickDlc(int req) {
        Intent i;
        if (req == PICK_DLC_FILES) {
            i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        } else {
            i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        }
        startActivityForResult(i, req);
    }

    private void runDlcAdd(java.util.concurrent.Callable<DlcInstaller.Result> job) {
        if (busy) return;
        busy = true;
        status.setText(R.string.re3_dlc_adding);
        new Thread(() -> {
            String msg;
            try {
                DlcInstaller.Result r = job.call();
                StringBuilder sb = new StringBuilder();
                if (!r.added.isEmpty()) sb.append(getString(R.string.re3_dlc_added, r.added.size(), r.bytes / 1e9)).append('\n');
                if (!r.skipped.isEmpty()) sb.append(getString(R.string.re3_dlc_skipped, r.skipped.size())).append('\n');
                for (String f : r.failed) sb.append("\u26A0 ").append(f).append('\n');
                if (sb.length() == 0) sb.append(getString(R.string.re3_dlc_nothing));
                msg = sb.toString().trim();
            } catch (Exception e) {
                msg = getString(R.string.re3_dlc_add_failed, String.valueOf(e.getMessage()));
            }
            final String text = msg;
            ui.post(() -> { busy = false; status.setText(text); render(); });
        }, "dlc-add").start();
    }

    // ---- bundled saves --------------------------------------------------------------------
    private String bundleMessage(SaveBundle.Report r) {
        if (!r.ok) return getString(R.string.re3_bundle_failed, r.error);
        return getString(R.string.re3_bundle_installed, r.verified, r.installed,
                getString("device".equals(r.idSource) ? R.string.re3_bundle_id_device : R.string.re3_bundle_id_bundle));
    }

    /** Installs the saves shipped inside the APK once (per bundle version); a safety backup is taken first. */
    private void maybeInstallBundledSaves() {
        if (bundleChecked || busy) return;
        bundleChecked = true;
        if (!SaveBundle.available(this) || prefs().getInt(SaveBundle.PREF_VER, 0) >= SaveBundle.VERSION) return;
        final File sd = saveDir(this);
        new Thread(() -> {
            SaveBundle.Report r = SaveBundle.installIfNeeded(this, prefs(), sd);
            if (r == null) return;
            ui.post(() -> { status.setText(bundleMessage(r)); render(); });
        }, "save-bundle").start();
    }

    private void reinstallBundledSaves() {
        if (busy) return;
        busy = true;
        status.setText(R.string.re3_save_importing);
        final File sd = saveDir(this);
        new Thread(() -> {
            SaveBundle.Report r = SaveBundle.install(this, sd);
            if (r.ok) prefs().edit().putInt(SaveBundle.PREF_VER, SaveBundle.VERSION).apply();
            ui.post(() -> { busy = false; status.setText(bundleMessage(r)); render(); });
        }, "save-bundle").start();
    }

    private void showSteamIdDialog() {
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setHint(R.string.re3_steamid_hint);
        et.setText(prefs().getString(PREF_STEAMID, ""));
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.re3_steamid_title)
                .setMessage(R.string.re3_steamid_msg)
                .setView(et)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String txt = et.getText().toString().trim();
                    if (txt.isEmpty()) {
                        prefs().edit().remove(PREF_STEAMID).apply();
                        status.setText(R.string.re3_steamid_cleared);
                        return;
                    }
                    String id = SaveCore.toSteamId64(txt);
                    if (id == null) { status.setText(R.string.re3_steamid_invalid); return; }
                    prefs().edit().putString(PREF_STEAMID, id).apply();
                    status.setText(getString(R.string.re3_steamid_set, id));
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showSavesSheet() {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        String sid = prefs().getString(PREF_STEAMID, "");
        TextView t = k.text(getString(R.string.re3_saves_help) + "\n\n" + (sid.isEmpty() ? getString(R.string.re3_saves_no_id) : getString(R.string.re3_saves_id, sid)), 14, UiKit.MUTED, false);
        t.setLineSpacing(0f, 1.25f);
        b.addView(t, k.lp(-1, -2, 0f, 0, 0, 0, 16));
        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        Button f = k.primaryButton(getString(R.string.re3_btn_save_folder));
        f.setOnClickListener(v -> { dlg[0].dismiss(); if (!busy) pickSave(PICK_SAVE_FOLDER); });
        Button z = k.glassButton(getString(R.string.re3_btn_save_zip));
        z.setOnClickListener(v -> { dlg[0].dismiss(); if (!busy) pickSave(PICK_SAVE_ZIP); });
        b.addView(f, k.lp(-1, -2, 0f, 0, 0, 0, 10));
        b.addView(z, k.lp(-1, -2, 0f, 0, 0, 0, 10));
        if (SaveBundle.available(this)) {
            Button bundle = k.glassButton(getString(R.string.re3_btn_save_bundle));
            bundle.setOnClickListener(v -> { dlg[0].dismiss(); reinstallBundledSaves(); });
            b.addView(bundle, k.lp(-1, -2, 0f, 0, 0, 0, 10));
        }
        Button sidBtn = k.glassButton(getString(R.string.re3_btn_steamid));
        sidBtn.setOnClickListener(v -> { dlg[0].dismiss(); showSteamIdDialog(); });
        b.addView(sidBtn, k.lp(-1, -2, 0f, 0, 0, 0, 14));
        final TextView health = k.text(getString(R.string.re3_saves_checking), 13, UiKit.MUTED, false);
        health.setLineSpacing(0f, 1.2f);
        b.addView(health, k.lp(-1, -2, 0f, 0, 0, 0, 0));
        final File sd = saveDir(this);
        new Thread(() -> {
            SaveBundle.Health h = SaveBundle.health(sd);
            StringBuilder sb = new StringBuilder();
            if (h.total == 0) sb.append(getString(R.string.re3_saves_none));
            else {
                sb.append(h.valid == h.total ? "\u2713 " : "\u26A0 ").append(getString(R.string.re3_saves_health, h.valid, h.total));
                for (String n : h.invalid) sb.append("\n  \u2717 ").append(n);
                if (h.mixedAccounts) sb.append("\n\u26A0 ").append(getString(R.string.re3_saves_mixed));
            }
            ui.post(() -> health.setText(sb.toString()));
        }, "save-health").start();
        dlg[0] = showSheet(getString(R.string.re3_row_saves), b);
    }

    private void showCoverSheet() {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        Button c = k.primaryButton(getString(R.string.re3_cover_choose));
        c.setOnClickListener(v -> {
            dlg[0].dismiss();
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, PICK_COVER);
        });
        b.addView(c, k.lp(-1, -2, 0f, 0, 0, 0, 10));
        if (customCoverFile().isFile()) {
            Button r = k.glassButton(getString(R.string.re3_cover_reset));
            r.setOnClickListener(v -> { dlg[0].dismiss(); customCoverFile().delete(); loadCover(); });
            b.addView(r, k.lp(-1, -2, 0f, 0, 0, 0, 0));
        }
        dlg[0] = showSheet(getString(R.string.re3_row_cover), b);
    }

    // ---- cover art (custom image, else the icon inside the player's own re3.exe) ----------
    private File coverFile() { return new File(userDir(this), "game_cover.png"); }
    private File customCoverFile() { return new File(userDir(this), "custom_cover.jpg"); }

    private void loadCover() {
        final File dir = gameDir(this);
        final File custom = customCoverFile();
        if (custom.isFile()) { showCover(android.graphics.BitmapFactory.decodeFile(custom.getPath()), true); return; }
        final File png = coverFile();
        File exe = findExe(dir);
        if (exe == null) { showCover(null, false); return; }
        if (png.isFile() && png.lastModified() >= exe.lastModified()) { showCover(android.graphics.BitmapFactory.decodeFile(png.getPath()), false); return; }
        final File exeF = exe;
        new Thread(() -> {
            android.graphics.Bitmap bm = null;
            PeIcon.Image im = PeIcon.extract(exeF);
            if (im != null) {
                if (im.png != null) bm = android.graphics.BitmapFactory.decodeByteArray(im.png, 0, im.png.length);
                else if (im.argb != null) bm = android.graphics.Bitmap.createBitmap(im.argb, im.w, im.h, android.graphics.Bitmap.Config.ARGB_8888);
            }
            if (bm != null) {
                try (java.io.FileOutputStream fo = new java.io.FileOutputStream(png)) { bm.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fo); }
                catch (Exception ignored) { }
            }
            final android.graphics.Bitmap out = bm;
            ui.post(() -> showCover(out, false));
        }, "cover").start();
    }

    private static File findExe(File dir) {
        File[] l = dir == null ? null : dir.listFiles();
        if (l != null) for (File f : l) if (f.isFile() && f.getName().equalsIgnoreCase(GameImporter.MAIN_EXE)) return f;
        return null;
    }

    private void showCover(android.graphics.Bitmap bm, boolean custom) {
        coverBitmap = bm;
        coverIsCustom = custom && bm != null;
        ambientBitmap = null;
        render();
    }

    private void saveCustomCover(Uri uri) {
        new Thread(() -> {
            try {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { android.graphics.BitmapFactory.decodeStream(in, null, o); }
                int sample = 1;
                while (o.outWidth / sample > 1400 || o.outHeight / sample > 1400) sample *= 2;
                o = new android.graphics.BitmapFactory.Options();
                o.inSampleSize = sample;
                android.graphics.Bitmap bm;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { bm = android.graphics.BitmapFactory.decodeStream(in, null, o); }
                if (bm == null) throw new java.io.IOException("not an image");
                try (java.io.FileOutputStream fo = new java.io.FileOutputStream(customCoverFile())) { bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, fo); }
                ui.post(() -> { status.setText(R.string.re3_cover_saved); showCover(bm, true); });
            } catch (Exception e) {
                ui.post(() -> status.setText(getString(R.string.re3_cover_failed, String.valueOf(e.getMessage()))));
            }
        }, "cover-pick").start();
    }

    private void addShortcut() {
        try {
            android.content.pm.ShortcutManager sm = getSystemService(android.content.pm.ShortcutManager.class);
            if (sm == null || !sm.isRequestPinShortcutSupported()) { status.setText(R.string.re3_shortcut_unsupported); return; }
            Intent launch = new Intent(this, Launcher.class).setAction(Intent.ACTION_MAIN).putExtra("autostart", true);
            android.graphics.drawable.Icon icon = coverBitmap != null
                    ? android.graphics.drawable.Icon.createWithBitmap(coverBitmap)
                    : android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher);
            android.content.pm.ShortcutInfo info = new android.content.pm.ShortcutInfo.Builder(this, "play_re3")
                    .setShortLabel(getString(R.string.re3_shortcut_label)).setIcon(icon).setIntent(launch).build();
            sm.requestPinShortcut(info, null);
        } catch (Exception e) {
            status.setText(getString(R.string.re3_shortcut_failed, String.valueOf(e.getMessage())));
        }
    }

    // ---- play session bookkeeping + automatic save backup --------------------------------
    private boolean isGameRunning() {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            List<android.app.ActivityManager.RunningAppProcessInfo> l = am.getRunningAppProcesses();
            if (l != null) for (android.app.ActivityManager.RunningAppProcessInfo i : l) if (i.processName != null && i.processName.endsWith(":game")) return true;
        } catch (Exception ignored) { }
        return false;
    }

    private void collectSession() {
        if (isGameRunning()) return;
        long len = PlayStats.collect(userDir(this), prefs());
        if (len <= 0) return;
        if (prefs().getBoolean(PREF_AUTOBACKUP, true)) {
            new Thread(() -> {
                try {
                    SaveBackups sb = backups();
                    long newest = sb.newestSave(), lastBackup = 0;
                    for (SaveBackups.Backup bk : sb.list()) if (bk.kind != SaveBackups.Kind.SAFETY) lastBackup = Math.max(lastBackup, bk.taken);
                    if (newest > lastBackup) { sb.create(SaveBackups.Kind.AUTO); sb.prune(SaveBackups.Kind.AUTO, 5); }
                } catch (Exception ignored) { }
                ui.post(this::render);
            }, "auto-backup").start();
        } else render();
    }

    @Override protected void onResume() {
        super.onResume();
        collectSession();
        if (content != null && importer == null) refresh();
        if (content != null) maybeInstallBundledSaves();
    }

    private void refresh() {
        File target = bestImportDir(this);
        String targetKind = getString(isSdCard(this, target) ? R.string.re3_status_source_sdcard : R.string.re3_status_source_internal);
        File obb = getObbDir();
        helpText = (getString(R.string.re3_help_text,
                targetKind,
                GameImporter.freeBytes(target) / 1e9,
                target.getAbsolutePath(),
                obb != null ? obb.getAbsolutePath() : "Android/obb/app.re3.recomp",
                saveDir(this).getAbsolutePath(),
                userDir(this).getAbsolutePath()));

        File found = gameDir(this);
        boolean ok = GameImporter.installed(found);
        List<File> packSearch = new ArrayList<>(allObbDirs(this));
        packSearch.add(GameImporter.HUB_FALLBACK);
        File pack = ok ? null : GameImporter.findPack(packSearch);
        if (pack != null && importer == null) { unpack(pack, pack::delete); return; }
        loadCover();
        if (ok) {
            String src;
            if (isSdCard(this, found)) src = getString(R.string.re3_status_source_sdcard);
            else if (obb != null && found.getAbsolutePath().startsWith(obb.getAbsolutePath())) src = getString(R.string.re3_status_source_hub);
            else src = getString(R.string.re3_status_source_internal);
            status.setText(getString(R.string.re3_status_data_found, src, found.getAbsolutePath()));
        } else {
            status.setText(R.string.re3_status_no_data);
        }
    }

    private void setBusy(boolean b) {
        busy = b;
        setStatusSticky(b);
        cancelBtn.setVisibility(b ? View.VISIBLE : View.GONE);
        bar.setVisibility(b ? View.VISIBLE : View.GONE);
        if (b) statusPanel.setVisibility(View.VISIBLE);
        render();
    }

    private void unpack(File pack, Runnable afterwards) {
        setBusy(true);
        File dest = bestImportDir(this);
        importer = new GameImporter(this, dest, (file, done, total, bps) -> ui.post(() -> {
            bar.setProgress(total > 0 ? (int) (done * 1000 / total) : 0);
            String rate = bps > 0 ? String.format(Locale.ROOT, " (%.0f MB/s)", bps / 1e6) : "";
            status.setText(getString(R.string.re3_progress_extracting, file, done / 1e9, total / 1e9, rate));
        }));
        final GameImporter imp = importer;
        final android.os.ParcelFileDescriptor pfd = packFd;
        new Thread(() -> {
            /* ZIP / 7z / RAR: the format is detected from the file's magic bytes inside GameImporter. */
            GameImporter.Result r = imp.extractArchive(pack, pfd, afterwards);
            final GameImporter.Result res = r;
            ui.post(() -> {
                importer = null;
                if (packFd != null) { try { packFd.close(); } catch (Exception ignored) { } packFd = null; }
                setBusy(false);
                refresh();
                boolean ok = GameImporter.installed(gameDir(this));
                status.setText(ok ? getString(R.string.re3_status_ready_to_play, res.message) : res.message);
            });
        }, "unpack").start();
    }

    private void editShoulders() {
        android.app.Dialog dialog = new android.app.Dialog(this,
                android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen);
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xff0c0d10);
        android.widget.FrameLayout preview = new android.widget.FrameLayout(this);
        root.addView(preview, new LinearLayout.LayoutParams(-1, 0, 1));
        PadView pad = new PadView(this, "on", PadView.loadPositions(prefs), true);
        pad.setBackgroundColor(0xff20242a);
        preview.addView(pad, new android.widget.FrameLayout.LayoutParams(-1, -1, android.view.Gravity.CENTER));
        // Fit the full game aspect ratio above the controls without stretching the hit areas.
        preview.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (root.getHeight() == 0) return;
            int width = Math.round(root.getWidth() * (float)v.getHeight() / root.getHeight());
            if (width > 0 && pad.getLayoutParams().width != width) {
                ViewGroup.LayoutParams params = pad.getLayoutParams();
                params.width = width;
                pad.setLayoutParams(params);
            }
        });
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(4), dp(12), dp(4));
        TextView hint = new TextView(this);
        hint.setText(R.string.re3_pad_hint);
        hint.setTextColor(0xff79e5ce);
        bar.addView(hint, new LinearLayout.LayoutParams(0, -2, 1));
        Button smaller = new Button(this), larger = new Button(this);
        smaller.setText(R.string.re3_pad_minus);
        larger.setText(R.string.re3_pad_plus);
        smaller.setContentDescription(getString(R.string.re3_pad_smaller));
        larger.setContentDescription(getString(R.string.re3_pad_larger));
        TextView size = new TextView(this);
        size.setGravity(android.view.Gravity.CENTER);
        size.setTextColor(0xffffffff);
        bar.addView(smaller, dp(52), dp(52));
        bar.addView(size, dp(82), -2);
        bar.addView(larger, dp(52), dp(52));
        pad.onSelectionChanged(() -> {
            size.setText(getString(R.string.re3_pad_size, pad.selectionLabel(), pad.sizePercent()));
            smaller.setEnabled(pad.sizePercent() > ShoulderLayout.MIN);
            larger.setEnabled(pad.sizePercent() < ShoulderLayout.MAX);
            hint.setText(R.string.re3_pad_hint);
        });
        smaller.setOnClickListener(v -> { if (!pad.resize(-10)) hint.setText(R.string.re3_pad_blocked); });
        larger.setOnClickListener(v -> { if (!pad.resize(10)) hint.setText(R.string.re3_pad_blocked); });
        Button reset = new Button(this), cancel = new Button(this), save = new Button(this);
        reset.setText(R.string.re3_pad_reset);
        cancel.setText(R.string.re3_btn_cancel);
        save.setText(R.string.re3_pad_save);
        reset.setOnClickListener(v -> pad.resetPositions());
        cancel.setOnClickListener(v -> dialog.dismiss());
        save.setOnClickListener(v -> { pad.savePositions(prefs); dialog.dismiss(); });
        bar.addView(reset);
        bar.addView(cancel);
        bar.addView(save);
        root.addView(bar);
        dialog.setContentView(root);
        dialog.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        dialog.setOnDismissListener(d -> setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED));
        dialog.show();
    }

    private void startGame() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        Intent i = new Intent(this, Re2Activity.class);
        i.putExtra("game_dir", gameDir(this).getAbsolutePath());
        i.putExtra("user_dir", userDir(this).getAbsolutePath());
        i.putExtra("save_dir", saveDir(this).getAbsolutePath());
        i.putExtra("steam_id", p.getString(PREF_STEAMID, ""));
        i.putExtra("res_mode", p.getString(PREF_RES, defaultRes()));
        i.putExtra("gfx_preset", p.getString(PREF_PRESET, defaultPreset()));
        i.putExtra("fps_cap", p.getInt(PREF_FPS, defaultFps()));
        i.putExtra(PadView.POSITION_KEY, PadView.loadPositions(p));
        i.putExtra("touch_mode", p.getString(PREF_TOUCH, "auto"));
        i.putExtra("hud_mask", p.getInt(PREF_HUD, 0));
        VulkanDriverManager.CustomDriver cd = VulkanDriverManager.findSelected(this, p);
        if (cd != null) {
            i.putExtra("vk_driver", "custom");
            i.putExtra("vk_dir", cd.dirPath);
            i.putExtra("vk_lib", cd.libName);
            i.putExtra("vk_name", cd.name);
        } else {
            i.putExtra("vk_driver", p.getString(VulkanDriverManager.PREF_DRIVER_MODE, "auto"));
        }
        startActivity(i);
    }

    private void pickPack() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        /* No MIME filter: providers report .7z / .rar with many different (or generic) types. The archive
         * format is verified from its content, so any file can safely be offered here. */
        i.setType("*/*");
        startActivityForResult(i, PICK_PACK);
    }

    private void pickDriver() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, PICK_DRIVER);
    }

    private void pickSave(int req) {
        Intent i;
        if (req == PICK_SAVE_ZIP) {
            i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] { "application/zip", "application/x-zip-compressed", "application/octet-stream" });
        } else {
            i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        }
        startActivityForResult(i, req);
    }

    private void pickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        startActivityForResult(i, PICK_FOLDER);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == EXPORT_LOG && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            new Thread(() -> {
                try {
                    byte[] payload = buildExportLog().getBytes(StandardCharsets.UTF_8);
                    try (java.io.OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
                        if (os == null) throw new java.io.IOException("openOutputStream returned null");
                        os.write(payload);
                        os.flush();
                    }
                    int kb = Math.max(1, (payload.length + 1023) / 1024);
                    ui.post(() -> status.setText(getString(R.string.re3_status_log_exported, kb)));
                } catch (Exception e) {
                    ui.post(() -> status.setText(getString(R.string.re3_status_log_export_failed, String.valueOf(e.getMessage()))));
                }
            }, "log-export").start();
            return;
        }
        if ((req == PICK_SAVE_FOLDER || req == PICK_SAVE_ZIP) && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            status.setText(R.string.re3_save_importing);
            new Thread(() -> {
                SaveImporter si = new SaveImporter(this, saveDir(this));
                SaveImporter.Result r = req == PICK_SAVE_ZIP ? si.importZip(uri) : si.importTree(uri);
                if (r.ok && r.steamId64 != null)
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_STEAMID, r.steamId64).apply();
                ui.post(() -> { status.setText(r.message); render(); });
            }, "save-import").start();
            return;
        }
        if (req == PICK_DLC_FILES && res == RESULT_OK && data != null) {
            final List<Uri> uris = new ArrayList<>();
            android.content.ClipData cd = data.getClipData();
            if (cd != null) for (int i = 0; i < cd.getItemCount(); i++) uris.add(cd.getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            if (!uris.isEmpty()) { final File gd = gameDir(this); runDlcAdd(() -> DlcInstaller.addFiles(this, gd, uris)); }
            return;
        }
        if (req == PICK_DLC_DIR && res == RESULT_OK && data != null && data.getData() != null) {
            final Uri tree = data.getData();
            final File gd = gameDir(this);
            runDlcAdd(() -> DlcInstaller.addTree(this, gd, tree));
            return;
        }
        if (req == PICK_COVER && res == RESULT_OK && data != null && data.getData() != null) {
            saveCustomCover(data.getData());
            return;
        }
        if (req == PICK_DRIVER && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            new Thread(() -> {
                try {
                    VulkanDriverManager.CustomDriver drv = VulkanDriverManager.importUri(this, uri);
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putString(VulkanDriverManager.PREF_DRIVER_MODE, "custom:" + drv.id).apply();
                    ui.post(() -> {
                        updateSettingButtons();
                        status.setText(getString(R.string.re3_drv_imported, drv.name));
                    });
                } catch (Exception e) {
                    ui.post(() -> status.setText(getString(R.string.re3_drv_import_failed, String.valueOf(e.getMessage()))));
                }
            }, "drv-import").start();
            return;
        }
        if (req == PICK_PACK && res == RESULT_OK && data != null && data.getData() != null) {
            Uri doc = data.getData();
            try {
                packFd = getContentResolver().openFileDescriptor(doc, "r");
                if (packFd == null) { status.setText(R.string.re3_status_pack_unreadable); return; }
                unpack(null, () -> {
                    try { android.provider.DocumentsContract.deleteDocument(getContentResolver(), doc); } catch (Exception ignored) { }
                });
            } catch (Exception e) {
                status.setText(getString(R.string.re3_status_pack_unreadable_err, String.valueOf(e.getMessage())));
            }
            return;
        }
        if (req != PICK_FOLDER || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri tree = data.getData();
        setBusy(true);
        File dest = bestImportDir(this);
        importer = new GameImporter(this, dest, (file, done, total, bps) -> ui.post(() -> {
            bar.setProgress(total > 0 ? (int) (done * 1000 / total) : 0);
            String rate = bps > 0 ? String.format(Locale.ROOT, " (%.0f MB/s)", bps / 1e6) : "";
            status.setText(getString(R.string.re3_progress_copying, file, done / 1e9, total / 1e9, rate));
        }));
        new Thread(() -> {
            GameImporter.Result r = importer.importTree(tree);
            ui.post(() -> {
                importer = null;
                setBusy(false);
                refresh();
                if (!r.ok || !GameImporter.installed(gameDir(this))) status.setText(r.message);
                else status.setText(getString(R.string.re3_status_ready_to_play, r.message));
            });
        }, "import").start();
    }
}
