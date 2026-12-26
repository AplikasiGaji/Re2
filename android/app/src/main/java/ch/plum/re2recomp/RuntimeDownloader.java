package ch.plum.re2recomp;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.Toast;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;
import org.json.*;

/**
 * Downloads Android builds of vkd3d-proton, made by the build-runtime-packs workflow from
 * github.com/HansKristian-Work/vkd3d-proton. The upstream release files are Windows DLLs and
 * cannot be loaded here.
 */
final class RuntimeDownloader {
    private static final String API = "https://api.github.com/repos/OsirisQwr/Re2/releases?per_page=50";

    static void show(Activity a) {
        toast(a, "Memuat daftar vkd3d-proton...");
        new Thread(() -> {
            try {
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                copy(API, body);
                List<String> names = new ArrayList<>(), urls = new ArrayList<>();
                JSONArray releases = new JSONArray(body.toString("UTF-8"));
                for (int i = 0; i < releases.length(); i++) {
                    JSONArray assets = releases.getJSONObject(i).getJSONArray("assets");
                    for (int j = 0; j < assets.length(); j++) {
                        JSONObject x = assets.getJSONObject(j);
                        String n = x.getString("name");
                        if (!n.matches("(?i)vkd3d.*android-arm64.*\\.(tar\\.zst|tar\\.gz|zip)")) continue;
                        names.add(n);
                        urls.add(x.getString("browser_download_url"));
                    }
                }
                a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    if (names.isEmpty()) {
                        toast(a, "Belum ada paket. Jalankan workflow \"Build runtime packs\" di GitHub dulu.");
                        return;
                    }
                    new AlertDialog.Builder(a).setTitle("vkd3d-proton untuk RE4")
                            .setItems(names.toArray(new String[0]), (d, w) -> install(a, names.get(w), urls.get(w)))
                            .setNegativeButton("Batal", null).show();
                });
            } catch (Exception e) {
                a.runOnUiThread(() -> toast(a, "Gagal memuat: " + e.getMessage()));
            }
        }, "runtime-list").start();
    }

    private static void install(Activity a, String name, String url) {
        toast(a, "Mengunduh " + name);
        File user = GameSlots.user(a, "re4");
        new Thread(() -> {
            File tmp = new File(a.getCacheDir(), new File(name).getName());
            String msg;
            try {
                try (OutputStream out = new FileOutputStream(tmp)) { copy(url, out); }
                try (InputStream in = new FileInputStream(tmp)) { RuntimePacks.install(in, user, "vkd3d"); }
                msg = "Terpasang untuk RE4: " + name;
            } catch (Exception e) {
                msg = "Gagal: " + e.getMessage();
            } finally {
                tmp.delete();
            }
            String m = msg;
            a.runOnUiThread(() -> toast(a, m));
        }, "runtime-download").start();
    }

    private static void copy(String url, OutputStream out) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "re2recomp");
        try (InputStream in = c.getInputStream()) {
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        } finally {
            c.disconnect();
        }
    }

    private static void toast(Activity a, String s) {
        Toast.makeText(a, s, Toast.LENGTH_LONG).show();
    }
}
