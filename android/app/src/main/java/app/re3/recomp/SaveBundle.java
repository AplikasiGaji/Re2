package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Save files that ship inside the APK ({@code assets/bundled_saves/<flat name>.sav.NN}, split in parts so the repo's
 * file-size audit stays happy) and are installed into the save folder automatically.
 *
 * To make the files usable for whichever Steam account the game runs under, the 8-byte account block of every
 * bundled save is replaced with the block of a save that already exists on the device (one the game or a PC import
 * produced) and the checksum is recomputed; see {@link SaveStamp}. Every written file is read back and verified.
 */
final class SaveBundle {
    private SaveBundle() { }

    /** Bump when the bundled files change so existing installs pick the new ones up once. */
    static final int VERSION = 1;
    static final String PREF_VER = "bundled_save_version";
    private static final String DIR = "bundled_saves";

    static final class Report {
        boolean ok;
        int installed, verified;
        /** "device" = account block taken from a save already on the phone, "bundle" = the one stored in the APK. */
        String idSource = "bundle";
        String error = "";
        final List<String> bad = new ArrayList<>();
    }

    static final class Health {
        int total, valid;
        final List<String> invalid = new ArrayList<>();
        /** true when valid saves carry different account blocks (they cannot all load under one Steam ID). */
        boolean mixedAccounts;
    }

    // ------------------------------------------------------------------ bundle access

    /** flat file name -> sorted part asset names */
    private static Map<String, List<String>> parts(Context ctx) {
        Map<String, List<String>> out = new TreeMap<>();
        try {
            String[] all = ctx.getAssets().list(DIR);
            if (all == null) return out;
            Arrays.sort(all);
            for (String a : all) {
                int i = a.indexOf(".sav.");
                if (i <= 0) continue;
                out.computeIfAbsent(a.substring(0, i) + ".bin", k -> new ArrayList<>()).add(a);
            }
        } catch (IOException ignored) { }
        return out;
    }

    static boolean available(Context ctx) { return !parts(ctx).isEmpty(); }

    private static byte[] readAsset(Context ctx, List<String> names) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        for (String n : names) {
            try (InputStream in = ctx.getAssets().open(DIR + "/" + n)) {
                int r;
                while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
            }
        }
        return bo.toByteArray();
    }

    private static byte[] readFile(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream((int) Math.min(f.length(), 64L << 20));
            byte[] buf = new byte[1 << 16];
            int r;
            while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
            return bo.toByteArray();
        }
    }

    // ------------------------------------------------------------------ install

    /** Account block of the first valid save already in {@code saveDir}, or null. Prefers the account-wide data00-1 file. */
    static byte[] deviceBlock(File saveDir) {
        File[] l = saveDir.listFiles();
        if (l == null) return null;
        Arrays.sort(l);
        byte[] first = null;
        for (File f : l) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (!f.isFile() || !n.startsWith("win64_save_data") || !n.endsWith(".bin") || f.length() > (64L << 20)) continue;
            try {
                byte[] d = readFile(f);
                if (!SaveStamp.verify(d)) continue;
                if (n.contains("data00-1")) return SaveStamp.idBlock(d);
                if (first == null) first = SaveStamp.idBlock(d);
            } catch (IOException ignored) { }
        }
        return first;
    }

    static Report install(Context ctx, File saveDir) {
        Report rep = new Report();
        try {
            Map<String, List<String>> bundle = parts(ctx);
            if (bundle.isEmpty()) { rep.error = "no bundled saves"; return rep; }
            saveDir.mkdirs();
            byte[] block = deviceBlock(saveDir);
            if (block != null) rep.idSource = "device";

            // Build and verify everything in memory first; touch the save folder only when all files are good.
            Map<String, byte[]> ready = new TreeMap<>();
            for (Map.Entry<String, List<String>> e : bundle.entrySet()) {
                byte[] d = readAsset(ctx, e.getValue());
                if (!SaveStamp.verify(d)) { rep.bad.add(e.getKey()); continue; }
                if (block != null && !SaveStamp.restamp(d, block)) { rep.bad.add(e.getKey()); continue; }
                if (!SaveStamp.verify(d)) { rep.bad.add(e.getKey()); continue; }
                ready.put(e.getKey(), d);
            }
            if (!rep.bad.isEmpty() || ready.isEmpty()) { rep.error = "bundled save damaged: " + rep.bad; return rep; }

            new SaveBackups(saveDir, SaveBackups.defaultBackupDir(saveDir)).create(SaveBackups.Kind.SAFETY);

            for (Map.Entry<String, byte[]> e : ready.entrySet()) {
                File part = new File(saveDir, e.getKey() + ".part");
                try (FileOutputStream o = new FileOutputStream(part)) { o.write(e.getValue()); o.getFD().sync(); }
                File out = new File(saveDir, e.getKey());
                out.delete();
                if (!part.renameTo(out)) throw new IOException("cannot write " + out.getName());
                rep.installed++;
                byte[] back = readFile(out);
                if (Arrays.equals(back, e.getValue()) && SaveStamp.verify(back)) rep.verified++;
                else rep.bad.add(e.getKey());
            }
            rep.ok = rep.verified == rep.installed && rep.installed > 0;
            if (!rep.ok) rep.error = "verification failed: " + rep.bad;
        } catch (Exception e) {
            rep.ok = false;
            rep.error = String.valueOf(e.getMessage());
        }
        return rep;
    }

    /** Installs the bundled saves once per {@link #VERSION}. Returns null when there was nothing to do. */
    static Report installIfNeeded(Context ctx, SharedPreferences prefs, File saveDir) {
        if (prefs.getInt(PREF_VER, 0) >= VERSION || !available(ctx)) return null;
        Report r = install(ctx, saveDir);
        if (r.ok) prefs.edit().putInt(PREF_VER, VERSION).apply();
        return r;
    }

    // ------------------------------------------------------------------ health check

    static Health health(File saveDir) {
        Health h = new Health();
        File[] l = saveDir == null ? null : saveDir.listFiles();
        if (l == null) return h;
        Arrays.sort(l);
        byte[] seen = null;
        for (File f : l) {
            String n = f.getName();
            if (!f.isFile() || !n.toLowerCase(Locale.ROOT).startsWith("win64_save_data") || n.endsWith(".part")
                    || f.length() > (64L << 20)) continue;
            h.total++;
            try {
                byte[] d = readFile(f);
                if (SaveStamp.verify(d)) {
                    h.valid++;
                    byte[] b = SaveStamp.idBlock(d);
                    if (seen == null) seen = b; else if (!Arrays.equals(seen, b)) h.mixedAccounts = true;
                } else h.invalid.add(n);
            } catch (IOException e) { h.invalid.add(n); }
        }
        Collections.sort(h.invalid);
        return h;
    }
}
