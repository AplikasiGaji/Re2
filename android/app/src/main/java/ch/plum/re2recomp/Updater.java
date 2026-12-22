package ch.plum.re2recomp;

import android.app.*;
import android.content.*;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.provider.Settings;
import java.io.*;
import java.net.*;
import org.json.*;

/** In-app update from GitHub Releases. A release tagged build-N is newer when N > versionCode. */
final class Updater {
    private Updater() { }
    private static final String API = "https://api.github.com/repos/AplikasiGaji/Re2/releases/latest";
    private static volatile boolean busy;

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", "re2-android");
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
        return c;
    }

    /** manual = the button was tapped, so every outcome is reported. */
    static void check(Activity a, boolean manual, java.util.function.Consumer<String> say) {
        if (manual) say.accept("Memeriksa update...");
        new Thread(() -> {
            try {
                JSONObject r;
                try (InputStream in = open(API).getInputStream()) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                    r = new JSONObject(out.toString("UTF-8"));
                }
                String tag = r.optString("tag_name");
                int build = tag.matches("build-\\d{1,9}") ? Integer.parseInt(tag.substring(6)) : 0;
                String url = null;
                JSONArray assets = r.getJSONArray("assets");
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject f = assets.getJSONObject(i);
                    if (f.getString("name").endsWith(".apk")) url = f.getString("browser_download_url");
                }
                String apk = url;
                a.runOnUiThread(() -> {
                    if (a.isFinishing() || a.isDestroyed()) return;
                    if (apk == null || build <= BuildConfig.VERSION_CODE) {
                        if (manual) say.accept("Sudah versi terbaru (build " + BuildConfig.VERSION_CODE + ")");
                        return;
                    }
                    say.accept("Update tersedia: " + tag);
                    notifyUpdate(a, tag);
                    new AlertDialog.Builder(a).setTitle("Update tersedia")
                            .setMessage("Unduh dan pasang " + tag + "?")
                            .setNegativeButton(android.R.string.cancel, null)
                            .setPositiveButton("Unduh", (d, w) -> install(a, apk, say)).show();
                });
            } catch (Exception e) {
                if (manual) a.runOnUiThread(() -> say.accept("Cek update gagal: " + e.getMessage()));
            }
        }, "update-check").start();
    }

    private static void notifyUpdate(Activity a, String tag) {
        NotificationManager m = a.getSystemService(NotificationManager.class);
        if (m == null || !m.areNotificationsEnabled()) return;
        m.createNotificationChannel(new NotificationChannel("update", "Update aplikasi",
                NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(a, 0, new Intent(a, Launcher.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        m.notify(1, new Notification.Builder(a, "update").setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Update tersedia").setContentText(tag).setContentIntent(open)
                .setAutoCancel(true).build());
    }

    private static void install(Activity a, String url, java.util.function.Consumer<String> say) {
        if (!a.getPackageManager().canRequestPackageInstalls()) {
            say.accept("Izinkan pemasangan dari aplikasi ini, lalu tekan Check update lagi");
            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + a.getPackageName())));
            return;
        }
        if (busy) return;
        busy = true;
        new Thread(() -> {
            PackageInstaller pi = a.getPackageManager().getPackageInstaller();
            int id = -1;
            try {
                id = pi.createSession(new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL));
                try (PackageInstaller.Session s = pi.openSession(id)) {
                    HttpURLConnection c = open(url);
                    long total = c.getContentLengthLong(), done = 0;
                    int shown = -1;
                    try (InputStream in = c.getInputStream(); OutputStream o = s.openWrite("apk", 0, total)) {
                        byte[] buf = new byte[1 << 16];
                        for (int n; (n = in.read(buf)) > 0; ) {
                            o.write(buf, 0, n);
                            done += n;
                            int pct = total > 0 ? (int) (done * 100 / total) : 0;
                            if (pct != shown) {
                                shown = pct;
                                a.runOnUiThread(() -> say.accept("Mengunduh update " + pct + "%"));
                            }
                        }
                        s.fsync(o);
                    }
                    if (total > 0 && done != total) throw new IOException("unduhan terputus");
                    // mutable: the installer adds the status extras
                    PendingIntent result = PendingIntent.getBroadcast(a, id, new Intent(a, InstallReceiver.class),
                            PendingIntent.FLAG_UPDATE_CURRENT
                                    | (android.os.Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
                    s.commit(result.getIntentSender());
                }
            } catch (Exception e) {
                if (id >= 0) try { pi.abandonSession(id); } catch (Exception ignored) { }
                a.runOnUiThread(() -> say.accept("Update gagal: " + e.getMessage()));
            } finally {
                busy = false;
            }
        }, "update-download").start();
    }
}
