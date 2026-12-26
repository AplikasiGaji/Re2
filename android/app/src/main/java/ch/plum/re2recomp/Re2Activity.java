package ch.plum.re2recomp;

import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RelativeLayout;
import android.widget.TextView;

import kotlin.Unit;

import ch.plum.re2recomp.hud.BatteryPower;
import ch.plum.re2recomp.hud.GraphicsInUse;
import ch.plum.re2recomp.hud.HudSettings;
import ch.plum.re2recomp.hud.PerformanceHud;
import ch.plum.re2recomp.hud.PowerPlan;

import org.libsdl.app.SDLActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Runs Resident Evil 2 / Biohazard RE:2 via Clean-Room Cranelift Lazy JIT:
 * SDL3 hosts the Vulkan surface, input and audio; libmain.so hosts the Win64 runtime,
 * Cranelift ARM64 JIT, WASAPI audio sink, libadrenotools Vulkan loader, and Direct3D 11 via DXVK Native.
 */
public class Re2Activity extends SDLActivity {
    private PadView padView;
    private SnowView snowView;
    private String touchMode = "auto";
    private SharedPreferences gamePrefs;
    private ColorGrade.Layer gradeLayer;
    private PerformanceHud hudView;
    private HudSettings hudSettings;
    private GameMenu menu;
    private View menuButton;
    private long framesSeen;
    private int powerPreset = -1, goalMinutes;
    private long goalEnd;
    private BatteryPower goalBattery;
    private final Runnable goalTick = new Runnable() {
        @Override public void run() {
            if (goalMinutes <= 0) return;
            try {
                if (goalBattery == null) goalBattery = new BatteryPower(Re2Activity.this);
                BatteryPower.Reading r = goalBattery.read();
                long left = goalEnd - System.currentTimeMillis();
                if (!r.getCharging() && r.getWatts() != null && r.getWhLeft() != null) {
                    int[] range = PowerPlan.INSTANCE.range(powerPreset < 0 ? PowerPlan.MAX : powerPreset);
                    int next = PowerPlan.INSTANCE.step(range, fpsLimit(), r.getWatts(), r.getWhLeft(), left);
                    if (next >= 0 && next != fpsLimit()) setFpsLimit(next);
                }
            } catch (Throwable ignored) { }
            bootHandler.postDelayed(this, 20_000);
        }
    };
    private LinearLayout bootOverlay;
    private TextView bootTitleView, bootSubView;
    private final Handler bootHandler = new Handler(Looper.getMainLooper());
    private final Runnable bootPoll = new Runnable() {
        @Override public void run() {
            if (bootOverlay == null) return;
            long[] st = null;
            try { st = nativeBootStats(); } catch (Throwable ignored) { }
            if (st != null && st.length >= 3) {
                if (st[2] > 0) {
                    bootOverlay.setVisibility(View.GONE);
                    return;
                }
                long comp = st[0], cached = st[1];
                if (comp > 0) {
                    bootSubView.setText(getString(R.string.boot_jit_compiling, comp, cached));
                } else if (cached > 0) {
                    bootSubView.setText(getString(R.string.boot_jit_cached, cached));
                }
            }
            bootHandler.postDelayed(this, 400);
        }
    };

    static final String PREF_LIVE_FPS = "fps_limit_live", PREF_CHOICE_FPS = "fps_choice",
            PREF_GRADE = "grade_preset", PREF_GRADE_STRENGTH = "grade_strength";

    @Override protected String[] getLibraries() {
        return new String[] { "SDL3", "main" };
    }

