package ch.plum.re2recomp;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.system.ErrnoException;
import android.system.Os;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Mod manager that installs the way Fluffy Mod Manager does. Mods live in {@code <user>/mods/<id>/files/}.
 *
 * Loose {@code natives/x64/...} (RE3: {@code natives/stm/...}) files go into {@code <user>/game_overlay/}, and the matching entries of the game's
 * PAKs are invalidated (see {@link PakFile}) so the engine reads the loose file. PAK mods are copied into the game
 * folder as the next free {@code re_chunk_000.pak.patch_NNN.pak}. Both are journaled and undone before every apply,
 * so disabling or deleting all mods gives back the imported files byte for byte.
 * DLL / REFramework / Lua plug-ins are reported and skipped.
 */
final class ModManager {
    static final class Mod {
        String id, name = "", version = "", author = "", description = "", category = "";
        boolean enabled;
        int files, unsupported;
        long bytes;
    }

    static final class ApplyReport {
        int active, skippedForeign, overridden;
        /** PAK entries switched off for loose files, PAK mods installed as patches. */
        int invalidated, paks;
        /** Game PAKs whose entry table cannot be edited. */
        int lockedPaks;
        /** Enabled mods of which not one file exists in the game: likely made for another game or version. */
        final List<String> noMatch = new ArrayList<>();
    }

    /** Two mods that ship the same file(s). The mod that is later in the load order wins. */
    static final class Conflict {
        String loserId, loserName, winnerId, winnerName;
        int count;
        List<String> files = new ArrayList<>();
        /** true when both mods are enabled, i.e. the loser is actually being overridden right now. */
        boolean active;
    }

    static final class ImportResult {
        final List<Mod> mods = new ArrayList<>();
    }

    /** An error with a localised message (string resource + args) that the UI can show directly. */
    static final class ModError extends IOException {
        final int res;
        final Object[] args;
        ModError(int res, Object... args) { super("mod error " + res); this.res = res; this.args = args; }
    }

    private static final Object LOCK = new Object();
    private static final int MAX_INFO = 64 * 1024;

    private final File root, overlay, gameDir, indexFile, installedFile, journalFile;

    ModManager(File userDir, File gameDir) {
        this.gameDir = gameDir;
        root = new File(userDir, "mods");
        overlay = new File(userDir, "game_overlay");
        indexFile = new File(root, "index.json");
        installedFile = new File(root, "installed.json");
        journalFile = new File(root, "invalidated.json");
    }

    // ------------------------------------------------------------------ index

    List<Mod> list() {
        synchronized (LOCK) { return readIndex(); }
    }

