package com.sall.pitv.ui;

import com.sall.pitv.data.Library;
import com.sall.pitv.net.SetupServer;

import android.graphics.Color;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Paramètres' small sections: Confidentialité and À propos. */
final class GeneralPages {
    /** a section's page: a title, a line under it, then its content */
    private static LinearLayout page(MainActivity a, String title, String intro, ScrollView[] out) {
        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(a.dp(40), a.dp(28), a.dp(40), a.dp(40));
        sv.addView(col);
        TextView h = Ui.text(a, 22, Color.WHITE, true);
        h.setText(title);
        col.addView(h);
        TextView i = Ui.text(a, 13, Ui.DIM, false);
        i.setLineSpacing(a.dp(3), 1f);
        i.setText(intro);
        col.addView(i, Ui.margins(-1, -2, 0, a.dp(8), 0, a.dp(20)));
        out[0] = sv;
        return col;
    }

    /** private mode, and forgetting what was watched */
    static View privacy(MainActivity a) {
        ScrollView[] sv = new ScrollView[1];
        LinearLayout col = page(a, "Confidentialité",
                "En mode privé, rien de ce que vous regardez n'est retenu : ni « Continuer à regarder », ni les chaînes récentes, ni la dernière source.", sv);
        LinearLayout buttons = new LinearLayout(a);
        TextView[] incog = new TextView[1];
        incog[0] = Ui.button(a, 0, incognitoLabel(), v -> {
            Library.setIncognito(a, !Library.incognito);
            incog[0].setText(incognitoLabel());
            a.updateBadges();
            Toast.makeText(a, Library.incognito ? "Mode privé activé" : "Mode privé désactivé", Toast.LENGTH_SHORT).show();
        });
        incog[0].setTag("first");
        buttons.addView(incog[0]);
        TextView[] clear = new TextView[1];
        Runnable reset = () -> clear[0].setText("Effacer l'historique");
        clear[0] = Ui.button(a, 0, "Effacer l'historique", v -> {
            // asked twice: it can't be undone
            if (!"confirm".equals(clear[0].getTag())) {
                clear[0].setTag("confirm");
                clear[0].setText("Appuyez encore pour effacer");
                clear[0].postDelayed(() -> {
                    clear[0].setTag(null);
                    reset.run();
                }, 4000);
                return;
            }
            clear[0].setTag(null);
            reset.run();
            Library.clearHistory(a);
            Toast.makeText(a, "Historique effacé (Ma liste est conservée)", Toast.LENGTH_LONG).show();
        });
        buttons.addView(clear[0], Ui.margins(-2, -2, a.dp(10), 0, 0, 0));
        col.addView(buttons);
        TextView note = Ui.text(a, 12, Ui.FAINT, false);
        note.setText("Effacer l'historique vide « Continuer à regarder » et les chaînes récentes ; Ma liste est conservée.");
        col.addView(note, Ui.margins(-1, -2, 0, a.dp(12), 0, 0));
        return sv[0];
    }

    static String incognitoLabel() {
        return Library.incognito ? "✓ Mode privé" : "Mode privé";
    }

    /** the app's version, and where the phone finds the TV */
    static View about(MainActivity a) {
        ScrollView[] sv = new ScrollView[1];
        LinearLayout col = page(a, "À propos", "Pi TV : chaînes IPTV, films et séries des add-ons Stremio, plugins Nuvio et mangas.", sv);
        String version = "";
        try {
            version = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        String ip = SetupServer.lanAddress(a);
        String[][] lines = {
                {"Version", version},
                {"Adresse de la télé", ip == null ? "pas de réseau" : ip},
                {"Page du téléphone", ip == null ? "—" : "http://" + ip + ":" + SetupServer.PORT + "  (ouverte dans Paramètres › IPTV)"},
        };
        for (String[] l : lines) {
            LinearLayout row = new LinearLayout(a);
            TextView k = Ui.line(a, 14, Ui.DIM, false);
            k.setText(l[0]);
            row.addView(k, new LinearLayout.LayoutParams(a.dp(220), -2));
            TextView v = Ui.line(a, 14, Color.WHITE, true);
            v.setText(l[1]);
            row.addView(v);
            col.addView(row, Ui.margins(-1, -2, 0, 0, 0, a.dp(12)));
        }
        return sv[0];
    }

    private GeneralPages() {
    }
}
