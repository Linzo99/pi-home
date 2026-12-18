package com.sall.pitv.manga

import android.app.Application
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.util.Log
import dalvik.system.DelegateLastClassLoader
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.JavaScriptEngine
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektModule
import uy.kohesive.injekt.api.InjektRegistrar
import uy.kohesive.injekt.api.addSingleton
import uy.kohesive.injekt.api.addSingletonFactory
import uy.kohesive.injekt.api.get
import java.io.File

/**
 * Mihon / Tachiyomi extensions, as Mihon runs them: an APK from a repository (Keiyoushi's by
 * default) is kept in the app's files ("private" extensions, never installed on the system),
 * its classes loaded against the API this app carries (eu.kanade.tachiyomi.*), and its sources
 * listed by language.
 */
object Extensions {
    private const val TAG = "PiTV.Manga"
    const val KEIYOUSHI = "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.json"
    private const val FEATURE = "tachiyomi.extension"
    private val SUPPORTED_LIBS = 1.4..1.6

    /** an extension a repository offers */
    class Remote(
        val name: String,
        val pkg: String,
        val apkUrl: String,
        val iconUrl: String?,
        val lib: Double,
        val versionCode: Long,
        val versionName: String,
        /** CONTENT_WARNING_NSFW: never offered */
        val nsfw: Boolean,
        val langs: List<String>,
        val repo: String,
    )

    /** an extension in the app's files: its sources, or why they didn't load */
    class Installed(
        val pkg: String,
        val name: String,
        val versionCode: Long,
        val versionName: String,
        val nsfw: Boolean,
        val sources: List<CatalogueSource>,
        val error: String?,
    )

    lateinit var app: Application
        private set
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ready = CompletableDeferred<Unit>()

