package ch.plum.re2recomp;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Frame generation choices. Two engines: the bundled win-fg layer, and LSFG, which needs the player's own Lossless.dll
 * from Lossless Scaling. The DLL is only read on the device to translate its shaders.
 */
final class FrameGen {
    static final String PREF_ENGINE = "fg_engine";      // winfg | lsfg
    static final String PREF_FLOW = "lsfg_flow";        // 25..100 percent of the picture used for motion
    static final String PREF_PERF = "lsfg_perf";        // lighter model
    private static final long LIMIT = 64L << 20;

    private FrameGen() {}

    private static File dir(Context c) { return new File(c.getFilesDir(), "lsfg"); }
    static File dll(Context c) { return new File(dir(c), "Lossless.dll"); }
    static File cache(Context c) { return new File(dir(c), "shaders.cache"); }
    static boolean hasDll(Context c) { return dll(c).isFile(); }

    static boolean lsfg(Context c, SharedPreferences p) {
        return "lsfg".equals(engine(p)) && hasDll(c);
    }

    /** Older builds stored the engine as a number (0 win-fg, 1 LSFG); reading that as text crashed. */
    static String engine(SharedPreferences p) {
        Object v = p.getAll().get(PREF_ENGINE);
        if (v instanceof String) return (String) v;
        String s = Integer.valueOf(1).equals(v) ? "lsfg" : "winfg";
        if (v != null) p.edit().putString(PREF_ENGINE, s).apply();
        return s;
    }

    static int multiplier(SharedPreferences p) { return p.getInt(Launcher.PREF_FRAMEGEN, 0); }
    static int flow(SharedPreferences p) { return Math.max(25, Math.min(100, p.getInt(PREF_FLOW, 50))); }
    static boolean light(SharedPreferences p) { return p.getBoolean(PREF_PERF, true); }

    /** Copies a picked Lossless.dll into the app. Not for the main thread. */
    static void importDll(Context c, Uri uri) throws IOException {
        File d = dir(c);
        d.mkdirs();
        File part = new File(d, "Lossless.dll.part");
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException(String.valueOf(uri));
            try (OutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[65536];
                long total = 0;
                for (int n; (n = in.read(buf)) > 0; ) {
                    if (total == 0 && (n < 2 || buf[0] != 'M' || buf[1] != 'Z'))
                        throw new IOException(c.getString(R.string.fg_not_dll));
                    total += n;
                    if (total > LIMIT) throw new IOException(c.getString(R.string.fg_not_dll));
                    out.write(buf, 0, n);
                }
                if (total == 0) throw new IOException(c.getString(R.string.fg_not_dll));
            }
            cache(c).delete();                  // translated from the previous DLL
            if (!part.renameTo(dll(c))) throw new IOException(part.getPath());
        } finally {
            part.delete();
        }
    }

    static void remove(Context c) {
        dll(c).delete();
        cache(c).delete();
    }
}
