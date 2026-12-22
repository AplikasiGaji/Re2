package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Looks through the imported game folder for DLC and patch PAKs the engine will pick up. */
final class DlcScanner {
    static final class Item {
        final String file; final long size; final String id;
        Item(String file, long size, String id) { this.file = file; this.size = size; this.id = id; }
    }
    static final class Report {
        final List<Item> dlc = new ArrayList<>();
        int patches;
        long dlcBytes;
    }

    // Steam DLC packs ship as re_dlc_stm_<appid>.pak (optionally with .patch_NNN.pak next to it).
    private static final Pattern DLC = Pattern.compile("^re_dlc_stm_(\\d+)\\.pak(\\.patch_\\d+\\.pak)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern PATCH = Pattern.compile("^re_chunk_\\d+\\.pak\\.patch_\\d+\\.pak$", Pattern.CASE_INSENSITIVE);

    /** Names the DLC importer accepts: DLC packs and numbered patch packs of the base game. */
    static boolean isAddable(String name) {
        return name != null && (DLC.matcher(name).matches() || PATCH.matcher(name).matches());
    }

    static Report scan(File gameDir) {
        Report r = new Report();
        File[] fs = gameDir == null ? null : gameDir.listFiles();
        if (fs == null) return r;
        for (File f : fs) {
            if (!f.isFile()) continue;
            String n = f.getName();
            Matcher m = DLC.matcher(n);
            if (m.matches()) {
                r.dlc.add(new Item(n, f.length(), m.group(1)));
                r.dlcBytes += f.length();
            } else if (PATCH.matcher(n).matches()) {
                r.patches++;
            }
        }
        Collections.sort(r.dlc, (a, b) -> a.file.toLowerCase(Locale.ROOT).compareTo(b.file.toLowerCase(Locale.ROOT)));
        return r;
    }
}
