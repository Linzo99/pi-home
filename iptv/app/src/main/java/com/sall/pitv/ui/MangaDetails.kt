package com.sall.pitv.ui

import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import com.sall.pitv.manga.MangaImages
import com.sall.pitv.manga.MangaStore
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** a manga's page: its cover and story, Lire / Reprendre, the library, and its chapters */
internal class MangaDetails(private val a: MangaPage, private val source: CatalogueSource, private var manga: SManga) {
    val view = FrameLayout(a)
    val returnFocus: View? = a.currentFocus
    private val key = MangaStore.key(source.id, manga.url)
    private val cover = ImageView(a)
    private val title = Ui.text(a, 26f, Color.WHITE, true)
    private val meta = Ui.line(a, 13f, 0xFF46D369.toInt(), true)
    private val genres = Ui.line(a, 12f, Ui.DIM, false)
    private val plot = Ui.text(a, 13f, Ui.DIM, false)
    private val buttons = LinearLayout(a)
    private val read: TextView
    private val fav: TextView
    private val order: TextView
    private val mode: TextView
    private val header = Ui.line(a, 15f, Color.WHITE, true)
    private val list = RecyclerView(a)
    /** in the source's order: newest first, as nearly all give them */
    private var chapters: List<SChapter> = emptyList()
    private var readSet: Set<String> = emptySet()
    private var loading = true

