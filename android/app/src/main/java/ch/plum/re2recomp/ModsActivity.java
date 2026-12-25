package ch.plum.re2recomp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Mod manager screen (Fluffy-style): import mod archives / folders, enable or disable them,
 * change the load order and delete them. All work happens against ModManager on a background thread.
 */
public class ModsActivity extends Activity {
    private static final int PICK_ZIP = 11, PICK_DIR = 12;

    private ModManager mods;
    private TextView status;
    private LinearLayout listBox;
    private Button importZip, importDir;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean busy;

    private int dp(int v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    @Override protected void attachBaseContext(android.content.Context base) { super.attachBaseContext(Look.wrap(base)); }

    @Override protected void onCreate(Bundle b) {
        Look.apply(this);
        super.onCreate(b);
        GamepadFocus.attach(this);
        mods = new ModManager(Launcher.userDir(this), Launcher.gameDir(this));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(12), dp(16), dp(12));
        col.addView(Orion.text(this, getString(R.string.mods_title), 24, Orion.AMBER, true));
        status = Orion.text(this, "", 12, Orion.INK_SOFT, false);
        col.addView(status);
        LinearLayout bar = new LinearLayout(this);
        importZip = tool(bar, "Install ZIP", this::pickZip);
        importDir = tool(bar, "Install folder", this::pickDir);
        tool(bar, "Enable all", () -> run(() -> mods.setAll(true)));
        tool(bar, "Uninstall all mods", () -> run(() -> mods.setAll(false)));
        tool(bar, "Refresh mod list", this::refreshAsync);
        tool(bar, "Kategori / Semua", () -> { byCategory = !byCategory; render(shownMods, shownConflicts); });
        tool(bar, getString(R.string.mods_btn_back), this::finish);
        android.widget.HorizontalScrollView barScroll = new android.widget.HorizontalScrollView(this);
        barScroll.setHorizontalScrollBarEnabled(false);
        barScroll.addView(bar);
        col.addView(barScroll);
        android.widget.EditText search = new android.widget.EditText(this);
        search.setHint("Cari mod / kategori");
        search.setSingleLine();
        search.setTextColor(Orion.INK);
        search.setHintTextColor(Orion.INK_FAINT);
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { query = s.toString().toLowerCase(); render(shownMods, shownConflicts); }
            public void afterTextChanged(android.text.Editable e) { }
        });
        col.addView(search);
        panes = new LinearLayout(this);
        listBox = pane(panes, 1f);
        detail = pane(panes, 1.4f);
        col.addView(panes, new LinearLayout.LayoutParams(-1, 0, 1f));
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setBackground(Orion.aurora(this));
        root.addView(col, new android.widget.FrameLayout.LayoutParams(-1, -1));
        root.addView(new SnowView(this), new android.widget.FrameLayout.LayoutParams(-1, -1));
        turnPanes(getResources().getConfiguration());
        setContentView(root);
        Orion.enter(col);
        refreshAsync();
    }

    private LinearLayout detail, panes;

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        turnPanes(c);
    }

    /** List and details side by side in landscape, one above the other in portrait. */
    private void turnPanes(android.content.res.Configuration c) {
        boolean wide = c.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        panes.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        for (int i = 0; i < panes.getChildCount(); i++) {
            float weight = i == 0 ? 1f : 1.4f;
            panes.getChildAt(i).setLayoutParams(wide ? new LinearLayout.LayoutParams(0, -1, weight)
                    : new LinearLayout.LayoutParams(-1, 0, weight));
        }
    }
    private String query = "", selected;
    private boolean byCategory = true;
    private final java.util.Set<String> closed = new java.util.HashSet<>();
    private List<ModManager.Mod> shownMods = new ArrayList<>();
    private List<ModManager.Conflict> shownConflicts = new ArrayList<>();

    private Button tool(LinearLayout bar, String label, Runnable r) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setTextColor(Orion.INK);
        Orion.press(b, Orion.SURFACE_HI, 0, 14);
        b.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
        p.setMargins(dp(3), dp(4), dp(3), 0);
        bar.addView(b, p);
        return b;
    }

    private LinearLayout pane(LinearLayout parent, float weight) {
        LinearLayout box = Orion.group(this, null);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, weight);
        p.setMargins(dp(4), 0, dp(4), 0);
        parent.addView(sv, p);
        return box;
    }

    private void refreshAsync() {
        new Thread(() -> {
            final List<ModManager.Mod> now = mods.list();
            final List<ModManager.Conflict> cf = mods.conflicts();
            ui.post(() -> render(now, cf));
        }, "mods-list").start();
    }

    // ------------------------------------------------------------------ list (left) and preview (right)
    private void render(List<ModManager.Mod> all, List<ModManager.Conflict> conflicts) {
        shownMods = all;
        shownConflicts = conflicts;
        listBox.removeAllViews();
        detail.removeAllViews();
        if (all.isEmpty()) {
            listBox.addView(Orion.text(this, getString(R.string.mods_empty), 14, Orion.INK_SOFT, false));
            return;
        }
        ModManager.Mod sel = all.get(0);
        for (ModManager.Mod m : all) if (m.id.equals(selected)) sel = m;
        selected = sel.id;
        java.util.Map<String, List<ModManager.Mod>> groups = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ModManager.Mod m : all) {
            if (!(m.name + " " + m.category).toLowerCase().contains(query)) continue;
            String key = !byCategory ? "" : m.category.isEmpty() ? "Lainnya" : m.category;
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(m);
        }
        for (java.util.Map.Entry<String, List<ModManager.Mod>> g : groups.entrySet()) {
          String key = g.getKey();
          boolean open = !closed.contains(key) || !query.isEmpty();
          if (byCategory) {
              TextView head = Orion.text(this, (open ? "\u25BC  " : "\u25B6  ") + key + "  (" + g.getValue().size() + ")", 14, Orion.INK, true);
              head.setPadding(dp(10), dp(10), dp(10), dp(10));
              head.setBackgroundColor(Orion.SURFACE_HI);
              head.setOnClickListener(v -> {
                  if (!closed.remove(key)) closed.add(key);
                  render(shownMods, shownConflicts);
              });
              listBox.addView(head);
          }
          if (!open) continue;
          for (ModManager.Mod m : g.getValue()) {
            int i = all.indexOf(m);
            boolean clash = false;
            for (ModManager.Conflict c : conflicts) clash |= c.active && (c.loserId.equals(m.id) || c.winnerId.equals(m.id));
            CheckBox on = new CheckBox(this);
            on.setChecked(m.enabled);
            on.setOnClickListener(v -> {
                final boolean want = ((CheckBox) v).isChecked();
                run(() -> mods.setEnabled(m.id, want), want ? m.id : null);
            });
            TextView name = Orion.text(this, (i + 1) + ".  " + m.name + (clash ? "  \u26A0" : ""), 15,
                    m.id.equals(selected) ? Orion.AMBER : Orion.INK, m.enabled);
            name.setPadding(dp(8), dp(12), dp(8), dp(12));
            name.setOnClickListener(v -> { selected = m.id; render(shownMods, shownConflicts); });
            LinearLayout line = new LinearLayout(this);
            line.setGravity(android.view.Gravity.CENTER_VERTICAL);
            line.addView(on);
            line.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            listBox.addView(line);
          }
        }
        preview(sel, all, conflicts);
    }

    private void preview(ModManager.Mod m, List<ModManager.Mod> all, List<ModManager.Conflict> conflicts) {
        int index = all.indexOf(m), last = all.size() - 1;
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inSampleSize = 2;
        android.graphics.Bitmap shot = android.graphics.BitmapFactory.decodeFile(mods.screenshot(m.id).getPath(), o);
        if (shot != null) {
            android.widget.ImageView img = new android.widget.ImageView(this);
            img.setImageBitmap(shot);
            img.setAdjustViewBounds(true);
            detail.addView(img, new LinearLayout.LayoutParams(-1, -2));
        }
        detail.addView(Orion.text(this, m.name, 18, Orion.INK, true));
        String info = "Versi: " + m.version + "\nPembuat: " + m.author + "\nKategori: " + m.category + "\n"
                + getString(R.string.mods_files_size, m.files, ModManager.humanSize(m.bytes)) + "\n\n" + m.description;
        if (m.unsupported > 0) info += "\n" + getString(R.string.mods_unsupported, m.unsupported);
        detail.addView(Orion.text(this, info, 13, Orion.INK_SOFT, false));
        for (ModManager.Conflict c : conflicts) {
            boolean loser = c.loserId.equals(m.id);
            if (!loser && !c.winnerId.equals(m.id)) continue;
            TextView w = Orion.text(this, "\u26A0 Konflik dengan " + (loser ? c.winnerName : c.loserName), 13, Orion.AMBER_LIGHT, false);
            w.setPadding(0, dp(8), 0, 0);
            w.setOnClickListener(v -> showConflict(c));
            detail.addView(w);
        }
        LinearLayout order = new LinearLayout(this);
        tool(order, "Paling atas", () -> run(() -> mods.move(m.id, -index))).setEnabled(index > 0);
        tool(order, "\u25B2", () -> run(() -> mods.move(m.id, -1))).setEnabled(index > 0);
        tool(order, "\u25BC", () -> run(() -> mods.move(m.id, 1))).setEnabled(index < last);
        tool(order, "Paling bawah", () -> run(() -> mods.move(m.id, last - index))).setEnabled(index < last);
        detail.addView(order);
        LinearLayout del = new LinearLayout(this);
        tool(del, getString(R.string.mods_delete), () -> new AlertDialog.Builder(this)
                .setMessage(getString(R.string.mods_delete_confirm, m.name))
                .setPositiveButton(R.string.mods_delete, (d, w) -> run(() -> mods.delete(m.id)))
                .setNegativeButton(android.R.string.cancel, null)
                .show());
        detail.addView(del);
    }

    // ------------------------------------------------------------------ background work

    private interface Op { ModManager.ApplyReport run() throws Exception; }

    private void setBusy(boolean b) {
        busy = b;
        importZip.setEnabled(!b);
        importDir.setEnabled(!b);
    }

    /** Runs a ModManager operation off the UI thread, then refreshes the list and shows a summary. */
    private void run(Op op) { run(op, null); }

    private void run(Op op, String enabledId) {
        if (busy) return;
        setBusy(true);
        status.setText(R.string.mods_working);
        new Thread(() -> {
            String msg;
            try {
                msg = summary(op.run());
            } catch (ModManager.ModError e) {
                msg = getString(e.res, e.args);
            } catch (Exception e) {
                msg = getString(R.string.mods_failed, String.valueOf(e.getMessage()));
            }
            final List<ModManager.Mod> now = mods.list();
            final List<ModManager.Conflict> cf = mods.conflicts();
            int active = 0;
            for (ModManager.Conflict c : cf) if (c.active) active++;
            if (active > 0) msg = msg + "\n\u26A0 " + getString(R.string.mods_conflicts_active, active);
            final String text = msg;
            ui.post(() -> {
                setBusy(false);
                status.setText(text);
                render(now, cf);
                if (enabledId != null) warnOnEnable(enabledId, now, cf);
            });
        }, "mods-op").start();
    }

    private String summary(ModManager.ApplyReport r) {
        StringBuilder s = new StringBuilder(getString(R.string.mods_applied, r.active));
        if (r.overridden > 0) s.append("  ").append(getString(R.string.mods_overridden, r.overridden));
        if (r.skippedForeign > 0) s.append("  ").append(getString(R.string.mods_skipped, r.skippedForeign));
        if (r.paks > 0) s.append('\n').append(getString(R.string.mods_paks, r.paks));
        if (r.invalidated > 0) s.append('\n').append(getString(R.string.mods_invalidated, r.invalidated));
        if (r.lockedPaks > 0) s.append('\n').append(getString(R.string.mods_locked_paks, r.lockedPaks));
        if (!r.noMatch.isEmpty()) s.append('\n').append(getString(R.string.mods_no_match, android.text.TextUtils.join(", ", r.noMatch)));
        return s.toString();
    }

    // ------------------------------------------------------------------ conflict warnings

    private static String filesPreview(ModManager.Conflict c, int max, String moreFmt, android.content.Context ctx) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < c.files.size() && i < max; i++) sb.append("\u2022 ").append(c.files.get(i)).append('\n');
        if (c.files.size() > max) sb.append(ctx.getString(R.string.mods_conflict_more, c.files.size() - max));
        return sb.toString().trim();
    }

    private void showConflict(ModManager.Conflict c) {
        String head = getString(R.string.mods_conflict_detail, c.winnerName, c.loserName, c.count);
        new AlertDialog.Builder(this)
                .setTitle(R.string.mods_conflict_title)
                .setMessage(head + "\n\n" + filesPreview(c, 12, "", this))
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    /** Popup right after enabling a mod that now overrides (or is overridden by) another active mod. */
    private void warnOnEnable(String id, List<ModManager.Mod> now, List<ModManager.Conflict> cf) {
        StringBuilder sb = new StringBuilder();
        for (ModManager.Conflict c : cf) {
            if (!c.active || !(c.loserId.equals(id) || c.winnerId.equals(id))) continue;
            sb.append(getString(R.string.mods_conflict_detail, c.winnerName, c.loserName, c.count)).append("\n")
              .append(filesPreview(c, 4, "", this)).append("\n\n");
        }
        if (sb.length() == 0) return;
        sb.append(getString(R.string.mods_conflict_advice));
        new AlertDialog.Builder(this)
                .setTitle(R.string.mods_conflict_title)
                .setMessage(sb.toString().trim())
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    // ------------------------------------------------------------------ import

    private void pickZip() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, PICK_ZIP);
    }

    private void pickDir() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_DIR);
    }

    private String displayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Exception ignored) { }
        String p = u.getLastPathSegment();
        return p != null ? p.substring(p.lastIndexOf('/') + 1) : "mod";
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || busy) return;
        final List<Uri> uris = new ArrayList<>();
        if (req == PICK_ZIP) {
            ClipData cd = data.getClipData();
            if (cd != null) for (int i = 0; i < cd.getItemCount(); i++) uris.add(cd.getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
        } else if (req == PICK_DIR && data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        final boolean tree = req == PICK_DIR;
        setBusy(true);
        new Thread(() -> {
            StringBuilder out = new StringBuilder();
            final List<String> importedIds = new ArrayList<>();
            for (Uri u : uris) {
                String name = tree ? treeName(u) : displayName(u);
                ui.post(() -> status.setText(getString(R.string.mods_importing, name)));
                try {
                    ModManager.ImportResult r = tree
                            ? mods.importTree(getContentResolver(), u, name)
                            : mods.importZip(getContentResolver(), u, name);
                    for (ModManager.Mod m : r.mods) {
                        importedIds.add(m.id);
                        out.append(getString(R.string.mods_imported, m.name, m.files)).append('\n');
                        if (m.unsupported > 0) out.append(getString(R.string.mods_unsupported, m.unsupported)).append('\n');
                    }
                    if (r.mods.size() > 1) out.append(getString(R.string.mods_variants, r.mods.size())).append('\n');
                } catch (ModManager.ModError e) {
                    out.append(name).append(": ").append(getString(e.res, e.args)).append('\n');
                } catch (Exception e) {
                    out.append(getString(R.string.mods_import_failed, name, String.valueOf(e.getMessage()))).append('\n');
                }
            }
            final List<ModManager.Mod> now = mods.list();
            final List<ModManager.Conflict> cf = mods.conflicts();
            for (ModManager.Conflict c : cf) {
                if (!importedIds.contains(c.loserId) && !importedIds.contains(c.winnerId)) continue;
                out.append("\u26A0 ").append(getString(R.string.mods_conflict_import, c.winnerName, c.loserName, c.count)).append('\n');
            }
            final String text = out.toString().trim();
            ui.post(() -> { setBusy(false); status.setText(text); render(now, cf); });
        }, "mods-import").start();
    }

    private String treeName(Uri tree) {
        try {
            String id = android.provider.DocumentsContract.getTreeDocumentId(tree);
            int cut = Math.max(id.lastIndexOf('/'), id.lastIndexOf(':'));
            return cut >= 0 ? id.substring(cut + 1) : id;
        } catch (Exception e) {
            return "mod";
        }
    }
}