    private List<Mod> readIndex() {
        List<Mod> out = new ArrayList<>();
        try {
            if (!indexFile.isFile()) return out;
            JSONArray a = new JSONArray(new String(readAll(indexFile), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Mod m = new Mod();
                m.id = o.getString("id");
                m.name = o.optString("name");
                m.version = o.optString("version");
                m.author = o.optString("author");
                m.description = o.optString("description");
                m.category = o.optString("category");
                m.enabled = o.optBoolean("enabled", false);
                m.files = o.optInt("files");
                m.bytes = o.optLong("bytes");
                m.unsupported = o.optInt("unsupported");
                if (new File(root, m.id).isDirectory()) out.add(m);
            }
        } catch (IOException | JSONException e) {
            // unreadable index: start empty; mod folders stay on disk
        }
        return out;
    }

    private void writeIndex(List<Mod> mods) throws IOException {
        try {
            JSONArray a = new JSONArray();
            for (Mod m : mods) {
                JSONObject o = new JSONObject();
                o.put("id", m.id).put("name", m.name).put("version", m.version).put("author", m.author)
                        .put("description", m.description).put("enabled", m.enabled).put("files", m.files)
                        .put("bytes", m.bytes).put("category", m.category).put("unsupported", m.unsupported);
                a.put(o);
            }
            writeAtomic(indexFile, a.toString());
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private Map<String, String> readInstalled() {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            if (!installedFile.isFile()) return out;
            JSONObject o = new JSONObject(new String(readAll(installedFile), StandardCharsets.UTF_8));
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) { String k = it.next(); out.put(k, o.optString(k)); }
        } catch (IOException | JSONException e) {
            // treat as nothing installed
        }
        return out;
    }

    private void writeInstalled(Map<String, String> m) throws IOException {
        try {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, String> e : m.entrySet()) o.put(e.getKey(), e.getValue());
            writeAtomic(installedFile, o.toString());
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    // ------------------------------------------------------------------ import

    /** Imports a mod archive (ZIP). Every variant in it becomes a mod of its own, added disabled. */
    ImportResult importZip(ContentResolver cr, Uri uri, String displayName) throws IOException {
        synchronized (LOCK) {
            List<String> names = new ArrayList<>();
            try (InputStream in = cr.openInputStream(uri)) {
                if (in == null) throw new ModError(R.string.mods_err_unreadable);
                try (ZipInputStream z = new ZipInputStream(new BufferedInputStream(in, 1 << 16))) {
                    ZipEntry e;
                    while ((e = z.getNextEntry()) != null) {
                        if (e.isDirectory()) continue;
                        String c = ModCore.cleanRel(e.getName());
                        if (c != null) names.add(c);
                    }
                }
            }
            if (names.isEmpty()) throw new ModError(R.string.mods_err_not_zip);
            Staging st = new Staging(names);
            try {
                try (InputStream in = cr.openInputStream(uri)) {
                    if (in == null) throw new ModError(R.string.mods_err_unreadable);
                    try (ZipInputStream z = new ZipInputStream(new BufferedInputStream(in, 1 << 16))) {
                        ZipEntry e;
                        while ((e = z.getNextEntry()) != null) {
                            if (e.isDirectory()) continue;
                            String c = ModCore.cleanRel(e.getName());
                            if (c != null) st.take(c, z);
                        }
                    }
                }
                return st.register(displayName);
            } catch (IOException | RuntimeException e) {
                st.discard();
                throw e;
            }
        }
    }

    /** Imports an already extracted mod folder chosen through the Storage Access Framework. */
    ImportResult importTree(ContentResolver cr, Uri tree, String displayName) throws IOException {
        synchronized (LOCK) {
            List<String[]> docs = new ArrayList<>();   // {docId, cleaned rel}
            listTree(cr, tree, DocumentsContract.getTreeDocumentId(tree), "", docs, 0);
            List<String> names = new ArrayList<>();
            for (String[] d : docs) names.add(d[1]);
            Staging st = new Staging(names);
            try {
                for (String[] d : docs) {
                    if (!st.wants(d[1])) continue;
                    try (InputStream in = cr.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, d[0]))) {
                        if (in == null) throw new ModError(R.string.mods_err_unreadable);
                        st.take(d[1], in);
                    }
                }
                return st.register(displayName);
            } catch (IOException | RuntimeException e) {
                st.discard();
                throw e;
            }
        }
    }

    /** One import in progress: a library folder per mod root found in the source. */
    private final class Staging {
        private final List<String> roots;
        private final File[] dirs;
        private final ModCore.Meta[] meta;
        private final int[] count;
        private final long[] bytes;
        private int unsupported;
        private ModCore.Meta topMeta;
        // true = natives/stm (RE3 and RE4)
        private final boolean re3 = GameContent.childCI(gameDir, "re3.exe") != null
                || GameContent.childCI(gameDir, "re4.exe") != null;

        Staging(List<String> names) throws IOException {
            roots = ModCore.roots(names, re3);
            if (roots.isEmpty()) {
                for (String n : names) if (ModCore.isRayTracingPath(n, re3)) throw new ModError(R.string.mods_err_rt_only);
                throw new ModError(R.string.mods_err_no_payload);
            }
            for (String n : names) if (ModCore.isUnsupported(n)) unsupported++;
            dirs = new File[roots.size()];
            meta = new ModCore.Meta[roots.size()];
            count = new int[roots.size()];
            bytes = new long[roots.size()];
        }

