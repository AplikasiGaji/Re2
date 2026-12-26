package ch.plum.re2recomp;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/** Games on a USB drive, HDD, SSD or SD card: finding the volumes and remembering games played from there. */
final class ExternalStore {
    private ExternalStore() { }

    private static final String PREFS = "external_games";

    /** Mounted non-primary volumes: folder -> name shown to the player. */
    static Map<File, String> volumes(Context c) {
        Map<File, String> out = new LinkedHashMap<>();
        StorageManager sm = c.getSystemService(StorageManager.class);
        for (StorageVolume v : sm.getStorageVolumes()) {
            String state = v.getState();
            if (v.isPrimary() || !(Environment.MEDIA_MOUNTED.equals(state)
                    || Environment.MEDIA_MOUNTED_READ_ONLY.equals(state))) continue;
            File dir = Build.VERSION.SDK_INT >= 30 ? v.getDirectory()
                    : v.getUuid() == null ? null : new File("/storage/" + v.getUuid());
            if (dir != null && dir.isDirectory()) out.put(dir, v.getDescription(c));
        }
        return out;
    }

    /** The linked external folder of a game, or null when there is none or the drive is unplugged. */
    static File linked(Context c, String game) {
        String path = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(game, null);
        if (path == null) return null;
        File dir = new File(path);
        boolean there = GameContent.childCI(dir, game + ".exe") != null
                && GameContent.childCI(dir, GameImporter.MAIN_PAK) != null;
        return there ? dir : null;
    }

    static void link(Context c, String game, File dir) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(game, dir.getAbsolutePath()).apply();
    }

    static void unlink(Context c, String game) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(game).apply();
    }

    /** The game's folder on internal storage. */
    static File internalDir(Activity a, String game) {
        File base = Launcher.allImportDirs(a).get(0);
        return game.equals("re2") ? base : new File(base, game);
    }

    /** The folder a plain (not zipped) game pack lies in, or null. */
    static File root(GameLibrary.Pack pack) {
        if (!pack.base || pack.archive != null) return null;
        for (GameLibrary.Item i : pack.items)
            if (i.target.equalsIgnoreCase(GameImporter.MAIN_PAK) && i.src.file != null) return i.src.file.getParentFile();
        return null;
    }

    /**
     * Only the files not yet where the game looks for them (DLC kept in another folder), so that
     * nothing already on the drive is ever overwritten or removed.
     */
    static GameLibrary.Pack missing(GameLibrary.Pack pack, File dir) {
        GameLibrary.Pack out = new GameLibrary.Pack(pack.game, pack.label, pack.base);
        out.archive = pack.archive;
        out.dlc.addAll(pack.dlc);
        for (GameLibrary.Item i : pack.items)
            if (!new File(dir, i.target).isFile()) out.items.add(i);
        return out;
    }
}
