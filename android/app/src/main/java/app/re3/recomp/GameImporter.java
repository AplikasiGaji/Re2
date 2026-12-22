package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.StatFs;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;

import com.github.junrar.Archive;
import com.github.junrar.rarfile.FileHeader;

/**
 * Copies the player's own Resident Evil 3 (DX11 non-RT) PC installation into app storage
 * (internal or removable SD card), or unpacks a ZIP/ZIP64, 7z or RAR (v1.5-4.x) data pack.
 * The archive format is detected from its magic bytes, never from the file extension.
 */
final class GameImporter {
    static final String MAIN_EXE = "re3.exe";
    static final String MAIN_PAK = "re_chunk_000.pak";

    interface Progress { void update(String file, long done, long total, long bytesPerSecond); }

    static final class Result {
        final boolean ok; final String message;
        Result(boolean ok, String message) { this.ok = ok; this.message = message; }
    }

    private final Context ctx;
    private final ContentResolver cr;
    private final File dest;
    private final Progress progress;
    private volatile boolean cancelled;
    private long done, total, t0, lastUi;
    private final byte[] buf = new byte[2 << 20];

    GameImporter(Context ctx, File dest, Progress progress) {
        this.ctx = ctx.getApplicationContext();
        this.cr = this.ctx.getContentResolver();
        this.dest = dest;
        this.progress = progress;
    }
    void cancel() { cancelled = true; }

    static boolean skipped(String rel) {
        String l = rel.toLowerCase(Locale.ROOT).replace('\\', '/');
        return l.startsWith("_commonredist/")
            || l.startsWith("directx/")
            || l.startsWith("dotnet/")
            || l.startsWith("redist/")
            || l.endsWith(".part")
            || l.equals("installscript.vdf");
    }

    private static boolean hasFileCI(File dir, String want) {
        if (dir == null || !dir.isDirectory()) return false;
        if (new File(dir, want).isFile()) return true;
        File[] list = dir.listFiles();
        if (list == null) return false;
        for (File f : list) {
            if (f.isFile() && f.getName().equalsIgnoreCase(want)) return true;
        }
        return false;
    }

    static boolean installed(File dir) {
        return hasFileCI(dir, MAIN_EXE) && hasFileCI(dir, MAIN_PAK);
    }

    static long freeBytes(File dir) {
        try {
            dir.mkdirs();
            return new StatFs(dir.getAbsolutePath()).getAvailableBytes();
        } catch (Exception e) {
            return 0L;
        }
    }

    private static final class Doc { String id, rel; long size; }

