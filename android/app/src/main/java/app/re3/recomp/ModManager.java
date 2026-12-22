package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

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
 * Fluffy-style mod manager. Mods live in {@code <user>/mods/<id>/files/} (the library) and are
 * activated by placing their files into {@code <user>/game_overlay/}, the copy-on-write layer the
 * runtime already resolves before the (read-only) game folder. The original game files are never touched,
 * so disabling or deleting a mod restores the stock game exactly.
 *
 * Only files the engine can load as loose files are installed: {@code natives/...} and
 * {@code re_chunk_000.pak.patch_NNN.pak}. DLL / REFramework / Lua plug-ins are reported and skipped.
 */
final class ModManager {
    static final class Mod {
        String id, name = "", version = "", author = "", description = "";
        boolean enabled, needsPak;
        int files, unsupported;
        long bytes;
        /** file name of the preview image inside the mod folder ("" = none) and comma separated content tags. */
        String preview = "", tags = "";
    }

    static final class ApplyReport {
        int active, skippedForeign, overridden, pakCollisions;
        /** files that should be in game_overlay after this run, and how many of them were checked present with the right size. */
        int expected, verified;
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
        Mod mod;
        int alternatives;
    }

    /** An error with a localised message (string resource + args) that the UI can show directly. */
    static final class ModError extends IOException {
        final int res;
        final Object[] args;
        ModError(int res, Object... args) { super("mod error " + res); this.res = res; this.args = args; }
    }

    private static final Object LOCK = new Object();
    private static final int MAX_INFO = 64 * 1024;

    private final File root, overlay, gameDir, indexFile, installedFile;

    ModManager(File userDir, File gameDir) {
        this.gameDir = gameDir;
        root = new File(userDir, "mods");
        overlay = new File(userDir, "game_overlay");
        indexFile = new File(root, "index.json");
        installedFile = new File(root, "installed.json");
    }

    // ------------------------------------------------------------------ index

    List<Mod> list() {
        synchronized (LOCK) { return readIndex(); }
    }

