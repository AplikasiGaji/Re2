package ch.plum.re2recomp;

import android.app.*;
import android.content.*;
import android.content.pm.PackageInstaller;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/**
 * In-app update from GitHub Releases, offered in a bottom sheet with its changes and size (the flow of Machlator, MIT).
 * A release tagged build-N is newer when N > versionCode.
 */
final class Updater {
    private Updater() { }
    private static final String API = "https://api.github.com/repos/OsirisQwr/Re2/releases";
    static final String PREF_CHANNEL = "update_channel";     // 0 stable, 1 testing (pre-releases too)
    static final String PREF_AUTO = "update_at_start";
    static final String PREF_CHECKED = "update_checked_at";
    private static final String PREF_OFFERED = "update_offered";
    private static final int SHOWN_NOTES = 4;

    static final class Release {
        int build;
        long size;
        String title, url, sha256;
        final List<String> notes = new ArrayList<>();
        boolean newer() { return build > BuildConfig.VERSION_CODE; }
    }

    /* what the last check of this process found, for the settings page */
    static Release latest;
    static String error;
    static volatile boolean checking;
    private static volatile boolean downloading;
    private static int generation;   // a check started for another channel is out of date

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", "re2-android");
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        return c;
    }

    private static String get(String url) throws IOException {
        HttpURLConnection c = open(url);
        int code = c.getResponseCode();
        if (code == 404) return null;                       // nothing has been released yet
        if (code != 200) throw new IOException("HTTP " + code);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }

    private static Release parse(JSONObject r) throws JSONException {
        String tag = r.optString("tag_name");
        if (r.optBoolean("draft") || !tag.matches("build-\\d{1,9}")) return null;
        Release out = new Release();
        out.build = Integer.parseInt(tag.substring(6));
        out.title = r.isNull("name") || r.optString("name").isEmpty() ? tag : r.optString("name");
        JSONArray assets = r.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject f = assets.getJSONObject(i);
            if (!f.getString("name").endsWith(".apk")) continue;
            out.url = f.getString("browser_download_url");
            out.size = f.optLong("size");
            String digest = f.optString("digest");
            out.sha256 = digest.startsWith("sha256:") ? digest.substring(7) : null;
        }
        for (String line : (r.isNull("body") ? "" : r.optString("body")).split("\n")) {
            line = line.trim();
            if (line.startsWith("- ") || line.startsWith("* "))
                out.notes.add(line.substring(2).replace("**", "").replace("`", ""));
        }
        return out.url == null ? null : out;
    }

    private static Release fetch(int channel) throws Exception {
        if (channel == 0) {
            String text = get(API + "/latest");
            return text == null ? null : parse(new JSONObject(text));
        }
        String text = get(API + "?per_page=15");
        Release best = null;
        if (text == null) return null;
        JSONArray all = new JSONArray(text);
        for (int i = 0; i < all.length(); i++) {
            Release r = parse(all.getJSONObject(i));
            if (r != null && (best == null || r.build > best.build)) best = r;
        }
        return best;
    }

    /** Looks for a release and calls [done] on the UI thread, whatever came out. */
    static void check(Activity a, Runnable done) {
        int channel = Look.prefs(a).getInt(PREF_CHANNEL, 0);
        int mine = ++generation;
        checking = true;
        new Thread(() -> {
            Release found = null;
            String failed = null;
            try {
                found = fetch(channel);
            } catch (Exception e) {
                failed = String.valueOf(e.getMessage());
            }
            Release r = found;
            String f = failed;
            a.runOnUiThread(() -> {
                if (mine != generation) return;
                checking = false;
                latest = r;
                error = f;
                if (f == null) Look.prefs(a).edit().putLong(PREF_CHECKED, System.currentTimeMillis()).apply();
                if (!a.isFinishing() && !a.isDestroyed()) done.run();
            });
        }, "update-check").start();
    }

    /** When the app opens: a new version is offered once; after "Not now" it stays on the settings page. */
    static void offerAtStart(Activity a) {
        if (!Look.prefs(a).getBoolean(PREF_AUTO, true)) return;
        check(a, () -> {
            if (latest != null && latest.newer() && latest.build > Look.prefs(a).getInt(PREF_OFFERED, 0))
                show(a, latest);
        });
    }

    /** For the in-game launcher's button; manual = it was tapped, so every outcome is reported. */
    static void check(Activity a, boolean manual, java.util.function.Consumer<String> say) {
        if (!manual && !Look.prefs(a).getBoolean(PREF_AUTO, true)) return;
        if (manual) say.accept(a.getString(R.string.up_checking));
        check(a, () -> {
            if (error != null) {
                if (manual) say.accept(a.getString(R.string.up_check_failed, error));
            } else if (latest != null && latest.newer()) {
                say.accept(a.getString(R.string.up_available, latest.title));
                if (manual || latest.build > Look.prefs(a).getInt(PREF_OFFERED, 0)) show(a, latest);
            } else if (manual) say.accept(a.getString(R.string.up_latest,
                    java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(new Date())));
        });
    }

    static String megabytes(long bytes) {
        return String.format(Locale.getDefault(), "%.0f MB", Math.max(1, bytes / 1048576.0));
    }

    static void show(Activity a, Release r) {
        Look.prefs(a).edit().putInt(PREF_OFFERED, r.build).apply();
        Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout sheet = new LinearLayout(a);
        sheet.setOrientation(LinearLayout.VERTICAL);
        int side = Orion.dp(a, 24);
        sheet.setPadding(side, side, side, Orion.dp(a, 18));
        GradientDrawable back = new GradientDrawable();
        back.setColor(Orion.CARD);
        float round = Orion.dp(a, 28);
        back.setCornerRadii(new float[] { round, round, round, round, 0, 0, 0, 0 });
        sheet.setBackground(back);

        LinearLayout text = new LinearLayout(a);
        text.setOrientation(LinearLayout.VERTICAL);
        text.addView(Orion.text(a, r.title, 24, Orion.INK, true));
        text.addView(Orion.text(a, a.getString(R.string.up_new, megabytes(r.size), BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE), 14, Orion.INK_SOFT, false), Orion.stack(a, 6));
        for (int i = 0; i < Math.min(SHOWN_NOTES, r.notes.size()); i++) text.addView(bullet(a, r.notes.get(i)), Orion.stack(a, 12));
        int rest = r.notes.size() - SHOWN_NOTES;
        if (rest > 0) {
            TextView more = Orion.text(a, a.getString(R.string.up_more, rest), 14, Orion.INK_SOFT, false);
            more.setPadding(Orion.dp(a, 20), Orion.dp(a, 6), 0, Orion.dp(a, 6));
            more.setFocusable(true);
            more.setOnClickListener(v -> {
                text.removeView(more);
                for (int i = SHOWN_NOTES; i < r.notes.size(); i++) text.addView(bullet(a, r.notes.get(i)), Orion.stack(a, 12));
            });
            text.addView(more, Orion.stack(a, 6));
        }
        ScrollView scroll = new ScrollView(a);
        scroll.addView(text);
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        TextView status = Orion.text(a, "", 13, Orion.INK_SOFT, false);
        status.setVisibility(View.GONE);
        sheet.addView(status, Orion.stack(a, 12));

        LinearLayout buttons = new LinearLayout(a);
        TextView later = Orion.button(a, a.getString(R.string.up_later), false, d::dismiss);
        later.setFocusable(true);
        TextView now = Orion.button(a, a.getString(R.string.up_update), true, () -> install(a, r, s -> {
            status.setVisibility(View.VISIBLE);
            status.setText(s);
        }));
        now.setFocusable(true);
        buttons.addView(later, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.leftMargin = Orion.dp(a, 10);
        buttons.addView(now, p);
        sheet.addView(buttons, Orion.stack(a, 16));

        d.setContentView(sheet);
        Window w = d.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(0));
        w.setGravity(Gravity.BOTTOM);
        d.show();
        android.util.DisplayMetrics m = a.getResources().getDisplayMetrics();
        // as tall as its text, but never more than most of the screen
        sheet.measure(View.MeasureSpec.makeMeasureSpec(Math.min(m.widthPixels, Orion.dp(a, 560)), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int most = Math.round(m.heightPixels * 0.9f);
        w.setLayout(Math.min(m.widthPixels, Orion.dp(a, 560)),
                sheet.getMeasuredHeight() > most ? most : ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static View bullet(Context c, String note) {
        LinearLayout line = new LinearLayout(c);
        View dot = new View(c);
        dot.setBackground(Orion.pill(Orion.AMBER, 0, 4, c));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Orion.dp(c, 7), Orion.dp(c, 7));
        p.setMargins(0, Orion.dp(c, 6), Orion.dp(c, 13), 0);
        line.addView(dot, p);
        line.addView(Orion.text(c, note, 15, Orion.INK, false), new LinearLayout.LayoutParams(0, -2, 1));
        return line;
    }

    private static void install(Activity a, Release r, java.util.function.Consumer<String> say) {
        if (!a.getPackageManager().canRequestPackageInstalls()) {
            say.accept(a.getString(R.string.up_allow));
            a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + a.getPackageName())));
            return;
        }
        if (downloading) return;
        downloading = true;
        say.accept(a.getString(R.string.up_downloading, 0));
        new Thread(() -> {
            PackageInstaller pi = a.getPackageManager().getPackageInstaller();
            int id = -1;
            try {
                id = pi.createSession(new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL));
                try (PackageInstaller.Session s = pi.openSession(id)) {
                    HttpURLConnection c = open(r.url);
                    if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
                    long total = c.getContentLengthLong(), done = 0;
                    int shown = -1;
                    MessageDigest hash = MessageDigest.getInstance("SHA-256");
                    try (InputStream in = c.getInputStream(); OutputStream o = s.openWrite("apk", 0, total)) {
                        byte[] buf = new byte[1 << 16];
                        for (int n; (n = in.read(buf)) > 0; ) {
                            o.write(buf, 0, n);
                            hash.update(buf, 0, n);
                            done += n;
                            int pct = total > 0 ? (int) (done * 100 / total) : 0;
                            if (pct != shown) {
                                shown = pct;
                                a.runOnUiThread(() -> say.accept(a.getString(R.string.up_downloading, pct)));
                            }
                        }
                        s.fsync(o);
                    }
                    if (total > 0 && done != total) throw new IOException(a.getString(R.string.up_damaged));
                    if (r.sha256 != null) {
                        StringBuilder hex = new StringBuilder();
                        for (byte b : hash.digest()) hex.append(String.format(Locale.US, "%02x", b & 255));
                        if (!hex.toString().equalsIgnoreCase(r.sha256)) throw new IOException(a.getString(R.string.up_damaged));
                    }
                    // mutable: the installer adds the status extras
                    PendingIntent result = PendingIntent.getBroadcast(a, id, new Intent(a, InstallReceiver.class),
                            PendingIntent.FLAG_UPDATE_CURRENT
                                    | (android.os.Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
                    s.commit(result.getIntentSender());
                }
            } catch (Exception e) {
                if (id >= 0) try { pi.abandonSession(id); } catch (Exception ignored) { }
                a.runOnUiThread(() -> say.accept(a.getString(R.string.up_failed, e.getMessage())));
            } finally {
                downloading = false;
            }
        }, "update-download").start();
    }
}
