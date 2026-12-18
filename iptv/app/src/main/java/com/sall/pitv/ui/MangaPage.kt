package com.sall.pitv.ui

import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.sall.pitv.data.Model
import com.sall.pitv.manga.Extensions
import com.sall.pitv.manga.MangaImages
import com.sall.pitv.manga.MangaStore
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Mangas and webtoons, as Tachiyomi / Mihon reads them: the library, the sources of the installed
 * extensions to browse and search, and the extensions themselves, from their repositories. A page
 * of Pi TV's menu, like Collections: the menu stays on the left, the backdrop is Pi TV's.
 */
class MangaPage(val main: MainActivity) : ContextWrapper(main) {
    internal val scope = MainScope()
    internal val ui = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var tabsBox: LinearLayout
    private lateinit var heroBox: LinearLayout
    private lateinit var heroTitle: TextView
    private lateinit var heroMeta: TextView
    private lateinit var heroPlot: TextView
    private lateinit var body: FrameLayout
    private lateinit var col: LinearLayout
    private val chips = ArrayList<TextView>()
    private var tab = LIBRARY
    private var pageView: View? = null
    private var pageJob: Job? = null
    private var gridView: View? = null
    private var gridReturn: View? = null
    private var details: MangaDetails? = null
    private var heroItem: Model.Item? = null
    private val heroUpdate = Runnable { applyHero() }
    /** the cards' mangas, by Model.Item key: what a click opens */
    internal val mangas = java.util.concurrent.ConcurrentHashMap<String, Pair<CatalogueSource, SManga>>()

    fun dp(v: Number) = Ui.dp(this, v.toFloat())

    val currentFocus: View? get() = main.currentFocus

    val view: View

    init {
        Extensions.init(main)
        view = build()
        scope.launch {
            Extensions.awaitReady()
            // nothing to read yet: straight to the extensions
            val had = tabsBox.hasFocus()
            tab = if (Extensions.installed.isEmpty()) EXTENSIONS else LIBRARY
            showTab(tab)
            if (had) chips[tab].requestFocus()
        }
        scope.launch(Dispatchers.IO) { MangaImages.trim() }
    }

    /** back from the reader: the chapters read and the place reached */
    fun resume() {
        details?.refresh()
        if (details == null && gridView == null && tab == LIBRARY && pageView != null) showTab(LIBRARY, keepFocus = true)
    }

    /** the page left */
    fun destroy() {
        closeDetails(false)
        scope.cancel()
    }

    /** coming from the menu: onto the open tab */
    fun focus() {
        if (chips.isNotEmpty()) chips[tab].requestFocus()
    }

    private fun build(): View {
        root = FrameLayout(this)
        root.clipChildren = false
        col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        tabsBox = LinearLayout(this)
        tabsBox.gravity = Gravity.CENTER_VERTICAL
        tabsBox.setPadding(dp(40), dp(22), dp(40), 0)
        for ((i, name) in TABS.withIndex()) {
            val c = MangaUi.chip(this, name, { tab == i }) { focusBody() }
            c.setOnFocusChangeListener { _, has ->
                chips.forEach { MangaUi.restyle(it) }
                // a tab opens as soon as it's highlighted, like Collections' ones
                if (has && tab != i && gridView == null) showTab(i)
            }
            c.setOnKeyListener { _, key, e ->
                if (e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (key) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        focusBody()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> true
                    KeyEvent.KEYCODE_DPAD_RIGHT -> i == TABS.size - 1
                    // the first tab: on to the menu
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (i == 0) {
                        main.focusRail()
                        true
                    } else false
                    else -> false
                }
            }
            chips += c
            tabsBox.addView(c, Ui.margins(-2, -2, 0, 0, dp(6), 0))
        }
        col.addView(tabsBox)
        heroBox = hero()
        col.addView(heroBox, LinearLayout.LayoutParams(-1, dp(176)))
        body = FrameLayout(this)
        body.clipChildren = false
        col.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(-1, -1))

