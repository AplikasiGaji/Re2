package ch.plum.re2recomp;

/** RE2's game screen running the RE4 test build in its own process. Direct3D 12 is not wired up yet. */
public class Re4Activity extends Re2Activity {
    @Override protected String[] getLibraries() {
        return new String[] { "SDL3", "re4main" };
    }
}
