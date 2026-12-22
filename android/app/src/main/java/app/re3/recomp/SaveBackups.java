package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Save backups as plain ZIP files (open them with any unzip tool). Kinds: made by the player, taken
 * automatically after playing, and a safety copy taken right before a restore or a PC-save import.
 * File name: {@code <kind>-<epoch millis>.zip}. Pure java.io so it can be unit-tested without Android.
 */
final class SaveBackups {
    enum Kind { MANUAL, AUTO, SAFETY }

    static final class Backup {
        final File file; final Kind kind; final long taken; final int files; final long bytes;
        Backup(File file, Kind kind, long taken, int files, long bytes) {
            this.file = file; this.kind = kind; this.taken = taken; this.files = files; this.bytes = bytes;
        }
    }

    private final File saveDir, backupDir;

    SaveBackups(File saveDir, File backupDir) { this.saveDir = saveDir; this.backupDir = backupDir; }

    static File defaultBackupDir(File saveDir) { return new File(saveDir.getParentFile(), "save_backups"); }

    private static boolean isSave(File f) {
        String n = f.getName();
        return f.isFile() && !n.startsWith(".") && !n.endsWith(".part") && f.length() > 0;
    }

    private List<File> currentSaves() {
        List<File> out = new ArrayList<>();
        File[] l = saveDir.listFiles();
        if (l != null) for (File f : l) if (isSave(f)) out.add(f);
        Collections.sort(out);
        return out;
    }

    int saveCount() { return currentSaves().size(); }

    long saveBytes() { long b = 0; for (File f : currentSaves()) b += f.length(); return b; }

    /** Time the newest save file was written, 0 if there are none. */
    long newestSave() { long n = 0; for (File f : currentSaves()) n = Math.max(n, f.lastModified()); return n; }

    /** Returns null when there is nothing to back up. */
    Backup create(Kind kind) throws IOException {
        List<File> saves = currentSaves();
        if (saves.isEmpty()) return null;
        if (!backupDir.isDirectory() && !backupDir.mkdirs()) throw new IOException(backupDir.getPath());
        long now = System.currentTimeMillis();
        File out = new File(backupDir, kind.name().toLowerCase(Locale.ROOT) + "-" + now + ".zip");
        File tmp = new File(backupDir, out.getName() + ".part");
        long bytes = 0;
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(tmp))) {
            for (File f : saves) {
                ZipEntry e = new ZipEntry(f.getName());
                e.setTime(f.lastModified());
                z.putNextEntry(e);
                try (InputStream in = new FileInputStream(f)) { copy(in, z); }
                z.closeEntry();
                bytes += f.length();
            }
        }
        if (!tmp.renameTo(out)) throw new IOException(out.getPath());
        return new Backup(out, kind, now, saves.size(), bytes);
    }

    List<Backup> list() {
        List<Backup> out = new ArrayList<>();
        File[] l = backupDir.listFiles();
        if (l == null) return out;
        for (File f : l) {
            String n = f.getName();
            if (!n.endsWith(".zip")) continue;
            int dash = n.indexOf('-');
            if (dash <= 0) continue;
            Kind k;
            try { k = Kind.valueOf(n.substring(0, dash).toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException e) { continue; }
            long taken;
            try { taken = Long.parseLong(n.substring(dash + 1, n.length() - 4)); } catch (NumberFormatException e) { continue; }
            int files = 0; long bytes = 0;
            try (ZipFile z = new ZipFile(f)) {
                Enumeration<? extends ZipEntry> en = z.entries();
                while (en.hasMoreElements()) { ZipEntry e = en.nextElement(); if (!e.isDirectory()) { files++; bytes += Math.max(0, e.getSize()); } }
            } catch (IOException e) { continue; }
            out.add(new Backup(f, k, taken, files, bytes));
        }
        Collections.sort(out, (a, b) -> Long.compare(b.taken, a.taken));
        return out;
    }

    /** Takes a safety copy of the current saves, then replaces them with the contents of [b]. Returns files restored. */
    int restore(Backup b) throws IOException {
        // Validate the archive first so a corrupt file can never wipe the current saves.
        List<String> names = new ArrayList<>();
        try (ZipFile z = new ZipFile(b.file)) {
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                String n = e.getName();
                if (n.contains("/") || n.contains("\\") || n.contains("..") || n.isEmpty()) continue;
                names.add(n);
            }
        }
        if (names.isEmpty()) throw new IOException("empty backup");
        create(Kind.SAFETY);
        if (!saveDir.isDirectory() && !saveDir.mkdirs()) throw new IOException(saveDir.getPath());
        for (File f : currentSaves()) f.delete();
        int n = 0;
        try (ZipFile z = new ZipFile(b.file)) {
            for (String name : names) {
                ZipEntry e = z.getEntry(name);
                File part = new File(saveDir, name + ".part");
                try (InputStream in = z.getInputStream(e); OutputStream o = new FileOutputStream(part)) { copy(in, o); }
                File dst = new File(saveDir, name);
                if (!part.renameTo(dst)) throw new IOException(dst.getPath());
                if (e.getTime() > 0) dst.setLastModified(e.getTime());
                n++;
            }
        }
        return n;
    }

    boolean delete(Backup b) { return b.file.delete(); }

    /** Keeps only the newest [keep] backups of [kind]. */
    void prune(Kind kind, int keep) {
        int seen = 0;
        for (Backup b : list()) if (b.kind == kind && ++seen > keep) b.file.delete();
    }

    private static void copy(InputStream in, OutputStream o) throws IOException {
        byte[] buf = new byte[64 * 1024];
        int k;
        while ((k = in.read(buf)) > 0) o.write(buf, 0, k);
    }
}