        final java.util.Map<String, byte[]> shots = new java.util.HashMap<>();

        private boolean isImage(String rel) {
            return rel != null && rel.indexOf('/') < 0 && rel.toLowerCase(java.util.Locale.ROOT).matches(".*\\.(png|jpe?g)");
        }

        boolean wants(String path) {
            for (String r : roots) if (isImage(ModCore.stripRoot(path, r))) return true;
            if (path.equals("modinfo.ini")) return true;
            for (String r : roots) {
                String rel = ModCore.stripRoot(path, r);
                if (rel != null && (rel.equals("modinfo.ini") || ModCore.isPayloadPath(rel, re3))) return true;
            }
            return false;
        }

        void take(String path, InputStream in) throws IOException {
            for (int i = 0; i < roots.size(); i++) {
                String rel = ModCore.stripRoot(path, roots.get(i));
                if (rel == null) continue;
                if (isImage(rel)) {
                    java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[65536];
                    for (int n; b.size() <= 8 << 20 && (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                    if (b.size() <= 8 << 20) shots.put(roots.get(i), b.toByteArray());
                    return;
                }
                if (rel.equals("modinfo.ini")) { meta[i] = ModCore.parseModInfo(readLimited(in)); return; }
                if (!ModCore.isPayloadPath(rel, re3) || ModCore.isUnsupported(rel)) continue;
                if (dirs[i] == null) dirs[i] = newModDir();
                File files = new File(dirs[i], "files");
                rel = ModCore.toGameTree(rel, re3);
                bytes[i] += writeEntry(in, files, rel);
                if (rel.endsWith(".pak") && !PakFile.isPak(new File(files, rel))) throw new ModError(R.string.mods_err_bad_pak, rel);
                count[i]++;
                return;
            }
            if (path.equals("modinfo.ini")) topMeta = ModCore.parseModInfo(readLimited(in));
        }

        ImportResult register(String displayName) throws IOException {
            ImportResult r = new ImportResult();
            List<Mod> all = readIndex();
            for (int i = 0; i < roots.size(); i++) {
                if (count[i] == 0) continue;
                ModCore.Meta info = meta[i] != null ? meta[i] : roots.size() == 1 && topMeta != null ? topMeta : new ModCore.Meta();
                Mod m = new Mod();
                m.id = dirs[i].getName();
                String folder = roots.get(i).substring(roots.get(i).lastIndexOf('/') + 1);
                m.name = !info.name.isEmpty() ? info.name
                        : roots.size() > 1 && !folder.isEmpty() ? folder : stripExt(displayName);
                if (m.name.isEmpty()) m.name = m.id;
                m.version = info.version;
                m.author = info.author;
                m.description = info.description;
                m.category = info.category;
                byte[] img = shots.get(roots.get(i));
                if (img != null) try (java.io.FileOutputStream o = new java.io.FileOutputStream(new File(dirs[i], "screenshot"))) { o.write(img); }
                m.files = count[i];
                m.bytes = bytes[i];
                m.unsupported = r.mods.isEmpty() ? unsupported : 0;
                all.add(m);
                r.mods.add(m);
            }
            if (r.mods.isEmpty()) throw new ModError(R.string.mods_err_no_payload);
            writeIndex(all);
            return r;
        }

        void discard() {
            for (File d : dirs) if (d != null) deleteRecursive(d);
        }
    }

    private void listTree(ContentResolver cr, Uri tree, String docId, String prefix, List<String[]> out, int depth) throws IOException {
        if (depth > 24) return;
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        List<String[]> dirs = new ArrayList<>();
        try (Cursor c = cr.query(kids, new String[] {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE }, null, null, null)) {
            if (c == null) throw new ModError(R.string.mods_err_unreadable);
            while (c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (name == null) continue;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) dirs.add(new String[] { id, name });
                else {
                    String rel = ModCore.cleanRel(prefix + name);
                    if (rel != null) out.add(new String[] { id, rel });
                }
            }
        }
        for (String[] d : dirs) listTree(cr, tree, d[0], prefix + d[1] + "/", out, depth + 1);
    }

