package com.sall.pitv.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.sall.pitv.manga.MangaImages
import com.sall.pitv.manga.MangaStore
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** opens the reader on a chapter (the chapters oldest first) */
internal object MangaReader {
    class Args(val source: CatalogueSource, val manga: SManga, val chapters: List<SChapter>, val index: Int, val page: Int, val mode: Int)

    @Volatile var args: Args? = null

    fun open(a: android.content.Context, source: CatalogueSource, manga: SManga, chapters: List<SChapter>, index: Int, page: Int, mode: Int) {
        args = Args(source, manga, chapters, index, page, mode)
        a.startActivity(Intent(a, ReaderActivity::class.java))
    }
}

/**
 * The reader, for a remote: a webtoon scrolls down a long strip (Down and Up), chapter after
 * chapter; a manga turns its pages with Left and Right (right to left), a comic the other way.
 * OK shows the chapter, the page and the settings.
 */
class ReaderActivity : Activity() {
    private val scope = MainScope()
    private lateinit var args: MangaReader.Args
    private lateinit var root: FrameLayout
    private lateinit var info: TextView
    private var overlay: View? = null
    private var mode = MangaStore.RTL
    private val key by lazy { MangaStore.key(args.source.id, args.manga.url) }
    /** each chapter's pages, asked once */
    private val pages = HashMap<Int, Deferred<List<Page>>>()
    /** where the reader is: chapter (oldest first) and page */
    private var ch = 0
    private var page = 0
    private val sw by lazy { resources.displayMetrics.widthPixels }
    private val sh by lazy { resources.displayMetrics.heightPixels }

    fun dp(v: Number) = Ui.dp(this, v.toFloat())

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        args = MangaReader.args ?: run {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        ch = args.index
        page = args.page
        mode = args.mode
        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        info = Ui.line(this, 12f, Color.WHITE, true)
        info.background = Ui.rounded(0xB3000000.toInt(), dp(12).toFloat())
        info.setPadding(dp(12), dp(5), dp(12), dp(5))
        setContentView(root)
        build()
    }

