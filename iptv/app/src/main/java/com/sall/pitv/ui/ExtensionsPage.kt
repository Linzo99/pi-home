package com.sall.pitv.ui

import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.sall.pitv.manga.Extensions
import com.sall.pitv.manga.MangaStore
import eu.kanade.tachiyomi.source.ConfigurableSource
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * The extensions: those installed (update, settings, remove) and those the repositories offer
 * in the chosen languages, filtered as one types.
 */
internal class ExtensionsPage(private val a: MangaPage) {
    private sealed class Entry {
        class Header(val text: String) : Entry()
        class Ext(val installed: Extensions.Installed?, val remote: Extensions.Remote?) : Entry() {
            val pkg get() = installed?.pkg ?: remote!!.pkg
            val name get() = remote?.name ?: installed!!.name
        }
    }

    val view: LinearLayout = LinearLayout(a)
    private val filter = MangaUi.field(a, "Filtrer les extensions…")
    private val status = Ui.text(a, 12f, Ui.FAINT, false)
    private val list = RecyclerView(a)
    private val entries = ArrayList<Entry>()
    private val busy = HashSet<String>()
    private val langsButton: TextView
    private val reposButton: TextView

    init {
        view.orientation = LinearLayout.VERTICAL
        val bar = LinearLayout(a)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(a.dp(48), a.dp(18), a.dp(48), 0)
        filter.tag = "first"
        bar.addView(filter, Ui.margins(a.dp(300), -2, 0, 0, a.dp(12), 0))
        langsButton = Ui.button(a, 0, "") { chooseLangs() }
        bar.addView(langsButton, Ui.margins(-2, -2, 0, 0, a.dp(10), 0))
        reposButton = Ui.button(a, 0, "") { chooseRepos() }
        bar.addView(reposButton, Ui.margins(-2, -2, 0, 0, a.dp(10), 0))
        bar.addView(Ui.button(a, 0, "Actualiser") { reload() }, Ui.margins(-2, -2, 0, 0, 0, 0))
        view.addView(bar)
        status.setPadding(a.dp(48), a.dp(10), a.dp(48), a.dp(4))
        view.addView(status)
        list.layoutManager = Ui.PinnedLayout(a, RecyclerView.VERTICAL, a.dp(40))
        list.setPadding(a.dp(36), a.dp(4), a.dp(36), a.dp(200))
        list.clipToPadding = false
        list.itemAnimator = null
        list.adapter = Adapter()
        view.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        filter.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, x: Int, y: Int, z: Int) {}
            override fun onTextChanged(s: CharSequence?, x: Int, y: Int, z: Int) {}
            override fun afterTextChanged(s: Editable?) = rebuild()
        })
        filter.setOnKeyListener { _, key, e ->
            if (e.action == KeyEvent.ACTION_DOWN && key == KeyEvent.KEYCODE_DPAD_DOWN) {
                focusList()
                true
            } else false
        }
        filter.setOnClickListener {
            val imm = a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.showSoftInput(filter, 0)
        }
        labels()
        rebuild()
        if (Extensions.available.isEmpty()) reload()
    }

    /** the first extension (the headers can't be highlighted) */
    fun focusList() {
        for (i in 0 until list.childCount) if (list.getChildAt(i).isFocusable) {
            list.getChildAt(i).requestFocus()
            return
        }
    }

    private fun labels() {
        val l = MangaStore.langs()
        langsButton.text = "Langues : " + (if (l.isEmpty()) "toutes" else l.sorted().joinToString(", ") { it.uppercase() })
        reposButton.text = "Dépôts (${MangaStore.repos().size})"
    }

    private fun reload() {
        status.text = "Chargement des dépôts…"
        a.scope.launch {
            Extensions.refresh()
            rebuild()
        }
    }

    private fun matches(name: String): Boolean {
        val f = filter.text.toString().trim().lowercase(Locale.ROOT)
        return f.isEmpty() || name.lowercase(Locale.ROOT).contains(f)
    }

    private fun rebuild() {
        val langs = MangaStore.langs()
        val inst = Extensions.installed.values.filter { !it.nsfw && matches(it.name) }.sortedBy { it.name.lowercase() }
        val avail = Extensions.available.filter { r ->
            r.pkg !in Extensions.installed && !r.nsfw && matches(r.name) &&
                (langs.isEmpty() || r.langs.isEmpty() || r.langs.any { it in langs || it == "all" })
        }
        entries.clear()
        if (inst.isNotEmpty()) {
            entries += Entry.Header("Installées  ·  ${inst.size}")
            inst.forEach { e -> entries += Entry.Ext(e, Extensions.available.firstOrNull { it.pkg == e.pkg }) }
        }
        entries += Entry.Header("Disponibles  ·  ${avail.size}")
        avail.forEach { entries += Entry.Ext(null, it) }
        list.adapter?.notifyDataSetChanged()
        status.text = Extensions.repoError?.let { "Dépôt injoignable : $it" }
            ?: if (Extensions.available.isEmpty()) "Aucun dépôt chargé." else "${Extensions.available.count { !it.nsfw }} extensions dans les dépôts"
    }

    // ---------------------------------------------------------------- actions

    private fun click(e: Entry.Ext) {
        if (e.pkg in busy) return
        val inst = e.installed
        val r = e.remote
        if (inst == null) {
            if (r != null) install(r)
            return
        }
        val opts = ArrayList<Pair<String, () -> Unit>>()
        val upd = Extensions.update(inst)
        if (upd != null) opts += "Mettre à jour (${upd.versionName})" to { install(upd) }
        val langs = MangaStore.langs()
        inst.sources.filterIsInstance<ConfigurableSource>()
            .filter { s -> (s as? eu.kanade.tachiyomi.source.CatalogueSource)?.lang.let { it == null || it in langs || it == "all" || langs.isEmpty() } }
            .take(8)
            .forEach { s -> opts += "Réglages : ${a.sourceName(s as eu.kanade.tachiyomi.source.CatalogueSource)}" to { MangaUi.settings(a, s, a.sourceName(s)) } }
        opts += "Désinstaller" to {
            Extensions.uninstall(inst.pkg)
            Toast.makeText(a, "${inst.name} désinstallée", Toast.LENGTH_SHORT).show()
            rebuild()
        }
        opts += "Annuler" to {}
        val msg = inst.error ?: "Version ${inst.versionName}  ·  ${inst.sources.size} source(s) : " +
            inst.sources.map { it.lang.uppercase() }.distinct().take(12).joinToString(", ")
        MangaUi.choose(a, inst.name, msg, opts)
    }

    private fun install(r: Extensions.Remote) {
        if (!Extensions.canInstall(r)) {
            Toast.makeText(a, "Version d'extension non prise en charge (${r.lib})", Toast.LENGTH_LONG).show()
            return
        }
        busy += r.pkg
        list.adapter?.notifyDataSetChanged()
        a.scope.launch {
            val msg = try {
                val e = Extensions.install(r)
                e.error?.let { "${r.name} : $it" } ?: "${r.name} installée"
            } catch (t: Throwable) {
                "${r.name} : échec (${t.message ?: t.javaClass.simpleName})"
            }
            busy -= r.pkg
            Toast.makeText(a, msg, Toast.LENGTH_LONG).show()
            val focused = a.currentFocus
            rebuild()
            if (focused != null && !focused.isAttachedToWindow) list.post { focusList() }
        }
    }

    private fun chooseLangs() {
        val all = (MangaStore.LANGS + Extensions.available.flatMap { it.langs }).filter { it != "all" && it != "other" }.distinct()
        fun again() {
            val cur = MangaStore.langs()
            MangaUi.choose(a, "Langues", "Les sources et les extensions montrées. Les multilingues (« all ») le sont toujours.",
                listOf("Terminé" to {
                    labels()
                    rebuild()
                }) + all.map { l ->
                    val name = Locale.forLanguageTag(l).getDisplayName(Locale.FRENCH).replaceFirstChar { it.uppercase() }
                    (if (l in cur) "✓ $name" else "    $name") to {
                        MangaStore.setLangs(if (l in cur) cur - l else cur + l)
                        again()
                    }
                })
        }
        again()
    }

    private fun chooseRepos() {
        val repos = MangaStore.repos()
        val opts = ArrayList<Pair<String, () -> Unit>>()
        opts += "Ajouter un dépôt…" to {
            MangaUi.ask(a, "Adresse du dépôt", "", "https://…/index.min.json, index.json ou index.pb") { url ->
                if (url.startsWith("http")) {
                    MangaStore.setRepos(repos + url)
                    labels()
                    reload()
                }
            }
        }
        if (Extensions.KEIYOUSHI !in repos) opts += "Ajouter Keiyoushi" to {
            MangaStore.setRepos(repos + Extensions.KEIYOUSHI)
            labels()
            reload()
        }
        repos.forEach { url ->
            opts += "Retirer « ${MangaStore.repoName(url)} »" to {
                MangaStore.setRepos(repos - url)
                labels()
                reload()
            }
        }
        opts += "Fermer" to {}
        MangaUi.choose(a, "Dépôts d'extensions", "Les extensions viennent de ces dépôts (format Mihon / Tachiyomi).", opts)
    }

    // ---------------------------------------------------------------- the list

    private class Holder(v: View, val icon: ImageView?, val name: TextView, val sub: TextView?, val state: TextView?) : RecyclerView.ViewHolder(v)

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemViewType(pos: Int) = if (entries[pos] is Entry.Header) 0 else 1

        override fun getItemCount() = entries.size

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): Holder {
            if (type == 0) {
                val t = Ui.line(a, 15f, Color.WHITE, true)
                t.setPadding(a.dp(12), a.dp(16), a.dp(12), a.dp(6))
                t.layoutParams = RecyclerView.LayoutParams(-1, -2)
                return Holder(t, null, t, null, null)
            }
            val row = LinearLayout(a)
            row.gravity = Gravity.CENTER_VERTICAL
            row.isFocusable = true
            row.isClickable = true
            row.setPadding(a.dp(12), a.dp(8), a.dp(16), a.dp(8))
            row.layoutParams = RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = a.dp(4) }
            val icon = ImageView(a)
            icon.scaleType = ImageView.ScaleType.FIT_CENTER
            row.addView(icon, LinearLayout.LayoutParams(a.dp(34), a.dp(34)))
            val texts = LinearLayout(a)
            texts.orientation = LinearLayout.VERTICAL
            val name = Ui.line(a, 14f, Color.WHITE, true)
            val sub = Ui.line(a, 11f, Ui.DIM, false)
            texts.addView(name)
            texts.addView(sub, Ui.margins(-1, -2, 0, a.dp(3), 0, 0))
            row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = a.dp(14) })
            val state = Ui.line(a, 12f, Color.WHITE, true)
            state.setPadding(a.dp(14), a.dp(5), a.dp(14), a.dp(5))
            row.addView(state)
            return Holder(row, icon, name, sub, state)
        }

        override fun onBindViewHolder(h: Holder, pos: Int) {
            val en = entries[pos]
            if (en is Entry.Header) {
                h.name.text = en.text
                return
            }
            val e = en as Entry.Ext
            h.name.text = e.name
            val r = e.remote
            val inst = e.installed
            // the chosen languages it has first: MangaDex has forty
            val chosen = MangaStore.langs()
            val langs = (r?.langs ?: inst?.sources?.map { it.lang }.orEmpty()).distinct()
                .sortedBy { if (it in chosen) 0 else if (it == "all") 1 else 2 }
            h.sub!!.text = listOfNotNull(
                "v" + (inst?.versionName ?: r?.versionName),
                langs.take(5).joinToString(" ") { it.uppercase() }.ifEmpty { null }?.let { if (langs.size > 5) "$it  +${langs.size - 5}" else it },
                inst?.error,
            ).joinToString("  ·  ")
            val upd = inst?.let { Extensions.update(it) }
            val label = when {
                e.pkg in busy -> "Installation…"
                inst?.error != null -> "Erreur"
                upd != null -> "Mettre à jour"
                inst != null -> "Installée"
                else -> "Installer"
            }
            h.state!!.text = label
            Images.get(a).load(h.icon, r?.iconUrl, a.dp(34), a.dp(34), true)
            val style = {
                val f = h.itemView.hasFocus()
                h.itemView.background = if (f) Ui.rounded(Color.WHITE, a.dp(12).toFloat()) else null
                h.name.setTextColor(if (f) Color.BLACK else Color.WHITE)
                h.sub.setTextColor(if (f) 0xFF444444.toInt() else Ui.DIM)
                val accent = upd != null || inst?.error != null
                h.state.setTextColor(if (inst != null && !accent) (if (f) 0xFF1E8E3E.toInt() else 0xFF46D369.toInt()) else Color.WHITE)
                h.state.background = if (inst != null && !accent) null else Ui.rounded(if (accent || f) Ui.RED else 0x33FFFFFF, a.dp(14).toFloat())
            }
            style()
            h.itemView.setOnFocusChangeListener { _, _ -> style() }
            h.itemView.setOnClickListener { click(e) }
            h.itemView.setOnKeyListener { _, key, ev ->
                // up from the first one: the filter
                if (ev.action == KeyEvent.ACTION_DOWN && key == KeyEvent.KEYCODE_DPAD_UP && h.bindingAdapterPosition <= 1) {
                    filter.requestFocus()
                    true
                } else false
            }
        }
    }
}
