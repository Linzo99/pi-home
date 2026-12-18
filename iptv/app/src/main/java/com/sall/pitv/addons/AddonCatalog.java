package com.sall.pitv.addons;

import com.sall.pitv.net.Net;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The add-ons one can install without hunting for their link: Stremio's own collection, then
 * the community's directory (stremio-addons.net), merged and kept on disk for a day. Adult ones
 * are left out.
 */
public final class AddonCatalog {
    private static final String[] SOURCES = {
            "https://api.strem.io/addonscollection.json",
            "https://stremio-addons.net/api/addon_catalog/all/stremio-addons.net.json",
    };
    private static final long MAX_AGE = 24L * 3600 * 1000;

    /** an add-on of the directories */
    public static final class Entry {
        public final String url, id, name, description, logo;
        /** catalogues, fiches, liens, sous-titres */
        public final List<String> brings;
        /** it has a settings page; [needsSetup]: it won't work without it */
        public final boolean configurable, needsSetup;
        /** in Stremio's own collection */
        public final boolean official;
        final String folded;

        Entry(String url, JSONObject m, boolean official) {
            this.url = url;
            this.official = official;
            id = m.optString("id");
            name = m.optString("name", url).trim();
            description = m.optString("description", "").replace('\n', ' ').trim();
            String l = m.optString("logo", "");
            logo = l.startsWith("http") ? l : null;
            brings = brings(m);
            JSONObject h = m.optJSONObject("behaviorHints");
            needsSetup = h != null && h.optBoolean("configurationRequired");
            configurable = needsSetup || h != null && h.optBoolean("configurable");
            folded = (name + " " + description).toLowerCase(Locale.ROOT);
        }

        /** where its settings are: Stremio's convention, next to the manifest */
        public String configureUrl() {
            return url.replaceFirst("/manifest\\.json.*$", "") + "/configure";
        }

        public String host() {
            return url.replaceFirst("^https?://", "").replaceFirst("/.*", "");
        }

        public boolean matches(String words, String kind) {
            if (kind != null && !brings.contains(kind)) return false;
            if (words == null || words.isEmpty()) return true;
            for (String w : words.toLowerCase(Locale.ROOT).split("\\s+")) if (!folded.contains(w)) return false;
            return true;
        }
    }

    private static List<Entry> loaded;

    /** the directories' add-ons: from disk when fresh (or [force] from the network); blocking */
    public static synchronized List<Entry> get(Context c, boolean force) {
        if (loaded != null && !force) return loaded;
        File dir = new File(c.getFilesDir(), "addons");
        dir.mkdirs();
        Map<String, Entry> out = new LinkedHashMap<>();
        for (int k = 0; k < SOURCES.length; k++) {
            File f = new File(dir, "directory-" + k + ".json");
            String text = null;
            boolean fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < MAX_AGE;
            try {
                if (fresh && !force) text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                else {
                    text = Net.text(SOURCES[k]);
                    Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception e) {
                Log.w("PiTV", "add-on directory " + SOURCES[k], e);
                // offline: yesterday's list rather than none
                try {
                    if (f.exists()) text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                } catch (Exception ignored) {
                }
            }
            if (text != null) parse(text, k == 0, out);
        }
        loaded = new ArrayList<>(out.values());
        return loaded;
    }

    private static void parse(String text, boolean official, Map<String, Entry> out) {
        try {
            String t = text.trim();
            JSONArray a = t.startsWith("[") ? new JSONArray(t) : new JSONObject(t).optJSONArray("addons");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                JSONObject m = o == null ? null : o.optJSONObject("manifest");
                String url = o == null ? "" : o.optString("transportUrl", "");
                if (m == null || !url.startsWith("http")) continue;
                JSONObject h = m.optJSONObject("behaviorHints");
                if (h != null && h.optBoolean("adult")) continue;
                if (!out.containsKey(url)) out.put(url, new Entry(url, m, official));
            }
        } catch (Exception e) {
            Log.w("PiTV", "add-on directory", e);
        }
    }

    /** what an add-on brings, from its manifest's resources */
    static List<String> brings(JSONObject m) {
        List<String> out = new ArrayList<>();
        JSONArray res = m == null ? null : m.optJSONArray("resources");
        for (int i = 0; res != null && i < res.length(); i++) {
            Object r = res.opt(i);
            String n = r instanceof JSONObject ? ((JSONObject) r).optString("name") : String.valueOf(r);
            String fr = n.equals("catalog") ? "catalogues" : n.equals("meta") ? "fiches" : n.equals("stream") ? "liens"
                    : n.equals("subtitles") ? "sous-titres" : null;
            if (fr != null && !out.contains(fr)) out.add(fr);
        }
        return out;
    }

    private AddonCatalog() {
    }
}
