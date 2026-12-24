package ch.plum.re2recomp;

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
 * Start screen for Resident Evil 2 Android: locates or imports PC game data
 * (including removable SD cards via getExternalFilesDirs), manages Vulkan drivers
 * (Auto / Bundled Turnip / System / Custom .zip/.so), saves, presets, and launches the game.
 */
public class Launcher extends Activity {
    private static final int PICK_DRIVER = 3, EXPORT_LOG = 4, PICK_PACK = 70;
    static final String PREFS = "re2recomp";
    static final String PREF_RES = "res_mode";     // 540 | 720 | 900 | native
    static final String PREF_PRESET = "gfx_preset"; // low | balanced | high
    static final String PREF_FPS = "fps_cap";      // 30 | 60
    static final String PREF_FRAMEGEN = "framegen"; // 0 = off, 2..4 = multiplier
    static final String PREF_TOUCH = "touch_mode"; // auto | on | off
    static final String PREF_PERF = "perf_mode";   // boolean

    private TextView status, helpView;
    private ProgressBar bar;
    private TextView play, cancelBtn;
    private static final int REQ_LOSSLESS = 7411;
    private android.widget.Button lsfgButton;

    private void choiceRow(LinearLayout parent, String key, String title, String... names) {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        android.widget.Button b = new android.widget.Button(this);
        b.setAllCaps(false);
        b.setText(title + ": " + names[p.getInt(key, 0) % names.length]);
        b.setOnClickListener(v -> {
            int next = (p.getInt(key, 0) + 1) % names.length;
            p.edit().putInt(key, next).apply();
            b.setText(title + ": " + names[next]);
        });
        parent.addView(b);
    }

    /** Menyalin Lossless.dll milik pengguna; hanya diterima jika berupa file PE (diawali "MZ"). */
    private void importLossless(android.net.Uri uri) {
        java.io.File tmp = new java.io.File(getFilesDir(), "Lossless.tmp");
        boolean ok = false;
        try (java.io.InputStream in = getContentResolver().openInputStream(uri);
             java.io.OutputStream out = new java.io.FileOutputStream(tmp)) {
            byte[] buf = new byte[65536];
            int n;
            boolean first = true;
            while ((n = in.read(buf)) > 0) {
                if (first) ok = n > 1 && buf[0] == 'M' && buf[1] == 'Z';
                first = false;
                out.write(buf, 0, n);
            }
        } catch (Exception e) {
            ok = false;
        }
        ok = ok && tmp.renameTo(new java.io.File(getFilesDir(), "Lossless.dll"));
        if (!ok) tmp.delete();
        else if (lsfgButton != null) lsfgButton.setText("Lossless.dll: sudah diimpor");
        android.widget.Toast.makeText(this, ok ? "Lossless.dll tersimpan" : "Bukan file DLL yang valid",
                android.widget.Toast.LENGTH_LONG).show();
    }

    /** Gamepad: ketuk untuk memutar 0..30%. */
    private void deadzoneRow(LinearLayout parent, String key, int title) {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        final android.widget.Button b = new android.widget.Button(this);
        b.setAllCaps(false);
        b.setText(getString(title, p.getInt(key, 0)));
        b.setOnClickListener(v -> {
            int next = (p.getInt(key, 0) + 5) % 35;
            p.edit().putInt(key, next).apply();
            b.setText(getString(title, next));
        });
        parent.addView(b);
    }

