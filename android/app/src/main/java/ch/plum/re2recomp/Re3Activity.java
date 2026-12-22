package ch.plum.re2recomp;

/** RE2's game screen, menu and HUD, running the RE3 engine in its own process. */
public class Re3Activity extends Re2Activity {
    @Override protected String[] getLibraries() {
        return new String[] { "SDL3", "re3main" };
    }
}
