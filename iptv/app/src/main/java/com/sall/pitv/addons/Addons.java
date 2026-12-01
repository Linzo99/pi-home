package com.sall.pitv.addons;

import com.sall.pitv.R;
import com.sall.pitv.ui.*;
import com.sall.pitv.player.*;
import com.sall.pitv.iptv.*;
import com.sall.pitv.plugins.*;
import com.sall.pitv.data.*;
import com.sall.pitv.net.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Stremio add-ons: films, series and anime from their catalogues, and the streams and subtitles
 * add-ons offer for a title. The add-ons are the user's choice; the defaults only describe titles
 * (Cinemeta, Kitsu) and bring subtitles (OpenSubtitles), they play nothing.
 *
 * The protocol is plain JSON over HTTP: {base}/manifest.json, then
 * {base}/{catalog|meta|stream|subtitles}/{type}/{id}[/{extra}].json.
 */
public final class Addons {
    static final String[] DEFAULTS = {
            "https://v3-cinemeta.strem.io/manifest.json",
            "https://anime-kitsu.strem.fun/manifest.json",
            "https://opensubtitles-v3.strem.io/manifest.json"};
    private static final long MAX_AGE = 6 * 3600_000L;
    /** catalogues shown per add-on and kind, so a big add-on doesn't fill every page */
    private static final int MAX_CATALOGS = 6;

    public static final class Addon {
        public final String url, base;
        public String name = "";
        public JSONObject manifest;

        Addon(String url) {
            this.url = url;
            base = url.replaceFirst("/manifest\\.json.*$", "");
        }

        /** switched to 18+ on the add-ons page */
        boolean marked;

        /** an adult add-on: its manifest says so, or it was switched to 18+ */
        boolean adult() {
            JSONObject h = manifest == null ? null : manifest.optJSONObject("behaviorHints");
            return marked || h != null && h.optBoolean("adult");
        }

        /** whether it answers [resource] for this type and id */
        boolean serves(String resource, String type, String id) {
            if (manifest == null) return false;
            JSONArray res = manifest.optJSONArray("resources");
            for (int i = 0; res != null && i < res.length(); i++) {
                Object r = res.opt(i);
                JSONArray types = manifest.optJSONArray("types"), prefixes = manifest.optJSONArray("idPrefixes");
                if (r instanceof JSONObject) {
                    JSONObject o = (JSONObject) r;
                    if (!resource.equals(o.optString("name"))) continue;
                    if (o.has("types")) types = o.optJSONArray("types");
                    if (o.has("idPrefixes")) prefixes = o.optJSONArray("idPrefixes");
                } else if (!resource.equals(r)) continue;
                if (type != null && !has(types, type)) continue;
                if (id != null && prefixes != null && prefixes.length() > 0 && !startsWithAny(id, prefixes)) continue;
                return true;
            }
            return false;
        }
    }

    /** a row of titles from one of an add-on's catalogues */
    public static final class Row {
        public final String name;
        final int kind;
        public final List<Model.Item> items;
        /** from an adult add-on: on the Adulte page only, once the code is typed */
        public boolean adult;
        /** a search's results: the words, asked again with each next page */
        public String search;
        /** where the catalogue's next titles are asked for (null when it can't be paged) */
        public String pages, genre, type;

        Row(String name, int kind, List<Model.Item> items) {
            this.name = name;
            this.kind = kind;
            this.items = items;
        }
    }

    /** a catalogue's titles after the first [skip], for its full page; empty at its end */
    public List<Model.Item> more(Row r, int skip) throws Exception {
        List<Model.Item> out = new ArrayList<>();
        if (r.pages == null) return out;
        String url = r.pages + "/" + (r.genre == null || r.genre.isEmpty() ? "" : "genre=" + enc(r.genre) + "&")
                + (r.search == null ? "" : "search=" + enc(r.search) + "&") + "skip=" + skip + ".json";
        JSONArray metas = new JSONObject(cached(url, false)).optJSONArray("metas");
        for (int k = 0; metas != null && k < metas.length(); k++) {
            Model.Item it = item(metas.optJSONObject(k), r.type);
            if (it == null) continue;
            it.adult = r.adult;
            out.add(it);
            byKey.putIfAbsent(it.key(), it);
        }
        return out;
    }

