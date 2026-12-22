package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Imports PC save data (folder or ZIP) into the accessible save directory, backing up what was there first. */
final class SaveImporter {
    static final class Result {
        final boolean ok; final int files; final String steamId64; final String message;
        Result(boolean ok, int files, String steamId64, String message) {
            this.ok = ok; this.files = files; this.steamId64 = steamId64; this.message = message;
        }
    }

    private final Context ctx;
    private final ContentResolver cr;
    private final File saveDir;

    SaveImporter(Context ctx, File saveDir) {
        this.ctx = ctx.getApplicationContext();
        this.cr = this.ctx.getContentResolver();
        this.saveDir = saveDir;
    }

    static int countSaves(File saveDir) {
        File[] l = saveDir == null ? null : saveDir.listFiles();
        int n = 0;
        if (l != null) for (File f : l) if (f.isFile() && !f.getName().startsWith(".")) n++;
        return n;
    }

    /** Safety copy of whatever is there now, so an import can always be undone from the Save backups page. */
    private void backup() throws IOException {
        new SaveBackups(saveDir, SaveBackups.defaultBackupDir(saveDir)).create(SaveBackups.Kind.SAFETY);
    }

    private static void copy(InputStream in, OutputStream o) throws IOException {
        byte[] b = new byte[64 * 1024];
        int k;
        while ((k = in.read(b)) > 0) o.write(b, 0, k);
    }

    private void write(InputStream in, String flat) throws IOException {
        File part = new File(saveDir, flat + ".part");
        try (OutputStream o = new FileOutputStream(part)) { copy(in, o); }
        File out = new File(saveDir, flat);
        out.delete();
        if (!part.renameTo(out)) throw new IOException(out.getPath());
    }

    private Result finish(SaveCore.Plan plan, int written) {
        if (written == 0) return new Result(false, 0, null, ctx.getString(R.string.re3_save_none_found));
        return new Result(true, written, plan.steamId64,
                plan.steamId64 != null
                        ? ctx.getString(R.string.re3_save_done_id, written, plan.steamId64)
                        : ctx.getString(R.string.re3_save_done_noid, written));
    }

    // ---- ZIP -------------------------------------------------------------------------------
    Result importZip(Uri zip) {
        try {
            List<String> names = new ArrayList<>();
            Map<String, Long> sizes = new HashMap<>();
            try (InputStream is = cr.openInputStream(zip); ZipInputStream zis = new ZipInputStream(is)) {
                ZipEntry e;
                while ((e = zis.getNextEntry()) != null) if (!e.isDirectory()) names.add(e.getName());
            }
            SaveCore.Plan plan = SaveCore.plan(names, sizes);
            if (plan.files.isEmpty()) return finish(plan, 0);
            saveDir.mkdirs();
            backup();
            int n = 0;
            try (InputStream is = cr.openInputStream(zip); ZipInputStream zis = new ZipInputStream(is)) {
                ZipEntry e;
                while ((e = zis.getNextEntry()) != null) {
                    String flat = e.isDirectory() ? null : plan.files.get(e.getName());
                    if (flat == null) continue;
                    write(zis, flat); n++;
                }
            }
            return finish(plan, n);
        } catch (Exception e) {
            return new Result(false, 0, null, ctx.getString(R.string.re3_save_failed, String.valueOf(e.getMessage())));
        }
    }

    // ---- Folder (SAF tree) -----------------------------------------------------------------
    private void walk(Uri tree, String docId, String prefix, Map<String, String> idByPath, Map<String, Long> sizes, int depth) {
        if (depth > 8) return;
        List<String[]> dirs = new ArrayList<>();
        try (Cursor c = cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId), new String[] {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE }, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                String rel = prefix + name;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) dirs.add(new String[] { id, rel + "/" });
                else { idByPath.put(rel, id); sizes.put(rel, c.isNull(3) ? 1L : c.getLong(3)); }
            }
        }
        for (String[] d : dirs) walk(tree, d[0], d[1], idByPath, sizes, depth + 1);
    }

    Result importTree(Uri tree) {
        try {
            Map<String, String> idByPath = new HashMap<>();
            Map<String, Long> sizes = new HashMap<>();
            String rootId = DocumentsContract.getTreeDocumentId(tree);
            String rootName = rootId.contains("/") ? rootId.substring(rootId.lastIndexOf('/') + 1) : rootId;
            // Prefix with the picked folder's own name so picking ".../<account>" or ".../win64_save" still resolves.
            walk(tree, rootId, rootName + "/", idByPath, sizes, 0);
            SaveCore.Plan plan = SaveCore.plan(new ArrayList<>(idByPath.keySet()), sizes);
            if (plan.files.isEmpty()) return finish(plan, 0);
            saveDir.mkdirs();
            backup();
            int n = 0;
            for (Map.Entry<String, String> e : plan.files.entrySet()) {
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, idByPath.get(e.getKey()));
                try (InputStream in = cr.openInputStream(doc)) {
                    if (in == null) continue;
                    write(in, e.getValue()); n++;
                }
            }
            return finish(plan, n);
        } catch (Exception e) {
            return new Result(false, 0, null, ctx.getString(R.string.re3_save_failed, String.valueOf(e.getMessage())));
        }
    }
}