    init {
        view.setBackgroundColor(Color.BLACK)
        view.isClickable = true
        // as on a film's page: the picture at the top right, faded into the black
        val dm = a.resources.displayMetrics
        val bw = dm.widthPixels * 75 / 100
        val bh = dm.heightPixels * 85 / 100
        val bd = Ui.Backdrop(a)
        view.addView(bd, FrameLayout.LayoutParams(bw, bh, Gravity.TOP or Gravity.END))
        val l = View(a)
        l.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFF000000.toInt(), 0xE6000000.toInt(), 0xB3000000.toInt(), 0x00000000))
        // wider than a film's: a manga's page has more text across the top
        view.addView(l, FrameLayout.LayoutParams(bw * 80 / 100, bh, Gravity.TOP or Gravity.END).apply { rightMargin = bw * 20 / 100 })
        val d = View(a)
        d.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xCC000000.toInt(), 0xFF000000.toInt()))
        view.addView(d, FrameLayout.LayoutParams(bw, bh / 2, Gravity.TOP or Gravity.END).apply { topMargin = bh / 2 })
        val url = MangaImages.coverUrl(source.id, manga.thumbnail_url)
        Images.get(a).load(bd, url, bw / 2, bh / 2, false)

        val col = LinearLayout(a)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(a.dp(48), a.dp(32), a.dp(48), 0)
        val top = LinearLayout(a)
        cover.scaleType = ImageView.ScaleType.CENTER_CROP
        cover.background = Ui.rounded(Ui.CARD, a.dp(8).toFloat())
        cover.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, a.dp(8).toFloat())
        }
        cover.clipToOutline = true
        Images.get(a).load(cover, url, a.dp(150), a.dp(225), false)
        top.addView(cover, LinearLayout.LayoutParams(a.dp(150), a.dp(225)))
        val info = LinearLayout(a)
        info.orientation = LinearLayout.VERTICAL
        title.maxLines = 2
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        info.addView(title)
        info.addView(meta, Ui.margins(-1, -2, 0, a.dp(8), 0, 0))
        info.addView(genres, Ui.margins(-1, -2, 0, a.dp(6), 0, 0))
        plot.maxLines = 4
        plot.ellipsize = android.text.TextUtils.TruncateAt.END
        plot.setLineSpacing(a.dp(3).toFloat(), 1f)
        info.addView(plot, Ui.margins(-1, -2, 0, a.dp(10), 0, 0))
        read = Ui.button(a, com.sall.pitv.R.drawable.ic_play, "Lire") { readNext() }
        fav = Ui.button(a, 0, "") { toggleFav() }
        order = Ui.button(a, 0, "") {
            MangaStore.setNewestFirst(!MangaStore.newestFirst())
            labels()
            list.adapter?.notifyDataSetChanged()
        }
        mode = Ui.button(a, 0, "") { chooseMode() }
        for (b in listOf(fav, order, mode)) b.isSingleLine = true
        for (b in listOf(read, fav, order, mode)) {
            b.setOnKeyListener { _, k, e ->
                if (e.action == KeyEvent.ACTION_DOWN && k == KeyEvent.KEYCODE_DPAD_DOWN) {
                    focusChapter()
                    true
                } else e.action == KeyEvent.ACTION_DOWN && k == KeyEvent.KEYCODE_DPAD_UP
            }
            buttons.addView(b, Ui.margins(-2, -2, 0, 0, a.dp(10), 0))
        }
        buttons.clipChildren = false
        info.addView(buttons, Ui.margins(-1, -2, 0, a.dp(16), 0, 0))
        // the highlighted button grows past its row
        info.clipChildren = false
        info.clipToPadding = false
        top.clipChildren = false
        buttons.setPadding(a.dp(6), a.dp(4), 0, a.dp(4))
        // the text stays over the black, left of the picture, as on a film's page; the buttons
        // may go further
        val textW = dm.widthPixels * 60 / 100
        for (t in listOf(title, meta, genres, plot)) t.layoutParams = (t.layoutParams as LinearLayout.LayoutParams).apply { width = textW }
        top.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = a.dp(22) })
        col.addView(top)
        header.setPadding(0, a.dp(18), 0, a.dp(6))
        col.addView(header)
        list.layoutManager = Ui.PinnedLayout(a, RecyclerView.VERTICAL, a.dp(60))
        list.itemAnimator = null
        list.clipToPadding = false
        list.setPadding(0, 0, 0, a.dp(160))
        list.adapter = Chapters()
        col.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        view.addView(col, FrameLayout.LayoutParams(-1, -1))
        fill()
        labels()
        load()
    }

    fun focus() = read.post { read.requestFocus() }

    /** down from the buttons: the list's first chapter (Lire / Reprendre is the way to the one being read) */
    private fun focusChapter() {
        if (chapters.isEmpty()) return
        (list.layoutManager as Ui.PinnedLayout).scrollToPositionWithOffset(0, 0)
        list.post { list.layoutManager?.findViewByPosition(0)?.requestFocus() }
    }

    private fun fill() {
        title.text = manga.title
        val status = when (manga.status) {
            SManga.ONGOING -> "En cours"
            SManga.COMPLETED -> "Terminé"
            SManga.LICENSED -> "Licencié"
            SManga.PUBLISHING_FINISHED -> "Publication terminée"
            SManga.CANCELLED -> "Annulé"
            SManga.ON_HIATUS -> "En pause"
            else -> null
        }
        meta.text = listOfNotNull(a.sourceName(source), manga.author?.takeIf { it.isNotBlank() },
            manga.artist?.takeIf { it.isNotBlank() && it != manga.author }, status).joinToString("  ·  ")
        genres.text = manga.genres.take(10).joinToString("  ·  ")
        genres.visibility = if (manga.genres.isEmpty()) View.GONE else View.VISIBLE
        plot.text = manga.description?.trim().orEmpty()
    }

    private fun labels() {
        fav.text = if (MangaStore.inLibrary(key)) "✓ Bibliothèque" else "+ Bibliothèque"
        order.text = if (MangaStore.newestFirst()) "↓ Récents" else "↑ Anciens"
        val m = MangaStore.mode(key)
        mode.text = when (if (m == MangaStore.AUTO) autoMode() else m) {
            MangaStore.WEBTOON -> "Webtoon"
            MangaStore.LTR -> "BD →"
            else -> "Manga ←"
        } + if (m == MangaStore.AUTO) " (auto)" else ""
        val r = resumeIndex()
        val hist = MangaStore.progress(key)
        read.text = when {
            loading -> "Chargement…"
            chapters.isEmpty() -> "Aucun chapitre"
            r == null -> "Lire"
            hist != null && hist.chapterUrl == chapters[r].url && hist.page > 0 -> "Reprendre · ${short(chapters[r].name)}"
            readSet.isNotEmpty() -> "Continuer · ${short(chapters[r].name)}"
            else -> "Lire · ${short(chapters[r].name)}"
        }
        header.text = if (loading) "Chapitres" else "Chapitres  ·  ${chapters.size}" +
            if (readSet.isNotEmpty()) "  ·  ${chapters.count { it.url in readSet }} lus" else ""
    }

    private fun short(s: String) = if (s.length > 16) s.take(15).trimEnd(' ', '-') + "…" else s

    /** how this title is read when nothing was chosen: as the source says, or as its genres suggest */
    fun autoMode(): Int {
        when (manga.readingMode) {
            SManga.ReadingMode.LongStrip -> return MangaStore.WEBTOON
            SManga.ReadingMode.RightToLeft -> return MangaStore.RTL
            SManga.ReadingMode.LeftToRight -> return MangaStore.LTR
            null -> {}
        }
        val g = (manga.genres.joinToString(" ") + " " + source.name).lowercase()
        if (listOf("webtoon", "manhwa", "manhua", "long strip", "full color", "scans").any { it in g }) return MangaStore.WEBTOON
        if (listOf("comic", "bd", "bande dessinée").any { Regex("\\b$it\\b").containsMatchIn(g) }) return MangaStore.LTR
        if (source.lang in setOf("ko", "zh", "zh-Hans", "zh-Hant")) return MangaStore.WEBTOON
        return MangaStore.RTL
    }

    private fun chooseMode() {
        val cur = MangaStore.mode(key)
        val opts = listOf(MangaStore.AUTO to "Automatique", MangaStore.WEBTOON to "Webtoon (défilement vertical)",
            MangaStore.RTL to "Manga (de droite à gauche)", MangaStore.LTR to "BD (de gauche à droite)")
        MangaUi.choose(a, "Mode de lecture", null, opts.map { (m, l) ->
            (if (m == cur) "✓ $l" else l) to {
                MangaStore.setMode(key, m)
                labels()
            }
        })
    }

    private fun toggleFav() {
        val now = MangaStore.toggle(MangaStore.Entry.of(source.id, manga))
        labels()
        Toast.makeText(a, if (now) "Ajouté à la bibliothèque" else "Retiré de la bibliothèque", Toast.LENGTH_SHORT).show()
    }

    private fun load() {
        a.scope.launch {
            try {
                val up = withContext(Dispatchers.IO) {
                    withTimeout(60_000) { source.getMangaUpdate(manga, emptyList(), fetchDetails = true, fetchChapters = true) }
                }
                val m = async(Dispatchers.IO) { runCatching { up.manga() }.getOrNull() }
                val c = async(Dispatchers.IO) { up.chapters() }
                m.await()?.let { full ->
                    // the listing's url and title are the ones the source knows it by
                    if (full.title.isBlank()) full.title = manga.title
                    if (full.thumbnail_url.isNullOrBlank()) full.thumbnail_url = manga.thumbnail_url
                    runCatching { full.url }.onFailure { full.url = manga.url }
                    manga = full
                    fill()
                }
                chapters = c.await()
                loading = false
                refresh()
            } catch (t: Throwable) {
                loading = false
                labels()
                read.text = "Réessayer"
                read.setOnClickListener {
                    loading = true
                    labels()
                    load()
                }
                header.text = "Chapitres  ·  impossible de les charger : ${t.message ?: t.javaClass.simpleName}"
            }
        }
    }

    /** back from the reader: the chapters read and where it stopped */
    fun refresh() {
        readSet = MangaStore.readChapters(key)
        labels()
        list.adapter?.notifyDataSetChanged()
    }

    /** the chapter to read: the one being read, else the one after the last read, else the first */
    private fun resumeIndex(): Int? {
        if (chapters.isEmpty()) return null
        val hist = MangaStore.progress(key)
        val at = hist?.chapterUrl?.let { u -> chapters.indexOfFirst { it.url == u } } ?: -1
        if (at >= 0) {
            val done = chapters[at].url in readSet
            return if (done && at > 0) at - 1 else at
        }
        // the newest one read, then the one after it
        val lastRead = chapters.indexOfFirst { it.url in readSet }
        if (lastRead > 0) return lastRead - 1
        if (lastRead == 0) return 0
        return chapters.size - 1
    }

    private fun position(index: Int) = if (MangaStore.newestFirst()) index else chapters.size - 1 - index

    private fun chapterAt(pos: Int) = chapters[position(pos)]

    private fun readNext() {
        val r = resumeIndex() ?: return
        val hist = MangaStore.progress(key)
        val page = if (hist != null && hist.chapterUrl == chapters[r].url && chapters[r].url !in readSet) hist.page else 0
        open(r, page)
    }

    private fun open(index: Int, page: Int) {
        // the reader goes oldest to newest
        val asc = chapters.reversed()
        MangaReader.open(a, source, manga, asc, chapters.size - 1 - index, page, if (MangaStore.mode(key) == MangaStore.AUTO) autoMode() else MangaStore.mode(key))
    }

    private val dates = SimpleDateFormat("d MMM yyyy", Locale.FRANCE)

    private inner class Chapters : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = chapters.size

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val row = LinearLayout(a)
            row.gravity = Gravity.CENTER_VERTICAL
            row.isFocusable = true
            row.isClickable = true
            row.setPadding(a.dp(16), a.dp(9), a.dp(16), a.dp(9))
            row.layoutParams = RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = a.dp(3) }
            val texts = LinearLayout(a)
            texts.orientation = LinearLayout.VERTICAL
            texts.addView(Ui.line(a, 14f, Color.WHITE, true))
            texts.addView(Ui.line(a, 11f, Ui.DIM, false), Ui.margins(-1, -2, 0, a.dp(3), 0, 0))
            row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Ui.line(a, 12f, Ui.RED, true))
            return object : RecyclerView.ViewHolder(row) {}
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, pos: Int) {
            val c = chapterAt(pos)
            val row = h.itemView as LinearLayout
            val texts = row.getChildAt(0) as LinearLayout
            val name = texts.getChildAt(0) as TextView
            val sub = texts.getChildAt(1) as TextView
            val mark = row.getChildAt(1) as TextView
            val done = c.url in readSet
            val hist = MangaStore.progress(key)
            name.text = c.name
            sub.text = listOfNotNull(
                if (c.date_upload > 0) dates.format(Date(c.date_upload)) else null,
                c.scanlator?.takeIf { it.isNotBlank() },
            ).joinToString("  ·  ")
            sub.visibility = if (sub.text.isEmpty()) View.GONE else View.VISIBLE
            mark.text = when {
                done -> "✓ Lu"
                hist?.chapterUrl == c.url && hist.page > 0 -> "Page ${hist.page + 1}" + if (hist.pages > 0) " / ${hist.pages}" else ""
                else -> ""
            }
            val style = {
                val f = row.hasFocus()
                row.background = if (f) Ui.rounded(Color.WHITE, a.dp(10).toFloat()) else null
                name.setTextColor(if (f) Color.BLACK else if (done) Ui.FAINT else Color.WHITE)
                sub.setTextColor(if (f) 0xFF555555.toInt() else Ui.FAINT)
                mark.setTextColor(if (done) (if (f) 0xFF1E8E3E.toInt() else 0xFF46D369.toInt()) else Ui.RED)
            }
            style()
            row.setOnFocusChangeListener { _, _ -> style() }
            row.setOnClickListener {
                val index = position(h.bindingAdapterPosition)
                val page = if (hist?.chapterUrl == c.url && !done) hist.page else 0
                open(index, page)
            }
            row.setOnKeyListener { _, k, e ->
                if (e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (k) {
                    // Pause or Menu: read / not read, and with Lu, every chapter before it too
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                        markMenu(position(h.bindingAdapterPosition))
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> if (h.bindingAdapterPosition == 0) {
                        read.requestFocus()
                        true
                    } else false
                    else -> false
                }
            }
        }
    }

    private fun markMenu(index: Int) {
        val c = chapters[index]
        val done = c.url in readSet
        val older = chapters.subList(index, chapters.size).map { it.url }
        MangaUi.choose(a, c.name, null, listOf(
            (if (done) "Marquer comme non lu" else "Marquer comme lu") to {
                MangaStore.markRead(key, listOf(c.url), !done)
                refresh()
            },
            "Marquer celui-ci et les précédents comme lus" to {
                MangaStore.markRead(key, older, true)
                refresh()
            },
            "Annuler" to {},
        ))
    }
}
