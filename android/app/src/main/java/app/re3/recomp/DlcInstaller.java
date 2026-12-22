package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Manual "add DLC" import: copies DLC packs / patch packs picked by the user into the game folder. */
final class DlcInstaller {
    private DlcInstaller() { }

    static final class Result {
        final List<String> added = new ArrayList<>();
        final List<String> skipped = new ArrayList<>();   // not a DLC / patch pack name
        final List<String> failed = new ArrayList<>();    // "<name>: <reason>"
        long bytes;
    }

    private static final long HEADROOM = 64L << 20;

    private static void copyOne(ContentResolver cr, Uri u, long size, String name, File gameDir, Result r) {
        String lower = name.toLowerCase(Locale.ROOT);   // the engine asks for lower-case paths
        if (!DlcScanner.isAddable(lower)) { r.skipped.add(name); return; }
        if (size > 0 && GameImporter.freeBytes(gameDir) < size + HEADROOM) { r.failed.add(name + ": not enough free space"); return; }
        File part = new File(gameDir, lower + ".part");
        try (InputStream in = cr.openInputStream(u)) {
            if (in == null) { r.failed.add(name + ": unreadable"); return; }
            long n = 0;
            try (OutputStream o = new FileOutputStream(part)) {
                byte[] buf = new byte[1 << 20];
                int k;
                while ((k = in.read(buf)) > 0) { o.write(buf, 0, k); n += k; }
            }
            if (n == 0) { part.delete(); r.failed.add(name + ": empty file"); return; }
            File out = new File(gameDir, lower);
            if (out.exists() && !out.delete()) { part.delete(); r.failed.add(name + ": cannot replace existing file"); return; }
            if (!part.renameTo(out)) { part.delete(); r.failed.add(name + ": cannot write"); return; }
            if (out.length() != n) { r.failed.add(name + ": size mismatch"); return; }
            r.added.add(lower);
            r.bytes += n;
        } catch (IOException | RuntimeException e) {
            part.delete();
            r.failed.add(name + ": " + e.getMessage());
        }
    }

    static Result addFiles(Context ctx, File gameDir, List<Uri> uris) {
        Result r = new Result();
        ContentResolver cr = ctx.getContentResolver();
        gameDir.mkdirs();
        for (Uri u : uris) {
            String name = u.getLastPathSegment();
            long size = -1;
            try (Cursor c = cr.query(u, new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE }, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    if (!c.isNull(0)) name = c.getString(0);
                    if (!c.isNull(1)) size = c.getLong(1);
                }
            } catch (RuntimeException ignored) { }
            if (name == null) continue;
            name = name.substring(name.lastIndexOf('/') + 1);
            copyOne(cr, u, size, name, gameDir, r);
        }
        return r;
    }

    /** Picks up every DLC / patch pack found in a chosen folder (and one level of sub-folders). */
    static Result addTree(Context ctx, File gameDir, Uri tree) {
        Result r = new Result();
        ContentResolver cr = ctx.getContentResolver();
        gameDir.mkdirs();
        walk(cr, tree, DocumentsContract.getTreeDocumentId(tree), gameDir, r, 0);
        return r;
    }

    private static void walk(ContentResolver cr, Uri tree, String docId, File gameDir, Result r, int depth) {
        List<String> dirs = new ArrayList<>();
        try (Cursor c = cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId), new String[] {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE }, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (name == null) continue;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) { if (depth < 1) dirs.add(id); continue; }
                if (!DlcScanner.isAddable(name.toLowerCase(Locale.ROOT))) continue;   // ignore unrelated files silently
                copyOne(cr, DocumentsContract.buildDocumentUriUsingTree(tree, id), c.isNull(3) ? -1 : c.getLong(3), name, gameDir, r);
            }
        } catch (RuntimeException e) {
            r.failed.add(String.valueOf(e.getMessage()));
        }
        for (String d : dirs) walk(cr, tree, d, gameDir, r, depth + 1);
    }
}
