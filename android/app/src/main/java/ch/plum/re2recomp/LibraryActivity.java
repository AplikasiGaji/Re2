package ch.plum.re2recomp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.view.WindowManager;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;

/** Home screen: the games, each in its own folder under Android/data/<package>/files/game/. */
public class LibraryActivity extends Activity {
    private static final int PICK = 41;
    private LinearLayout list;
    private TextView status;
    private String importing;
    private volatile boolean busy;

    /** {folder, name, description} */
    private static final String[][] BUILT_IN = {
        {"re2", "Resident Evil 2 Remake", "Leon dan Claire bertahan hidup di Raccoon City. Versi Steam DX11 (non-RT)."},
        {"re3", "Resident Evil 3 Remake", "Jill Valentine kabur dari Raccoon City sambil diburu Nemesis."},
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(48, 32, 48, 32);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF08111F);
        scroll.addView(list);
        setContentView(scroll);
        status = text("", 14);
        if (b != null) importing = b.getString("importing");
        GameSlots.arrange(this);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("importing", importing);      // survives a restart while the folder picker is open
    }

    @Override protected void onResume() {
        super.onResume();
        show();
    }

    private TextView text(String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(0xFFE8F1FF);
        t.setPadding(0, 8, 0, 8);
        return t;
    }

    private SharedPreferences prefs() { return getSharedPreferences("library", MODE_PRIVATE); }

    private JSONArray custom() {
        try { return new JSONArray(prefs().getString("games", "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    private void show() {
        list.removeAllViews();
        list.addView(text("Perpustakaan game", 24));
        list.addView(status);
        for (String[] g : BUILT_IN) card(g[0], g[1], g[2], -1);
        JSONArray c = custom();
        for (int i = 0; i < c.length(); i++) {
            JSONObject g = c.optJSONObject(i);
            if (g != null) card(g.optString("id"), g.optString("name"), g.optString("desc"), i);
        }
        list.addView(Orion.button(this, "+ Tambah game", false, this::addGame));
    }

    private File folder(String id) { return GameSlots.folder(this, id); }

    private void card(String id, String name, String desc, int customIndex) {
        boolean re2 = id.equals("re2");
        String[] files = folder(id).list();
        list.addView(text(name, 19));
        list.addView(text(desc, 14));
        list.addView(text((files != null && files.length > 0 ? "Folder berisi file" : "Belum diimpor")
                + (re2 ? "" : "  •  Belum bisa dimainkan: runtime ini hanya untuk RE2"), 12));
        list.addView(re2
                ? Orion.button(this, "Buka", true, () -> startActivity(new Intent(this, Launcher.class)))
                : Orion.button(this, "Impor folder game", false, () -> {
                    if (busy) return;
                    importing = id;
                    startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK);
                }));
        if (id.equals("re3")) {
            list.addView(Orion.button(this, "Menu mod RE3", false, () -> {
                if (!new File(folder(id), "re_chunk_000.pak").isFile()) status.setText("Impor folder game RE3 dulu");
                else startActivity(new Intent(this, ModsActivity.class).putExtra("game", id));
            }));
            list.addView(Orion.button(this, "Impor save RE3", false, () -> SaveData.pick(this)));
        }
        if (customIndex >= 0) list.addView(Orion.button(this, "Hapus dari daftar (file tetap ada)", false, () -> {
            JSONArray c = custom();
            c.remove(customIndex);
            prefs().edit().putString("games", c.toString()).apply();
            show();
        }));
    }

    private void addGame() {
        EditText name = new EditText(this), desc = new EditText(this);
        name.setHint("Nama game");
        desc.setHint("Deskripsi");
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(name);
        box.addView(desc);
        new AlertDialog.Builder(this).setTitle("Tambah game").setView(box)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) return;
                    try {
                        JSONArray c = custom();
                        c.put(new JSONObject().put("id", "game_" + System.currentTimeMillis())
                                .put("name", n).put("desc", desc.getText().toString().trim()));
                        prefs().edit().putString("games", c.toString()).apply();
                    } catch (Exception e) {
                        status.setText(e.getMessage());
                    }
                    show();
                }).show();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == SaveData.PICK) {
            if (res == RESULT_OK && data != null) SaveData.importFrom(this, data, "re3", status::setText);
            return;
        }
        if (req != PICK || res != RESULT_OK || data == null || importing == null) return;
        Uri tree = data.getData();
        File dest = folder(importing);
        busy = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        AlertDialog wait = new AlertDialog.Builder(this).setTitle("Mengimpor")
                .setMessage("Menyalin file game, jangan tutup aplikasi...").setCancelable(false).show();
        new Thread(() -> {
            String msg;
            try {
                String root = DocumentsContract.getTreeDocumentId(tree);
                if (dest.getName().equals("re3")) root = findExe(tree, root, "re3.exe");
                msg = "Selesai: " + copy(tree, root, dest) + " file disalin ke " + dest;
            } catch (Exception e) {
                msg = "Impor gagal: " + e.getMessage();
            }
            String m = msg;
            runOnUiThread(() -> {
                busy = false;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                status.setText(m);
                wait.dismiss();
                new AlertDialog.Builder(this).setTitle("Impor game").setMessage(m)
                        .setPositiveButton(android.R.string.ok, null).show();
                show();
            });
        }, "library-import").start();
    }

    /** The chosen folder, or one directly inside it, that holds the game's exe. */
    private String findExe(Uri tree, String docId, String exe) throws IOException {
        java.util.List<String> dirs = new java.util.ArrayList<>();
        String[] cols = { Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE };
        for (String dir : new String[] { docId, null }) {
            for (String d : dir != null ? java.util.Collections.singletonList(dir) : new java.util.ArrayList<>(dirs)) {
                try (Cursor c = getContentResolver().query(
                        DocumentsContract.buildChildDocumentsUriUsingTree(tree, d), cols, null, null, null)) {
                    while (c != null && c.moveToNext()) {
                        if (c.getString(1).equalsIgnoreCase(exe)) return d;
                        if (dir != null && Document.MIME_TYPE_DIR.equals(c.getString(2))) dirs.add(c.getString(0));
                    }
                }
            }
        }
        throw new IOException(exe + " tidak ditemukan. Pilih folder game yang berisi " + exe);
    }

    private int copy(Uri tree, String docId, File dest) throws IOException {
        if (!dest.isDirectory() && !dest.mkdirs()) throw new IOException("tidak bisa membuat " + dest);
        int count = 0;
        String[] cols = { Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE };
        try (Cursor c = getContentResolver().query(
                DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId), cols, null, null, null)) {
            if (c == null) throw new IOException("folder tidak terbaca");
            while (c.moveToNext()) {
                String name = c.getString(1);
                if (name.contains("/") || name.equals("..")) continue;
                File out = new File(dest, name);
                if (Document.MIME_TYPE_DIR.equals(c.getString(2))) {
                    count += copy(tree, c.getString(0), out);
                    continue;
                }
                count++;
                if (out.isFile() && out.length() == c.getLong(3)) continue;
                File part = new File(dest, name + ".part");
                try (InputStream in = getContentResolver().openInputStream(
                             DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)));
                     OutputStream o = new FileOutputStream(part)) {
                    byte[] buf = new byte[1 << 20];
                    for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
                }
                out.delete();
                if (!part.renameTo(out)) throw new IOException("gagal menulis " + name);
            }
        }
        return count;
    }
}
