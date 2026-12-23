package ch.plum.re2recomp;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Console-style home screen: pick a game, see its cover and trailer, play. Everything works with a gamepad. */
public class HomeActivity extends Activity {
    private static final String[] IDS = { "re2", "re3", "re7" };
    private static final String[] TITLES = { "Resident Evil 2", "Resident Evil 3", "Resident Evil 7" };
    /** YouTube trailer per game; RE3 ships its trailer inside the app. */
    private static final String[] YOUTUBE = { "zgAZILkUaME", null, "W1OUs3HwIuo" };
    private static final int[] TINT = { 0xFF7A1016, 0xFF123A63, 0xFF3D4A1E };

    private static final String PREF_NET = "trailer_net";   // 0 off, 1 Wi-Fi only, 2 Wi-Fi and mobile data
    private static final String PREF_SOUND = "trailer_sound";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final View[] tiles = new View[IDS.length];
    private final ImageView[] tileArt = new ImageView[IDS.length];
    private ImageView background;
    private FrameLayout player;
    private TextView title, state, playButton, netButton, soundButton, note;
    private WebView web;
    private MediaPlayer video;
    private int selected;
    private boolean resumed;
    private final Runnable startTrailer = this::startTrailer;

    /** The game runs in its own process and writes settings there: reload the file when it changed. */
    @SuppressWarnings("deprecation")
    @Override public SharedPreferences getSharedPreferences(String name, int mode) {
        return super.getSharedPreferences(name, mode | MODE_MULTI_PROCESS);
    }