    private List<Mod> readIndex() {
        List<Mod> out = new ArrayList<>();
        try {
            if (!indexFile.isFile()) return out;
            JSONArray a = new JSONArray(readText(indexFile));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Mod m = new Mod();
                m.id = o.getString("id");
                m.name = o.optString("name");
                m.version = o.optString("version");
                m.author = o.optString("author");
                m.description = o.optString("description");
                m.enabled = o.optBoolean("enabled", false);
                m.files = o.optInt("files");
                m.bytes = o.optLong("bytes");
                m.unsupported = o.optInt("unsupported");
                m.preview = o.optString("preview");
                m.tags = o.optString("tags");
                m.needsPak = o.optBoolean("needsPak", false);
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
                        .put("bytes", m.bytes).put("unsupported", m.unsupported)
                        .put("preview", m.preview).put("tags", m.tags).put("needsPak", m.needsPak);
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
            JSONObject o = new JSONObject(readText(installedFile));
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

    /** Imports a mod archive (ZIP). The mod is added disabled; call {@link #setEnabled} to activate it. */
    ImportResult importZip(ContentResolver cr, Uri uri, String displayName) throws IOException {
        synchronized (LOCK) {
            List<String> names = new ArrayList<>();
            int unsupported = 0;
            try (InputStream in = cr.openInputStream(uri)) {
                if (in == null) throw new ModError(R.string.re3_mods_err_unreadable);
                try (ZipInputStream z = new ZipInputStream(new BufferedInputStream(in, 1 << 16))) {
                    ZipEntry e;
                    while ((e = z.getNextEntry()) != null) {
                        if (e.isDirectory()) continue;
                        String c = ModCore.cleanRel(e.getName());
                        if (c == null) continue;
                        names.add(c);
                        if (ModCore.isUnsupported(c)) unsupported++;
                    }
                }
            }
            if (names.isEmpty()) throw new ModError(R.string.re3_mods_err_not_zip);
            ModCore.Layout layout = ModCore.detectRoot(names);
            if (layout == null) throw new ModError(R.string.re3_mods_err_no_payload);

            File dir = newModDir();
            File files = new File(dir, "files");
            ModCore.Meta meta = new ModCore.Meta();
            int count = 0;
            long bytes = 0;
            final List<String> payload = new ArrayList<>();
            final List<String> cands = ModCore.previewCandidates(names, layout.root);
            final Map<String, File> savedPv = new LinkedHashMap<>();
            try {
                try (InputStream in = cr.openInputStream(uri)) {
                    if (in == null) throw new ModError(R.string.re3_mods_err_unreadable);
                    try (ZipInputStream z = new ZipInputStream(new BufferedInputStream(in, 1 << 16))) {
                        ZipEntry e;
                        boolean haveInfo = false;
                        while ((e = z.getNextEntry()) != null) {
                            if (e.isDirectory()) continue;
                            String c = ModCore.cleanRel(e.getName());
                            if (c == null) continue;
                            String rel = ModCore.stripRoot(c, layout.root);
                            boolean isInfo = "modinfo.ini".equals(rel) || (!haveInfo && "modinfo.ini".equals(c));
                            if (isInfo) {
                                meta = ModCore.parseModInfo(readLimited(z));
                                haveInfo = "modinfo.ini".equals(rel);
                                continue;
                            }
                            if (rel != null && cands.contains(rel)) { savePreviewCandidate(z, dir, rel, savedPv); continue; }
                            if (rel == null || !ModCore.isPayloadPath(rel) || ModCore.isUnsupported(rel)) continue;
                            bytes += writeEntry(z, files, rel);
                            payload.add(rel);
                            count++;
                        }
                    }
                }
                if (count == 0) throw new ModError(R.string.re3_mods_err_no_payload);
                String pv = choosePreview(dir, savedPv, meta.screenshot);
                return register(dir, meta, displayName, count, bytes, unsupported, layout.alternatives.size(), pv, payload);
            } catch (IOException | RuntimeException e) {
                deleteRecursive(dir);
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
            int unsupported = 0;
            for (String[] d : docs) { names.add(d[1]); if (ModCore.isUnsupported(d[1])) unsupported++; }
            if (names.isEmpty()) throw new ModError(R.string.re3_mods_err_no_payload);
            ModCore.Layout layout = ModCore.detectRoot(names);
            if (layout == null) throw new ModError(R.string.re3_mods_err_no_payload);

            File dir = newModDir();
            File files = new File(dir, "files");
            ModCore.Meta meta = new ModCore.Meta();
            int count = 0;
            long bytes = 0;
            final List<String> payload = new ArrayList<>();
            final List<String> cands = ModCore.previewCandidates(names, layout.root);
            final Map<String, File> savedPv = new LinkedHashMap<>();
            try {
                for (String[] d : docs) {
                    String rel = ModCore.stripRoot(d[1], layout.root);
                    boolean info = "modinfo.ini".equals(rel);
                    boolean pvc = rel != null && cands.contains(rel);
                    if (!info && !pvc && (rel == null || !ModCore.isPayloadPath(rel) || ModCore.isUnsupported(rel))) continue;
                    Uri u = DocumentsContract.buildDocumentUriUsingTree(tree, d[0]);
                    try (InputStream in = cr.openInputStream(u)) {
                        if (in == null) throw new ModError(R.string.re3_mods_err_unreadable);
                        if (info) { meta = ModCore.parseModInfo(readLimited(in)); continue; }
                        if (pvc) { savePreviewCandidate(in, dir, rel, savedPv); continue; }
                        bytes += writeEntry(in, files, rel);
                        payload.add(rel);
                        count++;
                    }
                }
                if (count == 0) throw new ModError(R.string.re3_mods_err_no_payload);
                String pv = choosePreview(dir, savedPv, meta.screenshot);
                return register(dir, meta, displayName, count, bytes, unsupported, layout.alternatives.size(), pv, payload);
            } catch (IOException | RuntimeException e) {
                deleteRecursive(dir);
                throw e;
            }
        }
    }

    private void listTree(ContentResolver cr, Uri tree, String docId, String prefix, List<String[]> out, int depth) throws IOException {
        if (depth > 24) return;
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        List<String[]> dirs = new ArrayList<>();
        try (Cursor c = cr.query(kids, new String[] {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE }, null, null, null)) {
            if (c == null) throw new ModError(R.string.re3_mods_err_unreadable);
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

    private ImportResult register(File dir, ModCore.Meta meta, String displayName, int count, long bytes,
                                  int unsupported, int alternatives, String preview, List<String> payload) throws IOException {
        Mod m = new Mod();
        m.id = dir.getName();
        m.name = !meta.name.isEmpty() ? meta.name : stripExt(displayName);
        if (m.name.isEmpty()) m.name = m.id;
        m.version = meta.version;
        m.author = meta.author;
        m.description = meta.description;
        m.enabled = false;
        m.files = count;
        m.bytes = bytes;
        m.unsupported = unsupported;
        m.preview = preview == null ? "" : preview;
        m.tags = String.join(",", ModCore.classify(payload));
        m.needsPak = ModCore.mayNeedPakPatch(payload);
        List<Mod> all = readIndex();
        all.add(m);
        writeIndex(all);
        ImportResult r = new ImportResult();
        r.mod = m;
        r.alternatives = alternatives;
        return r;
    }

    // ------------------------------------------------------------------ preview images

    private static final long MAX_PREVIEW = 8L << 20;

    private static String ext(String name) {
        int dot = name.lastIndexOf('.');
        String e = dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "png";
        return e.matches("png|jpg|jpeg|webp|bmp|gif") ? e : "png";
    }

    /** Stores one candidate preview into {@code <mod>/pv/}; oversize or unreadable images are dropped silently. */
    private static void savePreviewCandidate(InputStream in, File modDir, String rel, Map<String, File> saved) {
        File dst = new File(new File(modDir, "pv"), saved.size() + "." + ext(rel));
        try {
            File parent = dst.getParentFile();
            if (!parent.isDirectory() && !parent.mkdirs()) return;
            long n = 0;
            byte[] buf = new byte[1 << 16];
            try (OutputStream out = new FileOutputStream(dst)) {
                int r;
                while ((r = in.read(buf)) > 0) {
                    n += r;
                    if (n > MAX_PREVIEW) break;
                    out.write(buf, 0, r);
                }
            }
            if (n > MAX_PREVIEW || n == 0) { dst.delete(); return; }
            saved.put(rel, dst);
        } catch (IOException e) {
            dst.delete();
        }
    }

    /** Keeps the best readable candidate as {@code <mod>/preview.<ext>} and removes the temporary folder. */
    private static String choosePreview(File modDir, Map<String, File> saved, String screenshotKey) {
        String result = "";
        try {
            List<String> ok = new ArrayList<>();
            for (Map.Entry<String, File> e : saved.entrySet()) if (decodable(e.getValue())) ok.add(e.getKey());
            String best = ModCore.pickPreview(ok, screenshotKey);
            if (best != null) {
                File src = saved.get(best);
                String name = "preview." + ext(src.getName());
                try (InputStream in = new java.io.FileInputStream(src)) { copy(in, new File(modDir, name)); }
                result = name;
            }
        } catch (IOException ignored) {
            // a missing preview never fails an import
        }
        deleteRecursive(new File(modDir, "pv"));
        return result;
    }

    private static boolean decodable(File f) {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeFile(f.getPath(), o);
        return o.outWidth > 0 && o.outHeight > 0;
    }

    /** Preview file of a mod, or null. */
    File previewFile(Mod m) {
        if (m == null || m.preview == null || m.preview.isEmpty() || m.preview.contains("/") || m.preview.contains("..")) return null;
        File f = new File(new File(root, m.id), m.preview);
        return f.isFile() ? f : null;
    }

    /** Lets the user choose the preview image by hand (for mods that ship none). */
    Mod setPreview(ContentResolver cr, String id, Uri image, String displayName) throws IOException {
        synchronized (LOCK) {
            List<Mod> all = readIndex();
            Mod target = null;
            for (Mod m : all) if (m.id.equals(id)) target = m;
            if (target == null) throw new ModError(R.string.re3_mods_err_unreadable);
            File dir = new File(root, id);
            File tmp = new File(dir, "preview.new");
            try (InputStream in = cr.openInputStream(image)) {
                if (in == null) throw new ModError(R.string.re3_mods_err_unreadable);
                long n = copy(in, tmp);
                if (n == 0 || n > MAX_PREVIEW || !decodable(tmp)) { tmp.delete(); throw new ModError(R.string.re3_mods_err_bad_image); }
            }
            String name = "preview." + ext(displayName == null ? "" : displayName);
            if (target.preview != null && !target.preview.isEmpty()) new File(dir, target.preview).delete();
            File dst = new File(dir, name);
            dst.delete();
            if (!tmp.renameTo(dst)) throw new IOException("cannot write " + dst);
            target.preview = name;
            writeIndex(all);
            return target;
        }
    }

    // ------------------------------------------------------------------ verification

    /**
     * Per enabled mod: {files this mod owns after load order, of those really present in game_overlay with the right
     * size, files overridden by a later mod}. A mod is fully applied when the first two numbers are equal.
     */
    Map<String, int[]> activeStats() {
        synchronized (LOCK) {
            Map<String, int[]> out = new LinkedHashMap<>();
            List<Mod> enabled = new ArrayList<>();
            for (Mod m : readIndex()) if (m.enabled) enabled.add(m);
            List<List<String>> per = new ArrayList<>();
            for (Mod m : enabled) {
                List<String> rels = new ArrayList<>();
                collect(new File(new File(root, m.id), "files"), "", rels);
                per.add(rels);
            }
            ModCore.Plan plan = ModCore.plan(per);
            Map<String, String> installed = readInstalled();
            for (int i = 0; i < enabled.size(); i++) {
                Mod m = enabled.get(i);
                int wins = 0, ok = 0, over = 0;
                for (String rel : per.get(i)) {
                    Integer w = plan.winner.get(rel);
                    if (w == null || w != i) { over++; continue; }
                    wins++;
                    File src = new File(new File(new File(root, m.id), "files"), rel);
                    File dst = new File(overlay, rel);
                    if (m.id.equals(installed.get(rel)) && dst.isFile() && dst.length() == src.length()) ok++;
                }
                out.put(m.id, new int[] { wins, ok, over });
            }
            return out;
        }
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

    /** Every pair of installed mods (enabled or not) that contain the same file. */
    List<Conflict> conflicts() {
        synchronized (LOCK) {
            List<Mod> all = readIndex();
            List<List<String>> per = new ArrayList<>();
            for (Mod m : all) {
                List<String> rels = new ArrayList<>();
                collect(new File(new File(root, m.id), "files"), "", rels);
                per.add(rels);
            }
            List<Conflict> out = new ArrayList<>();
            for (Map.Entry<String, List<String>> e : ModCore.sharedFiles(per).entrySet()) {
                String[] ij = e.getKey().split(":");
                Mod lo = all.get(Integer.parseInt(ij[0])), hi = all.get(Integer.parseInt(ij[1]));
                Conflict c = new Conflict();
                c.loserId = lo.id; c.loserName = lo.name;
                c.winnerId = hi.id; c.winnerName = hi.name;
                c.count = e.getValue().size();
                c.files = e.getValue();
                c.active = lo.enabled && hi.enabled;
                out.add(c);
            }
            return out;
        }
    }

    // ------------------------------------------------------------------ apply (library -> game_overlay)

    /**
     * Makes {@code game_overlay} match the enabled mods. Only paths this manager installed earlier are ever
     * removed or replaced; files that already exist in the overlay for other reasons (game-written files,
     * re3_config.ini, ...) are left alone and counted in {@link ApplyReport#skippedForeign}.
     */
    ApplyReport apply() throws IOException {
        synchronized (LOCK) {
            List<Mod> enabled = new ArrayList<>();
            for (Mod m : readIndex()) if (m.enabled) enabled.add(m);
            List<List<String>> per = new ArrayList<>();
            for (Mod m : enabled) {
                List<String> rels = new ArrayList<>();
                collect(new File(new File(root, m.id), "files"), "", rels);
                per.add(rels);
            }
            ModCore.Plan plan = ModCore.plan(per);
            Map<String, String> prev = readInstalled();
            ApplyReport rep = new ApplyReport();
            rep.overridden = plan.overridden;

            for (String rel : prev.keySet()) {
                if (plan.winner.containsKey(rel)) continue;
                File f = new File(overlay, rel);
                if (f.isFile()) f.delete();
                prune(f.getParentFile());
            }
            Map<String, String> now = new LinkedHashMap<>();
            for (Map.Entry<String, Integer> w : plan.winner.entrySet()) {
                String rel = w.getKey();
                Mod owner = enabled.get(w.getValue());
                File src = new File(new File(new File(root, owner.id), "files"), rel);
                File dst = new File(overlay, rel);
                boolean managed = prev.containsKey(rel);
                // A PAK patch with the same number as one of the game's own patches would shadow it and break the game.
                if (!managed && ModCore.PAK_PATCH.matcher(rel).matches() && existsIgnoreCase(gameDir, rel)) { rep.pakCollisions++; continue; }
                if (dst.exists() && !managed) { rep.skippedForeign++; continue; }
                if (managed && owner.id.equals(prev.get(rel)) && dst.isFile() && dst.length() == src.length()) {
                    now.put(rel, owner.id);
                    continue;
                }
                place(src, dst);
                now.put(rel, owner.id);
            }
            writeInstalled(now);
            rep.active = now.size();
            rep.expected = now.size();
            for (Map.Entry<String, String> e : now.entrySet()) {
                File dst = new File(overlay, e.getKey());
                File src = new File(new File(new File(root, e.getValue()), "files"), e.getKey());
                if (dst.isFile() && dst.length() == src.length()) rep.verified++;
            }
            return rep;
        }
    }

    private static boolean existsIgnoreCase(File dir, String name) {
        if (dir == null) return false;
        String[] kids = dir.list();
        if (kids == null) return false;
        for (String k : kids) if (k.equalsIgnoreCase(name)) return true;
        return false;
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

    private static String readText(File f) throws IOException {
        try (InputStream in = new java.io.FileInputStream(f)) { return readLimited(in); }
    }

    private static void writeAtomic(File f, String text) throws IOException {
        File parent = f.getParentFile();
        if (parent != null) parent.mkdirs();
        File tmp = new File(f.getPath() + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) { out.write(text.getBytes(StandardCharsets.UTF_8)); }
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
