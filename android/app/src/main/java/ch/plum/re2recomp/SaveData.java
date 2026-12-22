package ch.plum.re2recomp;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Save data lives in Android/obb/<package>/saves. */
final class SaveData {
    static final int PICK = 7301;
    private static final int LIMIT = 32 << 20;

    static File dir(Activity a) {
        File d = new File(a.getObbDir(), "saves");
        if (!d.isDirectory() && d.mkdirs()) migrate(a, d);
        return d;
    }

    /** Copies saves from the earlier locations once; the originals stay. */
    private static void migrate(Activity a, File to) {
        List<File> old = new ArrayList<>();
        for (File m : a.getExternalMediaDirs()) if (m != null) old.add(new File(m, "saves"));
        old.add(new File(Launcher.userDir(a), "steam_saves"));
        for (File o : old) {
            File[] files = o.listFiles();
            if (files == null) continue;
            for (File f : files) {
                File dst = new File(to, f.getName());
                if (f.isFile() && !dst.exists()) try { Files.copy(f.toPath(), dst.toPath()); } catch (IOException ignored) { }
            }
        }
    }

    static void pick(Activity a) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        a.startActivityForResult(i, PICK);
    }

    static void importFrom(Activity a, Intent data, Consumer<String> done) {
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData() != null) uris.add(data.getData());
        new Thread(() -> {
            String msg;
            try {
                // read and check everything before touching the existing saves
                Map<String, byte[]> found = new LinkedHashMap<>();
                for (Uri u : uris) read(a, u, found);
                if (found.isEmpty()) throw new IOException("tidak ada file save RE2 yang valid");
                File d = dir(a), backup = new File(d.getParentFile(), "saves_backup/" + System.currentTimeMillis());
                for (Map.Entry<String, byte[]> e : found.entrySet()) {
                    File dst = new File(d, e.getKey());
                    if (dst.exists()) {
                        backup.mkdirs();
                        Files.copy(dst.toPath(), new File(backup, e.getKey()).toPath());
                    }
                    File part = new File(d, e.getKey() + ".part");
                    Files.write(part.toPath(), e.getValue());
                    if (!part.renameTo(dst)) throw new IOException("gagal menulis " + e.getKey());
                }
                msg = "Save diimpor: " + found.size() + " file";
            } catch (Exception e) {
                msg = "Import save gagal: " + e.getMessage();
            }
            String m = msg;
            a.runOnUiThread(() -> done.accept(m));
        }, "save-import").start();
    }

    private static void read(Activity a, Uri u, Map<String, byte[]> out) throws IOException {
        String name = "";
        try (Cursor c = a.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        }
        try (InputStream in = a.getContentResolver().openInputStream(u)) {
            if (!name.toLowerCase(Locale.ROOT).endsWith(".zip")) { add(name, in, out); return; }
            ZipInputStream z = new ZipInputStream(in);
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) if (!e.isDirectory()) add(e.getName(), z, out);
        }
    }

    /** Takes win64_save_data*.bin, or the PC's data*.bin under its runtime name. */
    private static void add(String path, InputStream in, Map<String, byte[]> out) throws IOException {
        String n = path.substring(path.lastIndexOf('/') + 1);
        if (n.startsWith("data")) n = "win64_save_" + n;
        if (!n.matches("win64_save_data[A-Za-z0-9_\\-]*\\.bin")) return;
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        for (int r; (r = in.read(buf)) > 0; ) {
            b.write(buf, 0, r);
            if (b.size() > LIMIT) throw new IOException(n + " terlalu besar");
        }
        byte[] v = b.toByteArray();
        if (v.length > 4 && v[0] == 'D' && v[1] == 'S' && v[2] == 'S' && v[3] == 'S') out.put(n, v);
    }
}
