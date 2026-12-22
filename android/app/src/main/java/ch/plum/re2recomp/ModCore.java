package ch.plum.re2recomp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Android-free logic of the mod manager: archive layout detection (Fluffy-style RE Engine mods),
 * path sanitising and load-order resolution. Kept dependency-free so it can be unit tested with plain javac.
 *
 * A usable RE Engine mod payload is either
 *   - loose files under {@code natives/...} (e.g. natives/stm/...), or
 *   - PAK patches next to the exe ({@code re_chunk_000.pak.patch_001.pak}).
 * Everything else (readme, screenshots, modinfo.ini) is metadata and is not installed.
 */
final class ModCore {
    private ModCore() { }

    static final Pattern PAK_PATCH = Pattern.compile("re_chunk_\\d{3}\\.pak(\\.patch_\\d{3}\\.pak)?");

    static final class Meta {
        String name = "", version = "", author = "", description = "";
    }

    static final class Layout {
        /** Directory prefix to strip from entries (lower-case, no trailing slash, may be empty). */
        final String root;
        /** Non-null when several equally shallow candidate roots existed; the one chosen is {@link #root}. */
        final List<String> alternatives;
        Layout(String root, List<String> alternatives) { this.root = root; this.alternatives = alternatives; }
    }

    /** Sanitises an archive path: unix separators, lower-case (Windows semantics), no traversal. Returns null if unsafe/empty. */
    static String cleanRel(String raw) {
        if (raw == null) return null;
        String s = raw.replace('\\', '/');
        while (s.startsWith("/")) s = s.substring(1);
        if (s.isEmpty() || s.indexOf('\0') >= 0) return null;
        StringBuilder out = new StringBuilder();
        for (String part : s.split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..") || part.indexOf(':') >= 0) return null;
            if (out.length() > 0) out.append('/');
            out.append(part.toLowerCase(Locale.ROOT));
        }
        return out.length() == 0 ? null : out.toString();
    }

    static boolean isPayloadPath(String rel) {
        if (rel.startsWith("natives/") && !rel.endsWith("/")) return true;
        return PAK_PATCH.matcher(rel).matches();
    }

    /** DLL / REFramework / Lua plug-ins need a real Windows loader and cannot run here. */
    static boolean isUnsupported(String rel) {
        return rel.endsWith(".dll") || rel.endsWith(".lua") || rel.endsWith(".exe")
                || rel.startsWith("reframework/") || rel.contains("/reframework/");
    }

    /**
     * Finds the folder inside the archive that plays the role of the game folder.
     * @param cleaned already cleaned (lower-case) file paths
     * @return the layout, or null if the archive holds no recognisable mod payload
     */
    static Layout detectRoot(List<String> cleaned) {
        int best = Integer.MAX_VALUE;
        List<String> roots = new ArrayList<>();
        for (String f : cleaned) {
            String[] c = f.split("/");
            int cut = -1;
            for (int i = 0; i < c.length - 1; i++) {
                if (c[i].equals("natives")) { cut = i; break; }
            }
            if (cut < 0 && PAK_PATCH.matcher(c[c.length - 1]).matches()) cut = c.length - 1;
            if (cut < 0) continue;
            if (cut > best) continue;
            StringBuilder p = new StringBuilder();
            for (int i = 0; i < cut; i++) { if (i > 0) p.append('/'); p.append(c[i]); }
            if (cut < best) { best = cut; roots.clear(); }
            if (!roots.contains(p.toString())) roots.add(p.toString());
        }
        if (roots.isEmpty()) return null;
        java.util.Collections.sort(roots);
        List<String> alts = roots.size() > 1 ? roots.subList(1, roots.size()) : new ArrayList<String>();
        return new Layout(roots.get(0), new ArrayList<>(alts));
    }

    /** Returns the path relative to the chosen root, or null if the entry lies outside it. */
    static String stripRoot(String rel, String root) {
        if (root.isEmpty()) return rel;
        return rel.startsWith(root + "/") ? rel.substring(root.length() + 1) : null;
    }

    /** Parses Fluffy's modinfo.ini (key=value lines; name / version / author / description). */
    static Meta parseModInfo(String text) {
        Meta m = new Meta();
        if (text == null) return m;
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        for (String line : text.split("\r?\n")) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String v = line.substring(eq + 1).trim();
            switch (k) {
                case "name": m.name = v; break;
                case "version": m.version = v; break;
                case "author": m.author = v; break;
                case "description": m.description = v; break;
                default: break;
            }
        }
        return m;
    }

    static final class Plan {
        /** rel path -> index (into the input list) of the mod that wins it. */
        final Map<String, Integer> winner = new LinkedHashMap<>();
        /** number of rel paths claimed by more than one mod. */
        int overridden;
    }

    /** Load-order resolution: mods are given lowest priority first; the last mod owning a path wins. */
    static Plan plan(List<List<String>> filesPerMod) {
        Plan p = new Plan();
        for (int i = 0; i < filesPerMod.size(); i++) {
            for (String rel : filesPerMod.get(i)) {
                if (p.winner.put(rel, i) != null) p.overridden++;
            }
        }
        return p;
    }

    /**
     * Files shared by each pair of mods. Key "i:j" (i &lt; j, indexes into the input list), value = shared rel paths (sorted).
     * Mods are in load order, so for a pair the higher index wins.
     */
    static Map<String, List<String>> sharedFiles(List<List<String>> filesPerMod) {
        Map<String, List<Integer>> owners = new LinkedHashMap<>();
        for (int i = 0; i < filesPerMod.size(); i++)
            for (String rel : filesPerMod.get(i)) owners.computeIfAbsent(rel, k -> new ArrayList<>()).add(i);
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Map.Entry<String, List<Integer>> e : owners.entrySet()) {
            List<Integer> o = e.getValue();
            for (int a = 0; a < o.size(); a++)
                for (int b = a + 1; b < o.size(); b++)
                    out.computeIfAbsent(o.get(a) + ":" + o.get(b), k -> new ArrayList<>()).add(e.getKey());
        }
        for (List<String> l : out.values()) java.util.Collections.sort(l);
        return out;
    }
}