    override fun onStop() {
        super.onStop()
        setAuto(false, quiet = true)
        save()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun chapter(i: Int) = args.chapters[i]

    private fun pagesOf(i: Int): Deferred<List<Page>> = pages.getOrPut(i) {
        scope.async(Dispatchers.IO) { withTimeout(60_000) { args.source.getPageList(chapter(i)) } }
    }

    // ---------------------------------------------------------------- the place reached

    private var pageCount = 0
    private var lastSave = 0L

    private fun save() {
        if (!::args.isInitialized || args.chapters.isEmpty()) return
        val c = chapter(ch)
        MangaStore.saveProgress(MangaStore.Entry(args.source.id, args.manga.url, args.manga.title, args.manga.thumbnail_url,
            c.url, c.name, page, pageCount))
    }

    private fun finished(i: Int) = MangaStore.markRead(key, listOf(chapter(i).url), true)

    private val hideInfo = Runnable { info.animate().alpha(0f).setDuration(400).start() }

    private fun showInfo() {
        info.text = "${chapter(ch).name}  ·  " + if (pageCount > 0) "${page + 1} / $pageCount" else "…"
        info.animate().cancel()
        info.alpha = 1f
        root.removeCallbacks(hideInfo)
        root.postDelayed(hideInfo, 2500)
    }

    // ---------------------------------------------------------------- building

    private fun build() {
        root.removeAllViews()
        strip = null
        paged = null
        if (mode == MangaStore.WEBTOON) buildStrip() else buildPaged()
        root.addView(info, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(18), dp(14)) })
        overlay = null
        if (auto) startAuto()
    }

    // ---------------------------------------------------------------- auto-scroll

    /** scrolling down by itself (a webtoon), or turning the page by itself (a manga, a comic) */
    private var auto = false
    private var lastFrame = 0L
    private var carry = 0f

    /** the strip's speed, in dp a second, by setting (slow, medium, fast) */
    private fun stripSpeed() = floatArrayOf(0f, 45f, 85f, 150f)[MangaStore.autoSpeed()] * resources.displayMetrics.density

    /** seconds on each page, by setting */
    private fun pageSeconds() = longArrayOf(0, 16, 10, 6)[MangaStore.autoSpeed()]

    private fun speedName() = listOf("", "lent", "moyen", "rapide")[MangaStore.autoSpeed()]

    private val frame = object : Runnable {
        override fun run() {
            val r = strip ?: return
            if (!auto) return
            val now = android.os.SystemClock.uptimeMillis()
            val dt = if (lastFrame == 0L) 16 else (now - lastFrame).coerceAtMost(100)
            lastFrame = now
            carry += stripSpeed() * dt / 1000f
            val px = carry.toInt()
            if (px > 0) {
                carry -= px
                r.scrollBy(0, px)
            }
            r.postOnAnimation(this)
        }
    }

    private val turnByItself = Runnable {
        if (auto && paged != null) {
            turn(true)
            schedulePage()
        }
    }

    private fun schedulePage() {
        root.removeCallbacks(turnByItself)
        if (auto && paged != null) root.postDelayed(turnByItself, pageSeconds() * 1000)
    }

    private fun startAuto() {
        lastFrame = 0
        carry = 0f
        strip?.let {
            it.removeCallbacks(frame)
            it.postOnAnimation(frame)
        }
        schedulePage()
    }

    private fun setAuto(on: Boolean, quiet: Boolean = false) {
        auto = on
        strip?.removeCallbacks(frame)
        root.removeCallbacks(turnByItself)
        if (on) startAuto()
        if (quiet) return
        info.text = if (on) "Défilement auto · ${speedName()}" + (if (paged != null) " (${pageSeconds()} s par page)" else "") else "Défilement auto arrêté"
        info.animate().cancel()
        info.alpha = 1f
        root.removeCallbacks(hideInfo)
        root.postDelayed(hideInfo, 2500)
    }

    // ---------------------------------------------------------------- webtoon: the long strip

    private sealed class Item {
        class P(val ch: Int, val index: Int, val page: Page, val count: Int) : Item()
        /** between two chapters, or after the last */
        class Gap(val ch: Int) : Item()
    }

    private var strip: RecyclerView? = null
    private val items = ArrayList<Item>()
    private val appended = HashSet<Int>()

    private fun stripWidth() = sw * MangaStore.stripWidth() / 100

    private fun buildStrip() {
        val r = RecyclerView(this)
        strip = r
        val lm = LinearLayoutManager(this)
        r.layoutManager = lm
        r.itemAnimator = null
        r.setItemViewCacheSize(2)
        r.isFocusable = true
        r.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        r.adapter = StripAdapter()
        root.addView(r, FrameLayout.LayoutParams(-1, -1))
        r.requestFocus()
        items.clear()
        appended.clear()
        val start = ch
        val startPage = page
        scope.launch {
            val ok = append(start)
            if (!ok) return@launch
            val at = items.indexOfFirst { it is Item.P && it.ch == start && it.index == startPage }.coerceAtLeast(0)
            lm.scrollToPositionWithOffset(at, 0)
            showInfo()
        }
        r.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(v: RecyclerView, dx: Int, dy: Int) {
                val first = lm.findFirstVisibleItemPosition()
                val last = lm.findLastVisibleItemPosition()
                if (first < 0) return
                // the page filling the screen's top is the one being read
                when (val it = items.getOrNull(first)) {
                    is Item.P -> if (it.ch != ch || it.index != page) {
                        ch = it.ch
                        page = it.index
                        pageCount = it.count
                        showInfo()
                        if (it.index == it.count - 1) finished(it.ch)
                    }
                    is Item.Gap -> finished(it.ch)
                    null -> {}
                }
                // near the chapter's end: the next one is added below
                for (i in first..last) {
                    val x = items.getOrNull(i)
                    if (x is Item.Gap && x.ch + 1 < args.chapters.size && x.ch + 1 !in appended) scope.launch { append(x.ch + 1) }
                }
                // the place reached, written down every couple of seconds (scrolling by itself moves every frame)
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastSave > 2000) {
                    lastSave = now
                    save()
                }
            }
        })
    }

    /** a chapter's pages added to the strip, then its gap */
    private suspend fun append(i: Int): Boolean {
        if (!appended.add(i)) return true
        val l = try {
            pagesOf(i).await()
        } catch (t: Throwable) {
            appended.remove(i)
            pages.remove(i)
            message("${chapter(i).name} : les pages n'ont pas pu se charger\n${t.message ?: t.javaClass.simpleName}\n\nOK pour réessayer")
            return false
        }
        val from = items.size
        l.forEachIndexed { k, p -> items += Item.P(i, k, p, l.size) }
        items += Item.Gap(i)
        if (i == ch) pageCount = l.size
        strip?.adapter?.notifyItemRangeInserted(from, l.size + 1)
        return true
    }

    private class PageHolder(val box: FrameLayout, val label: TextView, val slices: LinearLayout) : RecyclerView.ViewHolder(box) {
        var job: Job? = null
    }

    private inner class StripAdapter : RecyclerView.Adapter<PageHolder>() {
        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): PageHolder {
            val box = FrameLayout(this@ReaderActivity)
            box.layoutParams = RecyclerView.LayoutParams(-1, -2)
            val label = Ui.text(this@ReaderActivity, 15f, Ui.DIM, false)
            label.gravity = Gravity.CENTER
            box.addView(label, FrameLayout.LayoutParams(stripWidth(), sh * 3 / 4, Gravity.CENTER_HORIZONTAL))
            val slices = LinearLayout(this@ReaderActivity)
            slices.orientation = LinearLayout.VERTICAL
            box.addView(slices, FrameLayout.LayoutParams(stripWidth(), -2, Gravity.CENTER_HORIZONTAL))
            return PageHolder(box, label, slices)
        }

        override fun onBindViewHolder(h: PageHolder, pos: Int) {
            h.job?.cancel()
            h.slices.removeAllViews()
            val it = items[pos]
            if (it is Item.Gap) {
                val next = it.ch + 1
                h.label.text = "Fin de « ${chapter(it.ch).name} »\n\n" +
                    if (next < args.chapters.size) "Suivant : « ${chapter(next).name} »\ncontinuez vers le bas" else "C'est le dernier chapitre."
                h.label.layoutParams.height = sh / 2
                h.label.visibility = View.VISIBLE
                return
            }
            val p = it as Item.P
            h.label.text = "Page ${p.index + 1}"
            h.label.layoutParams.height = sh * 3 / 4
            h.label.visibility = View.VISIBLE
            val w = stripWidth()
            h.job = scope.launch {
                try {
                    val f = MangaImages.page(args.source, chapter(p.ch).url, p.index, p.page)
                    val bms = withContext(Dispatchers.Default) { MangaImages.slices(f, w) }
                    h.label.visibility = View.GONE
                    for (b in bms) {
                        val iv = ImageView(this@ReaderActivity)
                        iv.scaleType = ImageView.ScaleType.FIT_XY
                        iv.setImageBitmap(b)
                        h.slices.addView(iv, LinearLayout.LayoutParams(w, (w.toLong() * b.height / b.width).toInt()))
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException || !isActive) throw t
                    h.label.text = "Page ${p.index + 1} : ${t.message ?: "erreur"}"
                }
            }
            // the next pages downloaded ahead
            for (k in 1..4) (items.getOrNull(pos + k) as? Item.P)?.let { n ->
                scope.launch { runCatching { MangaImages.page(args.source, chapter(n.ch).url, n.index, n.page) } }
            }
        }

        override fun onViewRecycled(h: PageHolder) {
            h.job?.cancel()
            h.slices.removeAllViews()
        }
    }

    private fun scrollStrip(down: Boolean, far: Boolean) {
        val r = strip ?: return
        val step = if (far) sh * 9 / 10 else sh * 2 / 3
        r.smoothScrollBy(0, if (down) step else -step)
    }

    // ---------------------------------------------------------------- manga and comics: page by page

    private var paged: ImageView? = null
    private var pageJob: Job? = null
    /** past the chapter's last page: the screen announcing the next */
    private var atEnd = false

    private fun buildPaged() {
        val iv = ImageView(this)
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        iv.isFocusable = true
        paged = iv
        root.addView(iv, FrameLayout.LayoutParams(-1, -1))
        val label = Ui.text(this, 16f, Ui.DIM, false)
        label.gravity = Gravity.CENTER
        label.tag = "label"
        root.addView(label, FrameLayout.LayoutParams(-1, -1))
        iv.requestFocus()
        showPage()
    }

    private fun pagedLabel(s: String?) {
        val l = root.findViewWithTag<TextView>("label") ?: return
        l.text = s ?: ""
        l.visibility = if (s == null) View.GONE else View.VISIBLE
    }

    private fun showPage() {
        val iv = paged ?: return
        pageJob?.cancel()
        atEnd = false
        val c = ch
        val p = page
        pageJob = scope.launch {
            pagedLabel("Chargement…")
            val l = try {
                pagesOf(c).await()
            } catch (t: Throwable) {
                if (!isActive) throw t
                pages.remove(c)
                iv.setImageDrawable(null)
                pagedLabel("${chapter(c).name} : les pages n'ont pas pu se charger\n${t.message ?: ""}\n\nOK pour réessayer")
                return@launch
            }
            pageCount = l.size
            if (l.isEmpty()) {
                pagedLabel("${chapter(c).name} n'a aucune page")
                return@launch
            }
            if (page >= l.size) page = l.size - 1
            if (page < 0) page = 0
            showInfo()
            save()
            if (page == l.size - 1) finished(c)
            try {
                val f = MangaImages.page(args.source, chapter(c).url, page, l[page])
                val bm: Bitmap? = withContext(Dispatchers.Default) { MangaImages.fit(f, sw, sh) }
                iv.setImageBitmap(bm)
                pagedLabel(if (bm == null) "Page illisible" else null)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException || !isActive) throw t
                iv.setImageDrawable(null)
                pagedLabel("Page ${p + 1} : ${t.message ?: "erreur"}\n\nOK pour réessayer")
            }
            // the next pages, and the next chapter's list, ready before they're asked for
            for (k in 1..3) l.getOrNull(page + k)?.let { n ->
                val idx = page + k
                scope.launch { runCatching { MangaImages.page(args.source, chapter(c).url, idx, n) } }
            }
            if (page >= l.size - 2 && c + 1 < args.chapters.size) pagesOf(c + 1)
        }
    }

    private fun turn(forward: Boolean) {
        schedulePage()
        if (forward) {
            if (atEnd) {
                if (ch + 1 < args.chapters.size) {
                    ch++
                    page = 0
                    showPage()
                }
                return
            }
            if (pageCount > 0 && page + 1 >= pageCount) {
                // the chapter's end: a stop before the next one
                finished(ch)
                atEnd = true
                paged?.setImageDrawable(null)
                pagedLabel("Fin de « ${chapter(ch).name} »\n\n" +
                    if (ch + 1 < args.chapters.size) "Suivant : « ${chapter(ch + 1).name} »\n${if (mode == MangaStore.RTL) "←" else "→"} pour continuer" else "C'est le dernier chapitre.")
                return
            }
            page++
            showPage()
        } else {
            if (atEnd) {
                showPage()
                return
            }
            if (page > 0) {
                page--
                showPage()
            } else if (ch > 0) {
                ch--
                page = Int.MAX_VALUE
                showPage()
            }
        }
    }

    // ---------------------------------------------------------------- chapters

    private fun goChapter(i: Int) {
        if (i !in args.chapters.indices) return
        save()
        ch = i
        page = 0
        pageCount = 0
        build()
    }

    private fun message(s: String) {
        pagedLabel(s)
        if (strip != null) {
            val t = Ui.text(this, 16f, Ui.DIM, false)
            t.gravity = Gravity.CENTER
            t.text = s
            t.tag = "label"
            root.addView(t, FrameLayout.LayoutParams(-1, -1))
        }
    }

    // ---------------------------------------------------------------- the menu (OK)

    /**
     * OK: a slim bar along the bottom, as the video player's: where the reader is, a line of the
     * chapter's progress, and its actions as icons (the label shows on the one highlighted)
     */
    private fun showOverlay() {
        val o = LinearLayout(this)
        o.orientation = LinearLayout.VERTICAL
        o.clipChildren = false
        o.clipToPadding = false
        o.setPadding(dp(40), dp(56), dp(40), dp(18))
        o.background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x00000000, 0xCC000000.toInt(), 0xF2000000.toInt()))
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        bar.max = 1000
        bar.progress = if (pageCount > 0) 1000 * (page + 1) / pageCount else 0
        bar.progressTintList = android.content.res.ColorStateList.valueOf(Ui.RED)
        bar.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x40FFFFFF)
        o.addView(bar, LinearLayout.LayoutParams(-1, dp(3)))
        val row = LinearLayout(this)
        row.gravity = Gravity.CENTER_VERTICAL
        row.clipChildren = false
        row.clipToPadding = false
        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        val t = Ui.line(this, 15f, Color.WHITE, true)
        t.text = args.manga.title
        texts.addView(t)
        val s = Ui.line(this, 12f, Ui.DIM, false)
        s.text = chapter(ch).name + (if (pageCount > 0) "  ·  page ${page + 1} / $pageCount" else "") + "  ·  chapitre ${ch + 1} / ${args.chapters.size}"
        texts.addView(s, Ui.margins(-1, -2, 0, dp(3), 0, 0))
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        val modeName = when (mode) {
            MangaStore.WEBTOON -> "Webtoon"
            MangaStore.LTR -> "BD →"
            else -> "Manga ←"
        }
        val buttons = ArrayList<TextView>()
        if (ch > 0) buttons += Ui.ghostIcon(this, com.sall.pitv.R.drawable.ic_prev, "Chapitre précédent") { closeOverlay(); goChapter(ch - 1) }
        if (ch + 1 < args.chapters.size) buttons += Ui.ghostIcon(this, com.sall.pitv.R.drawable.ic_next, "Chapitre suivant") { closeOverlay(); goChapter(ch + 1) }
            .also { it.tag = "next" }
        buttons += Ui.ghostIcon(this, com.sall.pitv.R.drawable.ic_book, "Lecture : $modeName") {
            mode = when (mode) {
                MangaStore.WEBTOON -> MangaStore.RTL
                MangaStore.RTL -> MangaStore.LTR
                else -> MangaStore.WEBTOON
            }
            MangaStore.setMode(key, mode)
            closeOverlay()
            build()
            showOverlay()
            overlay?.findViewWithTag<View>("mode")?.requestFocus()
        }.also { it.tag = "mode" }
        buttons += Ui.ghostIcon(this, if (auto) com.sall.pitv.R.drawable.ic_pause else com.sall.pitv.R.drawable.ic_play,
            "Défilement auto : " + if (auto) speedName() else "non") {
            // off → slow → medium → fast → off
            if (!auto) {
                MangaStore.setAutoSpeed(1)
                setAuto(true)
            } else if (MangaStore.autoSpeed() < 3) {
                MangaStore.setAutoSpeed(MangaStore.autoSpeed() + 1)
                setAuto(true)
            } else setAuto(false)
            closeOverlay()
            showOverlay()
            overlay?.findViewWithTag<View>("auto")?.requestFocus()
        }.also { it.tag = "auto" }
        if (mode == MangaStore.WEBTOON) buttons += Ui.ghostIcon(this, com.sall.pitv.R.drawable.ic_width, "Largeur : ${MangaStore.stripWidth()} %") {
            val w = MangaStore.stripWidth()
            MangaStore.setStripWidth(if (w >= 100) 40 else w + 15)
            closeOverlay()
            build()
            showOverlay()
            overlay?.findViewWithTag<View>("width")?.requestFocus()
        }.also { it.tag = "width" }
        for (b in buttons) row.addView(b, Ui.margins(-2, -2, dp(6), 0, 0, 0))
        o.addView(row, Ui.margins(-1, -2, 0, dp(12), 0, 0))
        root.addView(o, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        overlay = o
        (o.findViewWithTag<View>("next") ?: buttons.firstOrNull())?.requestFocus()
    }

    private fun closeOverlay() {
        overlay?.let { root.removeView(it) }
        overlay = null
        (strip ?: paged)?.requestFocus()
    }

    // ---------------------------------------------------------------- keys

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val k = e.keyCode
        if (k == KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_UP) {
                if (overlay != null) closeOverlay() else finish()
            }
            return true
        }
        if (overlay != null) return super.dispatchKeyEvent(e)
        if (e.action != KeyEvent.ACTION_DOWN) return k in HANDLED || super.dispatchKeyEvent(e)
        val label = root.findViewWithTag<TextView>("label")
        when (k) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MENU -> {
                // an error on screen: OK tries again
                if (label != null && label.visibility == View.VISIBLE && label.text.contains("réessayer")) {
                    root.removeView(label)
                    build()
                } else showOverlay()
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (strip != null) scrollStrip(true, false) else turn(true)
            KeyEvent.KEYCODE_DPAD_UP -> if (strip != null) scrollStrip(false, false) else turn(false)
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ->
                if (strip != null) scrollStrip(true, true) else turn(true)
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_MEDIA_REWIND ->
                if (strip != null) scrollStrip(false, true) else turn(false)
            KeyEvent.KEYCODE_DPAD_RIGHT -> when {
                strip != null -> if (e.repeatCount == 0) goChapter(ch + 1)
                else -> turn(mode == MangaStore.LTR)
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> when {
                strip != null -> if (e.repeatCount == 0) goChapter(ch - 1)
                else -> turn(mode != MangaStore.LTR)
            }
            // Play / Pause: the auto-scroll, at the last speed chosen
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_SPACE ->
                setAuto(if (k == KeyEvent.KEYCODE_MEDIA_PLAY) true else if (k == KeyEvent.KEYCODE_MEDIA_PAUSE) false else !auto)
            KeyEvent.KEYCODE_MEDIA_NEXT -> goChapter(ch + 1)
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> goChapter(ch - 1)
            else -> return super.dispatchKeyEvent(e)
        }
        return true
    }

    companion object {
        private val HANDLED = setOf(
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_CHANNEL_UP,
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_SPACE,
        )
    }
}