    private SharedPreferences prefs() { return getSharedPreferences(Launcher.PREFS, MODE_PRIVATE); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!isTaskRoot() && Intent.ACTION_MAIN.equals(getIntent().getAction())
                && getIntent().hasCategory(Intent.CATEGORY_LAUNCHER)) {
            finish();
            return;
        }
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(Launcher.selected(this))) selected = i;
        build();
        GamepadFocus.attach(this);
        for (int i = 0; i < IDS.length; i++) loadCover(i);
    }

    // ---- layout -----------------------------------------------------------------------------------------------

    private int dp(float v) { return Orion.dp(this, v); }

    private GradientDrawable glass(int fill, int stroke, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        g.setStroke(dp(1.5f), stroke);
        return g;
    }

    private TextView button(String label, Runnable action) {
        TextView t = Orion.text(this, label, 14, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(18), dp(10), dp(18), dp(10));
        t.setBackground(glass(0x30FFFFFF, 0x55FFFFFF, 24));
        t.setFocusable(true);
        t.setOnClickListener(v -> {
            v.setScaleX(0.92f);
            v.setScaleY(0.92f);
            GamepadFocus.scale(v, v.isFocused() ? 1.05f : 1f);
            action.run();
        });
        t.setOnFocusChangeListener((v, f) ->
                v.setBackground(glass(f ? 0x66FFFFFF : 0x30FFFFFF, f ? Color.WHITE : 0x55FFFFFF, 24)));
        return t;
    }

    private void build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF07080C);
        root.setClipChildren(false);

        background = new ImageView(this);
        background.setScaleType(ImageView.ScaleType.CENTER_CROP);
        background.setAlpha(0.6f);
        if (Build.VERSION.SDK_INT >= 31)
            background.setRenderEffect(RenderEffect.createBlurEffect(14f, 14f, Shader.TileMode.CLAMP));
        root.addView(background, new FrameLayout.LayoutParams(-1, -1));

        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[] { 0xF0050608, 0x99050608, 0x55050608 }));
        root.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(36), dp(16), dp(36), dp(12));
        page.setClipChildren(false);
        page.setClipToPadding(false);
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(Orion.text(this, getString(R.string.app_name), 18, Color.WHITE, true),
                new LinearLayout.LayoutParams(0, -2, 1f));
        netButton = button("", this::cycleNetwork);
        top.addView(netButton);
        soundButton = button("", this::toggleSound);
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-2, -2);
        gap.leftMargin = dp(10);
        top.addView(soundButton, gap);
        page.addView(top, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        row.setPadding(0, dp(14), 0, dp(10));
        row.setClipToPadding(false);
        for (int i = 0; i < IDS.length; i++) {
            final int at = i;
            FrameLayout tile = new FrameLayout(this);
            tile.setFocusable(true);
            tile.setFocusableInTouchMode(false);
            tile.setPadding(dp(3), dp(3), dp(3), dp(3));
            tile.setClipToOutline(true);
            tile.setTag(GamepadFocus.OWN_SCALE);
            tileArt[i] = new ImageView(this);
            tileArt[i].setScaleType(ImageView.ScaleType.CENTER_CROP);
            tileArt[i].setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[] { TINT[i], 0xFF0B0C10 }));
            tile.addView(tileArt[i], new FrameLayout.LayoutParams(-1, -1));
            TextView badge = Orion.text(this, "RE " + IDS[i].substring(2), 16, Color.WHITE, true);
            badge.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            badge.setPadding(0, 0, 0, dp(5));
            badge.setShadowLayer(8f, 0f, 2f, Color.BLACK);
            tile.addView(badge, new FrameLayout.LayoutParams(-1, -1));
            tile.setOnClickListener(v -> {
                if (selected == at) playButton.requestFocus(); else select(at);
            });
            tile.setOnFocusChangeListener((v, f) -> { if (f) select(at); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(84), dp(84));
            p.rightMargin = dp(18);
            row.addView(tile, p);
            tiles[i] = tile;
        }
        page.addView(row, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout body = new LinearLayout(this);
        body.setGravity(Gravity.BOTTOM);
        body.setClipChildren(false);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setClipChildren(false);
        title = Orion.text(this, "", 30, Color.WHITE, true);
        state = Orion.text(this, "", 13, 0xFFC9CDD6, false);
        state.setPadding(0, dp(2), 0, dp(12));
        info.addView(title);
        info.addView(state);
        playButton = button("", () -> open(true));
        playButton.setTextSize(17);
        info.addView(playButton, new LinearLayout.LayoutParams(dp(230), -2));
        LinearLayout more = new LinearLayout(this);
        more.setClipChildren(false);
        more.setPadding(0, dp(10), 0, 0);
        more.addView(button(getString(R.string.home_settings), () -> open(false)));
        TextView mods = button(getString(R.string.home_mods), () -> startActivity(
                new Intent(this, ModsActivity.class).putExtra("game", IDS[selected])));
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, -2);
        mp.leftMargin = dp(10);
        more.addView(mods, mp);
        info.addView(more);
        body.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

        player = new FrameLayout(this);
        player.setBackground(glass(0x66000000, 0x55FFFFFF, 18));
        player.setPadding(dp(4), dp(4), dp(4), dp(4));
        player.setClipToOutline(true);
        // 16:9, limited by both sides of the screen so it fits on short phone screens
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int width = Math.round(Math.min(dm.widthPixels * 0.46f, dm.heightPixels * 0.45f * 16f / 9f));
        body.addView(player, new LinearLayout.LayoutParams(width, width * 9 / 16));
        page.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));

        TextView hint = Orion.text(this, getString(R.string.home_hint), 11, 0xFF9AA0AC, false);
        hint.setPadding(0, dp(8), 0, 0);
        page.addView(hint);

        setContentView(root);
        updateButtons();
        show();
        tiles[selected].requestFocus();
    }

    // ---- selection --------------------------------------------------------------------------------------------

    private void select(int i) {
        if (i == selected) {
            GamepadFocus.scale(tiles[i], 1.18f);
            return;
        }
        selected = i;
        prefs().edit().putString("selected_game", IDS[i]).apply();
        show();
        stopTrailer();
        ui.postDelayed(startTrailer, 500);
    }

    private void show() {
        for (int i = 0; i < IDS.length; i++) {
            boolean on = i == selected;
            tiles[i].setBackground(glass(on ? Color.WHITE : 0x22FFFFFF, on ? Color.WHITE : 0x44FFFFFF, 18));
            GamepadFocus.scale(tiles[i], on ? 1.18f : 1f);
        }
        title.setText(TITLES[selected]);
        title.setAlpha(0f);
        title.setTranslationY(dp(14));
        title.animate().alpha(1f).translationY(0f).setDuration(350).start();
        GameImporter.MAIN_EXE = IDS[selected] + ".exe";
        boolean ready = GameImporter.installed(Launcher.gameDir(this));
        state.setText(ready ? R.string.home_ready : R.string.home_missing);
        playButton.setText(ready ? R.string.home_play : R.string.home_import);
        showBackground();
    }

    /** Play goes through the settings screen's own start path, so drivers, mods and options apply as before. */
    private void open(boolean play) {
        stopTrailer();
        prefs().edit().putString("selected_game", IDS[selected]).apply();
        startActivity(new Intent(this, Launcher.class).putExtra("autostart", play));
    }

    // ---- covers -----------------------------------------------------------------------------------------------

    private File coverFile(int i) { return new File(getExternalFilesDir(null), "covers/" + IDS[i] + ".jpg"); }

    /** A cover the player put in the covers folder wins; RE3's is built in; the others come from YouTube once. */
    private Bitmap cover(int i) {
        File f = coverFile(i);
        if (f.isFile()) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            o.inSampleSize = Math.max(1, Math.max(o.outWidth, o.outHeight) / 1280);
            o.inJustDecodeBounds = false;
            return BitmapFactory.decodeFile(f.getPath(), o);
        }
        return IDS[i].equals("re3") ? BitmapFactory.decodeResource(getResources(), R.drawable.cover_re3) : null;
    }

    private void showBackground() {
        background.setImageBitmap(cover(selected));
        background.setBackgroundColor(TINT[selected]);
    }

    private void loadCover(int i) {
        Bitmap have = cover(i);
        if (have != null) {
            tileArt[i].setImageBitmap(have);
            return;
        }
        if (YOUTUBE[i] == null || !online()) return;
        new Thread(() -> {
            File out = coverFile(i), part = new File(out.getPath() + ".part");
            File dir = out.getParentFile();
            if (dir != null) dir.mkdirs();
            try {
                HttpURLConnection c = (HttpURLConnection)
                        new URL("https://img.youtube.com/vi/" + YOUTUBE[i] + "/hqdefault.jpg").openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                try (InputStream in = c.getInputStream(); OutputStream os = new FileOutputStream(part)) {
                    byte[] buf = new byte[16384];
                    for (int n; (n = in.read(buf)) > 0; ) os.write(buf, 0, n);
                }
                if (part.renameTo(out)) ui.post(() -> {
                    tileArt[i].setImageBitmap(cover(i));
                    if (i == selected) showBackground();
                });
            } catch (java.io.IOException e) {
                part.delete();
            }
        }).start();
    }

    // ---- trailer ----------------------------------------------------------------------------------------------

    private boolean online() {
        int mode = prefs().getInt(PREF_NET, 1);
        ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (mode == 0 || cm == null || cm.getActiveNetwork() == null) return false;
        return mode == 2 || !cm.isActiveNetworkMetered();
    }

    private void cycleNetwork() {
        prefs().edit().putInt(PREF_NET, (prefs().getInt(PREF_NET, 1) + 1) % 3).apply();
        updateButtons();
        stopTrailer();
        for (int i = 0; i < IDS.length; i++) loadCover(i);
        ui.postDelayed(startTrailer, 300);
    }

    private void toggleSound() {
        boolean on = !prefs().getBoolean(PREF_SOUND, true);
        prefs().edit().putBoolean(PREF_SOUND, on).apply();
        updateButtons();
        if (video != null) video.setVolume(on ? 1f : 0f, on ? 1f : 0f);
        if (web != null) web.evaluateJavascript("document.getElementById('p').contentWindow.postMessage("
                + "JSON.stringify({event:'command',func:'" + (on ? "unMute" : "mute") + "',args:[]}),'*')", null);
    }

    private void updateButtons() {
        int mode = prefs().getInt(PREF_NET, 1);
        netButton.setText(mode == 0 ? R.string.home_net_off : mode == 1 ? R.string.home_net_wifi : R.string.home_net_any);
        soundButton.setText(prefs().getBoolean(PREF_SOUND, true) ? R.string.home_sound_on : R.string.home_sound_off);
    }

    private void message(int res) {
        note = Orion.text(this, getString(res), 13, 0xFFC9CDD6, false);
        note.setGravity(Gravity.CENTER);
        player.addView(note, new FrameLayout.LayoutParams(-1, -1));
    }

    private void startTrailer() {
        ui.removeCallbacks(startTrailer);
        if (!resumed) return;
        releasePlayer();
        if (YOUTUBE[selected] == null) startLocal();
        else if (online()) startYouTube(YOUTUBE[selected]);
        else message(R.string.home_trailer_offline);
    }

    private void startLocal() {
        TextureView view = new TextureView(this);
        view.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) {
                if (!resumed || view.getParent() == null) return;
                MediaPlayer mp = new MediaPlayer();
                Surface surface = new Surface(t);
                try (AssetFileDescriptor fd = getResources().openRawResourceFd(R.raw.trailer_re3)) {
                    mp.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
                    mp.setSurface(surface);
                    mp.setLooping(true);
                    float volume = prefs().getBoolean(PREF_SOUND, true) ? 1f : 0f;
                    mp.setVolume(volume, volume);
                    mp.setOnPreparedListener(MediaPlayer::start);
                    mp.prepareAsync();
                    video = mp;
                } catch (java.io.IOException | RuntimeException e) {
                    mp.release();
                } finally {
                    surface.release();
                }
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture t) { }
        });
        player.addView(view, new FrameLayout.LayoutParams(-1, -1));
    }

    /** YouTube's own embedded player, left uncovered. */
    @SuppressLint("SetJavaScriptEnabled")
    private void startYouTube(String id) {
        try {
            web = new WebView(this);
        } catch (RuntimeException e) {            // no usable WebView on this device
            message(R.string.home_trailer_offline);
            return;
        }
        web.setBackgroundColor(Color.BLACK);
        web.setFocusable(false);                  // the gamepad stays in the menu
        web.setFocusableInTouchMode(false);
        web.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return r.isForMainFrame(); }
        });
        String origin = "https://" + getPackageName();
        String src = "https://www.youtube.com/embed/" + id + "?autoplay=1&playsinline=1&rel=0&enablejsapi=1&loop=1&playlist="
                + id + "&mute=" + (prefs().getBoolean(PREF_SOUND, true) ? 0 : 1) + "&origin=" + origin;
        String html = "<html><body style='margin:0;background:#000'><iframe id='p' width='100%' height='100%' frameborder='0'"
                + " allow='autoplay; encrypted-media' referrerpolicy='strict-origin-when-cross-origin' src='" + src
                + "'></iframe></body></html>";
        player.addView(web, new FrameLayout.LayoutParams(-1, -1));
        web.loadDataWithBaseURL(origin, html, "text/html", "utf-8", null);
    }

    private void releasePlayer() {
        if (video != null) {
            video.release();
            video = null;
        }
        player.removeAllViews();
        if (web != null) {
            web.destroy();
            web = null;
        }
        note = null;
    }

    private void stopTrailer() {
        ui.removeCallbacks(startTrailer);
        releasePlayer();
    }

    // ---- lifecycle and gamepad --------------------------------------------------------------------------------

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(Launcher.selected(this))) selected = i;
        show();
        ui.postDelayed(startTrailer, 500);
    }

    @Override protected void onPause() {
        resumed = false;
        stopTrailer();
        super.onPause();
    }

    /** D-pad and stick move the focus (Android does that); shoulders switch game, Y is sound, X is settings. */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean press = e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0;
        if (k == KeyEvent.KEYCODE_BUTTON_L1 || k == KeyEvent.KEYCODE_BUTTON_R1) {
            if (press) {
                int next = (selected + (k == KeyEvent.KEYCODE_BUTTON_R1 ? 1 : IDS.length - 1)) % IDS.length;
                select(next);
                tiles[next].requestFocus();
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_BUTTON_Y) { if (press) toggleSound(); return true; }
        if (k == KeyEvent.KEYCODE_BUTTON_X) { if (press) open(false); return true; }
        if (k == KeyEvent.KEYCODE_BUTTON_A) {
            View f = getCurrentFocus();
            if (press && f != null) f.performClick();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @SuppressWarnings("deprecation")
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }
}
