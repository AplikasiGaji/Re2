package ch.plum.re2recomp;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.util.Locale;

/** What phone this is, for the About page. */
final class DeviceInfo {
    private static final String[][] SOCS = {
            {"SM8850", "Snapdragon 8 Elite Gen 5"}, {"SM8750", "Snapdragon 8 Elite"}, {"SM8735", "Snapdragon 8s Gen 4"},
            {"SM8650", "Snapdragon 8 Gen 3"}, {"SM8635", "Snapdragon 8s Gen 3"}, {"SM8550", "Snapdragon 8 Gen 2"},
            {"SM8475", "Snapdragon 8+ Gen 1"}, {"SM8450", "Snapdragon 8 Gen 1"}, {"SM8350", "Snapdragon 888"},
            {"SM8250", "Snapdragon 865 / 870"}, {"SM7675", "Snapdragon 7+ Gen 3"}, {"SM7635", "Snapdragon 7s Gen 3"},
            {"SM7550", "Snapdragon 7 Gen 3"}, {"SM7475", "Snapdragon 7+ Gen 2"}, {"SM7450", "Snapdragon 7 Gen 1"},
            {"MT6991", "Dimensity 9400"}, {"MT6989", "Dimensity 9300"}, {"MT6985", "Dimensity 9200"},
            {"MT6983", "Dimensity 9000"},
    };

    private DeviceInfo() {}

    static String phone() {
        String maker = Build.MANUFACTURER, model = Build.MODEL;
        return model.toLowerCase(Locale.ROOT).startsWith(maker.toLowerCase(Locale.ROOT)) ? model : maker + " " + model;
    }

    static String processor() {
        if (Build.VERSION.SDK_INT < 31) return Build.HARDWARE;
        String model = Build.SOC_MODEL;
        for (String[] s : SOCS) if (model.startsWith(s[0])) return s[1];
        return (Build.SOC_MANUFACTURER + " " + model).trim();
    }

    static String memory(Context c) {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(m);
        return String.format(Locale.US, "%.1f GB", m.totalMem / 1073741824.0);
    }

    @SuppressWarnings("deprecation")
    static String screen(Context c) {
        DisplayMetrics d = new DisplayMetrics();
        ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(d);
        return d.widthPixels + " × " + d.heightPixels;
    }
}
