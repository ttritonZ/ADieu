package com.gameadshield

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/** Lists launchable apps (games first) with checkboxes. The ticked ones get ads blocked. */
class GamePickerActivity : Activity() {

    private class Item(val pkg: String, val label: String, val isGame: Boolean, val isBrowser: Boolean, val icon: Drawable?)

    private lateinit var ui: Ui
    private var items: List<Item> = emptyList()
    private var shown: List<Item> = emptyList()
    private val checked = HashSet<String>()
    private lateinit var list: ListView
    private lateinit var summary: TextView
    private lateinit var adapter: Adapter
    private var query = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(8))
        }
        head.addView(ui.text("Choose your apps", 26f, bold = true))
        head.addView(ui.withMargin(ui.text("ADieu blocks ads in the apps you tick. Apps Android lists as games come first.", 14f, Ui.MUTED), top = 2, bottom = 12))

        val search = EditText(this).apply {
            hint = "Search apps"
            textSize = 15f
            setSingleLine()
            setPadding(ui.dp(16), ui.dp(11), ui.dp(16), ui.dp(11))
            background = ui.rounded(Color.WHITE, 24, Ui.LINE)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString().orEmpty().trim().lowercase()
                    applyFilter()
                }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
        }
        head.addView(search)

        // Quick selections. Browsers are left out of "all" on purpose: a browser blocks the very sites it loads.
        val quick = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        quick.addView(ui.chip("All except browsers") { selectWhere { !it.isBrowser } })
        quick.addView(ui.chip("Games only", fill = Ui.LINE, color = Ui.INK) { selectWhere { it.isGame } }, chipMargin())
        quick.addView(ui.chip("None", fill = Ui.LINE, color = Ui.INK) { selectWhere { false } }, chipMargin())
        head.addView(ui.withMargin(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(quick)
        }, top = 10))
        summary = ui.text("", 13f, Ui.MUTED)
        head.addView(ui.withMargin(summary, top = 8))

        adapter = Adapter()
        list = ListView(this).apply {
            divider = null
            setBackgroundColor(Ui.PAGE)
            clipToPadding = false
            setPadding(ui.dp(20), 0, ui.dp(20), ui.dp(16))
            this.adapter = this@GamePickerActivity.adapter
            setOnItemClickListener { _, _, pos, _ ->
                val it = shown[pos]
                if (!checked.add(it.pkg)) checked.remove(it.pkg)
                this@GamePickerActivity.adapter.notifyDataSetChanged()
                updateSummary()
            }
        }
        val done = ui.button("Done") { finish() }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.PAGE)
            addView(head)
            addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(
                LinearLayout(context).apply {
                    setPadding(ui.dp(20), ui.dp(10), ui.dp(20), ui.dp(14))
                    setBackgroundColor(Color.WHITE)
                    addView(done, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                },
            )
        }
        setContentView(root)
        updateSummary()

        Thread {
            val pm = packageManager
            val browsers = browserPackages()
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val seen = HashSet<String>()
            val found = ArrayList<Item>()
            for (ri in pm.queryIntentActivities(launcher, 0)) {
                val ai = ri.activityInfo.applicationInfo
                if (ai.packageName == packageName || !seen.add(ai.packageName)) continue
                val icon = try { ri.loadIcon(pm) } catch (_: Exception) { null }
                found.add(Item(ai.packageName, ri.loadLabel(pm).toString(), Games.isMarked(ai), isBrowser(ai.packageName, browsers), icon))
            }
            found.sortWith(compareBy({ !it.isGame }, { it.label.lowercase() }))
            runOnUiThread { bind(found) }
        }.start()
    }

    private fun chipMargin() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        .apply { marginStart = ui.dp(8) }

    private fun bind(found: List<Item>) {
        items = found
        val saved = Prefs.games(this)
        val firstTime = !Prefs.hasSelection(this)
        checked.clear()
        for (it in found) if (if (firstTime) it.isGame else it.pkg in saved) checked.add(it.pkg)
        applyFilter()
        updateSummary()
    }

    private fun selectWhere(rule: (Item) -> Boolean) {
        checked.clear()
        for (it in items) if (rule(it)) checked.add(it.pkg)
        adapter.notifyDataSetChanged()
        updateSummary()
    }

    private fun applyFilter() {
        shown = if (query.isEmpty()) items else items.filter { it.label.lowercase().contains(query) || it.pkg.contains(query) }
        adapter.notifyDataSetChanged()
    }

    private fun updateSummary() {
        val n = checked.size
        summary.text = if (items.isEmpty()) "Loading your apps\u2026" else "$n ${if (n == 1) "app" else "apps"} selected"
    }

    /** Apps that answer a plain https link: that is what a browser is. Android 11+ needs the matching <queries> entry. */
    private fun browserPackages(): Set<String> {
        val out = HashSet<String>(KNOWN_BROWSERS)
        try {
            val view = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
            for (ri in packageManager.queryIntentActivities(view, 0)) out.add(ri.activityInfo.packageName)
        } catch (_: Exception) {
        }
        return out
    }

    private fun isBrowser(pkg: String, browsers: Set<String>) = pkg in browsers

    override fun onPause() {
        super.onPause()
        if (items.isEmpty()) return // still loading: nothing to save
        Prefs.saveSelection(this, HashSet(checked), items.map { it.pkg }.toSet())
        ShieldService.reload() // rebuild the VPN for the new list if ADieu is running
    }

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = shown[position]
            val row = (convertView as? Row) ?: Row()
            row.bind(item, item.pkg in checked)
            return row
        }
    }

    /** One app row: icon, name, small tags, and a round tick. */
    private inner class Row : LinearLayout(this@GamePickerActivity) {
        private val icon = ImageView(context)
        private val name = ui.text("", 15.5f, Ui.INK, bold = true)
        private val tag = ui.text("", 12f, Ui.MUTED)
        private val tick = TextView(context)

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(12), ui.dp(10), ui.dp(14), ui.dp(10))
            addView(icon, LayoutParams(ui.dp(40), ui.dp(40)))
            addView(ui.stretch(name, tag))
            tick.apply {
                gravity = Gravity.CENTER
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            addView(tick, LayoutParams(ui.dp(26), ui.dp(26)))
            layoutParams = AbsListViewParams()
        }

        private fun AbsListViewParams() = android.widget.AbsListView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        )

        fun bind(item: Item, on: Boolean) {
            icon.setImageDrawable(item.icon)
            name.text = item.label
            tag.text = when {
                item.isBrowser -> "Browser \u00b7 best left off"
                item.isGame -> "Game"
                else -> ""
            }
            tag.visibility = if (tag.text.isEmpty()) View.GONE else View.VISIBLE
            background = ui.rounded(if (on) Ui.GREEN_LIGHT else Color.WHITE, 14, if (on) Ui.GREEN else Ui.LINE)
            tick.text = if (on) "\u2713" else ""
            tick.setTextColor(Color.WHITE)
            tick.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(if (on) Ui.GREEN else Color.WHITE)
                setStroke(ui.dp(2), if (on) Ui.GREEN else Ui.GREY)
            }
        }
    }

    companion object {
        /** Well-known browsers, as a backup for the link check above. */
        private val KNOWN_BROWSERS = setOf(
            "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary", "com.google.android.apps.chrome",
            "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus", "org.mozilla.klar",
            "com.sec.android.app.sbrowser", "com.sec.android.app.sbrowser.beta",
            "com.microsoft.emmx", "com.brave.browser", "com.brave.browser_beta", "com.opera.browser", "com.opera.mini.native",
            "com.opera.gx", "com.duckduckgo.mobile.android", "com.vivaldi.browser", "com.kiwibrowser.browser",
            "com.mi.globalbrowser", "com.android.browser", "com.UCMobile.intl", "com.uc.browser.en", "com.huawei.browser",
            "com.yandex.browser", "org.chromium.chrome", "com.ecosia.android", "org.torproject.torbrowser", "mobi.mgeek.TunnyBrowser",
            "com.cloudmosa.puffinFree", "com.stoutner.privacybrowser.standard", "org.adblockplus.browser", "com.google.android.apps.searchlite",
            "com.oppo.browser", "com.heytap.browser", "com.vivo.browser", "com.transsion.phoenix", "com.hihonor.baidu.browser",
        )
    }
}
