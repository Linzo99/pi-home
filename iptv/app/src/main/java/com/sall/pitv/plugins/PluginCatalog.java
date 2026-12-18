package com.sall.pitv.plugins;

import com.sall.pitv.net.Net;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * The Nuvio plugin repositories one can add without hunting for their link. Nuvio has no
 * directory: the app ships a list (assets/plugin-repos.json, those found on GitHub with a working
 * manifest), and Actualiser searches GitHub again for new ones, keeping those whose manifest lists
 * scrapers.
 */
public final class PluginCatalog {
    public static final class Entry {
        public final String url, repo, name;
        public final int stars, scrapers;
        public final List<String> langs;
        final String folded;

        Entry(JSONObject o) {
            url = o.optString("url");
            repo = o.optString("repo");
            name = o.optString("name", repo);
            stars = o.optInt("stars");
            scrapers = o.optInt("scrapers");
            langs = new ArrayList<>();
            JSONArray l = o.optJSONArray("langs");
            for (int i = 0; l != null && i < l.length(); i++) langs.add(l.optString(i).toLowerCase(Locale.ROOT));
            folded = (name + " " + repo + " " + String.join(" ", langs)).toLowerCase(Locale.ROOT);
        }

        JSONObject json() throws Exception {
            return new JSONObject().put("url", url).put("repo", repo).put("name", name).put("stars", stars)
                    .put("scrapers", scrapers).put("langs", new JSONArray(langs));
        }

        public boolean matches(String words) {
            if (words == null || words.isEmpty()) return true;
            for (String w : words.toLowerCase(Locale.ROOT).split("\\s+")) if (!folded.contains(w)) return false;
            return true;
        }
    }

    /** "owner/name" of a GitHub raw link, to know a repository already added under another branch path */
    public static String repoOf(String url) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("raw\\.githubusercontent\\.com/([^/]+/[^/]+)/").matcher(url);
        return m.find() ? m.group(1).toLowerCase(Locale.ROOT) : url;
    }

    private static List<Entry> loaded;

    /** the list: shipped, plus what the last Actualiser found; [refresh] searches GitHub (blocking) */
    public static synchronized List<Entry> get(Context c, boolean refresh) {
        if (loaded != null && !refresh) return loaded;
        Map<String, Entry> all = new LinkedHashMap<>();
        try (InputStream in = c.getAssets().open("plugin-repos.json")) {
            read(new String(in.readAllBytes(), StandardCharsets.UTF_8), all);
        } catch (Exception e) {
            Log.w("PiTV", "plugin-repos.json", e);
        }
        File cache = new File(c.getFilesDir(), "plugin-directory.json");
        try {
            if (cache.exists()) read(new String(Files.readAllBytes(cache.toPath()), StandardCharsets.UTF_8), all);
        } catch (Exception ignored) {
        }
        if (refresh) {
            try {
                for (Entry e : search(all)) all.put(repoOf(e.url), e);
                JSONArray a = new JSONArray();
                for (Entry e : all.values()) a.put(e.json());
                Files.write(cache.toPath(), a.toString().getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                Log.w("PiTV", "plugin directory", e);
            }
        }
        List<Entry> l = new ArrayList<>(all.values());
        l.sort((x, y) -> Integer.compare(y.stars, x.stars));
        loaded = l;
        return l;
    }

    private static void read(String text, Map<String, Entry> into) throws Exception {
        JSONArray a = new JSONArray(text);
        for (int i = 0; i < a.length(); i++) {
            Entry e = new Entry(a.getJSONObject(i));
            if (!e.url.isEmpty()) into.put(repoOf(e.url), e);
        }
    }

    /** GitHub's repositories about Nuvio providers, not known yet, whose manifest lists scrapers */
    private static List<Entry> search(Map<String, Entry> known) throws Exception {
        List<JSONObject> repos = new ArrayList<>();
        for (String q : new String[] {"nuvio providers in:name,description", "nuvio in:name plugins OR scrapers OR providers"}) {
            String url = "https://api.github.com/search/repositories?sort=stars&per_page=60&q=" + java.net.URLEncoder.encode(q, "UTF-8");
            JSONArray items = new JSONObject(Net.text(url)).optJSONArray("items");
            for (int i = 0; items != null && i < items.length(); i++) repos.add(items.getJSONObject(i));
        }
        ExecutorService pool = Executors.newFixedThreadPool(6);
        List<Future<Entry>> asks = new ArrayList<>();
        java.util.Set<String> asked = new java.util.HashSet<>();
        for (JSONObject r : repos) {
            String full = r.optString("full_name");
            if (full.isEmpty() || known.containsKey(full.toLowerCase(Locale.ROOT)) || !asked.add(full)) continue;
            String manifest = "https://raw.githubusercontent.com/" + full + "/" + r.optString("default_branch", "main") + "/manifest.json";
            int stars = r.optInt("stargazers_count");
            asks.add(pool.submit(() -> {
                try {
                    JSONObject m = new JSONObject(Net.text(manifest));
                    JSONArray sc = m.optJSONArray("scrapers");
                    if (sc == null || sc.length() == 0) return null;
                    JSONArray langs = new JSONArray();
                    java.util.Set<String> seen = new java.util.TreeSet<>();
                    for (int i = 0; i < sc.length(); i++) {
                        JSONArray l = sc.getJSONObject(i).optJSONArray("contentLanguage");
                        for (int k = 0; l != null && k < l.length(); k++) seen.add(l.optString(k).toLowerCase(Locale.ROOT));
                    }
                    for (String s : seen) langs.put(s);
                    return new Entry(new JSONObject().put("url", manifest).put("repo", full).put("name", m.optString("name", full))
                            .put("stars", stars).put("scrapers", sc.length()).put("langs", langs));
                } catch (Exception e) {
                    return null;
                }
            }));
        }
        List<Entry> out = new ArrayList<>();
        for (Future<Entry> f : asks) {
            try {
                Entry e = f.get();
                if (e != null) out.add(e);
            } catch (Exception ignored) {
            }
        }
        pool.shutdown();
        return out;
    }

    private PluginCatalog() {
    }
}