    /** where a catalogue that takes "skip" is paged from */
    private static String pages(Addon a, String type, JSONObject c) {
        boolean skip = has(c.optJSONArray("extraSupported"), "skip");
        JSONArray extra = c.optJSONArray("extra");
        for (int i = 0; extra != null && i < extra.length(); i++) {
            JSONObject e = extra.optJSONObject(i);
            if (e != null && "skip".equals(e.optString("name"))) skip = true;
        }
        return skip ? a.base + "/catalog/" + type + "/" + enc(c.optString("id")) : null;
    }

    public static final class Stream {
        public String addon, name, title, url, bingeGroup;
        /** a plugin's stream often needs a Referer or a User-Agent */
        public java.util.Map<String, String> headers;

        /** 0 unknown, 1 = 360p … 5 = 4K */
        public int quality() {
            return Plugins.quality(name + " " + title);
        }

        /** the language its name or description shows: VF, VOSTFR, MULTI, VO…; "" when it doesn't say */
        public String language() {
            return Plugins.language(name + " " + title);
        }

        /** the source as remembered for a title: the add-on or script, and its kind of stream */
        public String source() {
            return addon + "|" + (bingeGroup != null && !bingeGroup.isEmpty() ? bingeGroup : "q" + quality());
        }

        public String label() {
            String t = title == null ? "" : title.replace('\n', ' ').trim();
            String n = name == null ? "" : name.replace('\n', ' ').trim();
            return addon + (n.isEmpty() || n.equals(addon) ? "" : " · " + n) + (t.isEmpty() ? "" : "\n" + t);
        }
    }