        val loading = Ui.text(this, 15f, Ui.DIM, false)
        loading.text = "Chargement des extensions…"
        loading.setPadding(dp(48), dp(20), 0, 0)
        body.addView(loading)
        return root
    }

    private fun hero(): LinearLayout {
        val h = LinearLayout(this)
        h.orientation = LinearLayout.VERTICAL
        h.setPadding(dp(48), dp(22), dp(48), dp(8))
        heroTitle = Ui.text(this, 28f, Color.WHITE, true)
        heroTitle.maxLines = 2
        heroTitle.ellipsize = android.text.TextUtils.TruncateAt.END
        heroTitle.setShadowLayer(dp(6).toFloat(), 0f, 0f, 0x99000000.toInt())
        h.addView(heroTitle, Ui.margins(dp(520), -2, 0, 0, 0, 0))
        heroMeta = Ui.line(this, 13f, 0xFF46D369.toInt(), true)
        h.addView(heroMeta, Ui.margins(dp(520), -2, 0, dp(8), 0, 0))
        heroPlot = Ui.text(this, 13f, Ui.DIM, false)
        heroPlot.maxLines = 3
        heroPlot.setLineSpacing(dp(3).toFloat(), 1f)
        heroPlot.ellipsize = android.text.TextUtils.TruncateAt.END
        h.addView(heroPlot, Ui.margins(dp(460), -2, 0, dp(8), 0, 0))
        return h
    }

    private fun setHero(title: String, meta: String, plot: String) {
        heroTitle.text = title
        heroMeta.text = meta
        heroPlot.text = plot
        heroPlot.visibility = if (plot.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun hero(o: Any?) {
        heroItem = o as? Model.Item ?: return
        ui.removeCallbacks(heroUpdate)
        ui.postDelayed(heroUpdate, 160)
    }

    private fun applyHero() {
        val i = heroItem ?: return
        setHero(i.name, i.genre ?: "", i.plot ?: "")
        setBackdrop(i.image)
    }

    /** Pi TV's own backdrop, as on Films and Séries */
    fun setBackdrop(url: String?) = main.setBackdrop(url)

    // ---------------------------------------------------------------- cards

    /** a manga as a poster card of Pi TV's rows */
    internal fun item(s: CatalogueSource, m: SManga): Model.Item {
        val i = Model.Item()
        i.kind = Model.SERIES
        i.id = MangaStore.key(s.id, m.url)
        i.name = m.title
        i.image = MangaImages.coverUrl(s.id, m.thumbnail_url)
        i.plot = m.description?.trim()
        i.genre = listOfNotNull(sourceName(s), m.author?.takeIf { it.isNotBlank() }).joinToString(" · ")
        mangas[i.key()] = s to m
        return i
    }

    private fun item(e: MangaStore.Entry, reading: Boolean): Model.Item? {
        val s = Extensions.source(e.source) ?: return null
        val m = SManga.create().apply {
            url = e.url
            title = e.title
            thumbnail_url = e.thumb
        }
        val i = item(s, m)
        if (reading && e.chapterName != null) {
            i.plot = e.chapterName + if (e.pages > 0) "  ·  page ${e.page + 1} / ${e.pages}" else ""
        }
        return i
    }

    /** titles their source marks for adults are left out */
    private fun allowed(m: SManga) = m.contentRating != SManga.ContentRating.Adults

    internal fun sourceName(s: CatalogueSource): String {
        val same = Extensions.installed.values.flatMap { it.sources }.count { it.name == s.name }
        return if (same > 1) "${s.name} (${s.lang.uppercase()})" else s.name
    }

    private val callbacks = object : Rows.Callbacks {
        override fun onFocus(item: Any?) = hero(item)

        override fun onClick(item: Any?) {
            val i = item as? Model.Item ?: return
            val (s, m) = mangas[i.key()] ?: return
            openDetails(s, m)
        }

        override fun onMenu(item: Any?) {
            val i = item as? Model.Item ?: return
            val (s, m) = mangas[i.key()] ?: return
            val now = MangaStore.toggle(MangaStore.Entry.of(s.id, m))
            Toast.makeText(this@MangaPage, if (now) "Ajouté à la bibliothèque" else "Retiré de la bibliothèque", Toast.LENGTH_SHORT).show()
            if (tab == LIBRARY && gridView == null) showTab(LIBRARY, keepFocus = true)
        }

        override fun onAll(row: Rows.Row) = openGrid(row)
    }

    /** a source's catalogue, for its full page: the next pages as the grid goes down */
    private class SourceList(val source: CatalogueSource, val query: String?, val title: String)

    private suspend fun fetch(s: CatalogueSource, query: String?, page: Int): MangasPage = withContext(Dispatchers.IO) {
        withTimeout(45_000) {
            if (query == null) s.getPopularManga(page) else s.getSearchManga(page, query, s.getFilterList())
        }
    }

    // ---------------------------------------------------------------- tabs

    private fun focusBody() {
        val v = gridView ?: pageView ?: return
        val first = v.findViewWithTag<View>("first")
        if (first != null && first.isShown) {
            first.requestFocus()
            return
        }
        val rows = find<Rows>(v)
        if (rows != null && !rows.isEmpty) {
            rows.focusFirst()
            return
        }
        val list = find<RecyclerView>(v)
        if (list != null) {
            (0 until list.childCount).map { list.getChildAt(it) }.firstOrNull { it.isFocusable }?.requestFocus() ?: list.requestFocus()
            return
        }
        v.requestFocus()
    }

    private inline fun <reified T : View> find(v: View): T? = findOf(v, T::class.java)

    private fun <T : View> findOf(v: View, c: Class<T>): T? {
        if (c.isInstance(v)) return c.cast(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) findOf(v.getChildAt(i), c)?.let { return it }
        return null
    }

    private fun showTab(which: Int, keepFocus: Boolean = false) {
        val hadFocus = keepFocus && pageView?.findFocus() != null
        tab = which
        chips.forEach { MangaUi.restyle(it) }
        pageJob?.cancel()
        body.removeAllViews()
        heroItem = null
        setBackdrop(null)
        // Recherche and Extensions: the field first, as on Pi TV's own Recherche page
        heroBox.visibility = if (which == EXTENSIONS || which == SEARCH) View.GONE else View.VISIBLE
        val v = when (which) {
            LIBRARY -> libraryPage()
            EXPLORE -> explorePage()
            SEARCH -> searchPage()
            else -> extensionsPage()
        }
        pageView = v
        body.addView(v, FrameLayout.LayoutParams(-1, -1))
        if (hadFocus) ui.post { focusBody() }
    }

    private fun rowsPage(): Pair<LinearLayout, Rows> {
        val v = LinearLayout(this)
        v.orientation = LinearLayout.VERTICAL
        val rows = Rows(this, callbacks)
        v.addView(rows, LinearLayout.LayoutParams(-1, 0, 1f))
        return v to rows
    }

    private fun libraryPage(): View {
        val (v, rows) = rowsPage()
        val r = ArrayList<Rows.Row>()
        val reading = MangaStore.history().mapNotNull { item(it, true) }
        val lib = MangaStore.library().mapNotNull { item(it, false) }
        r += Rows.Row("Continuer la lecture", Rows.POSTER, reading)
        r += Rows.Row("Ma bibliothèque", Rows.POSTER, lib)
        rows.setRows(r)
        if (rows.isEmpty) {
            setHero("Bibliothèque", "", if (Extensions.installed.isEmpty())
                "Installez d'abord une extension (onglet Extensions), puis cherchez un manga dans Explorer ou Recherche."
            else "Appuyez sur Pause (ou Menu) sur une couverture pour l'ajouter ici. Les mangas commencés apparaissent aussi.")
        } else hero((reading + lib).first())
        return v
    }

    /** a row per source: its popular titles, all asked at once, each shown as it answers */
    private fun explorePage(): View {
        val (v, rows) = rowsPage()
        val sources = Extensions.sources()
        if (sources.isEmpty()) {
            setHero("Explorer", "", "Aucune source : installez une extension dans l'onglet Extensions (et vérifiez les langues choisies).")
            return v
        }
        setHero("Explorer", "${sources.size} sources", "Chargement…")
        loadRows(rows, sources, null)
        return v
    }

    private var lastError: String? = null

    private fun isActive() = pageJob?.isActive == true

    private fun loadRows(rows: Rows, sources: List<CatalogueSource>, query: String?,
                         status: (String) -> Unit = { if (it.isNotEmpty()) setHero(heroTitle.text.toString(), heroMeta.text.toString(), it) }) {
        lastError = null
        val slots = arrayOfNulls<Rows.Row>(sources.size)
        var pending = sources.size
        val gate = Semaphore(4)
        pageJob = scope.launch {
            sources.forEachIndexed { k, s ->
                launch {
                    val page = try {
                        gate.withPermit { fetch(s, query, 1) }
                    } catch (t: Throwable) {
                        // the page left (not a source too slow): quiet
                        if (t is kotlinx.coroutines.CancellationException && t !is kotlinx.coroutines.TimeoutCancellationException) throw t
                        android.util.Log.w("PiTV.Manga", "${s.name} (${s.lang})", t)
                        lastError = "${sourceName(s)} : ${t.message ?: t.javaClass.simpleName}"
                        null
                    }
                    pending--
                    val shown = page?.mangas?.filter { allowed(it) }.orEmpty()
                    if (shown.isNotEmpty()) {
                        val items = shown.map { item(s, it) }
                        val title = sourceName(s) + if (query == null) "  ·  Populaires" else ""
                        slots[k] = Rows.Row(title, Rows.POSTER, items).all(SourceList(s, query, title))
                            .also { if (page?.hasNextPage != true) it.all = null }
                    }
                    val first = rows.isEmpty
                    val f = currentFocus
                    rows.setRows(slots.filterNotNull())
                    if (!rows.isEmpty && first) slots.firstNotNullOfOrNull { it }?.let { hero(it.items[0]) }
                    status(if (!rows.isEmpty) "" else if (pending > 0) "Chargement…" else if (lastError != null) "Aucune source n'a répondu. $lastError" else if (query == null) "Aucune source n'a répondu." else "Aucun résultat pour « $query ».")
                    // the highlight was in the rows, which were just rebuilt: back on them
                    if (f != null && !f.isAttachedToWindow && !rows.isEmpty) rows.focusFirst()
                }
            }
        }
    }

    private fun searchPage(): View {
        val (v, rows) = rowsPage()
        v.setPadding(0, dp(28), 0, 0)
        val q = MangaUi.field(this, "Rechercher un manga, un webtoon…")
        q.tag = "first"
        q.textSize = 18f
        q.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        val d = getDrawable(com.sall.pitv.R.drawable.ic_search)!!.mutate()
        d.setBounds(0, 0, dp(20), dp(20))
        d.setTint(Ui.FAINT)
        q.setCompoundDrawablesRelative(d, null, null, null)
        q.compoundDrawablePadding = dp(12)
        v.addView(q, 0, Ui.margins(dp(520), -2, dp(48), 0, 0, 0))
        // under the field, as on Pi TV's Recherche: what to do, what's happening
        val hint = Ui.text(this, 12f, Ui.FAINT, false)
        hint.setPadding(dp(48), dp(10), dp(48), dp(6))
        hint.text = "Tapez un titre, puis descendez vers les résultats : chaque source répond dans sa rangée."
        v.addView(hint, 1)
        val run = Runnable {
            val s = q.text.toString().trim()
            pageJob?.cancel()
            if (s.length < 2) return@Runnable
            val sources = Extensions.sources()
            hint.text = "Recherche dans ${sources.size} source${if (sources.size > 1) "s" else ""}…"
            rows.setRows(emptyList())
            loadRows(rows, sources, s) { hint.text = it }
        }
        q.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                ui.removeCallbacks(run)
                ui.postDelayed(run, 1200)
            }
        })
        q.setOnEditorActionListener { _, _, _ ->
            ui.removeCallbacks(run)
            run.run()
            ui.postDelayed({ if (!rows.isEmpty) rows.focusFirst() }, 300)
            true
        }
        q.setOnKeyListener { _, key, e ->
            if (e.action == KeyEvent.ACTION_DOWN && key == KeyEvent.KEYCODE_DPAD_DOWN && !rows.isEmpty) {
                rows.focusFirst()
                true
            } else if (e.action == KeyEvent.ACTION_DOWN && key == KeyEvent.KEYCODE_DPAD_UP) {
                chips[tab].requestFocus()
                true
            } else false
        }
        q.setOnClickListener {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.showSoftInput(q, 0)
        }
        return v
    }

    // ---------------------------------------------------------------- a catalogue's full page

    private fun openGrid(r: Rows.Row) {
        val list = r.all as? SourceList ?: return
        gridReturn = currentFocus
        val v = LinearLayout(this)
        v.orientation = LinearLayout.VERTICAL
        val label = Ui.line(this, 15f, Color.WHITE, true)
        label.setPadding(dp(48), 0, dp(48), dp(4))
        v.addView(label)
        var page = 1
        var more = true
        val first = r.items.filterIsInstance<Model.Item>()
        val pager = Grid.Pager { _ ->
            if (!more) return@Pager emptyList()
            page++
            val p = runBlocking { fetch(list.source, list.query, page) }
            more = p.hasNextPage
            p.mangas.filter { allowed(it) }.map { item(list.source, it) }
        }
        val g = Grid(main, first, pager, callbacks)
        g.changed = Runnable { label.text = "${list.title}  ·  ${g.count()}${if (g.loading()) "+" else ""} titres" }
        g.changed.run()
        v.addView(g, LinearLayout.LayoutParams(-1, 0, 1f))
        pageView?.visibility = View.INVISIBLE
        tabsBox.visibility = View.GONE
        body.addView(v, FrameLayout.LayoutParams(-1, -1))
        gridView = v
        g.post { g.focusFirst() }
    }

    private fun closeGrid() {
        body.removeView(gridView)
        gridView = null
        tabsBox.visibility = View.VISIBLE
        pageView?.visibility = View.VISIBLE
        val back = gridReturn
        if (back != null && back.isAttachedToWindow) back.requestFocus() else focusBody()
    }

    // ---------------------------------------------------------------- details

    fun openDetails(s: CatalogueSource, m: SManga) {
        closeDetails(false)
        val d = MangaDetails(this, s, m)
        details = d
        // over the whole screen, menu included, as a film's page
        main.openOverlay(d.view)
        d.focus()
    }

    fun closeDetails(refocus: Boolean) {
        val d = details ?: return
        main.closeOverlay(d.view)
        details = null
        if (tab == LIBRARY && gridView == null) showTab(LIBRARY, keepFocus = false)
        if (refocus) {
            val back = d.returnFocus
            if (back != null && back.isAttachedToWindow) back.requestFocus() else focusBody()
        }
    }

    // ---------------------------------------------------------------- extensions

    private fun extensionsPage(): View = ExtensionsPage(this).view

    internal fun refreshExtensionsTab() {
        if (tab == EXTENSIONS) showTab(EXTENSIONS, keepFocus = true)
    }

    // ---------------------------------------------------------------- keys

    /** Back: the manga's page, then the full catalogue, then the tabs; after them, Pi TV's menu */
    fun back(): Boolean {
        when {
            details != null -> closeDetails(true)
            gridView != null -> closeGrid()
            tabsBox.hasFocus() -> return false
            else -> chips[tab].requestFocus()
        }
        return true
    }

    companion object {
        const val LIBRARY = 0
        const val EXPLORE = 1
        const val SEARCH = 2
        const val EXTENSIONS = 3
        val TABS = listOf("Bibliothèque", "Explorer", "Recherche", "Extensions")
    }
}
