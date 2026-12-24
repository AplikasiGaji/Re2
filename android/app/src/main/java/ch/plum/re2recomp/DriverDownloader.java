package ch.plum.re2recomp;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;
import android.widget.Toast;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;

/** Lists the .zip drivers in the GitHub releases, downloads one and installs it. */
final class DriverDownloader {
    private static final String API =
            "https://api.github.com/repos/StevenMXZ/Adreno-Tools-Drivers/releases?per_page=30";

    static void show(Activity a, Consumer<VulkanDriverManager.CustomDriver> installed) {
        toast(a, "Memuat daftar driver...");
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
                        if (!n.toLowerCase(Locale.ROOT).endsWith(".zip")) continue;
                        names.add(n);
                        urls.add(x.getString("browser_download_url"));
                    }
                }
                a.runOnUiThread(() -> {
                    if (a.isFinishing()) return;
                    if (names.isEmpty()) { toast(a, "Tidak ada driver .zip"); return; }
                    new AlertDialog.Builder(a).setTitle("Pilih driver")
                            .setItems(names.toArray(new String[0]),
                                    (d, w) -> install(a, names.get(w), urls.get(w), installed))
                            .setNegativeButton("Batal", null).show();
                });
            } catch (Exception e) {
                a.runOnUiThread(() -> toast(a, "Gagal memuat: " + e.getMessage()));
            }
        }, "drv-list").start();
    }

    private static void install(Activity a, String name, String url,
                                Consumer<VulkanDriverManager.CustomDriver> installed) {
        toast(a, "Mengunduh " + name);
        new Thread(() -> {
            File tmp = new File(a.getCacheDir(), new File(name).getName());
            try {
                try (OutputStream out = new FileOutputStream(tmp)) { copy(url, out); }
                VulkanDriverManager.CustomDriver drv = VulkanDriverManager.importUri(a, Uri.fromFile(tmp));
                a.runOnUiThread(() -> {
                    installed.accept(drv);
                    toast(a, "Terpasang: " + drv.name);
                });
            } catch (Exception e) {
                a.runOnUiThread(() -> toast(a, "Gagal: " + e.getMessage()));
            } finally {
                tmp.delete();
            }
        }, "drv-download").start();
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