    private TextView presetBtn, resBtn, fpsBtn, fgBtn, touchBtn, drvBtn, importDrvBtn, removeDrvBtn, clearJitBtn, copyLogBtn, exportLogBtn;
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
                    out.add(new File(f, "game"));
                }
            }
        }
        if (out.isEmpty()) {
            File def = a.getExternalFilesDir(null);
            if (def != null) out.add(new File(def, "game"));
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
                    out.add(f);
                }
            }
        }
        return out;
    }

    /** Preferred import destination: mounted volume with the most free space (prefers SD card for 23.5 GB PAK). */
    private static final String[] GAMES = { "re2", "re3", "re7", "re4" };

    private static Class<?> activityFor(String game) {
        if (game.equals("re7")) return Re7Activity.class;
        return game.equals("re3") ? Re3Activity.class : Re2Activity.class;
    }

    static String selected(android.content.Context c) {
        return c.getSharedPreferences(PREFS, MODE_PRIVATE).getString("selected_game", "re2");
    }

    static File bestImportDir(Activity a) {
        File base = baseImportDir(a);
        return selected(a).equals("re2") ? base : GameSlots.folder(a, selected(a));
    }

    static File baseImportDir(Activity a) {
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
        return selected(a).equals("re2") ? re2Dir(a) : GameSlots.folder(a, selected(a));
    }

    static File re2Dir(Activity a) {
        for (File d : allImportDirs(a)) {
            if (GameImporter.installed(d)) return d;
        }
        for (File o : allObbDirs(a)) {
            if (GameImporter.installed(o)) return o;
        }
        return baseImportDir(a);
    }

    /** Accessible save directory in Android/media/<pkg>/saves with .nomedia (falls back to userDir/steam_saves). */
    @SuppressWarnings("deprecation")
    static File saveDir(Activity a) { return GameSlots.saves(a, selected(a)); }

    static File userDir(Activity a) { return GameSlots.user(a, selected(a)); }
    static File re2User(Activity a) { return new File(a.getExternalFilesDir(null), "user"); }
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
        if ("turnip".equals(mode)) return getString(R.string.drv_turnip);
        if ("system".equals(mode)) return getString(R.string.drv_system);
        VulkanDriverManager.CustomDriver cd = VulkanDriverManager.findSelected(this, p);
        if (cd != null) return getString(R.string.drv_custom, cd.name);
        return getString(R.string.drv_auto);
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


    /** A tappable row of the settings cards; the text is set by updateSettingButtons() and friends. */
    private TextView settingRow(LinearLayout into, Runnable onClick) {
        TextView t = Orion.dimmable(this, "", 14, Orion.INK, false);
        t.setPadding(dp(14), dp(12), dp(14), dp(12));
        Orion.press(t, 0, 0, 14);
        t.setOnClickListener(v -> { if (t.isEnabled()) onClick.run(); });
        into.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }

    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    private String fpsLabel(int fps) {
        if (fps == 30) return getString(R.string.fps_30);
        if (fps == 90) return getString(R.string.fps_90);
        if (fps == 120) return getString(R.string.fps_120);
        if (fps <= 0) return getString(R.string.fps_unlimited);
        return getString(R.string.fps_60);
    }

    private Orion.Row perfRow;
    private TextView[] categories;
    private static int category;

    private TextView headerTab(String label, boolean active, Runnable action) {
        TextView t = Orion.text(this, label, active ? 17 : 15, active ? Color.WHITE : 0x99FFFFFF, active);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        if (action != null) {
            Orion.press(t, 0, 0, 18);
            t.setOnClickListener(v -> action.run());
        }
        return t;
    }

    /** Shoulders switch the category, B goes back to the library. */
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        int k = e.getKeyCode();
        boolean press = e.getAction() == android.view.KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0;
        if (k == android.view.KeyEvent.KEYCODE_BUTTON_L1 || k == android.view.KeyEvent.KEYCODE_BUTTON_R1) {
            if (press && categories != null) {
                int n = categories.length;
                TextView next = categories[(category + (k == android.view.KeyEvent.KEYCODE_BUTTON_R1 ? 1 : n - 1)) % n];
                next.callOnClick();
                next.requestFocus();
            }
            return true;
        }
        if (k == android.view.KeyEvent.KEYCODE_BUTTON_B) { if (press) finish(); return true; }
        return super.dispatchKeyEvent(e);
    }

    /** The game runs in its own process and writes settings there: reload the file when it changed. */
    @SuppressWarnings("deprecation")
    @Override public SharedPreferences getSharedPreferences(String name, int mode) {
        return super.getSharedPreferences(name, mode | MODE_MULTI_PROCESS);
    }

    private void updateSettingButtons() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (perfRow != null) perfRow.set(p.getBoolean(PREF_PERF, !isLowRamDevice()) ? "On" : "Off");

        String preset = p.getString(PREF_PRESET, defaultPreset());
        int pStr = R.string.preset_low;
        if ("balanced".equals(preset)) pStr = R.string.preset_balanced;
        else if ("high".equals(preset)) pStr = R.string.preset_high;
        presetBtn.setText(getString(R.string.setting_preset, getString(pStr)));

        String res = p.getString(PREF_RES, defaultRes());
        int resStr = R.string.res_720p;
        if ("540".equals(res)) resStr = R.string.res_540p;
        else if ("900".equals(res)) resStr = R.string.res_900p;
        else if ("1080".equals(res)) resStr = R.string.res_1080p;
        else if ("native".equals(res)) resStr = R.string.res_native;
        resBtn.setText(getString(R.string.setting_res, getString(resStr)));

        int fps = p.getInt(PREF_FPS, defaultFps());
        fpsBtn.setText(getString(R.string.setting_fps, fpsLabel(fps)));
        int fg = p.getInt(PREF_FRAMEGEN, 0);
        fgBtn.setText("Frame generation: " + (fg < 2 ? "Off" : fg + "x"));

        String touch = p.getString(PREF_TOUCH, "auto");
        int tStr = R.string.touch_auto;
        if ("on".equals(touch)) tStr = R.string.touch_on;
        else if ("off".equals(touch)) tStr = R.string.touch_off;
        touchBtn.setText(getString(R.string.setting_touch, getString(tStr)));

        drvBtn.setText(getString(R.string.setting_driver, driverLabel(p)));
        VulkanDriverManager.CustomDriver selCustom = VulkanDriverManager.findSelected(this, p);
        removeDrvBtn.setVisibility(selCustom != null ? View.VISIBLE : View.GONE);
    }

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

    private void updateJitCacheButton() {
        if (clearJitBtn == null) return;
        File u = userDir(this);
        long bytes = dirSize(jitCacheDir(this))
                + dirSize(new File(u, "dxvk_cache"))
                + dirSize(new File(u, "mesa_cache"))
                + dirSize(new File(getCacheDir(), "mesa_cache"))
                + dirSize(new File(u, "app_process64.dxvk-cache"))
                + dirSize(new File(u, "vk_pipeline.cache"));
        String sz = bytes <= 0L
                ? getString(R.string.status_jit_cache_empty)
                : String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        clearJitBtn.setText(getString(R.string.btn_clear_jit_cache, sz));
        clearJitBtn.setEnabled(bytes > 0L);
    }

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
        sb.append("=== Resident Evil 2 Android Diagnostic Header ===\n");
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
            cm.setPrimaryClip(ClipData.newPlainText("re2-runtime.log", out));
            if (hasLog) status.setText(getString(R.string.status_log_copied, Math.max(1, out.length() / 1024)));
            else status.setText(R.string.status_log_empty);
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
        i.putExtra(Intent.EXTRA_TITLE, "re2-log-" + ts + ".txt");
        try {
            startActivityForResult(i, EXPORT_LOG);
        } catch (Exception e) {
            status.setText(getString(R.string.status_log_export_failed, String.valueOf(e.getMessage())));
        }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        GameImporter.MAIN_EXE = selected(this) + ".exe";
        if (!isTaskRoot() && Intent.ACTION_MAIN.equals(getIntent().getAction())
                && getIntent().hasCategory(Intent.CATEGORY_LAUNCHER)) {
            finish();
            return;
        }
        for (File d : allImportDirs(this)) d.mkdirs();
        userDir(this).mkdirs();
        saveDir(this);

        Orion.load(this);
        // Orion look: black night with stars, amber accent, glass cards; always landscape, two columns
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        immersive();

        // the selected game's state and the play button, at the foot of the category rail
        status = Orion.text(this, "", 13, Orion.INK, false);
        status.setLineSpacing(0, 1.15f);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setVisibility(View.GONE);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Orion.AMBER));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x33FFFFFF));
        cancelBtn = Orion.button(this, getString(R.string.btn_cancel), false, () -> { if (importer != null) importer.cancel(); });
        cancelBtn.setVisibility(View.GONE);
        play = Orion.button(this, getString(R.string.btn_play), false, this::startGame);
        Orion.press(play, Orion.AMBER, 0, 14);
        play.setTextColor(Orion.ON_AMBER);
        helpView = Orion.text(this, "", 11, Orion.INK_SOFT, false);
        helpView.setLineSpacing(0, 1.15f);
        helpView.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);

        LinearLayout gfx = Orion.group(this, getString(R.string.o_group_graphics));
        presetBtn = settingRow(gfx, () -> {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            String cur = p.getString(PREF_PRESET, defaultPreset());
            String next = "low".equals(cur) ? "balanced" : "balanced".equals(cur) ? "high" : "low";
            p.edit().putString(PREF_PRESET, next).apply();
            updateSettingButtons();
        });
        resBtn = settingRow(gfx, () -> {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            String cur = p.getString(PREF_RES, defaultRes());
            String next = "720".equals(cur) ? "900" : "900".equals(cur) ? "1080" : "1080".equals(cur) ? "native" : "native".equals(cur) ? "540" : "720";
            p.edit().putString(PREF_RES, next).apply();
            updateSettingButtons();
        });
        fpsBtn = settingRow(gfx, () -> {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            int cur = p.getInt(PREF_FPS, defaultFps());
            int next = cur == 30 ? 60 : cur == 60 ? 90 : cur == 90 ? 120 : cur == 120 ? 0 : 30;
            // the launcher's choice wins over what was set from the in-game menu last time
            p.edit().putInt(PREF_FPS, next).remove(Re2Activity.PREF_LIVE_FPS).apply();
            updateSettingButtons();
        });
        fgBtn = settingRow(gfx, () -> {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            int cur = p.getInt(PREF_FRAMEGEN, 0);
            p.edit().putInt(PREF_FRAMEGEN, cur < 2 ? 2 : cur < 4 ? cur + 1 : 0).apply();
            updateSettingButtons();
        });
        perfRow = Orion.row(this, getString(R.string.perf_mode), getString(R.string.perf_mode_sub),
                getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_PERF, !isLowRamDevice()) ? "On" : "Off", null, () -> {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            boolean on = !p.getBoolean(PREF_PERF, !isLowRamDevice());
            p.edit().putBoolean(PREF_PERF, on).remove(Re2Activity.PREF_LIVE_FPS).apply();
            perfRow.set(on ? "On" : "Off");
        });
        gfx.addView(perfRow.view);
        choiceRow(gfx, "pad_icons", "Ikon gamepad", "Xbox", "PlayStation", "Nintendo");
        choiceRow(gfx, "fg_engine", "Mesin frame generation", "win-fg", "LSFG (belum aktif, memakai win-fg)");
        android.widget.Button dll = new android.widget.Button(this);
        dll.setAllCaps(false);
        dll.setText(new java.io.File(getFilesDir(), "Lossless.dll").exists() ? "Lossless.dll: sudah diimpor" : "Impor Lossless.dll");
        dll.setOnClickListener(v -> {
            lsfgButton = dll;
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_LOSSLESS);
        });
        gfx.addView(dll);
        deadzoneRow(gfx, "deadzone_l", R.string.deadzone_left);
        deadzoneRow(gfx, "deadzone_r", R.string.deadzone_right);

        LinearLayout vk = Orion.group(this, getString(R.string.o_group_driver));
        drvBtn = settingRow(vk, this::cycleDriver);
        importDrvBtn = settingRow(vk, this::pickDriver);
        importDrvBtn.setText(R.string.btn_import_driver);
        for (String kind : RuntimePacks.KINDS) {
            TextView row = settingRow(vk, () -> pickPack(kind));
            row.setText(packLabel(kind));
            row.setOnLongClickListener(v -> {
                RuntimePacks.remove(GameSlots.user(this, selected(this)), kind);
                row.setText(packLabel(kind));
                return true;
            });
        }
        TextView dl = settingRow(vk, () -> DriverDownloader.show(this, drv -> {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(VulkanDriverManager.PREF_DRIVER_MODE, "custom:" + drv.id).apply();
            updateSettingButtons();
        }));
        dl.setText("Download driver (GitHub)");
        removeDrvBtn = settingRow(vk, () -> {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            VulkanDriverManager.CustomDriver cd = VulkanDriverManager.findSelected(this, p);
            if (cd != null) {
                VulkanDriverManager.remove(this, cd.id);
                p.edit().putString(VulkanDriverManager.PREF_DRIVER_MODE, "auto").apply();
                updateSettingButtons();
                status.setText(R.string.drv_removed);
            }
        });
        removeDrvBtn.setText(R.string.btn_remove_driver);

        LinearLayout ctl = Orion.group(this, getString(R.string.o_group_controls));
        touchBtn = settingRow(ctl, () -> {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            String cur = p.getString(PREF_TOUCH, "auto");
            String next = "auto".equals(cur) ? "on" : "on".equals(cur) ? "off" : "auto";
            p.edit().putString(PREF_TOUCH, next).apply();
            updateSettingButtons();
        });
        TextView editPad = settingRow(ctl, this::editShoulders);
        editPad.setText(R.string.pad_edit);
        updateSettingButtons();

        LinearLayout tools = Orion.group(this, getString(R.string.o_group_tools));
        if (BuildConfig.LAZY_JIT) {
            clearJitBtn = settingRow(tools, () -> {
                File u = userDir(this);
                deleteRecursive(jitCacheDir(this));
                deleteRecursive(new File(u, "dxvk_cache"));
                deleteRecursive(new File(u, "mesa_cache"));
                deleteRecursive(new File(getCacheDir(), "mesa_cache"));
                new File(u, "app_process64.dxvk-cache").delete();
                new File(u, "vk_pipeline.cache").delete();
                updateJitCacheButton();
                status.setText(R.string.status_jit_cache_cleared);
            });
            updateJitCacheButton();
        }
        TextView modsBtn = settingRow(tools, () -> startActivity(new Intent(this, ModsActivity.class).putExtra("game", selected(this))));
        modsBtn.setText(R.string.btn_mods);
        copyLogBtn = settingRow(tools, this::copyRuntimeLog);
        copyLogBtn.setText(R.string.btn_copy_log);
        exportLogBtn = settingRow(tools, this::exportRuntimeLog);
        exportLogBtn.setText(R.string.btn_export_log);

        LinearLayout saveGroup = Orion.group(this, getString(R.string.hub_cat_save));
        saveGroup.addView(Orion.row(this, getString(R.string.hub_import_save), getString(R.string.hub_import_save_desc),
                null, null, () -> SaveData.pick(this)).view);
        saveGroup.addView(Orion.row(this, getString(R.string.hub_save_folder), saveDir(this).getAbsolutePath(),
                null, null, null).view);
        tools.addView(Orion.row(this, "Check update", "Build " + BuildConfig.VERSION_CODE, null, null,
                () -> Updater.check(this, true, status::setText)).view);
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.addView(Orion.backdrop(this), new android.widget.FrameLayout.LayoutParams(-1, -1));
        SnowView snow = new SnowView(this);
        Orion.Row[] sr = new Orion.Row[1];
        sr[0] = Orion.row(this, "Snowfall", null, SnowView.enabled(this) ? "On" : "Off", null, () -> {
            SnowView.setEnabled(this, !SnowView.enabled(this));
            sr[0].set(SnowView.enabled(this) ? "On" : "Off");
            snow.invalidate();
        });
        tools.addView(sr[0].view);
        LinearLayout look = Orion.group(this, "Appearance");
        look.addView(Orion.text(this, "Theme", 13, Orion.INK_SOFT, false), Orion.stack(this, 8));
        look.addView(Orion.segmented(this, Orion.BASE_NAMES, Orion.themeBase(this), i -> {
            if (importer != null) return;   // never restart the screen during an import
            Orion.setTheme(this, i, Orion.themeAccent(this));
            recreate();
        }), Orion.stack(this, 8));
        look.addView(Orion.text(this, "Accent color", 13, Orion.INK_SOFT, false), Orion.stack(this, 12));
        look.addView(Orion.tiles(this, Orion.ACCENT_NAMES, Orion.themeAccent(this), 4, i -> {
            if (importer != null) return;   // never restart the screen during an import
            Orion.setTheme(this, Orion.themeBase(this), i);
            recreate();
        }), Orion.stack(this, 8));
        LinearLayout about = Orion.group(this, getString(R.string.hub_cat_info));
        about.addView(Orion.text(this, getString((!BuildConfig.LAZY_JIT || Re2Activity.hasBundledAot(this))
                ? R.string.subtitle_aot : R.string.subtitle_lazy, BuildConfig.VERSION_NAME), 13, Orion.INK, false));
        about.addView(helpView);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(28), dp(12), dp(28), dp(12));
        LinearLayout top = new LinearLayout(this);
        top.setGravity(android.view.Gravity.CENTER_VERTICAL);
        top.addView(headerTab("‹  " + getString(R.string.hub_tab_library), false, this::finish));
        top.addView(headerTab(getString(R.string.home_mods), false, () -> startActivity(
                new Intent(this, ModsActivity.class).putExtra("game", selected(this)))));
        top.addView(headerTab(getString(R.string.hub_tab_settings), true, null));
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        top.addView(Orion.text(this, "RE " + selected(this).substring(2), 14, Orion.INK_SOFT, true));
        page.addView(top);

        LinearLayout[] panels = { gfx, vk, ctl, saveGroup, tools, look, about };
        String[] names = { getString(R.string.o_group_graphics), getString(R.string.o_group_driver),
                getString(R.string.o_group_controls), getString(R.string.hub_cat_save),
                getString(R.string.o_group_tools), "Appearance", getString(R.string.hub_cat_info) };
        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        categories = new TextView[panels.length];
        for (int i = 0; i < panels.length; i++) {
            final int at = i;
            categories[i] = Orion.button(this, names[i], false, () -> {
                category = at;
                for (int k = 0; k < panels.length; k++) {
                    panels[k].setVisibility(k == at ? View.VISIBLE : View.GONE);
                    categories[k].setSelected(k == at);
                    Orion.press(categories[k], k == at ? Orion.AMBER : Orion.CARD, k == at ? 0 : Orion.HAIRLINE, 14);
                    categories[k].setTextColor(k == at ? Orion.ON_AMBER : Orion.INK);
                }
                panels[at].setAlpha(0f);
                panels[at].setTranslationY(dp(14));
                panels[at].animate().alpha(1f).translationY(0f).setDuration(280).start();
            });
            categories[i].setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            categories[i].setPadding(dp(10), dp(9), dp(10), dp(9));
            rail.addView(categories[i], Orion.stack(this, 6));
            right.addView(panels[i], Orion.stack(this, 0));
        }
        ScrollView railScroll = new ScrollView(this);
        railScroll.setVerticalScrollBarEnabled(false);
        railScroll.addView(rail);
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.addView(railScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        side.addView(play, Orion.stack(this, 8));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        LinearLayout card = Orion.group(this, null);
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        card.addView(status);
        card.addView(bar, new LinearLayout.LayoutParams(-1, dp(10)));
        card.addView(cancelBtn);
        content.addView(card, Orion.stack(this, 0));
        content.addView(right, Orion.stack(this, 10));
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(content);

        LinearLayout cols = new LinearLayout(this);
        cols.setPadding(0, dp(8), 0, 0);
        LinearLayout.LayoutParams sw = new LinearLayout.LayoutParams(dp(170), -1);
        sw.rightMargin = dp(18);
        cols.addView(side, sw);
        cols.addView(scroll, new LinearLayout.LayoutParams(0, -1, 1f));
        page.addView(cols, new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(page, new android.widget.FrameLayout.LayoutParams(-1, -1));
        root.addView(snow, new android.widget.FrameLayout.LayoutParams(-1, -1));
        categories[Math.min(category, panels.length - 1)].callOnClick();
        namesFollowGame(status);
        namesFollowGame(helpView);
        setContentView(root);
        refresh();
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] { android.Manifest.permission.POST_NOTIFICATIONS }, 1);
        Updater.check(this, false, status::setText);
        if (getIntent().getBooleanExtra("autostart", false) && GameImporter.installed(gameDir(this))) {
            startGame();
            finish();   // leaving the game returns to the library
        }
        getIntent().removeExtra("autostart");   // a later recreate() must not start the game again
        GamepadFocus.attach(this);
    }

    /** The shared texts are written for RE2; reword them for RE3 and RE7. */
    private void namesFollowGame(TextView v) {
        if (selected(this).equals("re2")) return;
        v.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                String old = s.toString(), now = gameNames(old, selected(Launcher.this));
                if (!now.equals(old)) v.setText(now);
            }
            @Override public void afterTextChanged(android.text.Editable e) { }
        });
        v.setText(gameNames(v.getText().toString(), selected(this)));
    }

    private static String gameNames(String s, String game) {
        String n = game.substring(2);
        return s.replace("re2.exe", game + ".exe").replaceAll("Evil 2(?!&)", "Evil " + n).replace("RE:2", "RE:" + n);
    }

    @Override protected void onResume() {
        super.onResume();
        updateJitCacheButton();
        updateSettingButtons();
        if (play != null && importer == null) refresh();
    }

    private void refresh() {
        File target = bestImportDir(this);
        String targetKind = getString(isSdCard(this, target) ? R.string.status_source_sdcard : R.string.status_source_internal);
        File obb = getObbDir();
        helpView.setText(getString(R.string.help_text,
                targetKind,
                GameImporter.freeBytes(target) / 1e9,
                target.getAbsolutePath(),
                obb != null ? obb.getAbsolutePath() : "Android/obb/ch.plum.re2recomp",
                saveDir(this).getAbsolutePath(),
                userDir(this).getAbsolutePath()));

        File found = gameDir(this);
        boolean ok = GameImporter.installed(found);
        List<File> packSearch = new ArrayList<>(allObbDirs(this));
        packSearch.add(GameImporter.HUB_FALLBACK);
        File pack = ok ? null : GameImporter.findPack(packSearch);
        if (pack != null && importer == null) { unpack(pack, pack::delete); return; }
        play.setEnabled(ok);
        if (ok) {
            String src;
            if (isSdCard(this, found)) src = getString(R.string.status_source_sdcard);
            else if (obb != null && found.getAbsolutePath().startsWith(obb.getAbsolutePath())) src = getString(R.string.status_source_hub);
            else src = getString(R.string.status_source_internal);
            status.setText(getString(R.string.status_data_found, src, found.getAbsolutePath()));
        } else {
            status.setText(R.string.status_no_data);
        }
    }

    private void setBusy(boolean busy) {
        play.setEnabled(!busy && GameImporter.installed(gameDir(this)));
        cancelBtn.setVisibility(busy ? View.VISIBLE : View.GONE);
        bar.setVisibility(busy ? View.VISIBLE : View.GONE);
    }

    private void unpack(File pack, Runnable afterwards) {
        setBusy(true);
        File dest = bestImportDir(this);
        importer = new GameImporter(this, dest, (file, done, total, bps) -> ui.post(() -> {
            bar.setProgress(total > 0 ? (int) (done * 1000 / total) : 0);
            String rate = bps > 0 ? String.format(Locale.ROOT, " (%.0f MB/s)", bps / 1e6) : "";
            status.setText(getString(R.string.progress_extracting, file, done / 1e9, total / 1e9, rate));
        }));
        final GameImporter imp = importer;
        final android.os.ParcelFileDescriptor pfd = packFd;
        new Thread(() -> {
            GameImporter.Result r;
            if (pfd != null) {
                try (java.io.FileInputStream fis = new java.io.FileInputStream(pfd.getFileDescriptor())) {
                    r = imp.extractPack(fis.getChannel(), afterwards);
                } catch (Exception e) {
                    r = new GameImporter.Result(false, getString(R.string.imp_extract_failed, String.valueOf(e.getMessage())));
                }
            } else {
                r = imp.extractPack(pack, afterwards);
            }
            final GameImporter.Result res = r.ok ? reapplyMods(r) : r;
            ui.post(() -> {
                importer = null;
                if (packFd != null) { try { packFd.close(); } catch (Exception ignored) { } packFd = null; }
                setBusy(false);
                refresh();
                boolean ok = GameImporter.installed(gameDir(this));
                play.setEnabled(ok);
                status.setText(ok ? getString(R.string.status_ready_to_play, res.message) : res.message);
            });
        }, "unpack").start();
    }

    /** New game files lose the mods' PAK changes; put the enabled mods back. Not for the main thread. */
    private GameImporter.Result reapplyMods(GameImporter.Result imported) {
        try {
            new ModManager(userDir(this), gameDir(this)).apply();
            return imported;
        } catch (Exception e) {
            return new GameImporter.Result(true,
                    imported.message + "\n" + getString(R.string.imp_mods_failed, String.valueOf(e.getMessage())));
        }
    }

    private void editShoulders() {
        android.app.Dialog dialog = new android.app.Dialog(this,
                android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen);
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Orion.NIGHT);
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
        hint.setText(R.string.pad_hint);
        hint.setTextColor(Orion.AMBER);
        bar.addView(hint, new LinearLayout.LayoutParams(0, -2, 1));
        TextView smaller = Orion.button(this, "", false, null), larger = Orion.button(this, "", false, null);
        smaller.setText(R.string.pad_minus);
        larger.setText(R.string.pad_plus);
        smaller.setContentDescription(getString(R.string.pad_smaller));
        larger.setContentDescription(getString(R.string.pad_larger));
        TextView size = new TextView(this);
        size.setGravity(android.view.Gravity.CENTER);
        size.setTextColor(0xffffffff);
        bar.addView(smaller, dp(52), dp(52));
        bar.addView(size, dp(82), -2);
        bar.addView(larger, dp(52), dp(52));
        pad.onSelectionChanged(() -> {
            size.setText(getString(R.string.pad_size, pad.selectionLabel(), pad.sizePercent()));
            smaller.setEnabled(pad.sizePercent() > ShoulderLayout.MIN);
            larger.setEnabled(pad.sizePercent() < ShoulderLayout.MAX);
            hint.setText(R.string.pad_hint);
        });
        smaller.setOnClickListener(v -> { if (!pad.resize(-10)) hint.setText(R.string.pad_blocked); });
        larger.setOnClickListener(v -> { if (!pad.resize(10)) hint.setText(R.string.pad_blocked); });
        TextView reset = Orion.button(this, "", false, null), cancel = Orion.button(this, "", false, null), save = Orion.button(this, "", true, null);
        reset.setText(R.string.pad_reset);
        cancel.setText(R.string.btn_cancel);
        save.setText(R.string.pad_save);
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
        dialog.show();
    }

    private void startGame() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (selected(this).equals("re4")) {
            new android.app.AlertDialog.Builder(this).setTitle("Resident Evil 4")
                    .setMessage("Engine RE4 belum tersedia, jadi game belum bisa dijalankan. File, mod, dan save tetap tersimpan di slot RE4.")
                    .setPositiveButton("OK", null).show();
            return;
        }
        Intent i = new Intent(this, activityFor(selected(this)));
        i.putExtra("game_dir", gameDir(this).getAbsolutePath());
        i.putExtra("user_dir", userDir(this).getAbsolutePath());
        i.putExtra("save_dir", saveDir(this).getAbsolutePath());
        i.putExtra("res_mode", p.getString(PREF_RES, defaultRes()));
        i.putExtra("gfx_preset", p.getString(PREF_PRESET, defaultPreset()));
        i.putExtra("fps_cap", p.getInt(PREF_FPS, defaultFps()));
        i.putExtra(PREF_PERF, p.getBoolean(PREF_PERF, !isLowRamDevice()));
        i.putExtra(PadView.POSITION_KEY, PadView.loadPositions(p));
        i.putExtra("touch_mode", p.getString(PREF_TOUCH, "auto"));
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

    private String packLabel(String kind) {
        int n = RuntimePacks.count(GameSlots.user(this, selected(this)), kind);
        return "Import " + kind + " (.zip) - " + (n == 0 ? "bawaan" : n + " file tersimpan, belum dipakai engine; tahan untuk hapus");
    }

    private void pickPack(String kind) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, PICK_PACK + RuntimePacks.KINDS.indexOf(kind));
    }

    private void pickDriver() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, PICK_DRIVER);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_LOSSLESS) {
            if (res == RESULT_OK && data != null && data.getData() != null) importLossless(data.getData());
            return;
        }
        if (req == SaveData.PICK) {
            if (res == RESULT_OK && data != null) SaveData.importFrom(this, data, selected(this), status::setText);
            return;
        }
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
                    ui.post(() -> status.setText(getString(R.string.status_log_exported, kb)));
                } catch (Exception e) {
                    ui.post(() -> status.setText(getString(R.string.status_log_export_failed, String.valueOf(e.getMessage()))));
                }
            }, "log-export").start();
            return;
        }
        int k = req - PICK_PACK;
        if (k >= 0 && k < RuntimePacks.KINDS.size()) {
            if (res != RESULT_OK || data == null || data.getData() == null) return;
            Uri uri = data.getData();
            String kind = RuntimePacks.KINDS.get(k);
            java.io.File user = GameSlots.user(this, selected(this));
            new Thread(() -> {
                String msg;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    msg = kind + ": " + RuntimePacks.install(in, user, kind) + " file tersimpan";
                } catch (Exception e) {
                    msg = "Gagal import: " + e.getMessage();
                }
                String m = msg;
                runOnUiThread(() -> {
                    android.widget.Toast.makeText(this, m, android.widget.Toast.LENGTH_LONG).show();
                    recreate();
                });
            }).start();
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
                        status.setText(getString(R.string.drv_imported, drv.name));
                    });
                } catch (Exception e) {
                    ui.post(() -> status.setText(getString(R.string.drv_import_failed, String.valueOf(e.getMessage()))));
                }
            }, "drv-import").start();
            return;
        }
    }
}