    static boolean hasBundledAot(android.content.Context ctx) {
        try {
            String[] list = ctx.getAssets().list("aot");
            if (list != null) {
                for (String f : list) {
                    if (f != null && f.endsWith(".bin")) return true;
                }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    static void seedBundledAotCache(android.content.Context ctx, File cacheDir) {
        if (ctx == null || cacheDir == null) return;
        try {
            String[] list = ctx.getAssets().list("aot");
            if (list == null || list.length == 0) return;
            if (!cacheDir.exists()) cacheDir.mkdirs();
            byte[] buf = new byte[262144];
            for (String name : list) {
                if (name == null || !name.endsWith(".bin")) continue;
                File out = new File(cacheDir, name);
                long assetLen = -1;
                try (android.content.res.AssetFileDescriptor afd = ctx.getAssets().openFd("aot/" + name)) {
                    assetLen = afd.getLength();
                } catch (Throwable ignored) { }
                if (out.exists() && assetLen > 0 && out.length() >= assetLen) continue;
                File tmp = new File(cacheDir, name + ".tmp");
                try (InputStream is = ctx.getAssets().open("aot/" + name);
                     FileOutputStream fos = new FileOutputStream(tmp)) {
                    int n;
                    while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
                }
                if (out.exists()) out.delete();
                if (tmp.renameTo(out)) {
                    Log.i("RE2Recomp", "Seeded bundled ARM64 AOT bundle: " + out.getName() + " (" + (out.length() >> 20) + " MiB)");
                }
            }
        } catch (Throwable t) {
            Log.w("RE2Recomp", "seedBundledAotCache failed: " + t);
        }
    }

    @Override protected String[] getArguments() {
        String g = getIntent() != null ? getIntent().getStringExtra("game_dir") : null;
        String u = getIntent() != null ? getIntent().getStringExtra("user_dir") : null;
        String userPath = u != null ? u : Launcher.userDir(this).getAbsolutePath();
        seedBundledAotCache(this, new File(userPath, "jit_cache"));
        return new String[] {
            g != null ? g : Launcher.gameDir(this).getAbsolutePath(),
            userPath
        };
    }

    static native void nativeSetPad(int buttons, int lt, int rt, int lx, int ly, int rx, int ry);
    static native void nativeTap(float x, float y);
    static native void nativeLook(float dx, float dy);
    static native void nativeKey(int vk, boolean down);
    static native long[] nativeBootStats();
    static native void nativeSetFpsLimit(int fps);
    static native void nativeSetGameSpeed(int speed);
    static native int nativeGetFpsLimit();
    static native long[] nativePresentStamps(long since);
    static native void nativeSetFrameGen(int multiplier, int flow, boolean light);
    static native void nativeSetDisplayHz(float hz);
    static native String nativeFrameGenStatus();

    private boolean lsfgRun;
    private int fgMultiplier;
    private GyroAim gyro;

    private String gameId() {
        return this instanceof Re4Activity ? "re4" : this instanceof Re7Activity ? "re7" : this instanceof Re3Activity ? "re3" : "re2";
    }

    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Look.wrap(base)); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (mSurface == null) return;
        android.content.Intent in = getIntent();
        SharedPreferences prefs = GamePrefs.of(this, gameId());
        Orion.theme(this);
        lsfgRun = FrameGen.lsfg(this, prefs);
        fgMultiplier = FrameGen.multiplier(prefs);
        touchMode = (in != null && in.hasExtra("touch_mode")) ? in.getStringExtra("touch_mode") : prefs.getString(Launcher.PREF_TOUCH, "auto");
        if (mLayout != null) {
            gamePrefs = prefs;
            gradeLayer = new ColorGrade.Layer(this);
            gradeLayer.set(gradePreset(), gradeStrength());
            mLayout.addView(gradeLayer,
                    new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            float[] positions = in == null ? null : in.getFloatArrayExtra(PadView.POSITION_KEY);
            padView = new PadView(this, touchMode,
                    positions != null ? positions : PadView.loadPositions(prefs), false);
            mLayout.addView(padView,
                    new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            buildOverlay(prefs);

            /* Non-blocking first-boot JIT compilation indicator; hides automatically on first Vulkan Present */
            bootOverlay = new LinearLayout(this);
            bootOverlay.setOrientation(LinearLayout.HORIZONTAL);
            bootOverlay.setGravity(Gravity.CENTER_VERTICAL);
            bootOverlay.setClickable(false);
            bootOverlay.setFocusable(false);
            int padH = Math.round(18 * getResources().getDisplayMetrics().density);
            int padV = Math.round(12 * getResources().getDisplayMetrics().density);
            bootOverlay.setPadding(padH, padV, padH, padV);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.argb(205, 14, 16, 22));
            bg.setCornerRadius(14 * getResources().getDisplayMetrics().density);
            bg.setStroke(2, Color.argb(120, 218, 56, 58));
            bootOverlay.setBackground(bg);

            ProgressBar spinner = new ProgressBar(this);
            int spSize = Math.round(28 * getResources().getDisplayMetrics().density);
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(spSize, spSize);
            spLp.rightMargin = Math.round(14 * getResources().getDisplayMetrics().density);
            bootOverlay.addView(spinner, spLp);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            bootTitleView = new TextView(this);
            String bootNumber = this instanceof Re4Activity ? "4" : this instanceof Re7Activity ? "7" : this instanceof Re3Activity ? "3" : "2";
            bootTitleView.setText(getString(R.string.boot_jit_title).replace("Evil 2", "Evil " + bootNumber));
            bootTitleView.setTextColor(Color.WHITE);
            bootTitleView.setTextSize(14f);
            bootSubView = new TextView(this);
            bootSubView.setText(R.string.boot_jit_init);
            bootSubView.setTextColor(Color.argb(210, 200, 205, 215));
            bootSubView.setTextSize(12f);
            col.addView(bootTitleView);
            col.addView(bootSubView);
            bootOverlay.addView(col);

            RelativeLayout.LayoutParams olp = new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            olp.addRule(RelativeLayout.CENTER_IN_PARENT);
            mLayout.addView(bootOverlay, olp);
            bootHandler.postDelayed(bootPoll, 500);
        }

        /* Accessible saves in Android/media/<pkg>/saves */
        String saveDir = (in != null && in.hasExtra("save_dir")) ? in.getStringExtra("save_dir") : Launcher.saveDir(this).getAbsolutePath();
        nativeSetenv("W64_SAVEDIR", saveDir);

        /* Graphics preset & FPS cap */
        String preset = (in != null && in.hasExtra("gfx_preset")) ? in.getStringExtra("gfx_preset") : prefs.getString(Launcher.PREF_PRESET, "balanced");
        int fpsCap = (in != null && in.hasExtra("fps_cap")) ? in.getIntExtra("fps_cap", 60) : prefs.getInt(Launcher.PREF_FPS, 60);
        nativeSetenv("W64_GFX_PRESET", preset);
        perfMode = in != null && in.getBooleanExtra(Launcher.PREF_PERF, false);
        if (perfMode) fpsCap = 0;                      // no limit; the in-game menu can still set one
        if (prefs.contains(PREF_LIVE_FPS)) fpsCap = prefs.getInt(PREF_LIVE_FPS, fpsCap);
        nativeSetenv("W64_FPS_CAP", String.valueOf(fpsCap));
        nativeSetenv("W64_FG_ENGINE", lsfgRun ? "lsfg" : "winfg");
        nativeSetenv("W64_FRAMEGEN", String.valueOf(lsfgRun ? 0 : fgMultiplier));
        if (lsfgRun) {
            nativeSetenv("W64_LSFG_DLL", FrameGen.dll(this).getAbsolutePath());
            nativeSetenv("W64_LSFG_CACHE", FrameGen.cache(this).getAbsolutePath());
            nativeSetenv("W64_LSFG_MULT", String.valueOf(fgMultiplier));
            nativeSetenv("W64_LSFG_FLOW", String.valueOf(FrameGen.flow(prefs)));
            nativeSetenv("W64_LSFG_PERF", FrameGen.light(prefs) ? "1" : "0");
            nativeSetenv("W64_DISPLAY_HZ", String.valueOf(Math.round(maxRefresh())));
        }
        int cpus = prefs.getInt(Launcher.PREF_CPUS, 0);
        if (cpus > 0) nativeSetenv("W64_MAX_CPUS", String.valueOf(Math.min(cpus, Runtime.getRuntime().availableProcessors())));
        int upscale = prefs.getInt(Launcher.PREF_UPSCALE, -1);
        if (upscale >= 0) nativeSetenv("HP_RE2_FSR", String.valueOf(upscale));
        if (prefs.getBoolean(Launcher.PREF_GYRO, false)) {
            gyro = new GyroAim(this, prefs.getInt(Launcher.PREF_GYRO_SENS, 5), () -> menu != null && menu.isOpen());
        }
        /* Performance mode: every CPU core, interlaced rendering (much less GPU work, slightly softer picture)
         * and more shader compiler threads. Runs hotter. Off by default. */
        if (perfMode) {
            nativeSetenv("W64_MAX_CPUS", String.valueOf(Runtime.getRuntime().availableProcessors()));
            nativeSetenv("HP_RE2_INTERLACED", "1");
            nativeSetenv("W64_PERF", "1");
            nativeSetenv("W64_GFX_PRESET", "low");
            nativeSetenv("HP_RE2_FSR", "4");           // FidelityFX "Performance": renders at half width and height
        }
        if (lsfgRun) {
            try { nativeSetDisplayHz(maxRefresh()); } catch (UnsatisfiedLinkError ignored) { }
        }
        android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
        /* Most 120 Hz OLED panels reject 30 Hz and fall back to 120 Hz; request 60 Hz (exact 2x divider) for 30 FPS. */
        lp.preferredRefreshRate = refreshFor(fpsCap);
        getWindow().setAttributes(lp);

        if ("re4".equals(gameId())) {
            String vkd3d = RuntimePacks.stageVkd3d(this, GameSlots.user(this, gameId()));
            if (vkd3d != null) {
                nativeSetenv("W64_VKD3D_DIR", vkd3d);
                // Turnip on Adreno 8xx: render without tiling (advised by the A8xx driver builds).
                // Set here because Mesa reads it once, when the first Vulkan instance is made.
                nativeSetenv("TU_DEBUG", "sysmem");
            }
        }

        /* Vulkan driver selection (Auto / Bundled Turnip / System / Custom .zip/.so) */
        File vkTmp = new File(getCacheDir(), "adrenotools");
        vkTmp.mkdirs();
        nativeSetenv("RE2_VK_TEMP_DIR", vkTmp.getAbsolutePath());
        File mesaCache = new File(getCacheDir(), "mesa_cache");
        mesaCache.mkdirs();
        nativeSetenv("RE2_MESA_CACHE_DIR", mesaCache.getAbsolutePath());
        String vkMode = (in != null && in.hasExtra("vk_driver")) ? in.getStringExtra("vk_driver") : null;
        if ("custom".equals(vkMode)) {
            nativeSetenv("RE2_VK_DRIVER", "custom");
            nativeSetenv("RE2_VK_DRIVER_DIR", in.getStringExtra("vk_dir"));
            nativeSetenv("RE2_VK_DRIVER_LIB", in.getStringExtra("vk_lib"));
            nativeSetenv("RE2_VK_DRIVER_NAME", in.getStringExtra("vk_name"));
        } else if (vkMode != null) {
            nativeSetenv("RE2_VK_DRIVER", vkMode);
        } else {
            VulkanDriverManager.CustomDriver cd = VulkanDriverManager.findSelected(this, prefs);
            if (cd != null) {
                nativeSetenv("RE2_VK_DRIVER", "custom");
                nativeSetenv("RE2_VK_DRIVER_DIR", cd.dirPath);
                nativeSetenv("RE2_VK_DRIVER_LIB", cd.libName);
                nativeSetenv("RE2_VK_DRIVER_NAME", cd.name);
            } else {
                nativeSetenv("RE2_VK_DRIVER", prefs.getString(VulkanDriverManager.PREF_DRIVER_MODE, "auto"));
            }
        }

        /* Internal render resolution scaling (preserving exact device aspect ratio) */
        String resMode = (in != null && in.hasExtra("res_mode")) ? in.getStringExtra("res_mode") : prefs.getString(Launcher.PREF_RES, "720");
        if ("re4".equals(gameId())) {
            // RE4 draws a 1920x1080 picture whatever it is told: give it that buffer, shown at 16:9
            renderW = 1920;
            renderH = 1080;
            mSurface.getHolder().setFixedSize(renderW, renderH);
            nativeSetenv("W64_RENDER_SIZE", renderW + "x" + renderH);
            letterbox();
        } else if (!"native".equals(resMode)) {
            int maxW = "540".equals(resMode) ? 960 : "900".equals(resMode) ? 1600 : "1080".equals(resMode) ? 1920 : 1280;
            DisplayMetrics dm = new DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            int w = Math.max(dm.widthPixels, dm.heightPixels), h = Math.min(dm.widthPixels, dm.heightPixels);
            if (w > maxW) {
                int sw = maxW, sh = Math.round((float) h * maxW / w / 16f) * 16;
                Log.i("RE2Recomp", "render surface " + sw + "x" + sh + " (display " + w + "x" + h + ")");
                mSurface.setLayoutParams(new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                mSurface.getHolder().setFixedSize(sw, sh);
                nativeSetenv("W64_RENDER_SIZE", sw + "x" + sh);
                renderW = sw;
                renderH = sh;
            }
        }
    }

    /* The game's picture stays landscape. Turning the phone only changes where it sits on screen. */
    private int renderW, renderH;

    /** SDL asks for its own orientation; the player's rotation setting wins. */
    @Override public void setOrientationBis(int w, int h, boolean resizable, String hint) { Look.rotate(this); }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        fitPicture();
    }

    @SuppressWarnings("deprecation")
    private void fitPicture() {
        if (mSurface != null && "re4".equals(gameId())) {
            mSurface.getHolder().setFixedSize(1920, 1080);
            letterbox();
            return;
        }
        if (mSurface == null || Look.prefs(this).getInt(Look.PREF_ROTATION, 2) == 2) return;
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        int w = renderW > 0 ? renderW : Math.max(dm.widthPixels, dm.heightPixels);
        int h = renderH > 0 ? renderH : Math.min(dm.widthPixels, dm.heightPixels);
        mSurface.getHolder().setFixedSize(w, h);
        boolean tall = dm.heightPixels > dm.widthPixels;
        RelativeLayout.LayoutParams p = new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                tall ? Math.round((float) dm.widthPixels * h / w) : ViewGroup.LayoutParams.MATCH_PARENT);
        p.addRule(RelativeLayout.CENTER_IN_PARENT);
        mSurface.setLayoutParams(p);
    }

    /** The largest centred 16:9 area of the screen, in either orientation. */
    @SuppressWarnings("deprecation")
    private void letterbox() {
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        int vw = Math.min(dm.widthPixels, dm.heightPixels * 16 / 9);
        RelativeLayout.LayoutParams p = new RelativeLayout.LayoutParams(vw, vw * 9 / 16);
        p.addRule(RelativeLayout.CENTER_IN_PARENT);
        mSurface.setLayoutParams(p);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int kc = event.getKeyCode();
        if (kc == KeyEvent.KEYCODE_BUTTON_MODE) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) toggleMenu();
            return true;
        }
        if (kc == KeyEvent.KEYCODE_BACK && menu != null && menu.isOpen()) {
            if (event.getAction() == KeyEvent.ACTION_UP) menu.back();
            return true;
        }
        if (kc == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) nativeKey(0x1B /* VK_ESCAPE */, true);
            else if (event.getAction() == KeyEvent.ACTION_UP) nativeKey(0x1B /* VK_ESCAPE */, false);
            return true;
        }
        if ("auto".equals(touchMode) && padView != null && event.getDeviceId() > 0
                && kc != KeyEvent.KEYCODE_VOLUME_UP && kc != KeyEvent.KEYCODE_VOLUME_DOWN && kc != KeyEvent.KEYCODE_VOLUME_MUTE) {
            if (PadView.isRealGamepad(event.getDevice())) {
                padView.hideForGamepad();
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if ("auto".equals(touchMode) && padView != null && event.getDeviceId() > 0
                && (event.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                && PadView.isRealGamepad(event.getDevice())) {
            padView.hideForGamepad();
        }
        return super.dispatchGenericMotionEvent(event);
    }

    @Override protected void onResume() {
        super.onResume();
        Look.rotate(this);
        fitPicture();
        if (gyro != null) gyro.start();
    }

    @Override protected void onPause() {
        if (gyro != null) gyro.stop();
        if (skipping) setSkipping(false);     // never come back into a sped-up game
        super.onPause();
    }

    @Override protected void onDestroy() {
        bootHandler.removeCallbacks(bootPoll);
        bootHandler.removeCallbacks(goalTick);
        super.onDestroy();
        /* Clean native process teardown so relaunch never hits SDL single-window state */
        Process.killProcess(Process.myPid());
    }

    // ---- Orion-style overlay: colour layer, performance HUD, menu button and menu ------------------------------

    private void buildOverlay(SharedPreferences prefs) {
        hudSettings = HudSettings.Companion.load(prefs, true);
        hudView = new PerformanceHud(this);
        hudView.setLayers(new GraphicsInUse.Layers("D3D11 · DXVK · Vulkan", null, null));
        hudView.setResolution(renderResolution());
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            hudView.setGpu((android.os.Build.SOC_MANUFACTURER + " " + android.os.Build.SOC_MODEL).trim());
        }
        hudView.setPump(() -> { pumpFrames(); return Unit.INSTANCE; });
        /* what this run really has: LSFG reports its own state; for win-fg the native side sets W64_FRAMEGEN_ACTIVE once
         * the layer is in the Vulkan instance */
        final int fgAsked = FrameGen.multiplier(prefs);
        hudView.setFrameGen(() -> {
            if (lsfgRun) {
                String state = frameGenStatus();
                if (state.startsWith("on: ") && state.endsWith("x"))
                    return new float[] { 5, Float.parseFloat(state.substring(4, state.length() - 1)), 0, 0, 0 };
                return new float[] { state.equals("off") ? 1 : 3, 0, 0, 0, 0 };
            }
            String on = android.system.Os.getenv("W64_FRAMEGEN_ACTIVE");
            if (on != null) return new float[] { 5, Float.parseFloat(on), 0, 0, 0 };
            return new float[] { fgAsked < 2 ? 1 : 3, 0, 0, 0, 0 };
        });
        hudSettings.applyTo(hudView);
        HudExtras.apply(prefs, hudView);
        hudView.setOnMoved((x, y) -> {
            gamePrefs.edit().putFloat(HudExtras.X, x).putFloat(HudExtras.Y, y).apply();
            return Unit.INSTANCE;
        });
        hudView.setOnTap(() -> {
            openHudMenu();
            return Unit.INSTANCE;
        });
        mLayout.addView(hudView,
                new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // a small glass button on the left edge, clear of the touch pad; a game pad opens the menu with its Guide button
        TextView b = Orion.round(this, "≡", 40, this::toggleMenu);
        b.setAlpha(0.7f);
        menuButton = b;
        int top = Math.round(getResources().getDisplayMetrics().heightPixels * 0.2f);
        RelativeLayout.LayoutParams bp = new RelativeLayout.LayoutParams(Orion.dp(this, 40), Orion.dp(this, 40));
        bp.addRule(RelativeLayout.ALIGN_PARENT_LEFT);
        bp.leftMargin = Orion.dp(this, 10);
        bp.topMargin = top;
        mLayout.addView(b, bp);

        skipPrefs = prefs;
        skipButton = Orion.text(this, "", 14, 0xFFFFFFFF, true);
        skipButton.setGravity(android.view.Gravity.CENTER);
        skipButton.setOnClickListener(v -> setSkipping(!skipping));
        RelativeLayout.LayoutParams sp = new RelativeLayout.LayoutParams(Orion.dp(this, 64), Orion.dp(this, 40));
        sp.addRule(RelativeLayout.ALIGN_PARENT_LEFT);
        sp.leftMargin = Orion.dp(this, 10);
        sp.topMargin = top + Orion.dp(this, 50);
        mLayout.addView(skipButton, sp);
        cutButton = Orion.text(this, "⏭ SKIP", 13, 0xFFFFFFFF, true);
        cutButton.setGravity(android.view.Gravity.CENTER);
        cutButton.setBackground(Orion.pill(0x80000000, 0x40FFFFFF, 12, this));
        cutButton.setOnClickListener(v -> skipScene());
        RelativeLayout.LayoutParams cp = new RelativeLayout.LayoutParams(Orion.dp(this, 64), Orion.dp(this, 40));
        cp.addRule(RelativeLayout.ALIGN_PARENT_LEFT);
        cp.leftMargin = Orion.dp(this, 10);
        cp.topMargin = top + Orion.dp(this, 100);
        mLayout.addView(cutButton, cp);
        updateSkipButton();

        menu = new GameMenu(this, prefs);
        snowView = new SnowView(this);
        snowView.setVisibility(View.GONE);
        mLayout.addView(menu,
                new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mLayout.addView(snowView,
                new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private String renderResolution() {
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        int w = Math.max(dm.widthPixels, dm.heightPixels), h = Math.min(dm.widthPixels, dm.heightPixels);
        String res = gamePrefs.getString(Launcher.PREF_RES, "720");
        if (!"native".equals(res)) {
            int maxW = "540".equals(res) ? 960 : "900".equals(res) ? 1600 : "1080".equals(res) ? 1920 : 1280;
            if (w > maxW) { h = Math.round((float) h * maxW / w / 16f) * 16; w = maxW; }
        }
        return w + "×" + h;
    }

    /** Hands the frames presented since the last reading to the HUD, with the time each was presented. */
    private void pumpFrames() {
        try {
            long[] r = nativePresentStamps(framesSeen);
            if (r == null || r.length == 0) return;
            for (int i = 1; i < r.length; i++) hudView.getFrames().frame(r[i]);
            framesSeen = r[0];
        } catch (Throwable ignored) { }
    }

    void toggleMenu() {
        if (menu == null) return;
        if (menu.isOpen()) menu.close(); else { menuButton.setVisibility(View.GONE); menu.open(GameMenu.Page.MAIN); snowView.setVisibility(View.VISIBLE); updateSkipButton(); }
    }

    /** A tap on the HUD opens its page of the game menu. */
    private void openHudMenu() {
        if (menu == null || menu.isOpen()) return;
        menuButton.setVisibility(View.GONE);
        menu.open(GameMenu.Page.HUD);
        snowView.setVisibility(View.VISIBLE);
        updateSkipButton();
    }

    void resetHudPlace() {
        HudExtras.resetPlace(gamePrefs);
        hudView.moveTo(-1f, -1f);
    }

    boolean hudLocked() { return gamePrefs.getBoolean(HudExtras.LOCKED, false); }

    void setHudLocked(boolean on) {
        gamePrefs.edit().putBoolean(HudExtras.LOCKED, on).apply();
        hudView.setLocked(on);
    }

    void menuClosed() { if (snowView != null) snowView.setVisibility(View.GONE); if (menuButton != null) menuButton.setVisibility(View.VISIBLE); updateSkipButton(); }

    void quitToLauncher() { finish(); }

    // ---- skip cutscene: the game's clock runs faster while this is on -----------------------------------------

    static final String PREF_SKIP_SPEED = "skip_speed", PREF_SKIP_BUTTON = "skip_button";
    private TextView skipButton, cutButton;
    private boolean skipping;
    private SharedPreferences skipPrefs;       // the same store the game menu writes

    boolean isSkipping() { return skipping; }

    void setSkipping(boolean on) {
        skipping = on;
        try {
            nativeSetGameSpeed(on ? skipPrefs.getInt(PREF_SKIP_SPEED, 4) : 1);
        } catch (UnsatisfiedLinkError e) {
            skipping = false;
        }
        updateSkipButton();
    }

    /** The game's own skip lives in its pause menu: stop fast-forwarding and open that menu. */
    void skipScene() {
        if (skipping) setSkipping(false);
        try {
            nativeKey(0x1B /* VK_ESCAPE */, true);
        } catch (UnsatisfiedLinkError e) {
            return;
        }
        bootHandler.postDelayed(() -> nativeKey(0x1B, false), 150);
    }

    void updateSkipButton() {
        if (skipButton == null) return;
        skipButton.setText("▶▶ " + skipPrefs.getInt(PREF_SKIP_SPEED, 4) + "×");
        skipButton.setBackground(Orion.pill(skipping ? 0xE6D32F2F : 0x80000000, 0x40FFFFFF, 12, this));
        boolean shown = skipPrefs.getBoolean(PREF_SKIP_BUTTON, true) && (menu == null || !menu.isOpen());
        skipButton.setVisibility(shown ? View.VISIBLE : View.GONE);
        if (cutButton != null) cutButton.setVisibility(shown ? View.VISIBLE : View.GONE);
    }

    HudSettings hudSettings() { return hudSettings; }

    void setHud(HudSettings s) {
        hudSettings = s;
        s.applyTo(hudView);
        s.save(gamePrefs);
    }

    String gradePreset() { return gamePrefs.getString(PREF_GRADE, "off"); }
    int gradeStrength() { return gamePrefs.getInt(PREF_GRADE_STRENGTH, ColorGrade.DEFAULT_STRENGTH); }

    void setGrade(String preset, int strength) {
        gamePrefs.edit().putString(PREF_GRADE, preset).putInt(PREF_GRADE_STRENGTH, strength).apply();
        if (gradeLayer != null) gradeLayer.set(preset, strength);
    }

    private boolean perfMode;

    private float maxRefresh() {
        float max = 60f;
        for (android.view.Display.Mode m : getWindowManager().getDefaultDisplay().getSupportedModes())
            max = Math.max(max, m.getRefreshRate());
        return max;
    }

    /**
     * Refresh rate to ask the display for; in performance mode without a limit, the fastest it has. Generated frames need
     * room of their own, so frame generation asks for the limit times the multiplier.
     */
    private float refreshFor(int fps) {
        if (fps > 0) {
            float want = fps <= 30 ? 60f : (float) fps;
            if (fgMultiplier >= 2) want = Math.max(want, Math.min(maxRefresh(), fps * (float) fgMultiplier));
            return want;
        }
        return perfMode || fgMultiplier >= 2 ? maxRefresh() : 0f;
    }

    boolean lsfgRun() { return lsfgRun; }

    String frameGenStatus() {
        try {
            String s = nativeFrameGenStatus();
            return s == null ? "off" : s;
        } catch (UnsatisfiedLinkError e) {
            return "off";
        }
    }

    /** LSFG changes while the game runs; the choice is also remembered. */
    void setFrameGen(int multiplier, int flow, boolean light) {
        fgMultiplier = multiplier;
        gamePrefs.edit().putInt(Launcher.PREF_FRAMEGEN, multiplier).putInt(FrameGen.PREF_FLOW, flow)
                .putBoolean(FrameGen.PREF_PERF, light).apply();
        try { nativeSetFrameGen(multiplier, flow, light); } catch (UnsatisfiedLinkError ignored) { }
        android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.preferredRefreshRate = refreshFor(fpsLimit());
        getWindow().setAttributes(lp);
    }

    SharedPreferences gamePrefs() { return gamePrefs; }

    boolean perfMode() { return perfMode; }

    /** The in-game switch: frame limit and refresh rate change now, the graphics at the next start. */
    void setPerfMode(boolean on) {
        perfMode = on;
        gamePrefs.edit().putBoolean(Launcher.PREF_PERF, on).remove(PREF_LIVE_FPS).apply();
        int fps = fpsLimit();
        try { nativeSetFpsLimit(fps); } catch (Throwable ignored) { }
        android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.preferredRefreshRate = refreshFor(fps);
        getWindow().setAttributes(lp);
    }

    /** 0 is no limit. */
    int fpsLimit() {
        if (gamePrefs.contains(PREF_LIVE_FPS)) return gamePrefs.getInt(PREF_LIVE_FPS, 60);
        return perfMode ? 0 : gamePrefs.getInt(Launcher.PREF_FPS, 60);
    }

    int lastFpsChoice() { return gamePrefs.getInt(PREF_CHOICE_FPS, 60); }

    void setFpsLimit(int fps) {
        SharedPreferences.Editor e = gamePrefs.edit().putInt(PREF_LIVE_FPS, fps);
        if (fps > 0) e.putInt(PREF_CHOICE_FPS, fps);
        e.apply();
        try { nativeSetFpsLimit(fps); } catch (Throwable ignored) { }
        android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.preferredRefreshRate = refreshFor(fps);
        getWindow().setAttributes(lp);
    }

    String touchMode() { return touchMode; }

    void setTouchMode(String mode) {
        touchMode = mode;
        gamePrefs.edit().putString(Launcher.PREF_TOUCH, mode).apply();
        if (padView != null) padView.applyMode(mode);
    }

    int powerPreset() { return powerPreset; }

    void setPowerPreset(int preset) {
        powerPreset = preset;
        setFpsLimit(PowerPlan.INSTANCE.start(preset));
    }

    int goalMinutes() { return goalMinutes; }

    void setGoalMinutes(int minutes) {
        goalMinutes = minutes;
        bootHandler.removeCallbacks(goalTick);
        if (minutes > 0) {
            goalEnd = System.currentTimeMillis() + minutes * 60_000L;
            bootHandler.postDelayed(goalTick, 20_000);
        }
    }
}
