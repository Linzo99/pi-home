package com.sall.pitv.ui;

import com.sall.pitv.R;
import com.sall.pitv.player.*;
import com.sall.pitv.iptv.*;
import com.sall.pitv.addons.*;
import com.sall.pitv.data.*;
import com.sall.pitv.net.*;

import android.graphics.Color;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Paramètres' Add-ons tab: the Stremio add-ons, what each one brings, adding one by its link, and
 * the ones the directories offer (AddonCatalog), installed in a click or set up from the phone.
 */
public final class AddonsPage {
    final View view;
    private final MainActivity a;
    private final LinearLayout list;
    private final TextView addButton;
    /** the directories' add-ons, once read; what is shown of them */
    private List<AddonCatalog.Entry> directory;
    private final LinearLayout avail;
    private final TextView installedHeader, availHeader, availInfo;
    private final EditText filter;
    private String kind;
    private final List<TextView> kinds = new ArrayList<>();
    private int shown = PAGE;
    private static final int PAGE = 30;
    private static final String[] KINDS = {"Tous", "catalogues", "liens", "sous-titres"};

    /**
     * as the Mangas' Extensions tab: a bar that stays (the filter, the kinds, adding by link),
     * then the add-ons installed and those the directories offer, the filter on both
     */
    AddonsPage(MainActivity a) {
        this.a = a;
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
        filter.setHint("Filtrer les add-ons…");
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
                showAvailable(null);
            }
        });
        filter.setOnEditorActionListener((v, action, e) -> {
            android.view.inputmethod.InputMethodManager imm = a.getSystemService(android.view.inputmethod.InputMethodManager.class);
            imm.hideSoftInputFromWindow(filter.getWindowToken(), 0);
            return true;
        });
        bar.addView(filter, new LinearLayout.LayoutParams(0, -2, 1f));
        // the kinds on a row of their own, under the filter: the section is beside the list of sections
        LinearLayout kindsRow = new LinearLayout(a);
        kindsRow.setGravity(Gravity.CENTER_VERTICAL);
        kindsRow.setClipChildren(false);
        kindsRow.setClipToPadding(false);
        kindsRow.setPadding(a.dp(40), a.dp(10), a.dp(40), 0);
        for (String k : KINDS) {
            TextView b = Ui.button(a, 0, label(k), v -> {
                kind = k.equals("Tous") ? null : k;
                shown = PAGE;
                for (int i = 0; i < kinds.size(); i++) kinds.get(i).setText(label(KINDS[i]));
                refresh();
                showAvailable(null);
            });
            kinds.add(b);
            kindsRow.addView(b, Ui.margins(-2, -2, 0, 0, a.dp(10), 0));
        }
        addButton = Ui.icon(a, R.drawable.ic_link, "Ajouter un lien", v -> askLink());
        addButton.setSingleLine(true);
        bar.addView(addButton, Ui.margins(-2, -2, a.dp(10), 0, 0, 0));
        page.addView(bar);
        page.addView(kindsRow);

        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(a.dp(40), a.dp(4), a.dp(40), a.dp(160));
        sv.addView(col);
        page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        installedHeader = Ui.line(a, 16, Color.WHITE, true);
        col.addView(installedHeader, Ui.margins(-1, -2, 0, a.dp(16), 0, a.dp(8)));
        list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list);
        availHeader = Ui.line(a, 16, Color.WHITE, true);
        availHeader.setText("Disponibles");
        col.addView(availHeader, Ui.margins(-1, -2, 0, a.dp(18), 0, a.dp(2)));
        availInfo = Ui.text(a, 12, Ui.FAINT, false);
        col.addView(availInfo, Ui.margins(-1, -2, 0, 0, 0, a.dp(10)));
        avail = new LinearLayout(a);
        avail.setOrientation(LinearLayout.VERTICAL);
        col.addView(avail);
        refresh();
        loadDirectory(false);
    }

    /** an add-on by its link: typed here, or sent from the phone's page */
    private void askLink() {
        android.app.Dialog d = new android.app.Dialog(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(28), a.dp(24), a.dp(28), a.dp(20));
        box.setBackground(Ui.rounded(0xF01C1C1E, a.dp(18)));
        TextView t = Ui.text(a, 18, Color.WHITE, true);
        t.setText("Ajouter un add-on par son lien");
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
        TextView tip = Ui.text(a, 11, Ui.FAINT, false);
        String ip = SetupServer.lanAddress(a);
        tip.setText("Ou depuis le téléphone : onglet IPTV de Paramètres" + (ip == null ? "" : ", http://" + ip + ":" + SetupServer.PORT) + ", un lien par ligne.");
        box.addView(tip, Ui.margins(-1, -2, 0, a.dp(8), 0, 0));
        Runnable add = () -> {
            String u = Addons.normalize(url.getText().toString().trim());
            if (u == null) {
                Toast.makeText(a, "Collez le lien du manifest.json", Toast.LENGTH_SHORT).show();
                return;
            }
            d.dismiss();
            List<String> l = Addons.get(a).urls();
            l.add(u);
            set(l);
        };
        TextView ok = Ui.button(a, 0, "Ajouter", v -> add.run());
        box.addView(ok, Ui.margins(-2, -2, 0, a.dp(14), 0, 0));
        url.setOnEditorActionListener((v, action, e) -> {
            add.run();
            return true;
        });
        d.setContentView(box);
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        d.show();
        url.requestFocus();
    }

    /** an installed add-on the filter keeps */
    private boolean keeps(String u, Addons.Addon x) {
        String words = filter.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
        String text = ((x != null ? x.name + " " + (x.manifest == null ? "" : x.manifest.optString("description")) : "") + " " + u).toLowerCase(java.util.Locale.ROOT);
        for (String w : words.isEmpty() ? new String[0] : words.split("\\s+")) if (!text.contains(w)) return false;
        return kind == null || x == null || brings(x).contains(kind);
    }

    private String label(String k) {
        boolean on = k.equals("Tous") ? kind == null : k.equals(kind);
        String name = k.equals("Tous") ? "Tous" : Character.toUpperCase(k.charAt(0)) + k.substring(1);
        return (on ? "✓ " : "") + name;
    }

    // ---------------------------------------------------------------- the directories

    private void loadDirectory(boolean force) {
        availInfo.setText("Chargement de l'annuaire des add-ons…");
        availHeader.setText("Disponibles");
        a.cat.async(() -> AddonCatalog.get(a, force), l -> {
            if (!view.isAttachedToWindow() && view.getParent() == null) return;
            directory = l;
            showAvailable(null);
        });
    }

    /** the directories' add-ons not installed yet, filtered; [focusAt]: the row to put the highlight on */
    private void showAvailable(Integer focusAt) {
        avail.removeAllViews();
        if (directory == null) return;
        Addons ad = Addons.get(a);
        java.util.Set<String> mine = new java.util.HashSet<>(ad.urls());
        java.util.Set<String> ids = new java.util.HashSet<>();
        synchronized (ad.list) {
            for (Addons.Addon x : ad.list) if (x.manifest != null) ids.add(x.manifest.optString("id"));
        }
        String words = filter.getText().toString().trim();
        List<AddonCatalog.Entry> found = new ArrayList<>();
        for (AddonCatalog.Entry e : directory) {
            if (mine.contains(e.url) || ids.contains(e.id)) continue;
            if (e.matches(words, kind)) found.add(e);
        }
        availHeader.setText("Disponibles  ·  " + found.size());
        availInfo.setText(directory.isEmpty() ? "L'annuaire des add-ons ne répond pas pour l'instant."
                : "De l'annuaire Stremio et de stremio-addons.net.  « Installer » l'ajoute ; « Configurer » ouvre ses réglages sur le téléphone.");
        int n = Math.min(shown, found.size());
        for (int i = 0; i < n; i++) avail.addView(availableRow(found.get(i)), Ui.margins(-1, -2, 0, 0, 0, a.dp(8)));
        if (found.size() > n) {
            int rest = found.size() - n;
            TextView more = Ui.button(a, 0, "Afficher plus  ·  " + rest + " de plus", v -> {
                int at = shown;
                shown += PAGE;
                showAvailable(at);
            });
            avail.addView(more, Ui.margins(-2, -2, 0, a.dp(4), 0, 0));
        }
        if (focusAt != null && avail.getChildCount() > 0) {
            View row = avail.getChildAt(Math.min(focusAt, avail.getChildCount() - 1));
            java.util.ArrayList<View> fs = row.getFocusables(View.FOCUS_DOWN);
            View target = fs.isEmpty() ? row : fs.get(0);
            target.requestFocus();
            a.ui.post(() -> {
                ScrollView sv = (ScrollView) ((LinearLayout) view).getChildAt(1);
                int[] p = new int[2], q = new int[2];
                target.getLocationOnScreen(p);
                sv.getLocationOnScreen(q);
                sv.smoothScrollBy(0, p[1] - q[1] - a.dp(160));
            });
        }
    }

    private View availableRow(AddonCatalog.Entry e) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(a.dp(14), a.dp(10), a.dp(10), a.dp(10));
        row.setBackground(Ui.rounded(0xFF141414, a.dp(10)));
        android.widget.ImageView logo = new android.widget.ImageView(a);
        logo.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        Images.get(a).load(logo, e.logo, a.dp(40), a.dp(40), true);
        row.addView(logo, Ui.margins(a.dp(40), a.dp(40), 0, 0, a.dp(14), 0));
        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = Ui.line(a, 15, Color.WHITE, true);
        name.setText(e.name);
        texts.addView(name);
        if (!e.description.isEmpty()) {
            TextView d = Ui.text(a, 12, Ui.DIM, false);
            d.setMaxLines(2);
            d.setEllipsize(android.text.TextUtils.TruncateAt.END);
            d.setText(e.description);
            texts.addView(d, Ui.margins(-1, -2, 0, a.dp(3), 0, 0));
        }
        TextView brings = Ui.line(a, 11, Ui.FAINT, false);
        brings.setText(e.host() + "  ·  " + (e.brings.isEmpty() ? "—" : String.join(", ", e.brings))
                + (e.needsSetup ? "  ·  à configurer" : "") + (e.official ? "  ·  Stremio" : ""));
        texts.addView(brings, Ui.margins(-1, -2, 0, a.dp(4), 0, 0));
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        if (!e.needsSetup) {
            TextView install = Ui.icon(a, R.drawable.ic_download, "Installer", v -> install(e, row));
            install.setTag("install:" + e.url);
            row.addView(install, Ui.margins(-2, -2, a.dp(12), 0, 0, 0));
        }
        if (e.configurable) {
            TextView conf = Ui.icon(a, R.drawable.ic_settings, "Configurer", v -> configure(e));
            conf.setTag("configure:" + e.url);
            row.addView(conf, Ui.margins(-2, -2, a.dp(8), 0, 0, 0));
        }
        return row;
    }

    private void install(AddonCatalog.Entry e, View row) {
        int at = avail.indexOfChild(row);
        List<String> l = Addons.get(a).urls();
        l.add(e.url);
        set(l);
        Toast.makeText(a, e.name + " ajouté", Toast.LENGTH_SHORT).show();
        // the highlight on the row that took its place
        showAvailable(Math.max(0, at));
    }

    /**
     * an add-on with settings: two QR codes, one for its settings page on the phone, one for Pi
     * TV's phone page, where the link it gives is pasted; this page's server runs meanwhile
     */
    private void configure(AddonCatalog.Entry e) {
        String ip = SetupServer.lanAddress(a);
        String phone = ip == null ? null : "http://" + ip + ":" + SetupServer.PORT;
        android.app.Dialog d = new android.app.Dialog(a);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(a.dp(28), a.dp(24), a.dp(28), a.dp(20));
        box.setBackground(Ui.rounded(0xF01C1C1E, a.dp(18)));
        TextView t = Ui.text(a, 18, Color.WHITE, true);
        t.setText("Configurer « " + e.name + " »");
        box.addView(t);
        LinearLayout codes = new LinearLayout(a);
        codes.addView(qrPanel("1 · Réglez-le sur le téléphone", "Scannez, choisissez vos réglages, puis copiez le lien d'installation (manifest.json ou stremio://).", e.configureUrl()));
        if (phone != null) codes.addView(qrPanel("2 · Envoyez-le à la télé", "Scannez, collez le lien dans « Add-ons » (une ligne), puis Enregistrer.", phone),
                Ui.margins(-2, -2, a.dp(24), 0, 0, 0));
        box.addView(codes, Ui.margins(-2, -2, 0, a.dp(16), 0, 0));
        TextView close = Ui.button(a, 0, "Fermer", v -> d.dismiss());
        box.addView(close, Ui.margins(-2, -2, 0, a.dp(16), 0, 0));
        // the phone page: the add-ons it saves are loaded on the TV (its IPTV fields are left as they are)
        SetupServer server = new SetupServer(a, a.cat.source, s -> {
            a.ui.post(() -> {
                refresh();
                showAvailable(null);
                Toast.makeText(a, "Add-ons mis à jour depuis le téléphone", Toast.LENGTH_SHORT).show();
            });
        });
        server.start();
        d.setOnDismissListener(x -> server.stop());
        d.setContentView(box);
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        d.show();
        close.requestFocus();
    }

    private View qrPanel(String title, String text, String link) {
        LinearLayout p = new LinearLayout(a);
        p.setOrientation(LinearLayout.VERTICAL);
        android.widget.ImageView q = new android.widget.ImageView(a);
        q.setImageBitmap(Ui.qr(link, a.dp(190)));
        p.addView(q, new LinearLayout.LayoutParams(a.dp(190), a.dp(190)));
        TextView h = Ui.text(a, 14, Color.WHITE, true);
        h.setText(title);
        p.addView(h, Ui.margins(a.dp(230), -2, 0, a.dp(10), 0, 0));
        TextView d = Ui.text(a, 12, Ui.DIM, false);
        d.setText(text);
        d.setLineSpacing(a.dp(2), 1f);
        p.addView(d, Ui.margins(a.dp(230), -2, 0, a.dp(4), 0, 0));
        TextView l = Ui.text(a, 11, Ui.FAINT, false);
        l.setText(link.replaceFirst("^https?://", ""));
        l.setMaxLines(2);
        l.setEllipsize(android.text.TextUtils.TruncateAt.END);
        p.addView(l, Ui.margins(a.dp(230), -2, 0, a.dp(4), 0, 0));
        return p;
    }

    /** on the list, or the button: the link field takes the highlight only when moved to */
    void focus() {
        java.util.ArrayList<View> l = list.getFocusables(View.FOCUS_DOWN);
        (l.isEmpty() ? addButton : l.get(0)).requestFocus();
    }

    private void set(List<String> urls) {
        Addons.get(a).setUrls(urls);
        // the list is shown again once their manifests are read (Catalog's listeners)
        a.cat.loadAddons(true);
        refresh();
        if (avail != null && directory != null) showAvailable(null);
        Toast.makeText(a, "Add-ons mis à jour — chargement…", Toast.LENGTH_SHORT).show();
    }

    /** the add-ons, in order; the highlight stays where it was */
    void refresh() {
        View f = list.findFocus();
        Object keep = f == null ? null : f.getTag();
        if (f != null) {
            // held by the list meanwhile, or Android would hand it to the tabs above
            list.setFocusable(true);
            list.requestFocus();
        }
        list.removeAllViews();
        Addons ad = Addons.get(a);
        List<String> urls = ad.urls();
        int kept = 0;
        for (String u : urls) {
            Addons.Addon x = null;
            for (Addons.Addon y : ad.list) if (y.url.equals(u)) x = y;
            if (!keeps(u, x)) continue;
            kept++;
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(a.dp(14), a.dp(10), a.dp(10), a.dp(10));
            row.setBackground(Ui.rounded(0xFF1A1A1A, a.dp(10)));

            LinearLayout texts = new LinearLayout(a);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView name = Ui.line(a, 15, Color.WHITE, true);
            // the host only: a link may carry a personal configuration
            String host = u.replaceFirst("^https?://", "").replaceFirst("/.*", "");
            name.setText(x != null && !x.name.isEmpty() ? x.name : host);
            texts.addView(name);
            String desc = x == null || x.manifest == null ? "Chargement…" : x.manifest.optString("description", "").replace('\n', ' ').trim();
            TextView d = Ui.text(a, 12, Ui.DIM, false);
            d.setMaxLines(2);
            d.setEllipsize(android.text.TextUtils.TruncateAt.END);
            d.setText(desc);
            d.setVisibility(desc.isEmpty() ? View.GONE : View.VISIBLE);
            texts.addView(d, Ui.margins(-1, -2, 0, a.dp(3), 0, 0));
            TextView brings = Ui.line(a, 11, Ui.FAINT, false);
            brings.setText(host + (x == null ? "" : "  ·  " + bringsText(x)));
            texts.addView(brings, Ui.margins(-1, -2, 0, a.dp(4), 0, 0));
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
            boolean on = ad.enabled(u);
            // switched off: greyed out, and its rows leave the pages
            texts.setAlpha(on ? 1f : 0.45f);

            TextView onOff = Ui.toggle(a, on, name.getText().toString(), v -> {
                ad.setEnabled(u, !on);
                a.cat.loadAddons(false);
                refresh();
            });
            onOff.setTag("enable:" + u);
            row.addView(onOff, Ui.margins(-2, -2, a.dp(12), 0, 0, 0));

            TextView remove = Ui.icon(a, R.drawable.ic_delete, "Retirer", v -> {
                List<String> l = ad.urls();
                l.remove(u);
                set(l);
            });
            remove.setTag("remove:" + u);
            row.addView(remove, Ui.margins(-2, -2, a.dp(8), 0, 0, 0));
            list.addView(row, Ui.margins(-1, -2, 0, 0, 0, a.dp(8)));
        }
        installedHeader.setText("Installés  ·  " + (kept == urls.size() ? String.valueOf(urls.size()) : kept + " sur " + urls.size()));
        if (urls.isEmpty()) {
            TextView none = Ui.text(a, 13, Ui.DIM, false);
            none.setText("Aucun add-on : installez-en un ci-dessous, ou ajoutez-le par son lien.");
            list.addView(none);
        }
        View back = keep == null ? null : list.findViewWithTag(keep);
        if (back != null) back.requestFocus();
        else if (list.isFocused()) filter.requestFocus();
        list.setFocusable(false);
    }

    /** what an add-on brings, from its manifest's resources */
    private static String bringsText(Addons.Addon x) {
        List<String> b = brings(x);
        return b.isEmpty() ? "—" : String.join(", ", b);
    }

    private static List<String> brings(Addons.Addon x) {
        List<String> out = new ArrayList<>();
        JSONArray res = x.manifest == null ? null : x.manifest.optJSONArray("resources");
        for (int i = 0; res != null && i < res.length(); i++) {
            Object r = res.opt(i);
            String n = r instanceof JSONObject ? ((JSONObject) r).optString("name") : String.valueOf(r);
            String fr = n.equals("catalog") ? "catalogues" : n.equals("meta") ? "fiches" : n.equals("stream") ? "liens"
                    : n.equals("subtitles") ? "sous-titres" : null;
            if (fr != null && !out.contains(fr)) out.add(fr);
        }
        return out;
    }
}