    private Cursor children(Uri tree, String docId) {
        return cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId), new String[] {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE }, null, null, null);
    }

    private String findRoot(Uri tree, String docId, int depth) {
        boolean hasExe = false, hasPak = false;
        List<String> dirs = new ArrayList<>();
        try (Cursor c = children(tree, docId)) {
            if (c == null) return null;
            while (c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    dirs.add(id);
                } else if (name != null) {
                    if (MAIN_EXE.equalsIgnoreCase(name)) hasExe = true;
                    if (MAIN_PAK.equalsIgnoreCase(name)) hasPak = true;
                }
            }
        }
        if (hasExe && hasPak) return docId;
        if (depth >= 2) return null;
        for (String d : dirs) { String r = findRoot(tree, d, depth + 1); if (r != null) return r; }
        return null;
    }

    private void list(Uri tree, String docId, String prefix, List<Doc> out) {
        List<String[]> dirs = new ArrayList<>();
        try (Cursor c = children(tree, docId)) {
            if (c == null) return;
            while (c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                String rel = prefix + name;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    if (!skipped(rel + "/")) dirs.add(new String[] { id, rel + "/" });
                } else if (!skipped(rel)) {
                    Doc d = new Doc(); d.id = id; d.rel = rel; d.size = c.isNull(3) ? 0 : c.getLong(3);
                    out.add(d);
                }
            }
        }
        for (String[] d : dirs) list(tree, d[0], d[1], out);
    }

    Result importTree(Uri tree) {
        try {
            String root = findRoot(tree, DocumentsContract.getTreeDocumentId(tree), 0);
            if (root == null)
                return new Result(false, ctx.getString(R.string.re3_imp_missing_files));
            List<Doc> files = new ArrayList<>();
            list(tree, root, "", files);
            files.sort((a, b) -> Integer.compare(order(a.rel), order(b.rel)));
            total = 0;
            long need = 0;
            for (Doc d : files) {
                total += d.size;
                File f = new File(dest, d.rel);
                if (!(f.isFile() && f.length() == d.size)) need += d.size;
            }
            if (need > freeBytes(dest) - (500L << 20))
                return new Result(false, ctx.getString(R.string.re3_imp_low_space, need / 1e9, freeBytes(dest) / 1e9));
            t0 = System.nanoTime(); done = 0;
            for (Doc d : files) {
                if (cancelled) return new Result(false, ctx.getString(R.string.re3_imp_cancelled));
                File out = new File(dest, d.rel);
                if (out.isFile() && out.length() == d.size) { done += d.size; tick(d.rel); }
                else try (InputStream in = cr.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, d.id))) {
                    copy(in, out, d.rel);
                }
            }
            return new Result(true, ctx.getString(R.string.re3_imp_done, files.size(), total / 1e9));
        } catch (Exception e) {
            return new Result(false, ctx.getString(R.string.re3_imp_failed, String.valueOf(e.getMessage())));
        }
    }

    static final File HUB_FALLBACK = new File("/sdcard/recomp");

    static boolean isArchiveName(String lowerName) {
        return lowerName.endsWith(".zip") || lowerName.endsWith(".7z") || lowerName.endsWith(".rar");
    }

    static File findPack(List<File> dirs) {
        for (File dir : dirs) {
            File[] fs = dir == null ? null : dir.listFiles();
            if (fs == null) continue;
            for (File f : fs) {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (f.isFile() && f.canRead() && isArchiveName(n)
                        && (!dir.equals(HUB_FALLBACK) || n.startsWith("re3") || n.startsWith("resident-evil-3") || n.startsWith("residentevil3")))
                    return f;
            }
        }
        return null;
    }

    private static final class ZEntry {
        String name;
        int method;
        long compSize, size, localOff;
    }

    private void readFully(FileChannel ch, long pos, ByteBuffer dst) throws IOException {
        while (dst.hasRemaining()) {
            int n = ch.read(dst, pos);
            if (n < 0) throw new IOException(ctx.getString(R.string.re3_imp_zip_eof));
            pos += n;
        }
    }

    private List<ZEntry> readZipCentralDir(FileChannel ch) throws IOException {
        long fileSize = ch.size();
        if (fileSize < 22) throw new IOException(ctx.getString(R.string.re3_imp_zip_too_small));
        int tailLen = (int) Math.min(fileSize, 65557L);
        long tailOff = fileSize - tailLen;
        ByteBuffer tail = ByteBuffer.allocate(tailLen).order(ByteOrder.LITTLE_ENDIAN);
        readFully(ch, tailOff, tail);
        int eocd = -1;
        for (int i = tailLen - 22; i >= 0; i--) {
            if (tail.getInt(i) == 0x06054b50) { eocd = i; break; }
        }
        if (eocd < 0) throw new IOException(ctx.getString(R.string.re3_imp_zip_no_cd));
        long cdEntries = tail.getShort(eocd + 10) & 0xFFFFL;
        long cdSize = tail.getInt(eocd + 12) & 0xFFFFFFFFL;
        long cdOff = tail.getInt(eocd + 16) & 0xFFFFFFFFL;
        long eocdFileOff = tailOff + eocd;
        if (eocdFileOff >= 20) {
            ByteBuffer loc = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
            readFully(ch, eocdFileOff - 20, loc);
            if (loc.getInt(0) == 0x07064b50) {
                long z64Off = loc.getLong(8);
                ByteBuffer z64 = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN);
                readFully(ch, z64Off, z64);
                if (z64.getInt(0) != 0x06064b50) throw new IOException(ctx.getString(R.string.re3_imp_zip_bad_z64));
                cdEntries = z64.getLong(32);
                cdSize = z64.getLong(40);
                cdOff = z64.getLong(48);
            }
        }
        if (cdSize <= 0 || cdSize > (64L << 20)) throw new IOException(ctx.getString(R.string.re3_imp_zip_cd_too_large, cdSize));
        ByteBuffer cd = ByteBuffer.allocate((int) cdSize).order(ByteOrder.LITTLE_ENDIAN);
        readFully(ch, cdOff, cd);
        List<ZEntry> out = new ArrayList<>((int) Math.min(cdEntries, 4096));
        int p = 0;
        for (long i = 0; i < cdEntries && p + 46 <= cd.capacity(); i++) {
            if (cd.getInt(p) != 0x02014b50) throw new IOException(ctx.getString(R.string.re3_imp_zip_bad_entry, p));
            int method = cd.getShort(p + 10) & 0xFFFF;
            long csz = cd.getInt(p + 20) & 0xFFFFFFFFL;
            long usz = cd.getInt(p + 24) & 0xFFFFFFFFL;
            int nlen = cd.getShort(p + 28) & 0xFFFF;
            int elen = cd.getShort(p + 30) & 0xFFFF;
            int clen = cd.getShort(p + 32) & 0xFFFF;
            long loff = cd.getInt(p + 42) & 0xFFFFFFFFL;
            byte[] nb = new byte[nlen];
            cd.position(p + 46);
            cd.get(nb);
            String name = new String(nb, StandardCharsets.UTF_8);
            int ep = p + 46 + nlen, eend = ep + elen;
            while (ep + 4 <= eend) {
                int tag = cd.getShort(ep) & 0xFFFF;
                int sz = cd.getShort(ep + 2) & 0xFFFF;
                ep += 4;
                if (tag == 0x0001 && ep + sz <= eend) {
                    int q = ep;
                    if (usz == 0xFFFFFFFFL && q + 8 <= ep + sz) { usz = cd.getLong(q); q += 8; }
                    if (csz == 0xFFFFFFFFL && q + 8 <= ep + sz) { csz = cd.getLong(q); q += 8; }
                    if (loff == 0xFFFFFFFFL && q + 8 <= ep + sz) { loff = cd.getLong(q); }
                }
                ep += sz;
            }
            p += 46 + nlen + elen + clen;
            if (name.endsWith("/") || name.contains("..") || name.startsWith("/") || skipped(name)) continue;
            ZEntry ze = new ZEntry();
            ze.name = name; ze.method = method; ze.compSize = csz; ze.size = usz; ze.localOff = loff;
            out.add(ze);
        }
        return out;
    }

    private InputStream openEntryStream(final FileChannel ch, ZEntry e) throws IOException {
        ByteBuffer lh = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN);
        readFully(ch, e.localOff, lh);
        if (lh.getInt(0) != 0x04034b50) throw new IOException(ctx.getString(R.string.re3_imp_zip_bad_local, e.name));
        int nlen = lh.getShort(26) & 0xFFFF;
        int elen = lh.getShort(28) & 0xFFFF;
        final long start = e.localOff + 30L + nlen + elen;
        InputStream bounded = new InputStream() {
            long pos = start, rem = e.compSize;
            @Override public int read() throws IOException {
                byte[] b = new byte[1];
                int n = read(b, 0, 1);
                return n < 0 ? -1 : (b[0] & 0xFF);
            }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                if (len == 0) return 0;
                if (rem <= 0) return -1;
                int want = (int) Math.min(len, rem);
                ByteBuffer bb = ByteBuffer.wrap(b, off, want);
                int n = ch.read(bb, pos);
                if (n < 0) return -1;
                pos += n; rem -= n;
                return n;
            }
        };
        if (e.method == 0) return bounded;
        if (e.method == 8) {
            final Inflater inf = new Inflater(true);
            return new InflaterInputStream(bounded, inf, 65536) {
                @Override public void close() throws IOException {
                    try { super.close(); } finally { inf.end(); }
                }
            };
        }
        throw new IOException(ctx.getString(R.string.re3_imp_zip_bad_method, e.method, e.name));
    }

    Result extractPack(File zip, Runnable afterwards) {
        try (FileInputStream fis = new FileInputStream(zip)) {
            return extractPack(fis.getChannel(), afterwards);
        } catch (Exception e) {
            return new Result(false, ctx.getString(R.string.re3_imp_extract_failed, String.valueOf(e.getMessage())));
        }
    }

    Result extractPack(FileChannel ch, Runnable afterwards) {
        try {
            List<ZEntry> es = readZipCentralDir(ch);
            /* Support ZIP packs with either flat layout or a single top-level folder prefix */
            String stripPrefix = "";
            for (ZEntry e : es) {
                String n = e.name.replace('\\', '/');
                int sl = n.lastIndexOf('/');
                String base = sl >= 0 ? n.substring(sl + 1) : n;
                if (MAIN_EXE.equalsIgnoreCase(base)) {
                    stripPrefix = sl >= 0 ? n.substring(0, sl + 1) : "";
                    break;
                }
            }
            boolean hasExe = false, hasPak = false;
            List<ZEntry> filtered = new ArrayList<>();
            for (ZEntry e : es) {
                String n = e.name.replace('\\', '/');
                if (!stripPrefix.isEmpty()) {
                    if (!n.startsWith(stripPrefix)) continue;
                    n = n.substring(stripPrefix.length());
                }
                if (n.isEmpty() || skipped(n)) continue;
                e.name = n;
                if (MAIN_EXE.equalsIgnoreCase(n)) hasExe = true;
                if (MAIN_PAK.equalsIgnoreCase(n)) hasPak = true;
                filtered.add(e);
            }
            if (!hasExe || !hasPak)
                return new Result(false, ctx.getString(R.string.re3_imp_pack_no_exe));
            filtered.sort((a, b) -> Integer.compare(order(a.name), order(b.name)));
            total = 0;
            long need = 0;
            for (ZEntry e : filtered) {
                total += e.size;
                File f = new File(dest, e.name);
                if (!(f.isFile() && f.length() == e.size)) need += e.size;
            }
            if (need > freeBytes(dest) - (500L << 20))
                return new Result(false, ctx.getString(R.string.re3_imp_low_space_extract, need / 1e9, freeBytes(dest) / 1e9));
            t0 = System.nanoTime(); done = 0;
            for (ZEntry e : filtered) {
                if (cancelled) return new Result(false, ctx.getString(R.string.re3_imp_extract_cancelled));
                String rel = e.name;
                File out = new File(dest, rel);
                if (out.isFile() && out.length() == e.size) { done += e.size; tick(rel); }
                else try (InputStream in = openEntryStream(ch, e)) { copy(in, out, rel); }
            }
        } catch (Exception e) {
            return new Result(false, ctx.getString(R.string.re3_imp_extract_failed, String.valueOf(e.getMessage())));
        }
        if (!installed(dest)) return new Result(false, ctx.getString(R.string.re3_imp_pack_incomplete));
        if (afterwards != null) try { afterwards.run(); } catch (RuntimeException ignored) { }
        return new Result(true, ctx.getString(R.string.re3_imp_pack_done, total / 1e9));
    }

    /* ------------------------------------------------------------------------------------
     * Multi-format archive import (ZIP / 7z / RAR). Format detection uses magic bytes.
     * ------------------------------------------------------------------------------------ */
    static final int FMT_UNKNOWN = 0, FMT_ZIP = 1, FMT_7Z = 2, FMT_RAR4 = 3, FMT_RAR5 = 4;

    static int sniff(FileChannel ch) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(8);
        long pos = 0;
        while (b.hasRemaining()) {
            int n = ch.read(b, pos);
            if (n < 0) break;
            pos += n;
        }
        int len = b.position();
        byte[] h = new byte[len];
        b.flip();
        b.get(h);
        if (len >= 6 && h[0] == '7' && h[1] == 'z' && (h[2] & 0xFF) == 0xBC && (h[3] & 0xFF) == 0xAF
                && h[4] == 0x27 && h[5] == 0x1C) return FMT_7Z;
        if (len >= 7 && h[0] == 'R' && h[1] == 'a' && h[2] == 'r' && h[3] == '!' && h[4] == 0x1A && h[5] == 0x07) {
            if (h[6] == 0x00) return FMT_RAR4;
            if (len >= 8 && h[6] == 0x01 && h[7] == 0x00) return FMT_RAR5;
        }
        if (len >= 4 && h[0] == 'P' && h[1] == 'K') return FMT_ZIP;
        return FMT_UNKNOWN;
    }

    /** One archive entry after path normalisation. {@code rel == null} means "do not write this entry". */
    private static final class Plan {
        String rel;
        long size;
    }

    private static String norm(String raw) {
        String n = raw.replace('\\', '/');
        while (n.startsWith("./")) n = n.substring(2);
        return n;
    }

    /** Folder prefix (with trailing slash) that holds re3.exe; the shallowest match wins. */
    private static String findStrip(List<String> names) {
        String best = "";
        int bestDepth = Integer.MAX_VALUE;
        for (String raw : names) {
            if (raw == null) continue;
            String n = norm(raw);
            int sl = n.lastIndexOf('/');
            String base = sl >= 0 ? n.substring(sl + 1) : n;
            if (!MAIN_EXE.equalsIgnoreCase(base)) continue;
            int depth = 0;
            for (int i = 0; i < n.length(); i++) if (n.charAt(i) == '/') depth++;
            if (depth < bestDepth) { bestDepth = depth; best = sl >= 0 ? n.substring(0, sl + 1) : ""; }
        }
        return best;
    }

    /** Safe relative path inside the game folder, or null if the entry must be ignored. */
    private static String relName(String raw, String strip) {
        if (raw == null) return null;
        String n = norm(raw);
        if (n.isEmpty() || n.endsWith("/") || n.startsWith("/")) return null;
        if (n.length() >= 2 && n.charAt(1) == ':') return null;
        for (String seg : n.split("/")) if (seg.equals("..")) return null;
        if (!strip.isEmpty()) {
            if (!n.startsWith(strip)) return null;
            n = n.substring(strip.length());
        }
        if (n.isEmpty() || skipped(n)) return null;
        return n;
    }

    /** names[i] == null marks a directory / anti-item. Returns one Plan per input entry, in order. */
    private static List<Plan> buildPlans(List<String> names, List<Long> sizes) {
        String strip = findStrip(names);
        List<Plan> out = new ArrayList<>(names.size());
        for (int i = 0; i < names.size(); i++) {
            Plan p = new Plan();
            p.rel = relName(names.get(i), strip);
            p.size = Math.max(0L, sizes.get(i));
            out.add(p);
        }
        return out;
    }

    /** Checks the plan contains re3.exe + re_chunk_000.pak and that there is enough space. Null = OK. */
    private Result verifyPlans(List<Plan> plans) {
        boolean hasExe = false, hasPak = false;
        total = 0;
        long need = 0;
        for (Plan p : plans) {
            if (p.rel == null) continue;
            if (MAIN_EXE.equalsIgnoreCase(p.rel)) hasExe = true;
            if (MAIN_PAK.equalsIgnoreCase(p.rel)) hasPak = true;
            total += p.size;
            File f = new File(dest, p.rel);
            if (!(f.isFile() && f.length() == p.size)) need += p.size;
        }
        if (!hasExe || !hasPak) return new Result(false, ctx.getString(R.string.re3_imp_pack_no_exe));
        if (need > freeBytes(dest) - (500L << 20))
            return new Result(false, ctx.getString(R.string.re3_imp_low_space_extract, need / 1e9, freeBytes(dest) / 1e9));
        return null;
    }

    private Result finishArchive(Runnable afterwards) {
        if (!installed(dest)) return new Result(false, ctx.getString(R.string.re3_imp_pack_incomplete));
        if (afterwards != null) try { afterwards.run(); } catch (RuntimeException ignored) { }
        return new Result(true, ctx.getString(R.string.re3_imp_pack_done, total / 1e9));
    }

    /** Copies one entry and verifies the written size, so a truncated archive never passes as "installed". */
    private void copyChecked(InputStream in, File out, String rel, long expected) throws IOException {
        copy(in, out, rel);
        if (out.length() != expected) {
            long got = out.length();
            out.delete();
            throw new IOException(ctx.getString(R.string.re3_imp_entry_size, rel, expected, got));
        }
    }

    /**
     * Imports a ZIP, 7z or RAR (1.5-4.x) data pack. Pass the picked file descriptor in {@code pfd}
     * (preferred, used for the system file picker) or a plain {@code file}.
     */
    Result extractArchive(File file, ParcelFileDescriptor pfd, Runnable afterwards) {
        ParcelFileDescriptor dup = null;
        FileInputStream fis = null;
        File tmp = null;
        try {
            if (pfd != null) {
                dup = pfd.dup();
                fis = new ParcelFileDescriptor.AutoCloseInputStream(dup);
            } else if (file != null) {
                fis = new FileInputStream(file);
            } else {
                return new Result(false, ctx.getString(R.string.re3_status_pack_unreadable));
            }
            FileChannel ch = fis.getChannel();
            int fmt = sniff(ch);
            if (fmt == FMT_7Z) return extract7z(ch, afterwards);
            if (fmt == FMT_RAR5) return new Result(false, ctx.getString(R.string.re3_imp_rar5_unsupported));
            if (fmt == FMT_RAR4) {
                File src = null;
                if (pfd == null) src = file;
                else {
                    File viaProc = new File("/proc/self/fd/" + dup.getFd());
                    if (viaProc.canRead()) src = viaProc;
                }
                if (src != null) {
                    try {
                        return extractRar(src, afterwards);
                    } catch (IOException | com.github.junrar.exception.RarException e) {
                        if (pfd == null || cancelled || total != 0) throw e;
                        /* /proc/self/fd not usable for this provider: fall back to a temporary copy below */
                    }
                }
                long size = ch.size();
                dest.mkdirs();
                if (size > freeBytes(dest) - (1L << 30))
                    return new Result(false, ctx.getString(R.string.re3_imp_low_space_extract, size / 1e9, freeBytes(dest) / 1e9));
                tmp = new File(dest, "archive-import.rar.tmp");
                total = size; done = 0; t0 = System.nanoTime();
                copy(fis, tmp, tmp.getName());
                return extractRar(tmp, afterwards);
            }
            Result r = extractPack(ch, afterwards);
            if (!r.ok && fmt == FMT_UNKNOWN) return new Result(false, ctx.getString(R.string.re3_imp_archive_unknown, r.message));
            return r;
        } catch (OutOfMemoryError oom) {
            return new Result(false, ctx.getString(R.string.re3_imp_extract_failed, ctx.getString(R.string.re3_imp_oom)));
        } catch (Throwable e) {
            if (cancelled) return new Result(false, ctx.getString(R.string.re3_imp_extract_cancelled));
            return new Result(false, ctx.getString(R.string.re3_imp_extract_failed, String.valueOf(e.getMessage())));
        } finally {
            if (tmp != null) { tmp.delete(); new File(tmp.getPath() + ".part").delete(); }
            if (fis != null) try { fis.close(); } catch (IOException ignored) { }
        }
    }

    private Result extract7z(FileChannel ch, Runnable afterwards) throws IOException {
        try (final SevenZFile sz = new SevenZFile(ch)) {
            List<SevenZArchiveEntry> entries = new ArrayList<>();
            for (SevenZArchiveEntry e : sz.getEntries()) entries.add(e);
            List<String> names = new ArrayList<>(entries.size());
            List<Long> sizes = new ArrayList<>(entries.size());
            for (SevenZArchiveEntry e : entries) {
                boolean file = !e.isDirectory() && !e.isAntiItem();
                names.add(file ? e.getName() : null);
                sizes.add(file ? e.getSize() : 0L);
            }
            List<Plan> plans = buildPlans(names, sizes);
            Result bad = verifyPlans(plans);
            if (bad != null) return bad;
            InputStream in = new InputStream() {
                @Override public int read() throws IOException { return sz.read(); }
                @Override public int read(byte[] b, int off, int len) throws IOException { return sz.read(b, off, len); }
            };
            t0 = System.nanoTime(); done = 0;
            int idx = 0;
            SevenZArchiveEntry e;
            while ((e = sz.getNextEntry()) != null) {
                if (cancelled) return new Result(false, ctx.getString(R.string.re3_imp_extract_cancelled));
                if (idx >= plans.size()) break;
                Plan p = plans.get(idx++);
                if (p.rel == null) continue;
                File out = new File(dest, p.rel);
                if (out.isFile() && out.length() == p.size) { done += p.size; tick(p.rel); continue; }
                copyChecked(in, out, p.rel, p.size);
            }
            return finishArchive(afterwards);
        }
    }

    /* junrar's accessors differ slightly between releases, so read them reflectively. */
    private static String rarName(FileHeader h) {
        for (String m : new String[] { "getFileName", "getFileNameString" }) {
            try {
                Object o = h.getClass().getMethod(m).invoke(h);
                if (o instanceof String && !((String) o).isEmpty()) return (String) o;
            } catch (Exception ignored) { }
        }
        return "";
    }

    private static long rarSize(FileHeader h) {
        for (String m : new String[] { "getFullUnpackSize", "getUnpSize" }) {
            try {
                Object o = h.getClass().getMethod(m).invoke(h);
                if (o instanceof Number) return ((Number) o).longValue();
            } catch (Exception ignored) { }
        }
        return 0L;
    }

    /** Counts bytes into progress and optionally writes them; a null target just decodes (solid archives). */
    private final class RarSink extends OutputStream {
        private final OutputStream o;
        private final String rel;
        RarSink(OutputStream o, String rel) { this.o = o; this.rel = rel; }
        @Override public void write(int b) throws IOException { write(new byte[] { (byte) b }, 0, 1); }
        @Override public void write(byte[] b, int off, int len) throws IOException {
            if (cancelled) throw new IOException(ctx.getString(R.string.re3_imp_cancelled));
            if (o != null) { o.write(b, off, len); done += len; tick(rel); }
        }
    }

    private Result extractRar(File rar, Runnable afterwards) throws Exception {
        try (Archive ar = new Archive(rar)) {
            List<FileHeader> hs = ar.getFileHeaders();
            List<String> names = new ArrayList<>(hs.size());
            List<Long> sizes = new ArrayList<>(hs.size());
            for (FileHeader h : hs) {
                names.add(h.isDirectory() ? null : rarName(h));
                sizes.add(h.isDirectory() ? 0L : rarSize(h));
            }
            List<Plan> plans = buildPlans(names, sizes);
            Result bad = verifyPlans(plans);
            if (bad != null) return bad;
            t0 = System.nanoTime(); done = 0;
            for (int i = 0; i < hs.size(); i++) {
                if (cancelled) return new Result(false, ctx.getString(R.string.re3_imp_extract_cancelled));
                FileHeader h = hs.get(i);
                if (h.isDirectory()) continue;
                Plan p = plans.get(i);
                /* Solid RAR archives must be decoded in order, so skipped entries are decoded into the void. */
                if (p.rel == null) { ar.extractFile(h, new RarSink(null, "")); continue; }
                File out = new File(dest, p.rel);
                if (out.isFile() && out.length() == p.size) {
                    ar.extractFile(h, new RarSink(null, p.rel));
                    done += p.size; tick(p.rel);
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null) parent.mkdirs();
                File part = new File(out.getPath() + ".part");
                boolean okWrite = false;
                try (OutputStream fo = new FileOutputStream(part)) {
                    ar.extractFile(h, new RarSink(fo, p.rel));
                    okWrite = true;
                } finally {
                    if (!okWrite) part.delete();
                }
                if (part.length() != p.size) {
                    long got = part.length();
                    part.delete();
                    throw new IOException(ctx.getString(R.string.re3_imp_entry_size, p.rel, p.size, got));
                }
                if (!part.renameTo(out)) {
                    out.delete();
                    if (!part.renameTo(out)) throw new IOException(ctx.getString(R.string.re3_imp_write_failed, out.getPath()));
                }
            }
            return finishArchive(afterwards);
        }
    }


    private static int order(String rel) {
        return MAIN_EXE.equalsIgnoreCase(rel) ? 0 : 1;
    }

    private void copy(InputStream in, File out, String rel) throws IOException {
        File parent = out.getParentFile();
        if (parent != null) parent.mkdirs();
        File part = new File(out.getPath() + ".part");
        try (OutputStream o = new FileOutputStream(part)) {
            int k;
            while ((k = in.read(buf)) > 0) {
                if (cancelled) throw new IOException(ctx.getString(R.string.re3_imp_cancelled));
                o.write(buf, 0, k); done += k; tick(rel);
            }
        }
        if (!part.renameTo(out)) { out.delete(); if (!part.renameTo(out)) throw new IOException(ctx.getString(R.string.re3_imp_write_failed, out.getPath())); }
    }

    private void tick(String rel) {
        long now = System.nanoTime();
        if (now - lastUi < 200_000_000L && done < total) return;
        lastUi = now;
        double s = (now - t0) / 1e9;
        progress.update(rel, done, total, s > 0.5 ? (long) (done / s) : 0);
    }
}
