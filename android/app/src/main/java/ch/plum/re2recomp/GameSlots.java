package ch.plum.re2recomp;

import android.app.Activity;
import java.io.File;

/** What each game keeps to itself. RE2 (also a null id) stays where it always was. */
final class GameSlots {
    private GameSlots() { }

    private static boolean re2(String game) { return game == null || game.equals("re2"); }

    /** Game files: an existing folder on any volume, else a new one on the volume with most space. */
    static File folder(Activity a, String game) {
        if (re2(game)) return Launcher.gameDir(a);
        for (File base : Launcher.allImportDirs(a)) {
            File d = new File(base, game);
            if (d.isDirectory()) return d;
        }
        return new File(Launcher.bestImportDir(a), game);
    }

    /** Mod library, load order, overlay and Steam ID. */
    static File user(Activity a, String game) {
        return re2(game) ? Launcher.userDir(a) : new File(Launcher.userDir(a), "games/" + game);
    }

    static File saves(Activity a, String game) {
        File re2 = SaveData.dir(a);
        if (re2(game)) return re2;
        File d = new File(re2.getParentFile(), "saves_" + game);
        d.mkdirs();
        return d;
    }
}
