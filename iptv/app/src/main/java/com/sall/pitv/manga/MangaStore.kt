package com.sall.pitv.manga

import android.content.Context
import android.content.SharedPreferences
import eu.kanade.tachiyomi.source.model.SManga
import org.json.JSONArray
import org.json.JSONObject

/**
 * What is kept of the mangas: the library, where each one was left, the chapters read, the
 * repositories, the languages browsed and each title's way of reading.
 */
object MangaStore {
    /** a manga as the library and the history keep it */
    class Entry(
        val source: Long,
        val url: String,
        var title: String,
        var thumb: String?,
        /** the chapter being read and the page reached in it */
        var chapterUrl: String? = null,
        var chapterName: String? = null,
        var page: Int = 0,
        var pages: Int = 0,
        var time: Long = 0,
    ) {
        val key get() = key(source, url)

        fun json(): JSONObject = JSONObject().put("s", source.toString()).put("u", url).put("t", title).putOpt("i", thumb)
            .putOpt("cu", chapterUrl).putOpt("cn", chapterName).put("p", page).put("n", pages).put("at", time)

        companion object {
            fun of(o: JSONObject) = Entry(
                o.optString("s").toLongOrNull() ?: 0, o.optString("u"), o.optString("t"), o.optString("i").ifEmpty { null },
                o.optString("cu").ifEmpty { null }, o.optString("cn").ifEmpty { null }, o.optInt("p"), o.optInt("n"), o.optLong("at"),
            )

            fun of(source: Long, m: SManga) = Entry(source, m.url, m.title, m.thumbnail_url)
        }
    }

    /** reading modes: as the source says (or guessed from its genres), or chosen */
    const val AUTO = 0
    const val WEBTOON = 1
    const val RTL = 2
    const val LTR = 3

    private val LANGS_DEFAULT = setOf("fr", "en")
    val LANGS = listOf("fr", "en", "es", "es-419", "pt-BR", "it", "de", "ar", "id", "ru", "tr", "vi", "ja", "ko", "zh")

    private val prefs: SharedPreferences by lazy { Extensions.app.getSharedPreferences("mangas", Context.MODE_PRIVATE) }
    private val read: SharedPreferences by lazy { Extensions.app.getSharedPreferences("mangas_read", Context.MODE_PRIVATE) }

    fun key(source: Long, url: String) = "$source|$url"

    private fun list(name: String): MutableList<Entry> {
        val a = try {
            JSONArray(prefs.getString(name, "[]"))
        } catch (_: Exception) {
            JSONArray()
        }
        return (0 until a.length()).map { Entry.of(a.getJSONObject(it)) }.toMutableList()
    }

    private fun save(name: String, l: List<Entry>) {
        val a = JSONArray()
        l.forEach { a.put(it.json()) }
        prefs.edit().putString(name, a.toString()).apply()
    }

    // ---------------------------------------------------------------- library

    @Synchronized fun library(): List<Entry> = list("library")

    @Synchronized fun inLibrary(key: String) = library().any { it.key == key }

    /** adds or removes: true when it is now in */
    @Synchronized fun toggle(e: Entry): Boolean {
        val l = list("library")
        val had = l.removeAll { it.key == e.key }
        if (!had) l.add(0, Entry(e.source, e.url, e.title, e.thumb, time = System.currentTimeMillis()))
        save("library", l)
        return !had
    }

    // ---------------------------------------------------------------- history

    /** the mangas being read, the last one first */
    @Synchronized fun history(): List<Entry> = list("history")

    @Synchronized fun progress(key: String): Entry? = history().firstOrNull { it.key == key }

    @Synchronized fun saveProgress(e: Entry) {
        val l = list("history")
        l.removeAll { it.key == e.key }
        e.time = System.currentTimeMillis()
        l.add(0, e)
        save("history", l.take(60))
        // the library's copy follows the title and cover
        val lib = list("library")
        lib.firstOrNull { it.key == e.key }?.let {
            it.title = e.title
            it.thumb = e.thumb ?: it.thumb
            save("library", lib)
        }
    }

    @Synchronized fun forget(key: String) {
        save("history", list("history").filterNot { it.key == key })
    }

    // ---------------------------------------------------------------- chapters read

    @Synchronized fun readChapters(key: String): MutableSet<String> {
        val a = try {
            JSONArray(read.getString(key, "[]"))
        } catch (_: Exception) {
            JSONArray()
        }
        return (0 until a.length()).map { a.getString(it) }.toMutableSet()
    }

    @Synchronized fun markRead(key: String, chapterUrls: Collection<String>, read: Boolean) {
        val s = readChapters(key)
        if (read) s.addAll(chapterUrls) else s.removeAll(chapterUrls.toSet())
        this.read.edit().putString(key, JSONArray(s.toList()).toString()).apply()
    }

    // ---------------------------------------------------------------- settings

    fun mode(key: String) = prefs.getInt("mode|$key", AUTO)

    fun setMode(key: String, m: Int) = prefs.edit().putInt("mode|$key", m).apply()

    /** the long strip's width, in percent of the screen */
    fun stripWidth() = prefs.getInt("strip", 60)

    fun setStripWidth(p: Int) = prefs.edit().putInt("strip", p).apply()

    /** the auto-scroll's speed: 1 slow, 2 medium, 3 fast */
    fun autoSpeed() = prefs.getInt("autoSpeed", 2).coerceIn(1, 3)

    fun setAutoSpeed(v: Int) = prefs.edit().putInt("autoSpeed", v).apply()

    /** newest chapter first, or the first one */
    fun newestFirst() = prefs.getBoolean("newestFirst", true)

    fun setNewestFirst(b: Boolean) = prefs.edit().putBoolean("newestFirst", b).apply()

    fun langs(): Set<String> = prefs.getStringSet("langs", LANGS_DEFAULT) ?: LANGS_DEFAULT

    fun setLangs(s: Set<String>) = prefs.edit().putStringSet("langs", s).apply()

    fun repos(): List<String> = try {
        val a = JSONArray(prefs.getString("repos", JSONArray(listOf(Extensions.KEIYOUSHI)).toString()))
        (0 until a.length()).map { a.getString(it) }
    } catch (_: Exception) {
        listOf(Extensions.KEIYOUSHI)
    }

    fun setRepos(l: List<String>) = prefs.edit().putString("repos", JSONArray(l.distinct()).toString()).apply()

    fun repoName(url: String): String = prefs.getString("repoName|$url", null) ?: url.substringAfter("://").substringBefore('/')

    fun setRepoName(url: String, name: String) = prefs.edit().putString("repoName|$url", name).apply()
}
