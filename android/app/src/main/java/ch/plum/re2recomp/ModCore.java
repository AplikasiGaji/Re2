package ch.plum.re2recomp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Android-free logic of the mod manager: archive layout detection (Fluffy-style RE Engine mods),
 * path sanitising and load-order resolution. Kept dependency-free so it can be unit tested with plain javac.
 *
 * A usable payload for this DX11 build is
 *   - loose files under {@code natives/x64/...}, or
 *   - PAK mods (any file name; they are installed as the next free game patch).
 * Everything else (readme, screenshots, modinfo.ini) is metadata and is not installed.
 */
final class ModCore {
    private ModCore() { }

    static final class Meta {
        String category = "";
        String name = "", version = "", author = "", description = "";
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

    /** Payload, relative to a mod root: DX11 (non-RT) loose files, or a PAK lying directly in the root. */
    /** The loose-file tree of the game being modded: RE2 DX11 uses natives/x64, RE3 natives/stm. */
    static String natives = "natives/x64/";

    static boolean isPayloadPath(String rel) {
        if (rel.startsWith(natives)) return true;
        return rel.indexOf('/') < 0 && rel.endsWith(".pak");
    }

    /** natives/stm is the ray-tracing build: other file formats, which the DX11 build cannot read. */
    static boolean isRayTracingPath(String rel) {
        return rel.startsWith("natives/stm/") || rel.contains("/natives/stm/");
    }

    /** DLL / REFramework / Lua plug-ins need a real Windows loader and cannot run here. */
    static boolean isUnsupported(String rel) {
        return rel.endsWith(".dll") || rel.endsWith(".lua") || rel.endsWith(".exe")
                || rel.startsWith("reframework/") || rel.contains("/reframework/");
    }

    /**
     * Every folder of the archive that is a mod of its own, as Fluffy lists each variant separately: the folder
     * above a natives/x64 tree, or one that holds a PAK.
     * @param cleaned already cleaned (lower-case) file paths
     * @return the roots, sorted; empty when the archive holds no usable payload
     */
    static List<String> roots(List<String> cleaned) {
        java.util.TreeSet<String> out = new java.util.TreeSet<>();
        for (String f : cleaned) {
            if (isUnsupported(f)) continue;
            int at = ("/" + f).indexOf("/" + natives);
            if (at >= 0) out.add(at == 0 ? "" : f.substring(0, at - 1));
            else if (f.endsWith(".pak") && ("/" + f).indexOf("/natives/") < 0)
                out.add(f.substring(0, Math.max(0, f.lastIndexOf('/'))));
        }
        return new ArrayList<>(out);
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
                case "category": m.category = v; break;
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