    private File newModDir() throws IOException {
        root.mkdirs();
        String id = Long.toString(System.currentTimeMillis(), 36);
        File dir = new File(root, id);
        for (int i = 1; dir.exists(); i++) dir = new File(root, id + "-" + i);
        if (!new File(dir, "files").mkdirs()) throw new IOException("cannot create " + dir);
        return dir;
    }

    // ------------------------------------------------------------------ mod operations

    ApplyReport setEnabled(String id, boolean on) throws IOException {
        synchronized (LOCK) {
            List<Mod> all = readIndex();
            for (Mod m : all) if (m.id.equals(id)) m.enabled = on;
            writeIndex(all);
            return apply();
        }
    }

    /** Moves a mod in the load order by delta positions. Later entries override earlier ones. */
    ApplyReport move(String id, int delta) throws IOException {
        synchronized (LOCK) {
            List<Mod> all = readIndex();
            int i = -1;
            for (int k = 0; k < all.size(); k++) if (all.get(k).id.equals(id)) i = k;
            int j = i + delta;
            if (i < 0 || j < 0 || j >= all.size()) return apply();
            Mod m = all.remove(i);
            all.add(j, m);
            writeIndex(all);
            return apply();
        }
    }

    /** Fluffy's "Enable all" and "Uninstall all". */
    ApplyReport setAll(boolean on) throws IOException {
        synchronized (LOCK) {
            List<Mod> all = readIndex();
            for (Mod m : all) m.enabled = on;
            writeIndex(all);
            return apply();
        }
    }

    File screenshot(String id) { return new File(new File(root, id), "screenshot"); }

    ApplyReport delete(String id) throws IOException {
        synchronized (LOCK) {
            List<Mod> all = readIndex();
            List<Mod> keep = new ArrayList<>();
            for (Mod m : all) if (!m.id.equals(id)) keep.add(m);
            writeIndex(keep);
            ApplyReport r = apply();
            if (id != null && !id.isEmpty() && !id.contains("/") && !id.contains("..")) deleteRecursive(new File(root, id));
            return r;
        }
    }

    // ------------------------------------------------------------------ conflicts

    /** Every pair of installed mods (enabled or not) that replace the same game file, loose or inside a PAK. */
    List<Conflict> conflicts() {
        synchronized (LOCK) {
            List<Mod> all = readIndex();
            List<List<String>> per = new ArrayList<>();
            Map<String, String> names = new LinkedHashMap<>();
            for (Mod m : all) {
                java.util.Set<String> keys = new java.util.LinkedHashSet<>();
                for (String rel : filesOf(m)) {
                    if (!rel.endsWith(".pak")) {
                        String k = Long.toHexString(PakFile.pathHash(rel));
                        names.put(k, rel);
                        keys.add(k);
                        continue;
                    }
                    try {
                        for (long h : PakFile.open(source(m, rel)).entries.keySet()) keys.add(Long.toHexString(h));
                    } catch (IOException e) {
                        // unreadable PAK: no conflict information for it
                    }
                }
                per.add(new ArrayList<>(keys));
            }
            List<Conflict> out = new ArrayList<>();
            for (Map.Entry<String, List<String>> e : ModCore.sharedFiles(per).entrySet()) {
                String[] ij = e.getKey().split(":");
                Mod lo = all.get(Integer.parseInt(ij[0])), hi = all.get(Integer.parseInt(ij[1]));
                Conflict c = new Conflict();
                c.loserId = lo.id; c.loserName = lo.name;
                c.winnerId = hi.id; c.winnerName = hi.name;
                c.count = e.getValue().size();
                for (String k : e.getValue()) c.files.add(names.containsKey(k) ? names.get(k) : "PAK #" + k);
                c.active = lo.enabled && hi.enabled;
                out.add(c);
            }
            return out;
        }
    }

