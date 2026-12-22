package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;

/**
 * Play time bookkeeping. The game runs in its own process (":game") and is killed on exit, so it only drops a tiny
 * session file ({@code start=..} / {@code end=..}); the launcher folds it into SharedPreferences when it is back.
 */
final class PlayStats {
    static final String PREF_TOTAL = "play_total_ms", PREF_LAST = "play_last_ms";
    private static final long MIN_SESSION = 15_000L, MAX_SESSION = 24L * 3600_000L;

    static File sessionFile(File userDir) { return new File(userDir, "session.txt"); }

    /** Called from the game process. */
    static void write(File userDir, long start, long end) {
        try (FileWriter w = new FileWriter(sessionFile(userDir), false)) {
            w.write("start=" + start + "\nend=" + end + "\n");
        } catch (IOException ignored) { }
    }

    /** Adds a finished session to the stored totals. Returns the session length in ms, or 0 if there was none. */
    static long collect(File userDir, SharedPreferences p) {
        File f = sessionFile(userDir);
        if (!f.isFile()) return 0;
        long start = 0, end = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("start=")) start = Long.parseLong(line.substring(6).trim());
                else if (line.startsWith("end=")) end = Long.parseLong(line.substring(4).trim());
            }
        } catch (Exception e) { f.delete(); return 0; }
        f.delete();
        long len = end - start;
        if (start <= 0 || len < MIN_SESSION) return 0;
        len = Math.min(len, MAX_SESSION);
        p.edit().putLong(PREF_TOTAL, p.getLong(PREF_TOTAL, 0) + len).putLong(PREF_LAST, end).apply();
        return len;
    }

    static String duration(long ms, String hourFmt, String minFmt) {
        long min = Math.max(1, ms / 60000);
        return min >= 60 ? String.format(java.util.Locale.ROOT, hourFmt, min / 60, min % 60) : String.format(java.util.Locale.ROOT, minFmt, min);
    }
}
