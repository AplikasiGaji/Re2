package ch.plum.re2recomp;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What an imported game folder holds: the PAKs the engine reads and the DLC whose files are there.
 * As in Orion Emu, a DLC counts as installed when its files are on the device. Android-free.
 * The same candidate paths are used by runtime/src/steam.c (dlc_present).
 */
final class GameContent {
    private GameContent() { }

    static final String BASE_PAK = "re_chunk_000.pak";

    /** Steam AppID -> title of every RE2 DLC that ships files. */
    static final Map<Integer, String> DLC = new LinkedHashMap<>();
    static {
        String[] names = {
            "Leon Costume: Arklay Sheriff", "Leon Costume: Noir", "Claire Costume: Military", "Claire Costume: Noir",
            "Claire Costume: Elza Walker", "Leon Costume: '98", "Claire Costume: '98", "Original Ver. Soundtrack Swap",
            "Samurai Edge - Albert Model", "Samurai Edge - Jill Model", "Samurai Edge - Chris Model",
            "All In-game Rewards Unlock",
        };
        for (int i = 0; i < names.length; i++) DLC.put(920560 + i, names[i]);
    }

    /** Steam AppID -> title of every RE3 DLC that ships files. */
    static final Map<Integer, String> DLC_RE3 = new LinkedHashMap<>();
    static {
        DLC_RE3.put(1158730, "Classic Costume Pack");
        DLC_RE3.put(1348140, "All In-game Rewards Unlock");
    }

    /** Steam AppID -> title of every RE7 DLC that ships files. */
    static final Map<Integer, String> DLC_RE7 = new LinkedHashMap<>();
    static {
        DLC_RE7.put(529930, "Banned Footage Vol.1");
        DLC_RE7.put(530610, "Banned Footage Vol.2");
        DLC_RE7.put(530611, "End of Zoe");
    }

    /** Steam AppID -> title of the RE4 DLC. Keep in step with GAME_DLC_IDS in runtime/include/game_id.h. */
    static final Map<Integer, String> DLC_RE4 = new LinkedHashMap<>();
    static {
        DLC_RE4.put(2109300, "Separate Ways");
        DLC_RE4.put(2109301, "Treasure Map: Expansion");
        DLC_RE4.put(2109303, "Leon & Ashley Costumes: Casual");
        DLC_RE4.put(2109304, "Leon & Ashley Costumes: Romantic");
        DLC_RE4.put(2109305, "Leon Costume & Filter: Hero");
        DLC_RE4.put(2109306, "Leon Costume & Filter: Villain");
        DLC_RE4.put(2109307, "Original Ver. Soundtrack Swap");
        DLC_RE4.put(2109308, "Deluxe Weapon: Sentinel Nine");
        DLC_RE4.put(2109309, "Deluxe Weapon: Skull Shaker");
        DLC_RE4.put(2109310, "Leon Accessory: Sunglasses (Sporty)");
        DLC_RE4.put(2109315, "The Mercenaries");
        // the other ids of the game's depot list: small unlock and bonus packs
        for (int id : new int[] { 2109302, 2109311, 2109312, 2109313, 2109314, 2109316, 2109317,
                2197320, 2197321, 2197322, 2197323, 2197324, 2197325, 2197326 }) DLC_RE4.put(id, "DLC " + id);
    }

    /** The DLC table of the game in this folder, told apart by its exe. */
    static Map<Integer, String> dlc(File game) {
        if (childCI(game, "re4.exe") != null) return DLC_RE4;
        if (childCI(game, "re7.exe") != null) return DLC_RE7;
        return childCI(game, "re3.exe") != null ? DLC_RE3 : DLC;
    }

    private static final Pattern IN_DLC = Pattern.compile("(?i)re_dlc_(?:stm_)?(\\d{6,7})\\.pak");

    static File childCI(File dir, String name) {
        if (dir == null) return null;
        File exact = new File(dir, name);
        if (exact.exists()) return exact;
        String[] kids = dir.list();
        if (kids != null) for (String k : kids) if (k.equalsIgnoreCase(name)) return new File(dir, k);
        return null;
    }

    /** The pak of one DLC, or null. Layouts: {@code <id>/re_dlc_000.pak}, {@code dlc/re_dlc_stm_<id>.pak} and {@code re_dlc_stm_<id>.pak}. */
    static File dlcPak(File game, int id) {
        File f = childCI(childCI(game, Integer.toString(id)), "re_dlc_000.pak");
        if (f == null) f = childCI(childCI(game, "dlc"), "re_dlc_stm_" + id + ".pak");
        if (f == null) f = childCI(childCI(game, "dlc"), "re_dlc_" + id + ".pak");
        if (f == null) f = childCI(game, "re_dlc_stm_" + id + ".pak");
        return f != null && f.isFile() ? f : null;
    }

    static List<Integer> installedDlc(File game) {
        List<Integer> out = new ArrayList<>();
        for (int id : dlc(game).keySet()) if (dlcPak(game, id) != null) out.add(id);
        // and every other DLC pak lying in the dlc folder, listed or not
        File dir = childCI(game, "dlc");
        String[] names = dir == null ? null : dir.list();
        if (names != null) {
            Arrays.sort(names);
            for (String n : names) {
                Matcher m = IN_DLC.matcher(n);
                if (!m.matches()) continue;
                int id = Integer.parseInt(m.group(1));
                if (!out.contains(id) && dlcPak(game, id) != null) out.add(id);
            }
        }
        return out;
    }

    static String patchName(int n) { return String.format(Locale.ROOT, "%s.patch_%03d.pak", BASE_PAK, n); }

    /**
     * The first free patch number after the game's own unbroken patch_001.. sequence.
     * @param ours names (lower-case) of the patches the mod manager placed, which do not count
     */
    static int nextPatch(File game, Set<String> ours) {
        int n = 1;
        while (childCI(game, patchName(n)) != null && !ours.contains(patchName(n))) n++;
        return n;
    }

    /** The game's own PAKs: base, patches and DLC. */
    static List<File> stockPaks(File game, Set<String> ours) {
        List<File> out = new ArrayList<>();
        File base = childCI(game, BASE_PAK);
        if (base != null) out.add(base);
        for (int n = 1, end = nextPatch(game, ours); n < end; n++) out.add(childCI(game, patchName(n)));
        for (int id : installedDlc(game)) out.add(dlcPak(game, id));
        return out;
    }
}