    private List<String> filesOf(Mod m) {
        List<String> rels = new ArrayList<>();
        collect(new File(new File(root, m.id), "files"), "", rels);
        java.util.Collections.sort(rels);
        return rels;
    }

    private File source(Mod m, String rel) { return new File(new File(new File(root, m.id), "files"), rel); }

    // ------------------------------------------------------------------ apply (library -> game)

    private static final String GAME = "game:";

    /**
     * Makes the game match the enabled mods. Undoes all invalidations first, then installs and invalidates again.
     * Only files this manager installed earlier are removed or replaced; other overlay files (saves, configs) are
     * left alone and counted in {@link ApplyReport#skippedForeign}.
     */
    ApplyReport apply() throws IOException {
        synchronized (LOCK) {
            restorePaks();
            List<Mod> enabled = new ArrayList<>();
            for (Mod m : readIndex()) if (m.enabled) enabled.add(m);

            List<List<String>> loose = new ArrayList<>();
            List<int[]> pakOwner = new ArrayList<>();
            List<String> pakRel = new ArrayList<>();
            for (int i = 0; i < enabled.size(); i++) {
                List<String> rels = new ArrayList<>();
                for (String rel : filesOf(enabled.get(i))) {
                    if (rel.endsWith(".pak")) { pakOwner.add(new int[] { i }); pakRel.add(rel); }
                    else rels.add(rel);
                }
                loose.add(rels);
            }
            ModCore.Plan plan = ModCore.plan(loose);
            Map<String, String> prev = readInstalled();
            ApplyReport rep = new ApplyReport();
            rep.overridden = plan.overridden;

            // our patches from last time; "owner|source|size" guards against deleting a file the game brought since
            java.util.Set<String> ours = new java.util.HashSet<>();
            for (Map.Entry<String, String> e : prev.entrySet()) {
                if (!e.getKey().startsWith(GAME)) continue;
                File f = new File(gameDir, e.getKey().substring(GAME.length()));
                String[] v = e.getValue().split("\\|");
                if (f.isFile() && v.length == 3 && Long.toString(f.length()).equals(v[2])) ours.add(f.getName());
            }
            for (String key : prev.keySet()) {
                if (key.startsWith(GAME) || plan.winner.containsKey(key)) continue;
                File f = new File(overlay, key);
                if (f.isFile()) f.delete();
                prune(f.getParentFile());
            }

            Map<String, String> now = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : prev.entrySet())
                if (e.getKey().startsWith(GAME) && ours.contains(e.getKey().substring(GAME.length()))) now.put(e.getKey(), e.getValue());

            // PAK mods: consecutive patch numbers in load order, so a later mod wins
            int first = GameContent.nextPatch(gameDir, ours);
            List<File> modPaks = new ArrayList<>();
            for (int i = 0; i < pakRel.size(); i++) {
                Mod owner = enabled.get(pakOwner.get(i)[0]);
                File src = source(owner, pakRel.get(i));
                String name = GameContent.patchName(first + i);
                File dst = new File(gameDir, name);
                String value = owner.id + "|" + pakRel.get(i).replace('|', '_') + "|" + src.length();
                if (!(ours.contains(name) && value.equals(now.get(GAME + name)))) {
                    if (dst.exists() && !ours.contains(name)) throw new IOException("patch number already taken: " + name);
                    File part = new File(dst.getPath() + ".part");
                    try (InputStream in = new java.io.FileInputStream(src)) { copy(in, part); }
                    // old file away first, then the record, then the new name: a crash never leaves an unrecorded patch
                    if (dst.exists() && !dst.delete()) throw new IOException("cannot replace " + dst);
                    now.put(GAME + name, value);
                    writeInstalled(merge(prev, now));
                    if (!part.renameTo(dst)) throw new IOException("cannot write " + dst);
                }
                modPaks.add(dst);
                rep.paks++;
            }
            for (String name : ours) {
                int k = 0;
                while (k < modPaks.size() && !modPaks.get(k).getName().equals(name)) k++;
                if (k == modPaks.size()) { new File(gameDir, name).delete(); now.remove(GAME + name); }
            }

            // loose files into the overlay
            Map<Long, Integer> wanted = new java.util.HashMap<>();
            for (Map.Entry<String, Integer> w : plan.winner.entrySet()) {
                String rel = w.getKey();
                Mod owner = enabled.get(w.getValue());
                File src = source(owner, rel);
                File dst = new File(overlay, rel);
                boolean managed = prev.containsKey(rel);
                if (dst.exists() && !managed) { rep.skippedForeign++; continue; }
                if (!(managed && owner.id.equals(prev.get(rel)) && dst.isFile() && dst.length() == src.length())) place(src, dst);
                now.put(rel, owner.id);
                wanted.put(PakFile.pathHash(rel), w.getValue());
            }
            writeInstalled(now);
            rep.active = now.size();

            invalidate(enabled, wanted, ours(modPaks), modPaks, pakOwner, rep);
            return rep;
        }
    }

