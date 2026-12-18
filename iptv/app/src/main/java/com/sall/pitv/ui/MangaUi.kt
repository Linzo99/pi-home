package com.sall.pitv.ui

import android.app.Activity
import android.content.Context
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.TwoStatePreference
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.preferenceKey

/** the Mangas screens' small pieces: a choice box, a text box, a source's settings */
internal object MangaUi {
    /** a glass box of buttons over the screen; each closes it and does its thing */
    fun choose(a: Context, title: String, message: String?, options: List<Pair<String, () -> Unit>>) {
        val d = Dialog(a)
        val box = LinearLayout(a)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(Ui.dp(a, 28f), Ui.dp(a, 24f), Ui.dp(a, 28f), Ui.dp(a, 20f))
        box.background = Ui.rounded(0xF01C1C1E.toInt(), Ui.dp(a, 18f).toFloat())
        val t = Ui.text(a, 18f, Color.WHITE, true)
        t.text = title
        box.addView(t, LinearLayout.LayoutParams(Ui.dp(a, 420f), -2))
        if (!message.isNullOrEmpty()) {
            val m = Ui.text(a, 13f, Ui.DIM, false)
            m.text = message
            m.setLineSpacing(Ui.dp(a, 3f).toFloat(), 1f)
            box.addView(m, Ui.margins(Ui.dp(a, 420f), -2, 0, Ui.dp(a, 10f), 0, 0))
        }
        val list = LinearLayout(a)
        list.orientation = LinearLayout.VERTICAL
        for ((label, act) in options) {
            val b = Ui.button(a, 0, label) {
                d.dismiss()
                act()
            }
            list.addView(b, Ui.margins(-1, -2, 0, Ui.dp(a, 8f), 0, 0))
        }
        val scroll = ScrollView(a)
        scroll.addView(list)
        scroll.isVerticalScrollBarEnabled = false
        box.addView(scroll, Ui.margins(-1, -2, 0, Ui.dp(a, 10f), 0, 0))
        d.setContentView(box)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.show()
        list.getChildAt(0)?.requestFocus()
    }

    /** a line of text to type, the TV's keyboard opening on it */
    fun ask(a: Context, title: String, value: String, hint: String, done: (String) -> Unit) {
        val d = Dialog(a)
        val box = LinearLayout(a)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(Ui.dp(a, 28f), Ui.dp(a, 24f), Ui.dp(a, 28f), Ui.dp(a, 20f))
        box.background = Ui.rounded(0xF01C1C1E.toInt(), Ui.dp(a, 18f).toFloat())
        val t = Ui.text(a, 18f, Color.WHITE, true)
        t.text = title
        box.addView(t, LinearLayout.LayoutParams(Ui.dp(a, 460f), -2))
        val q = field(a, hint)
        q.setText(value)
        q.setSelection(value.length)
        box.addView(q, Ui.margins(-1, -2, 0, Ui.dp(a, 14f), 0, 0))
        val ok = Ui.button(a, 0, "Valider") {
            d.dismiss()
            done(q.text.toString().trim())
        }
        q.setOnEditorActionListener { _, _, _ ->
            ok.performClick()
            true
        }
        box.addView(ok, Ui.margins(-2, -2, 0, Ui.dp(a, 12f), 0, 0))
        d.setContentView(box)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.show()
        q.requestFocus()
    }

    /** a text box in Pi TV's look */
    fun field(a: Context, hint: String): EditText {
        val q = EditText(a)
        q.hint = hint
        q.setHintTextColor(Ui.FAINT)
        q.setTextColor(Color.WHITE)
        q.textSize = 16f
        q.isSingleLine = true
        q.imeOptions = EditorInfo.IME_ACTION_DONE
        q.background = Ui.rounded(0xFF262626.toInt(), Ui.dp(a, 8f).toFloat())
        q.setPadding(Ui.dp(a, 16f), Ui.dp(a, 10f), Ui.dp(a, 16f), Ui.dp(a, 10f))
        q.setOnFocusChangeListener { _, has ->
            q.background = Ui.rounded(if (has) 0xFF333333.toInt() else 0xFF262626.toInt(), Ui.dp(a, 8f).toFloat())
        }
        return q
    }

    /** a chip: white when highlighted, glass when [on] */
    fun chip(a: Context, label: String, on: () -> Boolean, click: () -> Unit): TextView {
        val t = Ui.line(a, 14f, Color.WHITE, true)
        t.text = label
        t.setPadding(Ui.dp(a, 18f), Ui.dp(a, 7f), Ui.dp(a, 18f), Ui.dp(a, 7f))
        t.isFocusable = true
        t.isClickable = true
        val style = {
            val f = t.hasFocus()
            t.setTextColor(if (f) Color.BLACK else if (on()) Color.WHITE else Ui.DIM)
            t.background = Ui.chip(a, f, on())
        }
        t.setOnFocusChangeListener { _, _ -> style() }
        t.setOnClickListener {
            click()
            style()
        }
        t.tag = style
        style()
        return t
    }

