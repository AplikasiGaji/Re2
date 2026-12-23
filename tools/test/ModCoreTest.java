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

        // payload: DX11 loose files and PAKs in the mod root
        eq(ModCore.isPayloadPath("natives/x64/a.tex.10"), true);
        eq(ModCore.isPayloadPath("natives/stm/a.tex.34"), false);
        eq(ModCore.isPayloadPath("natives/stm/a.tex.10"), true);
        eq(ModCore.toGameTree("natives/stm/a.tex.10", false), "natives/x64/a.tex.10");
        eq(ModCore.toGameTree("natives/x64/a", true), "natives/stm/a");
        eq(ModCore.isPayloadPath("cool costume.pak"), true);
        eq(ModCore.isPayloadPath("extra/x.pak"), false);
        eq(ModCore.isPayloadPath("readme.txt"), false);
        eq(ModCore.isRayTracingPath("m/natives/stm/a.mdf2.21"), true);
        eq(ModCore.isUnsupported("dinput8.dll"), true);
        eq(ModCore.isUnsupported("reframework/autorun/x.lua"), true);

        // RE3: DX11 mods live in natives/stm; ray-tracing files are told apart by version
        eq(ModCore.isPayloadPath("natives/stm/a.tex.190820018", true), true);
        eq(ModCore.isPayloadPath("natives/stm/a.mesh.1902042334", true), true);
        eq(ModCore.isPayloadPath("natives/stm/a.tex.34", true), false);
        eq(ModCore.isPayloadPath("natives/x64/a.tex.190820018", true), true);
        eq(ModCore.isRayTracingPath("m/natives/stm/a.tex.190820018", true), false);
        eq(ModCore.isRayTracingPath("m/natives/stm/a.mesh.2109108288", true), true);
        eq(ModCore.roots(Arrays.asList("m/natives/stm/a.tex.190820018"), true), Arrays.asList("m"));
        eq(ModCore.roots(Arrays.asList("natives/stm/a.tex.34"), true).isEmpty(), true);

        // roots: every variant is its own mod
        eq(ModCore.roots(Arrays.asList("modinfo.ini", "natives/x64/a", "readme.txt")), Arrays.asList(""));
        eq(ModCore.roots(Arrays.asList("b opt/natives/x64/x", "a opt/natives/x64/x")), Arrays.asList("a opt", "b opt"));
        eq(ModCore.roots(Arrays.asList("m/a.pak", "m/b.pak", "n/c.pak")), Arrays.asList("m", "n"));
        eq(ModCore.roots(Arrays.asList("natives/stm/x.tex.34", "readme.txt", "x.dll")).isEmpty(), true);
        eq(ModCore.stripRoot("cool mod/natives/x64/a", "cool mod"), "natives/x64/a");
        eq(ModCore.stripRoot("other/x", "cool mod"), null);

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
