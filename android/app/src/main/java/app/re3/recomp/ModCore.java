package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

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
        String name = "", version = "", author = "", description = "", screenshot = "";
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
                case "screenshot": case "preview": case "image": case "thumbnail": m.screenshot = v; break;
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

    // ------------------------------------------------------------------ preview image + content tags

    static boolean isImage(String rel) {
        return rel.endsWith(".png") || rel.endsWith(".jpg") || rel.endsWith(".jpeg") || rel.endsWith(".webp")
                || rel.endsWith(".bmp") || rel.endsWith(".gif");
    }

    private static int previewScore(String rel) {
        String name = rel.substring(rel.lastIndexOf('/') + 1);
        int depth = 0;
        for (int i = 0; i < rel.length(); i++) if (rel.charAt(i) == '/') depth++;
        int score = 100 - depth * 10;
        if (name.contains("screenshot") || name.contains("preview")) score += 40;
        else if (name.contains("thumb") || name.contains("cover") || name.contains("banner")) score += 30;
        else if (name.contains("icon") || name.contains("logo")) score += 10;
        return score;
    }

    /**
     * Candidate preview images of an archive, best first. Only images that are not part of the mod payload
     * (never under {@code natives/}) and lie inside the chosen root count. Paths are relative to {@code root}.
     */
    static List<String> previewCandidates(List<String> cleaned, String root) {
        List<String> out = new ArrayList<>();
        for (String f : cleaned) {
            String rel = stripRoot(f, root);
            if (rel == null || !isImage(rel) || rel.startsWith("natives/")) continue;
            if (!out.contains(rel)) out.add(rel);
        }
        out.sort((a, b) -> {
            int d = previewScore(b) - previewScore(a);
            return d != 0 ? d : a.compareTo(b);
        });
        return out.size() > 4 ? new ArrayList<>(out.subList(0, 4)) : out;
    }

    /** The image named by modinfo.ini {@code screenshot=} if present among the candidates, else the best candidate. */
    static String pickPreview(List<String> candidates, String screenshotKey) {
        if (candidates.isEmpty()) return null;
        String key = cleanRel(screenshotKey);
        if (key != null) {
            for (String c : candidates) if (c.equals(key) || c.endsWith("/" + key)) return c;
        }
        return candidates.get(0);
    }

    static final String[] TAG_ORDER = { "skin", "weapon", "ammo", "gameplay", "ui", "audio", "video", "texture", "pak" };

    private static String tagOf(String rel) {
        if (PAK_PATCH.matcher(rel).matches()) return "pak";
        if (rel.contains("/sound/") || rel.endsWith(".wem") || rel.endsWith(".bnk") || rel.contains(".sbnk")) return "audio";
        if (rel.contains("/movie/") || rel.endsWith(".mov") || rel.contains(".bk2")) return "video";
        if (rel.contains("/gui/") || rel.contains("/ui/")) return "ui";
        if (rel.contains("ammo") || rel.contains("bullet") || rel.contains("/item/") || rel.contains("itemdata")) return "ammo";
        if (rel.contains("weapon") || rel.contains("/wp")) return "weapon";
        if (rel.contains("/character/") || rel.contains("/player/") || rel.contains("/costume/") || rel.contains("/pl")
                || rel.contains("/em")) return "skin";
        if (rel.contains(".user.") || rel.contains("/param") || rel.contains("/data/") || rel.contains("/system/")) return "gameplay";
        if (rel.contains(".tex.") || rel.endsWith(".tex")) return "texture";
        if (rel.contains(".mesh.") || rel.contains(".mdf2")) return "skin";
        return null;
    }

    /** Best-effort content tags (most files first, at most three). This is a heuristic on file paths, not a guarantee. */
    static List<String> classify(List<String> rels) {
        Map<String, Integer> n = new LinkedHashMap<>();
        for (String t : TAG_ORDER) n.put(t, 0);
        for (String r : rels) { String t = tagOf(r); if (t != null) n.merge(t, 1, Integer::sum); }
        List<String> tags = new ArrayList<>();
        for (String t : TAG_ORDER) if (n.get(t) > 0) tags.add(t);
        tags.sort((a, b) -> n.get(b) - n.get(a));   // stable: ties keep TAG_ORDER
        return tags.size() > 3 ? new ArrayList<>(tags.subList(0, 3)) : tags;
    }

    /** True when the mod is loose natives only and edits gameplay data, which may also need a PAK patch (see docs/MODS.md). */
    static boolean mayNeedPakPatch(List<String> rels) {
        boolean natives = false, pak = false, data = false;
        for (String r : rels) {
            if (PAK_PATCH.matcher(r).matches()) pak = true;
            else if (r.startsWith("natives/")) { natives = true; String t = tagOf(r); if ("gameplay".equals(t) || "ammo".equals(t) || "weapon".equals(t)) data = true; }
        }
        return natives && data && !pak;
    }
}
