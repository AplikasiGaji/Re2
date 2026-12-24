package ch.plum.re2recomp;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;
import android.os.Build;
import android.widget.Toast;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;

/** Lists the .zip drivers in the GitHub releases, downloads one and installs it. */
final class DriverDownloader {
    private static final String[] SOURCES = { "StevenMXZ/Adreno-Tools-Drivers", "K11MCH1/AdrenoToolsDrivers" };

    static void show(Activity a, Consumer<VulkanDriverManager.CustomDriver> installed) {
        new AlertDialog.Builder(a).setTitle("Unduh driver dari GitHub")
                .setItems(SOURCES, (d, w) -> list(a, SOURCES[w], installed))
                .setNegativeButton("Batal", null).show();
    }

    /** "Adreno750v2" and the like; empty when the device does not let apps read it. */
    private static String gpu() {
        try (BufferedReader r = new BufferedReader(new FileReader("/sys/class/kgsl/kgsl-3d0/gpu_model"))) {
            String s = r.readLine();
            return s == null ? "" : s;
        } catch (IOException e) {
            return "";
        }
    }

    /** A guess from the file names (lists are newest first), not a tested result. -1: none. */
    private static int recommend(List<String> names) {
        String gpu = gpu();
        boolean qualcomm = !gpu.isEmpty() || Build.HARDWARE.equals("qcom")
                || (Build.VERSION.SDK_INT >= 31 && Build.SOC_MANUFACTURER.matches("(?i)qti|qualcomm"));
        if (!qualcomm) return -1;
        String digits = gpu.replaceFirst("(?i)^adreno\\D*", "");
        char series = digits.isEmpty() ? 0 : digits.charAt(0);
        for (int i = 0; i < names.size(); i++) {
            String n = names.get(i).toLowerCase(Locale.ROOT);
            boolean for8 = n.matches(".*(a8xx|a8[0-9]{2}|8xx|gen8).*");
            if (n.contains("turnip") && for8 == (series == '8')) return i;
        }
        return -1;
    }

    private static void list(Activity a, String repo, Consumer<VulkanDriverManager.CustomDriver> installed) {
        toast(a, "Memuat daftar driver...");
        new Thread(() -> {
            try {
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                copy("https://api.github.com/repos/" + repo + "/releases?per_page=30", body);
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
                    int best = recommend(names);
                    if (best >= 0) {   // move it to the top
                        names.add(0, names.remove(best));
                        urls.add(0, urls.remove(best));
                    }
                    String[] labels = names.toArray(new String[0]);
                    if (best >= 0) labels[0] = "\u2605 Disarankan: " + labels[0];
                    new AlertDialog.Builder(a).setTitle(best >= 0 ? "Pilih driver" : "Pilih driver (tanpa rekomendasi)")
                            .setItems(labels, (d, w) -> install(a, names.get(w), urls.get(w), installed))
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