    @Suppress("UNCHECKED_CAST")
    fun restyle(v: View) {
        (v.tag as? () -> Unit)?.invoke()
    }

    // ---------------------------------------------------------------- a source's settings

    /**
     * a source's settings (language, image quality, …): the extension fills a PreferenceScreen,
     * shown here as a list of buttons, each opening its choices
     */
    fun settings(a: Context, source: ConfigurableSource, title: String) {
        val ctx = android.view.ContextThemeWrapper(a, androidx.preference.R.style.PreferenceThemeOverlay)
        val pm = PreferenceManager(ctx)
        pm.sharedPreferencesName = source.preferenceKey()
        val screen = pm.createPreferenceScreen(ctx)
        try {
            source.setupPreferenceScreen(screen)
        } catch (t: Throwable) {
            choose(a, title, "Les réglages de cette source n'ont pas pu s'ouvrir : ${t.message}", listOf("OK" to {}))
            return
        }
        val prefs = ArrayList<Preference>()
        fun walk(g: PreferenceGroup) {
            for (i in 0 until g.preferenceCount) {
                val p = g.getPreference(i)
                if (p is PreferenceGroup) walk(p) else if (p.isVisible) prefs += p
            }
        }
        walk(screen)
        if (prefs.isEmpty()) {
            choose(a, title, "Cette source n'a pas de réglages.", listOf("OK" to {}))
            return
        }
        fun show() {
            choose(a, title, "Les réglages de la source (ils valent pour ses prochaines pages).", prefs.map { p ->
                "${p.title} : ${value(p)}" to { edit(a, p) { show() } }
            } + ("Fermer" to {}))
        }
        show()
    }

    private fun value(p: Preference): String = when (p) {
        is ListPreference -> p.entry?.toString() ?: p.value ?: "—"
        is MultiSelectListPreference -> p.values.mapNotNull { v ->
            val i = p.entryValues?.indexOf(v) ?: -1
            if (i >= 0) p.entries[i].toString() else v
        }.joinToString(", ").ifEmpty { "aucun" }
        is TwoStatePreference -> if (p.isChecked) "oui" else "non"
        is EditTextPreference -> p.text?.ifEmpty { null } ?: "—"
        else -> p.summary?.toString() ?: ""
    }

    private fun edit(a: Context, p: Preference, then: () -> Unit) {
        when (p) {
            is ListPreference -> {
                val values = p.entryValues ?: return then()
                choose(a, p.title.toString(), null, p.entries.mapIndexed { i, e ->
                    (if (values[i] == p.value) "✓ $e" else e.toString()) to {
                        val v = values[i].toString()
                        if (p.callChangeListener(v)) p.value = v
                        then()
                    }
                })
            }
            is MultiSelectListPreference -> {
                val values = p.entryValues ?: return then()
                fun again() {
                    choose(a, p.title.toString(), "Cochez ou décochez, puis Terminé.", p.entries.mapIndexed { i, e ->
                        val v = values[i].toString()
                        (if (v in p.values) "✓ $e" else e.toString()) to {
                            val s = p.values.toMutableSet()
                            if (!s.remove(v)) s.add(v)
                            if (p.callChangeListener(s)) p.values = s
                            again()
                        }
                    } + ("Terminé" to then))
                }
                again()
            }
            is TwoStatePreference -> {
                val v = !p.isChecked
                if (p.callChangeListener(v)) p.isChecked = v
                then()
            }
            is EditTextPreference -> ask(a, p.title.toString(), p.text.orEmpty(), p.dialogMessage?.toString() ?: "") { v ->
                if (p.callChangeListener(v)) p.text = v
                then()
            }
            else -> then()
        }
    }

    /** Back closes the box: given to dialogs' key listener */
    fun backCloses(d: Dialog) = d.setOnKeyListener { _, k, e ->
        if (k == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) {
            d.dismiss()
            true
        } else false
    }

    fun lp(w: Int, h: Int, g: Int = Gravity.NO_GRAVITY) = android.widget.FrameLayout.LayoutParams(w, h, g)

    fun gone(v: View?, gone: Boolean) {
        v?.visibility = if (gone) View.GONE else View.VISIBLE
    }

    fun clear(v: ViewGroup) = v.removeAllViews()
}
