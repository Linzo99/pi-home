package com.sall.pitv.ui;

import com.sall.pitv.R;
import com.sall.pitv.player.*;
import com.sall.pitv.iptv.*;
import com.sall.pitv.addons.*;
import com.sall.pitv.plugins.*;
import com.sall.pitv.data.*;
import com.sall.pitv.net.*;

import android.graphics.Color;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * The Plugins page: Nuvio JavaScript repositories, and which of their scrapers run. The
 * repositories and the sources they find are the user's choice; the app ships none.
 */
public final class PluginsPage {
    final View view;
    private final MainActivity a;
    private final LinearLayout list;
    private final TextView addButton;
    private final TextView busy;
    private final Runnable onChange;
    /** the repositories shown open, by link; closed by default so a long list stays short */
    private static final java.util.Set<String> open = new java.util.HashSet<>();
    private final EditText filter;
    private final TextView installedHeader, availHeader, availInfo;
    private final LinearLayout avail;
    private List<PluginCatalog.Entry> directory;
    private int shown = PAGE;
    private static final int PAGE = 30;
    /** the repositories and filter the directory was last shown for */
    private String shownFor;

    /**
     * as the Add-ons tab: a bar that stays (the filter, adding by link, searching GitHub again),
     * then the repositories added and those the directory knows, the filter on both
     */
    PluginsPage(MainActivity a) {
        this.a = a;
        this.onChange = () -> a.ui.post(this::refresh);
        Plugins p = Plugins.get(a);
        p.onChange = onChange;

        LinearLayout page = new LinearLayout(a);
        page.setOrientation(LinearLayout.VERTICAL);
        view = page;
        LinearLayout bar = new LinearLayout(a);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setClipChildren(false);
        bar.setClipToPadding(false);
        bar.setPadding(a.dp(40), a.dp(22), a.dp(40), 0);
        filter = new EditText(a);
        filter.setSingleLine(true);
        filter.setHint("Filtrer : nom, langue…");
        filter.setHintTextColor(0x55FFFFFF);
        filter.setTextColor(Color.WHITE);
        filter.setTextSize(14);
        filter.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        filter.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8));
        filter.setBackground(Ui.rounded(0xFF262626, a.dp(6)));
        filter.setOnFocusChangeListener((v, has) -> filter.setBackground(has ? Ui.outline(Color.WHITE, a.dp(2), a.dp(6)) : Ui.rounded(0xFF262626, a.dp(6))));
        filter.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence x, int b, int c, int d) {
            }

            @Override
            public void onTextChanged(CharSequence x, int b, int c, int d) {
            }

            @Override
            public void afterTextChanged(android.text.Editable e) {
                shown = PAGE;
                refresh();
            }
        });
        filter.setOnEditorActionListener((v, action, e) -> {
            a.getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(filter.getWindowToken(), 0);
            return true;
        });
        bar.addView(filter, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView search = Ui.icon(a, R.drawable.ic_search, "Chercher sur GitHub", v -> loadDirectory(true));
        search.setSingleLine(true);
        bar.addView(search, Ui.margins(-2, -2, a.dp(10), 0, 0, 0));
        addButton = Ui.icon(a, R.drawable.ic_link, "Ajouter un lien", v -> askLink());
        addButton.setSingleLine(true);
        bar.addView(addButton, Ui.margins(-2, -2, a.dp(10), 0, 0, 0));
        page.addView(bar);
        busy = Ui.line(a, 12, Ui.FAINT, false);
        busy.setPadding(a.dp(40), a.dp(6), a.dp(40), 0);
        page.addView(busy);

        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(a.dp(40), 0, a.dp(40), a.dp(160));
        sv.addView(col);
        page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));
        installedHeader = Ui.line(a, 16, Color.WHITE, true);
        col.addView(installedHeader, Ui.margins(-1, -2, 0, a.dp(8), 0, 0));
        TextView note = Ui.text(a, 12, Ui.FAINT, false);
        note.setText("Des scrapers Nuvio (JavaScript) cherchent des liens pour les films, séries et animes. Les liens directs sont lus ici ; les torrents sont ignorés.");
        col.addView(note, Ui.margins(-1, -2, 0, a.dp(2), 0, 0));
        list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list);
        availHeader = Ui.line(a, 16, Color.WHITE, true);
        availHeader.setText("Disponibles");
        col.addView(availHeader, Ui.margins(-1, -2, 0, a.dp(24), 0, a.dp(2)));
        availInfo = Ui.text(a, 12, Ui.FAINT, false);
        col.addView(availInfo, Ui.margins(-1, -2, 0, 0, 0, a.dp(10)));
        avail = new LinearLayout(a);
        avail.setOrientation(LinearLayout.VERTICAL);
        col.addView(avail);
        refresh();
        loadDirectory(false);
    }

    // ---------------------------------------------------------------- the directory

    private void loadDirectory(boolean fromGitHub) {
        if (fromGitHub) busy.setText("Recherche de nouveaux dépôts sur GitHub…");
        a.cat.async(() -> PluginCatalog.get(a, fromGitHub), l -> {
            int before = directory == null ? 0 : directory.size();
            directory = l;
            if (fromGitHub) busy.setText(l.size() > before ? (l.size() - before) + " nouveau(x) dépôt(s) trouvé(s)" : "Aucun nouveau dépôt");
            showAvailable(null);
        });
    }

    private boolean keepsWords(String text) {
        String words = filter.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
        if (words.isEmpty()) return true;
        String t = text.toLowerCase(java.util.Locale.ROOT);
        for (String w : words.split("\\s+")) if (!t.contains(w)) return false;
        return true;
    }

    private void showAvailable(Integer focusAt) {
        avail.removeAllViews();
        if (directory == null) return;
        java.util.Set<String> mine = new java.util.HashSet<>();
        for (Plugins.Repo r : Plugins.get(a).repos()) mine.add(PluginCatalog.repoOf(r.url));
        String words = filter.getText().toString().trim();
        List<PluginCatalog.Entry> found = new java.util.ArrayList<>();
        for (PluginCatalog.Entry e : directory) if (!mine.contains(PluginCatalog.repoOf(e.url)) && e.matches(words)) found.add(e);
        availHeader.setText("Disponibles  ·  " + found.size());
        availInfo.setText("Dépôts Nuvio publiés sur GitHub, les plus suivis d'abord. « Ajouter » télécharge leurs scrapers, activés par défaut.");
        int n = Math.min(shown, found.size());
        for (int i = 0; i < n; i++) avail.addView(availableRow(found.get(i)), Ui.margins(-1, -2, 0, 0, 0, a.dp(8)));
        if (found.size() > n) {
            TextView more = Ui.button(a, 0, "Afficher plus  ·  " + (found.size() - n) + " de plus", v -> {
                int at = shown;
                shown += PAGE;
                showAvailable(at);
            });
            avail.addView(more, Ui.margins(-2, -2, 0, a.dp(4), 0, 0));
        }
        if (focusAt != null && avail.getChildCount() > 0) {
            View row = avail.getChildAt(Math.min(focusAt, avail.getChildCount() - 1));
            java.util.ArrayList<View> fs = row.getFocusables(View.FOCUS_DOWN);
            (fs.isEmpty() ? row : fs.get(0)).requestFocus();
        }
    }

    private View availableRow(PluginCatalog.Entry e) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(a.dp(14), a.dp(10), a.dp(10), a.dp(10));
        row.setBackground(Ui.rounded(0xFF141414, a.dp(10)));
        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = Ui.line(a, 15, Color.WHITE, true);
        name.setText(e.name);
        texts.addView(name);
        TextView d = Ui.line(a, 12, Ui.DIM, false);
        d.setText(e.scrapers + " scraper" + (e.scrapers > 1 ? "s" : "") + (e.langs.isEmpty() ? "" : "  ·  " + String.join(" ", e.langs).toUpperCase(java.util.Locale.ROOT)));
        texts.addView(d, Ui.margins(-1, -2, 0, a.dp(3), 0, 0));
        TextView where = Ui.line(a, 11, Ui.FAINT, false);
        where.setText("github.com/" + e.repo + (e.stars > 0 ? "  ·  ★ " + e.stars : ""));
        texts.addView(where, Ui.margins(-1, -2, 0, a.dp(4), 0, 0));
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView add = Ui.icon(a, R.drawable.ic_download, "Ajouter", v -> {
            int at = avail.indexOfChild(row);
            add(e.url, () -> showAvailable(Math.max(0, at)));
        });
        add.setTag("add:" + e.url);
        row.addView(add, Ui.margins(-2, -2, a.dp(12), 0, 0, 0));
        return row;
    }

    /** a repository by its link, typed in a box */
    private void askLink() {
        android.app.Dialog dlg = new android.app.Dialog(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(28), a.dp(24), a.dp(28), a.dp(20));
        box.setBackground(Ui.rounded(0xF01C1C1E, a.dp(18)));
        TextView t = Ui.text(a, 18, Color.WHITE, true);
        t.setText("Ajouter un dépôt par son lien");
        box.addView(t, new LinearLayout.LayoutParams(a.dp(560), -2));
        EditText url = new EditText(a);
        url.setSingleLine(true);
        url.setHint("https://…/manifest.json");
        url.setHintTextColor(0x55FFFFFF);
        url.setTextColor(Color.WHITE);
        url.setTextSize(14);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        url.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        url.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8));
        url.setBackground(Ui.rounded(0xFF262626, a.dp(6)));
        box.addView(url, Ui.margins(-1, -2, 0, a.dp(14), 0, 0));
        Runnable go = () -> {
            String link = url.getText().toString().trim();
            if (link.isEmpty()) {
                Toast.makeText(a, "Collez le lien du manifest.json", Toast.LENGTH_SHORT).show();
                return;
            }
            dlg.dismiss();
            add(link, () -> showAvailable(null));
        };
        box.addView(Ui.button(a, 0, "Ajouter", v -> go.run()), Ui.margins(-2, -2, 0, a.dp(14), 0, 0));
        url.setOnEditorActionListener((v, action, ev) -> {
            go.run();
            return true;
        });
        dlg.setContentView(box);
        if (dlg.getWindow() != null) dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        dlg.show();
        url.requestFocus();
    }

    /** on the list, or the button: the link field takes the highlight only when moved to */
    void focus() {
        java.util.ArrayList<View> l = list.getFocusables(View.FOCUS_DOWN);
        (l.isEmpty() ? addButton : l.get(0)).requestFocus();
    }

    void pause() {
        if (Plugins.get(a).onChange == onChange) Plugins.get(a).onChange = null;
    }

    void resume() {
        Plugins.get(a).onChange = onChange;
        refresh();
    }

    private void add(String link, Runnable then) {
        busy.setText("Ajout…");
        a.cat.async(() -> {
            try {
                return Plugins.get(a).add(link);
            } catch (Exception e) {
                android.util.Log.w("PluginsPage", "add " + link, e);
                return "!" + (e.getMessage() == null ? "Dépôt illisible" : e.getMessage());
            }
        }, name -> {
            busy.setText("");
            if (name == null) {
                Toast.makeText(a, "Dépôt illisible", Toast.LENGTH_LONG).show();
            } else if (name.startsWith("!")) {
                Toast.makeText(a, name.substring(1), Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(a, name + " ajouté — téléchargement des scrapers…", Toast.LENGTH_SHORT).show();
            }
            refresh();
            then.run();
        });
    }

    private void refresh() {
        // the highlight stays on the same repository's header when the list is rebuilt
        View f = list.findFocus();
        Object keep = f == null ? null : f.getTag();
        if (f != null) {
            // held by the list meanwhile, or Android would hand it to the tabs above
            list.setFocusable(true);
            list.requestFocus();
        }
        list.removeAllViews();
        Plugins p = Plugins.get(a);
        List<Plugins.Repo> repos = p.repos();
        int kept = 0;
        for (Plugins.Repo r : repos) if (keepsWords(r.name + " " + r.url)) kept++;
        installedHeader.setText("Installés  ·  " + (kept == repos.size() ? String.valueOf(repos.size()) : kept + " sur " + repos.size()));
        // the directory follows the repositories added or removed (not each scraper's download)
        java.util.Set<String> now = new java.util.HashSet<>();
        for (Plugins.Repo r : repos) now.add(r.url);
        String sig = now + "|" + filter.getText();
        if (avail != null && directory != null && !sig.equals(shownFor)) {
            shownFor = sig;
            showAvailable(null);
        }
        if (repos.isEmpty()) {
            TextView none = Ui.text(a, 13, Ui.DIM, false);
            none.setText("Aucun dépôt : ajoutez-en un ci-dessous ; ses scrapers sont activés par défaut.");
            none.setLineSpacing(a.dp(2), 1f);
            list.addView(none, Ui.margins(-1, -2, 0, a.dp(10), 0, 0));
            if (list.isFocused()) filter.requestFocus();
            list.setFocusable(false);
            return;
        }
        for (Plugins.Repo repo : repos) {
            if (!keepsWords(repo.name + " " + repo.url)) continue;
            boolean expanded = open.contains(repo.url);
            List<Plugins.Scraper> ss = p.scrapersOf(repo);
            int ready = 0, on = 0, resting = 0;
            for (Plugins.Scraper s : ss) {
                if (s.ready()) ready++;
                if (s.enabled && p.paused(s)) resting++;
                else if (s.enabled) on++;
            }

            LinearLayout head = new LinearLayout(a);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView n = Ui.button(a, 0, (expanded ? "▾  " : "▸  ") + repo.name, v -> {
                if (!open.remove(repo.url)) open.add(repo.url);
                refresh();
            });
            n.setTag("repo:" + repo.url);
            head.addView(n);
            TextView sum = Ui.line(a, 12, Ui.DIM, false);
            sum.setText(repo.enabled ? on + " activés sur " + ss.size() + (resting > 0 ? "  ·  " + resting + " en pause" : "") : "Désactivé");
            head.addView(sum, Ui.margins(0, -2, a.dp(14), 0, 0, 0));
            ((LinearLayout.LayoutParams) sum.getLayoutParams()).weight = 1;

            TextView state = Ui.line(a, 11, Ui.FAINT, false);
            state.setText(ready == ss.size() ? "" : ready + "/" + ss.size() + " prêts");
            head.addView(state, Ui.margins(0, -2, a.dp(12), 0, a.dp(12), 0));
            TextView again = Ui.icon(a, R.drawable.ic_replay, "Actualiser", v -> {
                state.setText("Mise à jour…");
                p.refresh(repo);
            });
            again.setTag("refresh:" + repo.url);
            head.addView(again, Ui.margins(-2, -2, 0, 0, a.dp(8), 0));
            // switching the repository off and removing it, side by side
            TextView onOff = Ui.toggle(a, repo.enabled, repo.name, v -> {
                p.setEnabled(repo, !repo.enabled);
                refresh();
            });
            onOff.setTag("enable:" + repo.url);
            head.addView(onOff, Ui.margins(-2, -2, 0, 0, a.dp(8), 0));
            TextView remove = Ui.icon(a, R.drawable.ic_delete, "Retirer", v -> {
                p.remove(repo);
                refresh();
            });
            remove.setTag("remove:" + repo.url);
            head.addView(remove);
            list.addView(head, Ui.margins(-1, -2, 0, a.dp(14), 0, a.dp(4)));
            if (!expanded || !repo.enabled) continue;
            TextView u = Ui.line(a, 11, Ui.FAINT, false);
            u.setText(repo.url);
            list.addView(u, Ui.margins(-1, -2, a.dp(4), 0, 0, a.dp(4)));

            for (Plugins.Scraper s : ss) {
                LinearLayout row = new LinearLayout(a);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8));

                boolean paused = s.enabled && p.paused(s);
                TextView toggle = Ui.toggle(a, s.enabled && !paused, s.name, v -> {
                    // a paused script is switched on again with a fresh start
                    if (paused) p.unpause(s);
                    else p.setEnabled(s, !s.enabled);
                    refresh();
                });
                toggle.setTag("scraper:" + repo.url + "/" + s.name);
                row.addView(toggle, Ui.margins(-2, -2, 0, 0, a.dp(10), 0));

                LinearLayout texts = new LinearLayout(a);
                texts.setOrientation(LinearLayout.VERTICAL);
                TextView name = Ui.line(a, 13, Color.WHITE, false);
                name.setText(s.name + (s.version.isEmpty() ? "" : "  " + s.version));
                texts.addView(name);
                String detail = !s.ready() ? (p.failed(s) ? "Téléchargement impossible" : "Téléchargement…")
                        : paused ? "En pause : aucun lien pour les " + Plugins.PAUSE_AFTER + " derniers titres — activez-le pour réessayer"
                        : s.description.replace('\n', ' ');
                TextView d = Ui.line(a, 11, s.ready() && !paused ? Ui.DIM : 0xFFFFB74D, false);
                d.setText(detail);
                texts.addView(d);
                row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

                TextView kind = Ui.line(a, 11, Ui.FAINT, false);
                kind.setText(s.types.isEmpty() ? "tous" : String.join(", ", s.types));
                row.addView(kind);
                list.addView(row, Ui.margins(-1, -2, 0, 0, 0, a.dp(2)));
            }
        }
        View back = keep == null ? null : list.findViewWithTag(keep);
        if (back != null) back.requestFocus();
        // a view without a tag, or gone: the list's first, never the tabs above
        else if (list.isFocused()) focus();
        list.setFocusable(false);
    }
}