    private static Addons instance;
    private final Context app;
    private final File dir;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    public final List<Addon> list = new ArrayList<>();
    /** what the catalogues showed, for films, series and anime */
    public volatile List<Row> movies = new ArrayList<>(), series = new ArrayList<>(), anime = new ArrayList<>();
    /** every title seen, by key: a series' poster for its episodes in "continue watching" */
    public final Map<String, Model.Item> byKey = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, JSONObject> metas = new LinkedHashMap<String, JSONObject>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, JSONObject> e) {
            return size() > 40;
        }
    };

    public static synchronized Addons get(Context c) {
        if (instance == null) instance = new Addons(c.getApplicationContext());
        return instance;
    }

    private Addons(Context c) {
        app = c;
        dir = new File(c.getFilesDir(), "addons");
        dir.mkdirs();
        java.util.Set<String> m = marked();
        for (String u : urls()) {
            Addon a = new Addon(u);
            a.marked = m.contains(u);
            list.add(a);
        }
    }

    private SharedPreferences prefs() {
        return app.getSharedPreferences("addons", Context.MODE_PRIVATE);
    }

    public List<String> urls() {
        List<String> out = new ArrayList<>();
        String saved = prefs().getString("urls", null);
        if (saved == null) return new ArrayList<>(List.of(DEFAULTS));
        try {
            JSONArray a = new JSONArray(saved);
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) {
        }
        return out;
    }

    /** replaces the add-ons; links may be stremio:// and need not end in manifest.json */
    public void setUrls(List<String> urls) {
        JSONArray a = new JSONArray();
        List<String> seen = new ArrayList<>();
        for (String u : urls) {
            u = normalize(u);
            if (u != null && !seen.contains(u)) {
                seen.add(u);
                a.put(u);
            }
        }
        prefs().edit().putString("urls", a.toString()).apply();
        synchronized (list) {
            list.clear();
            java.util.Set<String> m = marked();
            for (String u : seen) {
                Addon x = new Addon(u);
                x.marked = m.contains(u);
                list.add(x);
            }
        }
    }

    /** an add-on switched off stays listed, but brings nothing until switched back on */
    public boolean enabled(String url) {
        return !off().contains(url);
    }

    public void setEnabled(String url, boolean on) {
        java.util.Set<String> o = off();
        if (on) o.remove(url);
        else o.add(url);
        prefs().edit().putString("off", new JSONArray(o).toString()).apply();
    }

    /** a collection's source answered by Pi TV itself, not an add-on */
    public static final String PITV = "pitv", RECOMMENDED = "recommended";

    /**
     * "For you": for the last few titles of this kind watched (then saved in Ma liste), the add-on
     * catalogue that gives the titles like a given one (AIOMetadata's More Like This), their
     * answers taken in turn, the ones already watched and the adult ones left out
     */
    private Row recommended(String type) {
        Row row = new Row("Pour vous", kind(type), new ArrayList<>());
        row.type = type;
        Addon similar = null;
        synchronized (list) {
            for (Addon a : list) {
                JSONArray cats = a.manifest == null || !enabled(a.url) ? null : a.manifest.optJSONArray("catalogs");
                for (int i = 0; cats != null && i < cats.length(); i++) {
                    JSONObject c = cats.optJSONObject(i);
                    if (c != null && type.equals(c.optString("type")) && "aiom.similar".equals(c.optString("id"))) similar = a;
                }
            }
        }
        if (similar == null) return row;
        // the seeds: the series of the episodes watched, the films; the latest first
        Library lib = Library.get(app);
        java.util.LinkedHashSet<String> seeds = new java.util.LinkedHashSet<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Library.Progress p : lib.history()) {
            Model.Item i = p.item;
            if (i.adult || i.sid == null || !type.equals(i.stype)) continue;
            String id = i.sid.split(":")[0].startsWith("tt") ? i.sid.split(":")[0] : i.sid.replaceFirst(":\\d+:\\d+$", "");
            seen.add(id);
            if (seeds.size() < 6) seeds.add(id);
        }
        for (Model.Item i : lib.favs(kind(type))) {
            if (i.adult || i.sid == null) continue;
            seen.add(i.sid);
            if (seeds.size() < 6) seeds.add(i.sid);
        }
        if (seeds.isEmpty()) return row;
        Addon a = similar;
        List<Future<List<Model.Item>>> asks = new ArrayList<>();
        for (String id : seeds) asks.add(searchPool.submit(() -> {
            List<Model.Item> l = new ArrayList<>();
            JSONArray metas = new JSONObject(cached(a.base + "/catalog/" + type + "/aiom.similar/similar=" + enc(id) + ".json", false)).optJSONArray("metas");
            for (int k = 0; metas != null && k < metas.length(); k++) {
                Model.Item it = item(metas.optJSONObject(k), type);
                if (it != null) l.add(it);
            }
            return l;
        }));
        List<List<Model.Item>> lists = new ArrayList<>();
        for (Future<List<Model.Item>> f : asks) {
            try {
                lists.add(f.get(20, TimeUnit.SECONDS));
            } catch (Exception e) {
                Log.w("PiTV", "recommended: " + e);
            }
        }
        // one from each in turn: the latest watched leads, none takes the whole row
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (int k = 0; row.items.size() < 60; k++) {
            boolean any = false;
            for (List<Model.Item> l : lists) {
                if (k >= l.size()) continue;
                any = true;
                Model.Item it = l.get(k);
                if (seen.contains(it.sid) || !keys.add(it.key())) continue;
                row.items.add(it);
                byKey.putIfAbsent(it.key(), it);
            }
            if (!any) break;
        }
        return row;
    }

    /** an add-on switched to 18+ by hand (one whose manifest doesn't say it is) */
    public void setMarked(String url, boolean on) {
        java.util.Set<String> m = marked();
        if (on) m.add(url);
        else m.remove(url);
        prefs().edit().putString("adult", new JSONArray(m).toString()).apply();
        synchronized (list) {
            for (Addon a : list) if (a.url.equals(url)) a.marked = on;
        }
    }

    public java.util.Set<String> marked() {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        try {
            JSONArray a = new JSONArray(prefs().getString("adult", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) {
        }
        return out;
    }

    private java.util.Set<String> off() {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        try {
            JSONArray a = new JSONArray(prefs().getString("off", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) {
        }
        return out;
    }

    public static String normalize(String u) {
        u = u.trim();
        if (u.isEmpty()) return null;
        if (Builtin.is(u)) return u.contains("/manifest.json") ? u : u.replaceFirst("/+$", "") + "/manifest.json";
        if (u.startsWith("stremio://")) u = "https://" + u.substring(10);
        if (!u.startsWith("http")) u = "https://" + u;
        if (!u.contains("/manifest.json")) u = u.replaceFirst("/+$", "") + "/manifest.json";
        return u;
    }

    /** the add-ons switched on: what search, pages, links and subtitles ask */
    private List<Addon> addons() {
        java.util.Set<String> o = off();
        List<Addon> out = new ArrayList<>();
        synchronized (list) {
            for (Addon a : list) if (!o.contains(a.url) && (Adult.unlocked || !a.adult())) out.add(a);
        }
        return out;
    }

    // ---------------------------------------------------------------- catalogues

    /** reads the manifests and catalogues: from disk when fresh, else from the add-ons */
    public void load(boolean force) {
        List<Row> mv = new ArrayList<>(), sr = new ArrayList<>(), an = new ArrayList<>();
        List<Future<?>> jobs = new ArrayList<>();
        java.util.Set<String> o = off();
        List<Addon> all;
        synchronized (list) {
            all = new ArrayList<>(list);
        }
        for (Addon a : all) {
            try {
                a.manifest = new JSONObject(cached(a.url, force));
                // "AIOMetadata | ElfHosted": the add-on, not its host
                a.name = a.manifest.optString("name", a.base).split("\\s+\\|\\s+")[0].trim();
            } catch (Exception e) {
                Log.w("PiTV", "addon " + a.url, e);
                continue;
            }
            if (o.contains(a.url)) continue;
            JSONArray cats = a.manifest.optJSONArray("catalogs");
            Map<String, Integer> perKind = new HashMap<>();
            for (int i = 0; cats != null && i < cats.length(); i++) {
                JSONObject c = cats.optJSONObject(i);
                if (c == null || needsInput(c)) continue;
                String type = c.optString("type");
                int kind = kind(type);
                String bucket = "anime".equals(type) ? "anime" : type;
                if (kind < 0 || perKind.merge(bucket, 1, Integer::sum) > MAX_CATALOGS) continue;
                String url = a.base + "/catalog/" + type + "/" + enc(c.optString("id")) + ".json";
                String name = rowName(a, c.optString("name", c.optString("id")));
                List<Row> into = "anime".equals(type) ? an : kind == Model.MOVIE ? mv : sr;
                Row row = new Row(name, kind, new ArrayList<>());
                row.pages = pages(a, type, c);
                row.type = type;
                row.adult = a.adult();
                into.add(row);
                jobs.add(pool.submit(() -> {
                    try {
                        JSONArray metas = new JSONObject(cached(url, force)).optJSONArray("metas");
                        for (int k = 0; metas != null && k < metas.length(); k++) {
                            Model.Item it = item(metas.optJSONObject(k), type);
                            if (it == null) continue;
                            it.adult = row.adult;
                            row.items.add(it);
                        }
                    } catch (Exception e) {
                        Log.w("PiTV", "catalog " + url, e);
                    }
                }));
            }
        }
        for (Future<?> f : jobs) {
            try {
                f.get(30, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
        }
        mv.removeIf(r -> r.items.isEmpty());
        sr.removeIf(r -> r.items.isEmpty());
        an.removeIf(r -> r.items.isEmpty());
        for (List<Row> l : List.of(mv, sr, an)) for (Row r : l) for (Model.Item i : r.items) byKey.put(i.key(), i);
        movies = mv;
        series = sr;
        anime = an;
    }

    /**
     * a catalogue that can't be listed without typing something (a search, ids). A required
     * filter with choices, like a genre, is fine: add-ons such as AIOMetadata mark it required
     * only to keep the catalogue off Stremio's home screen, and answer with their default.
     */
    private static boolean needsInput(JSONObject c) {
        JSONArray extra = c.optJSONArray("extra");
        java.util.Set<String> withChoices = new java.util.HashSet<>();
        for (int i = 0; extra != null && i < extra.length(); i++) {
            JSONObject e = extra.optJSONObject(i);
            if (e == null) continue;
            JSONArray opts = e.optJSONArray("options");
            if (opts != null && opts.length() > 0) withChoices.add(e.optString("name"));
            else if (e.optBoolean("isRequired")) return true;
        }
        JSONArray req = c.optJSONArray("extraRequired");
        for (int i = 0; req != null && i < req.length(); i++) if (!withChoices.contains(req.optString(i))) return true;
        return false;
    }

    private static final Map<String, String> NAMES = Map.ofEntries(
            Map.entry("popular", "Populaires"), Map.entry("new", "Nouveautés"), Map.entry("featured", "À la une"),
            Map.entry("trending", "Tendances"), Map.entry("top airing", "En cours de diffusion"),
            Map.entry("airing now", "En cours de diffusion"), Map.entry("upcoming season", "La saison prochaine"),
            Map.entry("most popular", "Les plus populaires"), Map.entry("most favorites", "Les préférés"),
            Map.entry("highest rated", "Les mieux notés"), Map.entry("top rated", "Les mieux notés"),
            Map.entry("top anime", "Les meilleurs animes"), Map.entry("top series", "Les meilleures séries"),
            Map.entry("top movies", "Les meilleurs films"), Map.entry("recommendations", "Recommandations"));

    private static String rowName(Addon a, String name) {
        return catalogName(name) + "  ·  " + a.name;
    }

    private static String catalogName(String name) {
        // no emoji or "Kitsu" before the name
        String n = name.replaceFirst("^[^\\p{L}\\p{N}]+", "").replaceFirst("(?i)^kitsu\\s+", "").trim();
        String fr = NAMES.get(n.toLowerCase(Locale.ROOT));
        return fr != null ? fr : n;
    }

    private static int kind(String type) {
        switch (type) {
            case "movie":
                return Model.MOVIE;
            case "series":
            case "anime":
            case "tv":
                return Model.SERIES;
            default:
                return -1;
        }
    }

    /** a title from a catalogue or a search */
    private static Model.Item item(JSONObject m, String catalogType) {
        if (m == null || m.optString("id").isEmpty()) return null;
        String type = m.optString("type", catalogType);
        int kind = kind(type);
        if (kind < 0) kind = kind(catalogType);
        if (kind < 0) return null;
        Model.Item i = new Model.Item();
        i.kind = kind;
        i.sid = m.optString("id");
        i.id = i.sid;
        i.stype = type;
        i.name = m.optString("name");
        i.image = m.optString("poster", null);
        i.backdrop = m.optString("background", null);
        i.plot = m.optString("description", null);
        i.year = m.optString("releaseInfo", m.optString("year", null));
        i.rating = m.optString("imdbRating", null);
        i.genre = join(m.optJSONArray("genres"), 3);
        return i;
    }

    /** told each add-on's matches as they come, then once all have answered (on a background thread) */
    public interface Searching {
        /** [paged]: the row to ask for more of, when one catalogue answered and it takes "skip" */
        void found(Addon a, int kind, List<Model.Item> items, Row paged);

        void done();
    }

    /** its own threads: a search never waits behind catalogue pages, nor behind an older search */
    private final ExecutorService searchPool = Executors.newFixedThreadPool(12);
    private final List<Future<?>> searching = new ArrayList<>();
    private int searchGen;

    /**
     * asks every catalogue that takes a search, of every add-on, films and series, all at once;
     * each add-on's films (or series) are handed over as soon as its catalogues have answered. A
     * new search drops what is left of the last one.
     */
    public void search(String q, Searching to) {
        int gen;
        synchronized (searching) {
            for (Future<?> f : searching) f.cancel(true);
            searching.clear();
            gen = ++searchGen;
        }
        // one group per add-on and kind; it's handed over when its last catalogue answers
        List<Runnable> jobs = new ArrayList<>();
        java.util.concurrent.atomic.AtomicInteger groupsLeft = new java.util.concurrent.atomic.AtomicInteger();
        for (Addon a : addons()) {
            JSONArray cats = a.manifest == null ? null : a.manifest.optJSONArray("catalogs");
            for (int kind : new int[]{Model.MOVIE, Model.SERIES}) {
                List<String[]> asks = new ArrayList<>();
                for (int i = 0; cats != null && i < cats.length(); i++) {
                    JSONObject c = cats.optJSONObject(i);
                    String type = c == null ? "" : c.optString("type");
                    if (kind(type) != kind || !takesSearch(c)) continue;
                    asks.add(new String[]{type, a.base + "/catalog/" + type + "/" + enc(c.optString("id")) + "/search=" + enc(q) + ".json",
                            pages(a, type, c)});
                }
                if (asks.isEmpty()) continue;
                groupsLeft.incrementAndGet();
                java.util.concurrent.atomic.AtomicInteger left = new java.util.concurrent.atomic.AtomicInteger(asks.size());
                List<Model.Item> group = new ArrayList<>();
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (String[] ask : asks) jobs.add(() -> {
                    List<Model.Item> l = new ArrayList<>();
                    try {
                        JSONArray metas = new JSONObject(Net.text(ask[1])).optJSONArray("metas");
                        for (int k = 0; metas != null && k < metas.length(); k++) {
                            Model.Item it = item(metas.optJSONObject(k), ask[0]);
                            if (it == null) continue;
                            it.adult = a.adult();
                            l.add(it);
                        }
                    } catch (Exception e) {
                        Log.w("PiTV", "addon search " + a.name + ": " + e);
                    }
                    synchronized (group) {
                        for (Model.Item i : l) if (seen.add(i.key())) {
                            group.add(i);
                            byKey.putIfAbsent(i.key(), i);
                        }
                    }
                    if (left.decrementAndGet() > 0) return;
                    // one catalogue that pages: its next results can be asked for (several, merged,
                    // can't say which one the next page would come from)
                    Row paged = null;
                    if (asks.size() == 1 && asks.get(0)[2] != null) {
                        paged = new Row(a.name + (kind == Model.MOVIE ? " · Films" : " · Séries"), kind, group);
                        paged.pages = asks.get(0)[2];
                        paged.type = asks.get(0)[0];
                        paged.search = q;
                        paged.adult = a.adult();
                    }
                    if (current(gen) && !group.isEmpty()) to.found(a, kind, group, paged);
                    if (groupsLeft.decrementAndGet() == 0 && current(gen)) to.done();
                });
            }
        }
        if (jobs.isEmpty()) {
            to.done();
            return;
        }
        synchronized (searching) {
            if (gen != searchGen) return;
            for (Runnable j : jobs) searching.add(searchPool.submit(j));
        }
    }

    private boolean current(int gen) {
        synchronized (searching) {
            return gen == searchGen;
        }
    }

    private static boolean takesSearch(JSONObject c) {
        JSONArray extra = c.optJSONArray("extra");
        for (int i = 0; extra != null && i < extra.length(); i++) {
            JSONObject e = extra.optJSONObject(i);
            if (e != null && "search".equals(e.optString("name"))) return true;
        }
        JSONArray sup = c.optJSONArray("extraSupported");
        return has(sup, "search");
    }

    /**
     * one catalogue of the add-on with this manifest id, for a collection's folder; the add-on
     * may be switched off, the collection still names it
     */
    public Row catalog(String addonId, String type, String catalogId, String genre) {
        // Pi TV's own: titles like the ones watched lately (Trakt's need an account linked)
        if (PITV.equals(addonId) && RECOMMENDED.equals(catalogId)) return recommended(type);
        List<Addon> all;
        synchronized (list) {
            all = new ArrayList<>(list);
        }
        for (Addon a : all) {
            if (a.manifest == null || !addonId.equals(a.manifest.optString("id"))) continue;
            String name = catalogId, pages = null;
            JSONArray cats = a.manifest.optJSONArray("catalogs");
            for (int i = 0; cats != null && i < cats.length(); i++) {
                JSONObject c = cats.optJSONObject(i);
                if (c != null && type.equals(c.optString("type")) && catalogId.equals(c.optString("id"))) {
                    name = c.optString("name", catalogId);
                    pages = pages(a, type, c);
                }
            }
            String url = a.base + "/catalog/" + type + "/" + enc(catalogId)
                    + (genre == null || genre.isEmpty() ? "" : "/genre=" + enc(genre)) + ".json";
            Row row = new Row(catalogName(name), kind(type), new ArrayList<>());
            row.pages = pages;
            row.genre = genre;
            row.type = type;
            row.adult = a.adult();
            try {
                JSONArray metas = new JSONObject(cached(url, false)).optJSONArray("metas");
                for (int k = 0; metas != null && k < metas.length(); k++) {
                    Model.Item it = item(metas.optJSONObject(k), type);
                    if (it == null) continue;
                    it.adult = row.adult;
                    row.items.add(it);
                    byKey.putIfAbsent(it.key(), it);
                }
            } catch (Exception e) {
                Log.w("PiTV", "catalog " + url, e);
            }
            return row;
        }
        return null;
    }

    // ---------------------------------------------------------------- details

    /**
     * fills a film's or series' page from the first add-on that describes it; a series' episodes
     * come back by season
     */
    public Map<Integer, List<Model.Item>> details(Model.Item item) throws Exception {
        String key = item.stype + "/" + item.sid;
        JSONObject meta;
        synchronized (metas) {
            meta = metas.get(key);
        }
        if (meta == null) {
            for (Addon a : addons()) {
                if (!a.serves("meta", item.stype, item.sid)) continue;
                try {
                    meta = new JSONObject(Net.text(a.base + "/meta/" + item.stype + "/" + enc(item.sid) + ".json")).optJSONObject("meta");
                } catch (Exception e) {
                    Log.w("PiTV", "meta " + a.name, e);
                }
                if (meta != null) break;
            }
            if (meta == null) return new LinkedHashMap<>();
            synchronized (metas) {
                metas.put(key, meta);
            }
        }
        if (empty(item.plot)) item.plot = meta.optString("description", null);
        if (!empty(meta.optString("background"))) item.backdrop = meta.optString("background");
        if (empty(item.image)) item.image = meta.optString("poster", null);
        if (empty(item.year)) item.year = meta.optString("releaseInfo", null);
        if (empty(item.rating)) item.rating = meta.optString("imdbRating", null);
        if (empty(item.genre)) item.genre = join(meta.optJSONArray("genres"), 3);
        item.cast = join(meta.optJSONArray("cast"), 4);
        // a type the stream add-ons know ("anime" catalogues describe "series" and "movie")
        item.stype = meta.optString("type", item.stype);

        Map<Integer, List<Model.Item>> seasons = new java.util.TreeMap<>((x, y) -> x == 0 ? (y == 0 ? 0 : 1) : y == 0 ? -1 : Integer.compare(x, y));
        JSONArray videos = meta.optJSONArray("videos");
        for (int i = 0; videos != null && i < videos.length(); i++) {
            JSONObject v = videos.optJSONObject(i);
            if (v == null || v.optString("id").isEmpty()) continue;
            Model.Item e = new Model.Item();
            e.kind = Model.EPISODE;
            e.sid = v.optString("id");
            e.id = e.sid;
            e.stype = item.stype;
            e.season = v.optInt("season", 1);
            e.episode = v.optInt("episode", v.optInt("number", i + 1));
            e.name = v.optString("title", v.optString("name", "Épisode " + e.episode));
            e.image = v.optString("thumbnail", null);
            e.plot = v.optString("overview", v.optString("description", null));
            e.seriesId = item.sid;
            e.seriesName = item.name;
            List<Model.Item> l = seasons.get(e.season);
            if (l == null) seasons.put(e.season, l = new ArrayList<>());
            l.add(e);
        }
        for (List<Model.Item> l : seasons.values()) l.sort((x, y) -> Integer.compare(x.episode, y.episode));
        return seasons;
    }

    // ---------------------------------------------------------------- streams and subtitles

    /** every add-on's playable streams for a film or an episode, asked all at once */
    public List<Stream> streams(Model.Item item) {
        List<Stream> out = new ArrayList<>();
        List<Future<List<Stream>>> jobs = new ArrayList<>();
        for (Addon a : addons()) {
            if (!a.serves("stream", item.stype, item.sid)) continue;
            jobs.add(pool.submit(() -> fetchStreams(a, item)));
        }
        for (Future<List<Stream>> f : jobs) {
            try {
                out.addAll(f.get(25, TimeUnit.SECONDS));
            } catch (Exception e) {
                Log.w("PiTV", "streams", e);
            }
        }
        return out;
    }

    /**
     * asks every add-on at once and returns their names; each one's streams come to [done] on its
     * own as soon as it answers (null when it failed), so a slow add-on doesn't hold the others
     */
    public List<String> streams(Model.Item item, java.util.function.BiConsumer<String, List<Stream>> done) {
        List<String> asked = new ArrayList<>();
        for (Addon a : addons()) {
            if (!a.serves("stream", item.stype, item.sid)) continue;
            asked.add(a.name);
            pool.execute(() -> {
                List<Stream> r;
                try {
                    r = fetchStreams(a, item);
                } catch (Exception e) {
                    Log.w("PiTV", "streams " + a.name, e);
                    r = null;
                }
                done.accept(a.name, r);
            });
        }
        return asked;
    }

    /** one add-on's direct streams for a film or an episode */
    private List<Stream> fetchStreams(Addon a, Model.Item item) throws Exception {
        String url = a.base + "/stream/" + item.stype + "/" + enc(item.sid) + ".json";
        List<Stream> l = new ArrayList<>();
        JSONArray s = new JSONObject(Net.text(url)).optJSONArray("streams");
        for (int i = 0; s != null && i < s.length(); i++) {
            JSONObject o = s.optJSONObject(i);
            // direct links only: no torrents, no YouTube, no "open in a browser"
            if (o == null || !Net.playable(o.optString("url"))) continue;
            Stream st = new Stream();
            st.addon = a.name;
            st.name = o.optString("name", null);
            st.title = o.optString("title", o.optString("description", null));
            st.url = o.optString("url");
            JSONObject hints = o.optJSONObject("behaviorHints");
            st.bingeGroup = hints == null ? null : hints.optString("bingeGroup", null);
            JSONObject h = o.optJSONObject("headers");
            if (h != null) {
                st.headers = new java.util.HashMap<>();
                for (java.util.Iterator<String> it = h.keys(); it.hasNext(); ) {
                    String k = it.next();
                    String v = h.optString(k, null);
                    if (v != null) st.headers.put(k, v);
                }
            }
            l.add(st);
        }
        return l;
    }

    /** subtitles from the add-ons, one per language likely wanted here: {url, language} */
    public List<String[]> subtitles(Model.Item item, String wanted) {
        List<String> langs = new ArrayList<>(List.of("fre", "fra", "fr", "eng", "en"));
        if (wanted != null && !wanted.isEmpty()) langs.add(0, wanted);
        List<String[]> out = new ArrayList<>();
        List<Future<?>> jobs = new ArrayList<>();
        for (Addon a : addons()) {
            if (!a.serves("subtitles", item.stype, item.sid)) continue;
            String url = a.base + "/subtitles/" + item.stype + "/" + enc(item.sid) + ".json";
            jobs.add(pool.submit(() -> {
                JSONArray s = new JSONObject(Net.text(url)).optJSONArray("subtitles");
                Map<String, Integer> perLang = new HashMap<>();
                for (int i = 0; s != null && i < s.length(); i++) {
                    JSONObject o = s.optJSONObject(i);
                    String lang = o == null ? "" : o.optString("lang").toLowerCase(Locale.ROOT);
                    if (o == null || !langs.contains(lang) || perLang.merge(lang, 1, Integer::sum) > 1) continue;
                    synchronized (out) {
                        out.add(new String[] {o.optString("url"), lang});
                    }
                }
                return null;
            }));
        }
        for (Future<?> f : jobs) {
            try {
                f.get(15, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- helpers

    /** the response saved on disk, fetched again when older than a few hours (or forced) */
    private String cached(String url, boolean force) throws Exception {
        // a built-in add-on's manifest is part of the app: never an old copy after an update
        if (Builtin.is(url) && url.endsWith("/manifest.json")) return Net.text(url);
        File f = new File(dir, Integer.toHexString(url.hashCode()) + ".json");
        boolean fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < MAX_AGE;
        if (fresh && !force) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        try {
            String s = Net.text(url);
            new JSONObject(s);
            Files.write(f.toPath(), s.getBytes(StandardCharsets.UTF_8));
            return s;
        } catch (Exception e) {
            // offline: the old copy is better than nothing
            if (f.exists()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            throw e;
        }
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return s;
        }
    }

    private static boolean has(JSONArray a, String s) {
        for (int i = 0; a != null && i < a.length(); i++) if (s.equals(a.optString(i))) return true;
        return false;
    }

    private static boolean startsWithAny(String id, JSONArray prefixes) {
        for (int i = 0; i < prefixes.length(); i++) if (id.startsWith(prefixes.optString(i))) return true;
        return false;
    }

    private static String join(JSONArray a, int max) {
        if (a == null || a.length() == 0) return null;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(max, a.length()); i++) b.append(i > 0 ? ", " : "").append(a.optString(i));
        return b.toString();
    }

    private static boolean empty(String s) {
        return s == null || s.isEmpty() || s.equals("null");
    }
}