    @Volatile var installed: Map<String, Installed> = emptyMap()
        private set
    @Volatile var available: List<Remote> = emptyList()
        private set
    @Volatile var repoError: String? = null
        private set

    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        isLenient = true
    }

    /** once, at the first Mangas screen: what the extensions ask Injekt for, then the installed ones */
    @Synchronized
    fun init(c: Context) {
        if (::app.isInitialized) return
        app = c.applicationContext as Application
        Injekt.importModule(object : InjektModule {
            override fun InjektRegistrar.registerInjectables() {
                addSingleton<Application>(app)
                addSingleton<Context>(app)
                addSingletonFactory { NetworkHelper(app) }
                addSingletonFactory { JavaScriptEngine(app) }
                addSingletonFactory { json }
            }
        })
        scope.launch {
            try {
                loadInstalled()
            } finally {
                ready.complete(Unit)
            }
        }
    }

    suspend fun awaitReady() = ready.await()

    val client get() = Injekt.get<NetworkHelper>().client

    private fun dir() = File(app.filesDir, "exts").apply { mkdirs() }

    private fun file(pkg: String) = File(dir(), "$pkg.ext")

    // ---------------------------------------------------------------- sources

    /** every loaded source, by id */
    fun source(id: Long): CatalogueSource? {
        for (e in installed.values) for (s in e.sources) if (s.id == id) return s
        return null
    }

    /** the sources to browse: the chosen languages (multi-language ones always), no 18+ ones */
    fun sources(): List<CatalogueSource> {
        val langs = MangaStore.langs()
        return installed.values
            .filter { !it.nsfw }
            .flatMap { it.sources }
            .filter { it.lang in langs || it.lang == "all" || it.lang == "other" || it.lang.isEmpty() }
            .sortedWith(compareBy({ it.name.lowercase() }, { it.lang }))
    }

    private fun loadInstalled() {
        val files = dir().listFiles()?.filter { it.isFile && it.name.endsWith(".ext") }.orEmpty()
        val loaded = files.mapNotNull { f ->
            try {
                load(f)
            } catch (t: Throwable) {
                Log.w(TAG, "load ${f.name}", t)
                null
            }
        }
        installed = loaded.associateBy { it.pkg }
    }

    private fun archiveInfo(f: File): PackageInfo? {
        @Suppress("DEPRECATION")
        val info = app.packageManager.getPackageArchiveInfo(f.absolutePath, PackageManager.GET_META_DATA or PackageManager.GET_CONFIGURATIONS)
        info?.applicationInfo?.let {
            it.sourceDir = f.absolutePath
            it.publicSourceDir = f.absolutePath
        }
        return info
    }

    private fun load(f: File): Installed? {
        // Android 14 refuses to load code from a file the app could still write
        if (f.canWrite()) f.setReadOnly()
        val pkg = archiveInfo(f) ?: return null
        if (pkg.reqFeatures.orEmpty().none { it.name == FEATURE }) return null
        val meta = pkg.applicationInfo?.metaData
        val label = meta?.getString("tachiyomix.name")
            ?: pkg.applicationInfo?.nonLocalizedLabel?.toString()?.removePrefix("Tachiyomi: ")
            ?: pkg.packageName
        val nsfw = (meta?.getInt("tachiyomix.contentWarning") ?: 0) == 2 || (meta?.getInt("tachiyomi.extension.nsfw") ?: 0) == 1 && meta?.containsKey("tachiyomix.contentWarning") != true
        @Suppress("DEPRECATION")
        val code = pkg.longVersionCode
        fun failed(why: String) = Installed(pkg.packageName, label, code, pkg.versionName.orEmpty(), nsfw, emptyList(), why)
        val lib = meta?.getFloat("tachiyomix.extensionLib")?.toString()?.toDoubleOrNull()
        if (lib == null || lib !in SUPPORTED_LIBS) return failed("Version d'extension non prise en charge ($lib)")
        val classes = meta.getString("tachiyomi.extension.class")
        if (classes.isNullOrBlank()) return failed("Extension incomplète")
        val loader = DelegateLastClassLoader(f.absolutePath, null, Extensions::class.java.classLoader)
        val sources = try {
            classes.split(";").map { it.trim() }.filter { it.isNotEmpty() }
                .map { if (it.startsWith(".")) pkg.packageName + it else it }
                .flatMap {
                    when (val o = Class.forName(it, false, loader).getDeclaredConstructor().newInstance()) {
                        is Source -> listOf(o)
                        is SourceFactory -> o.createSources()
                        else -> emptyList()
                    }
                }
                .filterIsInstance<CatalogueSource>()
        } catch (t: Throwable) {
            Log.w(TAG, "classes of ${pkg.packageName}", t)
            val root = generateSequence(t) { it.cause }.last()
            return failed("${root.javaClass.simpleName}: ${root.message}")
        }
        return Installed(pkg.packageName, label, code, pkg.versionName.orEmpty(), nsfw, sources, null)
    }

    // ---------------------------------------------------------------- repositories

    /** every repository's list, merged: the newest of a package wins */
    suspend fun refresh(): List<Remote> = withContext(Dispatchers.IO) {
        val errors = mutableListOf<String>()
        val all = MangaStore.repos().map { url ->
            async {
                try {
                    parseIndex(url, fetchIndex(url))
                } catch (t: Throwable) {
                    Log.w(TAG, "repo $url", t)
                    errors += "${url.substringAfter("://").substringBefore('/')} : ${t.message ?: t.javaClass.simpleName}"
                    emptyList()
                }
            }
        }.awaitAll().flatten()
        available = all.groupBy { it.pkg }.map { (_, v) -> v.maxBy { it.versionCode } }.sortedBy { it.name.lowercase() }
        repoError = errors.joinToString("\n").ifEmpty { null }
        available
    }

    /** index.pb is the protobuf of index.json, next to it: the JSON one is read */
    private fun indexUrl(url: String): String {
        val u = url.trim()
        return when {
            u.endsWith(".pb") -> u.removeSuffix(".pb") + ".json"
            u.endsWith(".json") -> u
            else -> u.trimEnd('/') + "/index.json"
        }
    }

    private suspend fun fetchIndex(url: String): JsonElement {
        val r = client.newCall(GET(indexUrl(url))).awaitSuccess()
        return r.use { json.parseToJsonElement(it.body.string()) }
    }

    private fun parseIndex(repo: String, root: JsonElement): List<Remote> {
        // the old format: a list, APKs and icons in folders next to it
        if (root is JsonArray) {
            val base = indexUrl(repo).substringBeforeLast('/')
            return root.mapNotNull { e ->
                val o = e.jsonObject
                val pkg = o.str("pkg") ?: return@mapNotNull null
                val lib = o.str("version")?.split('.')?.take(2)?.joinToString(".")?.toDoubleOrNull() ?: 0.0
                Remote(
                    name = (o.str("name") ?: pkg).removePrefix("Tachiyomi: "),
                    pkg = pkg,
                    apkUrl = "$base/apk/${o.str("apk")}",
                    iconUrl = "$base/icon/$pkg.png",
                    lib = lib,
                    versionCode = o["code"]?.jsonPrimitive?.longOrNull ?: 0,
                    versionName = o.str("version").orEmpty(),
                    nsfw = o["nsfw"]?.jsonPrimitive?.content == "1",
                    langs = o["sources"]?.jsonArray?.mapNotNull { it.jsonObject.str("lang") }?.distinct() ?: listOfNotNull(o.str("lang")),
                    repo = repo,
                )
            }
        }
        val o = root.jsonObject
        o.str("name")?.let { MangaStore.setRepoName(repo, it) }
        val list = (o["extensionList"] as? JsonObject)?.get("extensions") ?: o["extensions"] ?: return emptyList()
        return list.jsonArray.mapNotNull { e ->
            val x = e.jsonObject
            val pkg = x.str("packageName") ?: return@mapNotNull null
            val res = x["resources"] as? JsonObject
            Remote(
                name = x.str("name") ?: pkg,
                pkg = pkg,
                apkUrl = res?.str("apkUrl") ?: return@mapNotNull null,
                iconUrl = res.str("iconUrl"),
                lib = x.str("extensionLib")?.toDoubleOrNull() ?: 0.0,
                versionCode = x.str("versionCode")?.toLongOrNull() ?: 0,
                versionName = x.str("versionName").orEmpty(),
                nsfw = x.str("contentWarning") == "CONTENT_WARNING_NSFW",
                langs = x["sources"]?.jsonArray?.mapNotNull { it.jsonObject.str("language") }?.distinct().orEmpty(),
                repo = repo,
            )
        }
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.content

    // ---------------------------------------------------------------- installing

    fun canInstall(r: Remote) = r.lib in SUPPORTED_LIBS

    /** downloads the APK, checks it is an extension, and loads it (replacing the version there) */
    suspend fun install(r: Remote): Installed = withContext(Dispatchers.IO) {
        val tmp = File(app.cacheDir, "${r.pkg}.apk")
        client.newCall(GET(r.apkUrl)).awaitSuccess().use { resp ->
            tmp.outputStream().use { resp.body.byteStream().copyTo(it) }
        }
        try {
            val info = archiveInfo(tmp) ?: error("Ce fichier n'est pas une extension")
            check(info.packageName == r.pkg) { "Ce fichier n'est pas ${r.name}" }
            val target = file(r.pkg)
            if (target.exists()) {
                target.setWritable(true)
                target.delete()
            }
            tmp.copyTo(target, overwrite = true)
            val e = load(target) ?: error("Ce fichier n'est pas une extension")
            installed = installed + (e.pkg to e)
            e
        } finally {
            tmp.delete()
        }
    }

    fun uninstall(pkg: String) {
        val f = file(pkg)
        f.setWritable(true)
        f.delete()
        installed = installed - pkg
    }

    /** a newer version in a repository */
    fun update(e: Installed): Remote? = available.firstOrNull { it.pkg == e.pkg && it.versionCode > e.versionCode }
}
