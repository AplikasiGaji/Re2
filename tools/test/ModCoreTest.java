package ch.plum.re2recomp;

import java.util.Arrays;
import java.util.List;

public class ModCoreTest {
    static void eq(Object a, Object b) { if (!java.util.Objects.equals(a, b)) throw new AssertionError(a + " != " + b); }

    public static void main(String[] args) {
        // path sanitising
        eq(ModCore.cleanRel("Natives\\STM\\Foo\\Bar.mesh.2109108288"), "natives/stm/foo/bar.mesh.2109108288");
        eq(ModCore.cleanRel("/natives/x"), "natives/x");
        eq(ModCore.cleanRel("../evil.txt"), null);
        eq(ModCore.cleanRel("natives/../../evil"), null);
        eq(ModCore.cleanRel("C:/windows/x"), null);
        eq(ModCore.cleanRel("a//b/./c"), "a/b/c");
        eq(ModCore.cleanRel(""), null);

        // payload whitelist
        eq(ModCore.isPayloadPath("natives/stm/a.tex.10"), true);
        eq(ModCore.isPayloadPath("re_chunk_000.pak.patch_001.pak"), true);
        eq(ModCore.isPayloadPath("readme.txt"), false);
        eq(ModCore.isPayloadPath("modinfo.ini"), false);
        eq(ModCore.isPayloadPath("screens/natives.png"), false);
        eq(ModCore.isUnsupported("dinput8.dll"), true);
        eq(ModCore.isUnsupported("reframework/autorun/x.lua"), true);
        eq(ModCore.isUnsupported("natives/stm/a.tex.10"), false);

        // layout: root-level natives
        List<String> a = Arrays.asList("modinfo.ini", "natives/stm/a.tex.10", "readme.txt");
        eq(ModCore.detectRoot(a).root, "");
        // layout: wrapped in a single folder
        List<String> b = Arrays.asList("cool mod/modinfo.ini", "cool mod/natives/stm/a.tex.10");
        eq(ModCore.detectRoot(b).root, "cool mod");
        eq(ModCore.stripRoot("cool mod/natives/stm/a.tex.10", "cool mod"), "natives/stm/a.tex.10");
        eq(ModCore.stripRoot("other/x", "cool mod"), null);
        // layout: pak patch only
        List<String> c = Arrays.asList("m/re_chunk_000.pak.patch_005.pak");
        eq(ModCore.detectRoot(c).root, "m");
        // layout: two variants at same depth -> first alphabetical, other reported
        List<String> d = Arrays.asList("b opt/natives/stm/x", "a opt/natives/stm/x");
        ModCore.Layout ld = ModCore.detectRoot(d);
        eq(ld.root, "a opt");
        eq(ld.alternatives.size(), 1);
        // layout: shallowest wins
        List<String> e = Arrays.asList("natives/stm/x", "extra/natives/stm/y");
        eq(ModCore.detectRoot(e).root, "");
        // nothing usable
        eq(ModCore.detectRoot(Arrays.asList("readme.txt", "x.dll")), null);

        // modinfo.ini
        ModCore.Meta m = ModCore.parseModInfo("\uFEFFname=Leon Retex\r\nversion = 1.2\nAuthor=Bob\ndescription=Better = faces\nscreenshot=a.png\n");
        eq(m.name, "Leon Retex"); eq(m.version, "1.2"); eq(m.author, "Bob"); eq(m.description, "Better = faces");

        // load order: later wins
        ModCore.Plan p = ModCore.plan(Arrays.asList(
                Arrays.asList("natives/a", "natives/b"),
                Arrays.asList("natives/b", "natives/c")));
        eq(p.winner.get("natives/a"), 0);
        eq(p.winner.get("natives/b"), 1);
        eq(p.winner.get("natives/c"), 1);
        eq(p.overridden, 1);
        // pairwise shared files
        java.util.Map<String, java.util.List<String>> sh = ModCore.sharedFiles(Arrays.asList(
                Arrays.asList("natives/a", "natives/b", "natives/z"),
                Arrays.asList("natives/b", "natives/c"),
                Arrays.asList("natives/b", "natives/z")));
        eq(sh.get("0:1"), Arrays.asList("natives/b"));
        eq(sh.get("0:2"), Arrays.asList("natives/b", "natives/z"));
        eq(sh.get("1:2"), Arrays.asList("natives/b"));
        eq(sh.size(), 3);
        eq(ModCore.sharedFiles(Arrays.asList(Arrays.asList("x"), Arrays.asList("y"))).isEmpty(), true);
        System.out.println("ModCoreTest OK");
    }
}