    private static java.util.Set<String> ours(List<File> paks) {
        java.util.Set<String> s = new java.util.HashSet<>();
        for (File f : paks) s.add(f.getName());
        return s;
    }

    private static Map<String, String> merge(Map<String, String> a, Map<String, String> b) {
        Map<String, String> m = new LinkedHashMap<>(a);
        m.putAll(b);
        return m;
    }

    /**
     * Switches off the PAK entries that the loose files replace: in all of the game's PAKs, and in PAK mods lower in
     * priority than the loose file. The journal is on disk before the first byte of a PAK changes.
     */
    private void invalidate(List<Mod> enabled, Map<Long, Integer> wanted, java.util.Set<String> mine,
                            List<File> modPaks, List<int[]> pakOwner, ApplyReport rep) throws IOException {
        List<PakFile> paks = new ArrayList<>();
        List<Integer> priority = new ArrayList<>();   // -1 for the game's own
        for (File f : GameContent.stockPaks(gameDir, mine)) { paks.add(PakFile.open(f)); priority.add(-1); }
        for (int i = 0; i < modPaks.size(); i++) { paks.add(PakFile.open(modPaks.get(i))); priority.add(pakOwner.get(i)[0]); }

        java.util.Set<Integer> matched = new java.util.HashSet<>();
        List<PakFile> targets = new ArrayList<>();
        List<Long> positions = new ArrayList<>();
        JSONArray journal = new JSONArray();
        for (int i = 0; i < paks.size(); i++) {
            PakFile p = paks.get(i);
            if (!p.editable()) { if (priority.get(i) < 0 && !wanted.isEmpty()) rep.lockedPaks++; continue; }
            try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(p.file, "r")) {
                for (Map.Entry<Long, Integer> w : wanted.entrySet()) {
                    List<Long> at = p.entries.get(w.getKey());
                    if (at == null) continue;
                    if (priority.get(i) < 0) matched.add(w.getValue());
                    if (priority.get(i) >= w.getValue()) continue;
                    for (long pos : at) {
                        journal.put(new JSONArray().put(p.file.getAbsolutePath()).put(pos).put(hex(p.readEntry(r, pos))));
                        targets.add(p);
                        positions.add(pos);
                    }
                }
            }
        }
        // a PAK mod "matches" when it carries at least one path the game knows
        for (int i = 0; i < modPaks.size(); i++) {
            PakFile mod = paks.get(paks.size() - modPaks.size() + i);
            for (int s = 0; s < paks.size() - modPaks.size(); s++) {
                if (!java.util.Collections.disjoint(mod.entries.keySet(), paks.get(s).entries.keySet())) {
                    matched.add(pakOwner.get(i)[0]);
                    break;
                }
            }
        }
        for (int i = 0; i < enabled.size(); i++) if (!matched.contains(i)) rep.noMatch.add(enabled.get(i).name);

