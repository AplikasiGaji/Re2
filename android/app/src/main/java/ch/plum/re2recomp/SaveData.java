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

/** Save data lives in Android/media/<package>/saves. */
final class SaveData {
    static final int PICK = 7301;
    private static final int LIMIT = 32 << 20;

    static File dir(Activity a) {
        File[] media = a.getExternalMediaDirs();
        File d = media.length > 0 && media[0] != null ? new File(media[0], "saves")
                : new File(Launcher.re2User(a), "steam_saves");
        d.mkdirs();
        if (!new File(d, ".nomedia").exists()) migrate(a, d);
        return d;
    }

    /** Once: the obb saves are the current ones and replace older copies (which are backed up). */
    private static void migrate(Activity a, File to) {
        try {
            File[] obb = new File(a.getObbDir(), "saves").listFiles(File::isFile);
            if (obb != null) for (File f : obb) {
                File dst = new File(to, f.getName());
                if (dst.exists()) backup(to, dst);
                Files.copy(f.toPath(), dst.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            File[] early = new File(Launcher.re2User(a), "steam_saves").listFiles(File::isFile);
            if (early != null) for (File f : early) {
                File dst = new File(to, f.getName());
                if (!dst.exists()) Files.copy(f.toPath(), dst.toPath());
            }
            new File(to, ".nomedia").createNewFile();      // also marks the move as done
        } catch (IOException ignored) {
            // no marker: tried again next time
        }
    }

    private static void backup(File saves, File f) throws IOException {
        File b = new File(saves.getParentFile(), "saves_backup/" + System.currentTimeMillis());
        b.mkdirs();
        Files.copy(f.toPath(), new File(b, f.getName()).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    /** AccountID from a userdata folder number or a SteamID64; 0 if neither. */
    static long accountId(String s) {
        try {
            long v = Long.parseLong(s.trim());
            if (v > 0x0110000100000000L && v <= 0x01100001FFFFFFFFL) return v - 0x0110000100000000L;
            return v > 0 && v <= 0xFFFFFFFFL ? v : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static void pick(Activity a) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        a.startActivityForResult(i, PICK);
    }

    static void importFrom(Activity a, Intent data, Consumer<String> done) {
        importFrom(a, data, "re2", done);
    }

    static void importFrom(Activity a, Intent data, String game, Consumer<String> done) {
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData() != null) uris.add(data.getData());
        android.widget.EditText id = new android.widget.EditText(a);
        id.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        id.setHint("Steam ID pemilik save");
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(a).setTitle("Import save")
                .setMessage("Langsung: tanpa Steam ID (coba ini dulu).\nPakai Steam ID: isi nomor folder userdata atau SteamID64 akun pembuat save.")
                .setView(id).setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton("Langsung", (d, w) -> run(a, uris, game, 0, done))
                .setPositiveButton("Pakai Steam ID", null).show();
        // set after show() so a wrong ID keeps the dialog open
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            long account = accountId(id.getText().toString());
            if (account == 0) { id.setError("Steam ID tidak valid"); return; }
            dialog.dismiss();
            run(a, uris, game, account, done);
        });
    }

    /** Writes the game's saves into a zip the player chose. */
    static void exportTo(Activity a, Uri to, String game, Consumer<String> done) {
        new Thread(() -> {
            String msg;
            try {
                File[] files = GameSlots.saves(a, game).listFiles(f -> f.isFile() && f.getName().endsWith(".bin"));
                if (files == null || files.length == 0) throw new IOException(a.getString(R.string.save_none));
                try (OutputStream os = a.getContentResolver().openOutputStream(to, "wt")) {
                    if (os == null) throw new IOException(String.valueOf(to));
                    java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(os);
                    for (File f : files) {
                        z.putNextEntry(new ZipEntry(f.getName()));
                        Files.copy(f.toPath(), z);
                        z.closeEntry();
                    }
                    z.finish();
                }
                msg = a.getString(R.string.save_exported, files.length);
            } catch (Exception e) {
                msg = a.getString(R.string.save_export_failed, String.valueOf(e.getMessage()));
            }
            String m = msg;
            a.runOnUiThread(() -> done.accept(m));
        }, "save-export").start();
    }

    private static void run(Activity a, List<Uri> uris, String game, long account, Consumer<String> done) {
        new Thread(() -> {
            String msg;
            try {
                // read and check everything before touching the existing saves
                Map<String, byte[]> found = new LinkedHashMap<>();
                for (Uri u : uris) read(a, u, found);
                if (found.isEmpty()) throw new IOException("tidak ada file save " + game.toUpperCase(Locale.ROOT) + " yang valid");
                File d = GameSlots.saves(a, game);
                for (Map.Entry<String, byte[]> e : found.entrySet()) {
                    File dst = new File(d, e.getKey());
                    if (dst.exists()) backup(d, dst);
                    File part = new File(d, e.getKey() + ".part");
                    Files.write(part.toPath(), e.getValue());
                    if (!part.renameTo(dst)) throw new IOException("gagal menulis " + e.getKey());
                }
                // steam_id.txt is read by runtime/src/steam.c; without it the app's default account is used
                File user = GameSlots.user(a, game), idFile = new File(user, "steam_id.txt");
                if (idFile.exists()) backup(d, idFile);
                if (account > 0) {
                    user.mkdirs();
                    Files.write(idFile.toPath(), Long.toString(account).getBytes());
                } else Files.deleteIfExists(idFile.toPath());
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
            readZip(z, out);
        }
    }

    /** A PC folder (.../remote/win64_save/) wins over loose files elsewhere in the same zip. */
    static void readZip(ZipInputStream z, Map<String, byte[]> out) throws IOException {
        Map<String, byte[]> pc = new LinkedHashMap<>(), other = new LinkedHashMap<>();
        for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
            if (e.isDirectory()) continue;
            boolean isPc = e.getName().contains("remote/win64_save/");
            add(e.getName(), z, isPc ? pc : other);
        }
        out.putAll(pc.isEmpty() ? other : pc);
    }

    /** Converts a PC or runtime file name to the runtime's; only intact DSSS saves are taken. */
    static void add(String path, InputStream in, Map<String, byte[]> out) throws IOException {
        String n = path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        if (n.startsWith("data")) n = "win64_save_" + n;
        if (!n.matches("win64_save_data[a-z0-9_\\-]*\\.bin")) return;
        n = n.replace("slot.bin", "Slot.bin");
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        for (int r; (r = in.read(buf)) > 0; ) {
            b.write(buf, 0, r);
            if (b.size() > LIMIT) throw new IOException(n + " terlalu besar");
        }
        byte[] v = b.toByteArray();
        if (v.length < 8 || v[0] != 'D' || v[1] != 'S' || v[2] != 'S' || v[3] != 'S') return;
        // the last 4 bytes are the MurmurHash3 of everything before them
        int stored = java.nio.ByteBuffer.wrap(v, v.length - 4, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt();
        if (PakFile.murmur3(Arrays.copyOf(v, v.length - 4)) != stored) throw new IOException(n + " rusak");
        out.put(n, v);
    }
}
