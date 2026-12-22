package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;
import android.system.Os;
import android.system.OsConstants;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Locale;

/**
 * In-game performance overlay. Frame rate comes from the native present counter (the same one that hides the boot
 * indicator), so it is the game's real frame rate, not the display refresh rate. Mask bits: 1 fps, 2 cpu, 4 ram, 8 battery.
 */
final class HudOverlay {
    static final int FPS = 1, CPU = 2, RAM = 4, BATT = 8;

    private final Activity act;
    private final int mask;
    private final TextView view;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean running;
    private long lastPresents = -1, lastT, lastCpuTicks = -1, lastCpuT;
    private int tick;
    private String ramText = "";
    private final long clkTck;

    HudOverlay(Activity a, int mask) {
        act = a;
        this.mask = mask;
        float d = a.getResources().getDisplayMetrics().density;
        view = new TextView(a);
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        view.setTextColor(Color.WHITE);
        view.setShadowLayer(2f, 0f, 0f, Color.BLACK);
        view.setGravity(Gravity.START);
        view.setPadding(Math.round(9 * d), Math.round(6 * d), Math.round(9 * d), Math.round(6 * d));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x99000000);
        g.setCornerRadius(8 * d);
        view.setBackground(g);
        view.setClickable(false);
        view.setFocusable(false);
        long t = 100;
        try { t = Os.sysconf(OsConstants._SC_CLK_TCK); } catch (Throwable ignored) { }
        clkTck = t > 0 ? t : 100;
    }

    TextView view() { return view; }

    void start() {
        if (running) return;
        running = true;
        h.postDelayed(loop, 1000);
    }

    void stop() { running = false; h.removeCallbacks(loop); }

    private final Runnable loop = new Runnable() {
        @Override public void run() {
            if (!running) return;
            update();
            h.postDelayed(this, 1000);
        }
    };

    private long cpuTicks() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/stat"))) {
            String s = r.readLine();
            if (s == null) return -1;
            String[] f = s.substring(s.lastIndexOf(')') + 2).split(" ");
            return Long.parseLong(f[11]) + Long.parseLong(f[12]);
        } catch (Exception e) { return -1; }
    }

    private void update() {
        long now = System.nanoTime();
        StringBuilder sb = new StringBuilder();
        if ((mask & FPS) != 0) {
            long presents = -1;
            try {
                long[] st = Re2Activity.nativeBootStats();
                if (st != null && st.length >= 3) presents = st[2];
            } catch (Throwable ignored) { }
            if (presents >= 0 && lastPresents >= 0 && now > lastT) {
                double dt = (now - lastT) / 1e9, fps = (presents - lastPresents) / dt;
                sb.append(fps > 0.5 ? String.format(Locale.ROOT, "FPS %3.0f  %4.1f ms", fps, 1000.0 / fps) : "FPS  --");
            } else sb.append("FPS  --");
            lastPresents = presents; lastT = now;
        }
        if ((mask & CPU) != 0) {
            long t = cpuTicks();
            if (t >= 0 && lastCpuTicks >= 0 && now > lastCpuT) {
                double secs = (t - lastCpuTicks) / (double) clkTck, dt = (now - lastCpuT) / 1e9;
                if (sb.length() > 0) sb.append('\n');
                sb.append(String.format(Locale.ROOT, "CPU %3.0f%%", secs / dt * 100.0));
            }
            lastCpuTicks = t; lastCpuT = now;
        }
        if ((mask & RAM) != 0) {
            if (tick % 2 == 0) {
                try { Debug.MemoryInfo mi = new Debug.MemoryInfo(); Debug.getMemoryInfo(mi); ramText = String.format(Locale.ROOT, "RAM %d MB", mi.getTotalPss() / 1024); }
                catch (Throwable ignored) { }
            }
            if (!ramText.isEmpty()) { if (sb.length() > 0) sb.append('\n'); sb.append(ramText); }
        }
        if ((mask & BATT) != 0) {
            try {
                Intent b = act.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (b != null) {
                    int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    float temp = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f;
                    int mv = b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
                    BatteryManager bm = (BatteryManager) act.getSystemService(Context.BATTERY_SERVICE);
                    long cur = bm != null ? bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) : 0;
                    double amps = Math.abs(cur) < 20000 ? Math.abs(cur) / 1e3 : Math.abs(cur) / 1e6; // some devices report mA, most µA
                    double watts = amps * mv / 1e3;
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(String.format(Locale.ROOT, "BAT %d%%  %.1f\u00B0C", level * 100 / Math.max(1, scale), temp));
                    if (watts > 0.05 && watts < 60) sb.append(String.format(Locale.ROOT, "  %.1f W", watts));
                }
            } catch (Throwable ignored) { }
        }
        tick++;
        view.setText(sb.toString());
    }
}
