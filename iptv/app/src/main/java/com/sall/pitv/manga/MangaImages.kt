package com.sall.pitv.manga

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Covers and pages, fetched the way their source asks (its headers, its client: some unscramble
 * pages in an interceptor), kept on disk, and decoded at the size shown. A long webtoon page is
 * cut into slices: the Pi's GPU can't draw a bitmap taller than 4096 pixels.
 */
object MangaImages {
    private const val PREFIX = "manga:"
    private const val SLICE = 2048

    /** what Pi TV's image loader is given for a cover: it comes back to [cover] */
    @JvmStatic
    fun coverUrl(source: Long, url: String?): String? = if (url.isNullOrBlank()) null else "$PREFIX$source:$url"

    @JvmStatic
    fun isCover(url: String) = url.startsWith(PREFIX)

    /** a cover's bytes, through its source (blocking: Pi TV's image threads call it) */
    @JvmStatic
    fun cover(url: String): ByteArray {
        val rest = url.removePrefix(PREFIX)
        val id = rest.substringBefore(':').toLong()
        val real = rest.substringAfter(':')
        val s = Extensions.source(id) as? HttpSource
        val req = if (s != null) GET(real, s.headers) else GET(real)
        val client = s?.client ?: Extensions.client
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            return r.body.bytes()
        }
    }

    // ---------------------------------------------------------------- pages

    private val downloads = Semaphore(3)

    private fun dir() = File(Extensions.app.cacheDir, "manga").apply { mkdirs() }

    private fun md5(s: String): String = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** downloads under way, by file: a page asked twice (shown and fetched ahead) is fetched once */
    private val inflight = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<File>>()

    /**
     * the page's file, downloaded once. The download belongs to no screen: turning the page
     * while it comes doesn't cut it (it'd be asked again a moment later)
     */
    suspend fun page(source: CatalogueSource, chapterUrl: String, index: Int, page: Page): File {
        val f = File(dir(), md5("${source.id}|$chapterUrl|$index|${page.url}|${page.imageUrl}"))
        if (f.length() > 0) return f
        val d = inflight.computeIfAbsent(f.path) {
            Extensions.scope.async {
                try {
                    downloads.withPermit {
                        if (f.length() == 0L) {
                            val s = source as? HttpSource ?: error("Source sans pages en ligne")
                            if (page.imageUrl.isNullOrEmpty()) page.imageUrl = s.getImageUrl(page)
                            val tmp = File(f.path + ".part")
                            s.getImage(page).use { r -> tmp.outputStream().use { r.body.byteStream().copyTo(it) } }
                            if (!tmp.renameTo(f)) error("Page non enregistrée")
                        }
                    }
                    f
                } finally {
                    inflight.remove(f.path)
                }
            }
        }
        return d.await()
    }

    /** keeps the pages under about 400 MB, the oldest going first */
    fun trim() {
        val files = dir().listFiles() ?: return
        files.sortBy { it.lastModified() }
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total < 400L * 1024 * 1024) break
            total -= f.length()
            f.delete()
        }
    }

    /** a page [width] pixels wide (it is never enlarged), in slices short enough to draw */
    fun slices(f: File, width: Int): List<Bitmap> {
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, b)
        if (b.outWidth <= 0) throw java.io.IOException("Image illisible")
        var sample = 1
        while (b.outWidth / (sample * 2) >= width) sample *= 2
        val o = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val step = SLICE * sample
        if (b.outHeight <= step) return listOfNotNull(BitmapFactory.decodeFile(f.path, o))
        val dec = BitmapRegionDecoder.newInstance(f.path)
        try {
            val out = ArrayList<Bitmap>()
            var y = 0
            while (y < b.outHeight) {
                dec.decodeRegion(Rect(0, y, b.outWidth, minOf(b.outHeight, y + step)), o)?.let { out += it }
                y += step
            }
            return out
        } finally {
            dec.recycle()
        }
    }

    /** a page to fit a [w]×[h] screen */
    fun fit(f: File, w: Int, h: Int): Bitmap? {
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, b)
        if (b.outWidth <= 0) return null
        var sample = 1
        while (b.outWidth / (sample * 2) >= w || b.outHeight / (sample * 2) >= h) {
            if (b.outWidth / (sample * 2) < w / 2) break
            sample *= 2
        }
        // still too tall to draw (a webtoon page read page by page): halved again
        while (b.outHeight / sample > 4000) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        })
    }
}
