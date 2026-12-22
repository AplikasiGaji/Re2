package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java planning of a PC save import. Understands the Steam layouts
 * {@code userdata/<account>/952060/remote/win64_save/*}, a bare {@code remote/} or {@code win64_save/} folder,
 * a ZIP of any of those, and loose {@code data*.bin} files. The Steam shim stores files flat, with '/' replaced
 * by '_', so {@code win64_save/data00-1.bin} becomes {@code win64_save_data00-1.bin}.
 */
final class SaveCore {
    static final String APPID = "952060";
    static final long STEAM_BASE = 76561197960265728L;

    static final class Plan {
        /** source path -> flat destination file name (insertion ordered). */
        final Map<String, String> files = new LinkedHashMap<>();
        /** SteamID64 as decimal string, or null when the path did not reveal the account. */
        String steamId64;
        int accountsFound;
    }

    private static boolean isDigits(String s, int min, int max) {
        if (s.length() < min || s.length() > max) return false;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        return true;
    }

    /** Folder name -> SteamID64, accepting either a 32-bit account id or a full 17-digit SteamID64. */
    static String toSteamId64(String seg) {
        if (isDigits(seg, 17, 17)) {
            try { if (Long.parseLong(seg) >= STEAM_BASE) return seg; } catch (NumberFormatException ignored) { }
            return null;
        }
        if (isDigits(seg, 3, 10)) {
            long v = Long.parseLong(seg);
            if (v > 0 && v < 0xFFFFFFFFL) return Long.toString(STEAM_BASE + v);
        }
        return null;
    }

    static Plan plan(List<String> rawPaths, Map<String, Long> sizes) {
        Plan plan = new Plan();
        List<String[]> items = new ArrayList<>(); // {original, normalized}
        for (String p : rawPaths) {
            String n = p.replace('\\', '/');
            while (n.startsWith("/")) n = n.substring(1);
            if (n.isEmpty() || n.endsWith("/") || n.contains("..")) continue;
            String lo = n.toLowerCase(Locale.ROOT);
            if (lo.endsWith(".vdf") || lo.endsWith(".txt") || lo.endsWith(".log")) continue;
            if (sizes != null) { Long sz = sizes.get(p); if (sz != null && (sz <= 0 || sz > (256L << 20))) continue; }
            items.add(new String[] { p, n });
        }

        // 1) Work out which Steam account(s) appear: .../<account>/952060/...
        Map<String, Integer> acctCount = new HashMap<>();
        for (String[] it : items) {
            String[] seg = it[1].split("/");
            for (int i = 1; i < seg.length; i++) {
                if (seg[i].equals(APPID)) {
                    String id = toSteamId64(seg[i - 1]);
                    if (id != null) acctCount.merge(id, 1, Integer::sum);
                }
            }
        }
        plan.accountsFound = acctCount.size();
        String best = null; int bestN = -1;
        for (Map.Entry<String, Integer> e : acctCount.entrySet())
            if (e.getValue() > bestN) { best = e.getKey(); bestN = e.getValue(); }
        plan.steamId64 = best;

        // 2) Map each file to a flat name, preferring 'remote/', then 'win64_save/', then loose *.bin
        for (String[] it : items) {
            String n = it[1];
            String[] seg = n.split("/");
            if (best != null) {
                // keep only the chosen account when the path names one
                String acct = null;
                for (int i = 1; i < seg.length; i++) if (seg[i].equals(APPID)) acct = toSteamId64(seg[i - 1]);
                if (acct == null || !acct.equals(best)) continue;
            }
            String flat = null;
            for (int i = 0; i < seg.length - 1 && flat == null; i++) {
                if (seg[i].equalsIgnoreCase("remote")) flat = join(seg, i + 1);
            }
            for (int i = 0; i < seg.length - 1 && flat == null; i++) {
                if (seg[i].equalsIgnoreCase("win64_save")) flat = join(seg, i);
            }
            if (flat == null) {
                String name = seg[seg.length - 1];
                String lo = name.toLowerCase(Locale.ROOT);
                if (lo.endsWith(".bin") || lo.startsWith("data")) flat = "win64_save_" + name;
            }
            if (flat != null && !flat.isEmpty()) plan.files.put(it[0], flat);
        }
        return plan;
    }

    private static String join(String[] seg, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < seg.length; i++) { if (sb.length() > 0) sb.append('_'); sb.append(seg[i]); }
        return sb.toString();
    }
}
