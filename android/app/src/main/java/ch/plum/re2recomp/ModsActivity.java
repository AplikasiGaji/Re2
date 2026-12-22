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

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        mods = new ModManager(Launcher.userDir(this), Launcher.gameDir(this));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(28), dp(22), dp(28), dp(22));
        col.setBackgroundColor(0xFF000000);

        TextView title = new TextView(this);
        title.setText(R.string.mods_title);
        title.setTextColor(Color.rgb(218, 56, 58));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(title);

        TextView hint = new TextView(this);
        hint.setText(R.string.mods_hint);
        hint.setTextColor(Color.rgb(164, 156, 154));
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        hint.setPadding(0, dp(4), 0, dp(10));
        col.addView(hint);

        status = new TextView(this);
        status.setTextColor(Color.rgb(236, 232, 228));
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        status.setPadding(0, 0, 0, dp(8));
        col.addView(status);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        importZip = new Button(this);
        importZip.setText(R.string.mods_btn_import_zip);
        importZip.setOnClickListener(v -> pickZip());
        importDir = new Button(this);
        importDir.setText(R.string.mods_btn_import_folder);
        importDir.setOnClickListener(v -> pickDir());
        Button back = new Button(this);
        back.setText(R.string.mods_btn_back);
        back.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(importZip, wp);
        row.addView(importDir, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(back, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.6f));
        col.addView(row);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(12), 0, 0);
        col.addView(listBox);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(0xFF000000);
        sv.addView(col);
        setContentView(sv);
        refreshAsync();
    }

    private void refreshAsync() {
        new Thread(() -> {
            final List<ModManager.Mod> now = mods.list();
            final List<ModManager.Conflict> cf = mods.conflicts();
            ui.post(() -> render(now, cf));
        }, "mods-list").start();
    }

    // ------------------------------------------------------------------ list

    private void render(List<ModManager.Mod> all, List<ModManager.Conflict> conflicts) {
        listBox.removeAllViews();
        if (all.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.mods_empty);
            empty.setTextColor(0xADEBEBF0);
            listBox.addView(empty);
            return;
        }
        for (int i = 0; i < all.size(); i++) listBox.addView(rowFor(all.get(i), i, all.size(), conflicts));
    }

    private View rowFor(ModManager.Mod m, int index, int count, List<ModManager.Conflict> conflicts) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(0xF20A0A0C);
        card.setPadding(dp(12), dp(8), dp(12), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);

        CheckBox on = new CheckBox(this);
        StringBuilder t = new StringBuilder(m.name);
        if (!m.version.isEmpty()) t.append("  v").append(m.version);
        on.setText(t.toString());
        on.setTextColor(Color.rgb(236, 232, 228));
        on.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        on.setTypeface(Typeface.DEFAULT_BOLD);
        on.setChecked(m.enabled);
        on.setOnClickListener(v -> {
            final boolean want = ((CheckBox) v).isChecked();
            run(() -> mods.setEnabled(m.id, want), want ? m.id : null);
        });
        card.addView(on);

        TextView info = new TextView(this);
        StringBuilder s = new StringBuilder();
        if (!m.author.isEmpty()) s.append(getString(R.string.mods_by, m.author)).append("  \u00B7  ");
        s.append(getString(R.string.mods_files_size, m.files, ModManager.humanSize(m.bytes)));
        if (!m.description.isEmpty()) s.append('\n').append(m.description);
        if (m.unsupported > 0) s.append('\n').append(getString(R.string.mods_unsupported, m.unsupported));
        info.setText(s.toString());
        info.setTextColor(Color.rgb(164, 156, 154));
        info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        card.addView(info);

        for (ModManager.Conflict c : conflicts) {
            boolean loser = c.loserId.equals(m.id), winner = c.winnerId.equals(m.id);
            if (!loser && !winner) continue;
            String other = loser ? c.winnerName : c.loserName;
            String line;
            if (c.active) line = getString(loser ? R.string.mods_conflict_loses : R.string.mods_conflict_wins, other, c.count);
            else line = getString(R.string.mods_conflict_potential, other, c.count);
            TextView w = new TextView(this);
            w.setText("\u26A0 " + line);
            w.setTextColor(c.active ? Color.rgb(255, 170, 60) : Color.rgb(214, 190, 110));
            w.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            w.setPadding(0, dp(4), 0, 0);
            w.setOnClickListener(v -> showConflict(c));
            card.addView(w);
        }

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        Button up = new Button(this), down = new Button(this), del = new Button(this);
        up.setText("\u25B2");
        down.setText("\u25BC");
        del.setText(R.string.mods_delete);
        up.setEnabled(index > 0);
        down.setEnabled(index < count - 1);
        up.setOnClickListener(v -> run(() -> mods.move(m.id, -1)));
        down.setOnClickListener(v -> run(() -> mods.move(m.id, +1)));
        del.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setMessage(getString(R.string.mods_delete_confirm, m.name))
                .setPositiveButton(R.string.mods_delete, (d, w) -> run(() -> mods.delete(m.id)))
                .setNegativeButton(android.R.string.cancel, null)
                .show());
        btns.addView(up, new LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT));
        btns.addView(down, new LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT));
        btns.addView(del, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(btns);
        return card;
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