        if (targets.isEmpty()) return;
        writeAtomic(journalFile, journal.toString());
        for (int i = 0; i < targets.size(); i++) {
            PakFile p = targets.get(i);
            try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(p.file, "rw")) {
                r.seek(positions.get(i) + p.hashAt);
                r.write(new byte[8]);
            }
        }
        rep.invalidated = targets.size();
    }

    private void restorePaks() throws IOException {
        if (!journalFile.isFile()) return;
        try {
            // not readText(): the journal of a large mod set exceeds the info-file limit
            JSONArray a = new JSONArray(new String(readAll(journalFile), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONArray e = a.getJSONArray(i);
                PakFile.restore(new File(e.getString(0)), e.getLong(1), unhex(e.getString(2)));
            }
        } catch (JSONException e) {
            throw new IOException("damaged mod journal " + journalFile, e);
        }
        if (!journalFile.delete()) throw new IOException("cannot delete " + journalFile);
    }

    private static byte[] readAll(File f) throws IOException {
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(f))) {
            byte[] b = new byte[(int) f.length()];
            in.readFully(b);
            return b;
        }
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) s.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }

    private static byte[] unhex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    private static void place(File src, File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("cannot create " + parent);
        if (dst.exists() && !dst.delete()) throw new IOException("cannot replace " + dst);
        try {
            Os.link(src.getPath(), dst.getPath());      // free on the same filesystem
            return;
        } catch (ErrnoException e) {
            // external storage / FUSE: no hard links, copy instead
        }
        try (InputStream in = new java.io.FileInputStream(src)) {
            copy(in, dst);
        }
    }

    private void prune(File dir) {
        while (dir != null && !dir.equals(overlay) && dir.getPath().startsWith(overlay.getPath())) {
            String[] kids = dir.list();
            if (kids == null || kids.length > 0 || !dir.delete()) return;
            dir = dir.getParentFile();
        }
    }

    private static void collect(File dir, String prefix, List<String> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            if (f.isDirectory()) collect(f, prefix + f.getName() + "/", out);
            else out.add(prefix + f.getName());
        }
    }

    // ------------------------------------------------------------------ io helpers

    private static long writeEntry(InputStream in, File filesDir, String rel) throws IOException {
        File dst = new File(filesDir, rel);
        String base = filesDir.getCanonicalPath() + File.separator;
        if (!dst.getCanonicalPath().startsWith(base)) throw new IOException("unsafe path " + rel);   // zip-slip guard
        return copy(in, dst);
    }

    private static long copy(InputStream in, File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("cannot create " + parent);
        long n = 0;
        byte[] buf = new byte[1 << 16];
        try (OutputStream out = new FileOutputStream(dst)) {
            int r;
            while ((r = in.read(buf)) > 0) { out.write(buf, 0, r); n += r; }
        }
        return n;
    }

    private static String readLimited(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int r;
        while ((r = in.read(buf)) > 0) {
            if (bo.size() + r > MAX_INFO) { bo.write(buf, 0, MAX_INFO - bo.size()); break; }
            bo.write(buf, 0, r);
        }
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void writeAtomic(File f, String text) throws IOException {
        File parent = f.getParentFile();
        if (parent != null) parent.mkdirs();
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        if (!tmp.renameTo(f)) throw new IOException("cannot write " + f);
    }

    static void deleteRecursive(File f) {
        File[] kids = f.isDirectory() ? f.listFiles() : null;
        if (kids != null) for (File k : kids) deleteRecursive(k);
        f.delete();
    }

    private static String stripExt(String n) {
        if (n == null) return "";
        int dot = n.lastIndexOf('.');
        return (dot > 0 ? n.substring(0, dot) : n).trim();
    }

    static String humanSize(long b) {
        if (b >= 1L << 30) return String.format(Locale.ROOT, "%.2f GB", b / (double) (1L << 30));
        if (b >= 1L << 20) return String.format(Locale.ROOT, "%.1f MB", b / (double) (1L << 20));
        return String.format(Locale.ROOT, "%d KB", Math.max(1, b >> 10));
    }
}
