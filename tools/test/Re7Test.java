package ch.plum.re2recomp;

import java.io.File;
import java.util.Arrays;

public class Re7Test {
    public static void main(String[] args) throws Exception {
        File g = java.nio.file.Files.createTempDirectory("re7").toFile();
        for (String p : new String[] { "re7.exe", "dlc/re_dlc_stm_529930.pak", "530611/re_dlc_000.pak" }) {
            File f = new File(g, p);
            f.getParentFile().mkdirs();
            f.createNewFile();
        }
        if (!GameContent.installedDlc(g).equals(Arrays.asList(529930, 530611))) throw new AssertionError("dlc");
        if (!ModCore.isPayloadPath("natives/x64/a.tex.8", false)) throw new AssertionError("x64 mod");
        System.out.println("Re7Test OK");
    }
}
