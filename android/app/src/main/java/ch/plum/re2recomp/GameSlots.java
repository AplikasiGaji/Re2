package ch.plum.re2recomp;

import android.app.Activity;
import java.io.File;

/** What each game keeps to itself. RE2 (also a null id) stays where it always was. */
final class GameSlots {
    private GameSlots() { }

    private static boolean re2(String game) { return game == null || game.equals("re2"); }

    /** Creates game/re2 and game/re3, and moves an RE2 install lying directly in game/ into game/re2. */
    static void arrange(Activity a) {
        for (File base : Launcher.allImportDirs(a)) {
            base.mkdirs();
            File re2 = new File(base, "re2");
            re2.mkdirs();
            new File(base, "re3").mkdirs();
            if (!new File(base, "re2.exe").exists() && !new File(base, "re_chunk_000.pak").exists()) continue;
            File[] all = base.listFiles();
            if (all == null) continue;
            // the two marker files go last, so that an interrupted move is picked up again
            java.util.Arrays.sort(all, java.util.Comparator.comparing((File f) ->
                    f.getName().equals("re2.exe") || f.getName().equals("re_chunk_000.pak")));
            for (File f : all) {
                String n = f.getName();
                if (n.equals("re2") || n.equals("re3") || n.equals("re4") || n.equals("re7") || n.startsWith("game_")) continue;
                File to = new File(re2, n);
                if (!to.exists()) f.renameTo(to);       // same volume: no copying
            }
            moveJournal(a, base, re2);
        }
    }

    /** The mod journal names PAKs by full path; without this the moved PAKs could not be restored. */
    private static void moveJournal(Activity a, File from, File to) {
        File journal = new File(Launcher.re2User(a), "mods/invalidated.json");
        if (!journal.isFile()) return;
        try {
            org.json.JSONArray all = new org.json.JSONArray(new String(
                    java.nio.file.Files.readAllBytes(journal.toPath()), "UTF-8"));
            for (int i = 0; i < all.length(); i++) {
                org.json.JSONArray e = all.getJSONArray(i);
                String p = e.getString(0), old = from.getAbsolutePath() + "/";
                if (p.startsWith(old) && !p.startsWith(to.getAbsolutePath() + "/") && !new File(p).exists())
                    e.put(0, to.getAbsolutePath() + "/" + p.substring(old.length()));
            }
            File tmp = new File(journal.getPath() + ".tmp");
            java.nio.file.Files.write(tmp.toPath(), all.toString().getBytes("UTF-8"));
            tmp.renameTo(journal);
        } catch (Exception e) {
            android.util.Log.e("GameSlots", "journal", e);
        }
    }

    /** Game files: an existing folder on any volume, else a new one on the volume with most space. */
    static File folder(Activity a, String game) {
        if (re2(game)) return Launcher.re2Dir(a);
        File external = ExternalStore.linked(a, game);
        if (external != null) return external;
        for (File base : Launcher.allImportDirs(a)) {
            File d = new File(base, game);
            if (d.isDirectory()) return d;
        }
        return new File(Launcher.baseImportDir(a), game);
    }

    /** Mod library, load order, overlay and Steam ID. */
    static File user(Activity a, String game) {
        return re2(game) ? Launcher.re2User(a) : new File(Launcher.re2User(a), "games/" + game);
    }

    static File saves(Activity a, String game) {
        File re2 = SaveData.dir(a);
        if (re2(game)) return re2;
        File d = new File(re2.getParentFile(), "saves_" + game);
        d.mkdirs();
        return d;
    }
}
