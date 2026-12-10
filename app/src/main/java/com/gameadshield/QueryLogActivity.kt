package com.gameadshield

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.io.IOException

/**
 * Shows the domains apps looked up while ADieu was active. Tick a domain once you have confirmed
 * it serves ads: it is blocked from the next lookup on and kept for your next app update.
 * Untick to stop blocking it. The search box narrows the list; Export saves it as a .txt file.
 */
class QueryLogActivity : Activity() {

    private enum class Filter { UNCHECKED, CHECKED, ALL }

    private var filter = Filter.UNCHECKED
    private var query = ""
    private var rows: List<DomainLog.Entry> = emptyList()
    private var pendingExport: String? = null
    private val gameLabels = HashMap<String, String>()
    private val tabs = HashMap<Filter, Button>()

    private lateinit var search: EditText
    private lateinit var list: ListView
    private lateinit var empty: TextView

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        QueryLog.init(applicationContext)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), 0)
        }
        column.addView(TextView(this).apply {
            text = "Ad domain log"
            textSize = 24f
            setTextColor(Color.BLACK)
            setTypeface(typeface, Typeface.BOLD)
        })
        column.addView(TextView(this).apply {
            text = "Websites your apps contacted while ADieu was on. Tick one when you are sure it serves ads - " +
                "it is blocked from then on. Untick to unblock. Don't tick anything an app needs to run, like login or saving."
            textSize = 13.5f
            setTextColor(0xFF5F6B66.toInt())
            setPadding(0, dp(4), 0, dp(10))
        })

        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (f in Filter.entries) {
            val b = Button(this).apply {
                isAllCaps = false
                setOnClickListener {
                    filter = f
                    refresh()
                }
            }
            tabs[f] = b
            tabRow.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        column.addView(tabRow)

        search = EditText(this).apply {
            hint = "Search domains"
            isSingleLine = true
            textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString()?.trim()?.lowercase().orEmpty()
                    refresh()
                }
            })
            setOnEditorActionListener { v, _, _ ->
                hideKeyboard(v)
                true
            }
        }
        column.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actionRow.addView(actionButton("Export .txt") { chooseExport() })
        actionRow.addView(actionButton("Copy checked") { copyChecked() })
        actionRow.addView(actionButton("Clear unchecked") { confirmClear() })
        column.addView(actionRow)

        empty = TextView(this).apply {
            textSize = 15f
            setTextColor(0xFF5F6B66.toInt())
            setPadding(dp(8), dp(24), dp(8), 0)
            visibility = View.GONE
        }
        column.addView(empty)

        list = ListView(this)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            val e = rows[position]
            QueryLog.setChecked(e.domain, !e.checked)
            val msg = if (e.checked) "Stopped blocking ${e.domain}" else "Blocking ${e.domain} from now on"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            refresh()
        }
        column.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(column)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onPause() {
        super.onPause()
        QueryLog.flush()
    }

    // ---- list ----------------------------------------------------------------------------

    private fun refresh() {
        val unchecked = QueryLog.countUnchecked()
        val checked = QueryLog.countChecked()
        val base = when (filter) {
            Filter.UNCHECKED -> QueryLog.entries(false)
            Filter.CHECKED -> QueryLog.entries(true)
            Filter.ALL -> QueryLog.entries(null)
        }
        rows = if (query.isEmpty()) base else base.filter { it.domain.contains(query) }

        tabs[Filter.UNCHECKED]!!.text = "Unchecked ($unchecked)"
        tabs[Filter.CHECKED]!!.text = "Checked ($checked)"
        tabs[Filter.ALL]!!.text = "All (${unchecked + checked})"
        for ((f, b) in tabs) b.setTypeface(null, if (f == filter) Typeface.BOLD else Typeface.NORMAL)

        empty.text = when {
            query.isNotEmpty() -> "No domains match \"$query\"."
            filter == Filter.CHECKED -> "No confirmed ad domains yet."
            else -> "Nothing here yet. Use an app with ADieu on, then come back."
        }
        empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        list.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        adapter.notifyDataSetChanged()
    }

    private fun hideKeyboard(v: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(v.windowToken, 0)
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? LinearLayout) ?: makeRow()
            val e = rows[position]
            val box = row.getChildAt(0) as CheckBox
            val texts = row.getChildAt(1) as LinearLayout
            val title = texts.getChildAt(0) as TextView
            val sub = texts.getChildAt(1) as TextView
            box.isChecked = e.checked
            title.text = e.domain
            title.setTextColor(if (e.checked) 0xFF1B5E20.toInt() else Color.BLACK)
            sub.text = subtitle(e)
            return row
        }
    }

    private fun makeRow(): LinearLayout {
        val box = CheckBox(this).apply {
            isClickable = false // taps are handled by the row so the whole line is a target
            isFocusable = false
        }
        val title = TextView(this).apply {
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
        }
        val sub = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFF5F6B66.toInt())
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(sub)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            addView(box)
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(4)
            })
        }
    }

    private fun subtitle(e: DomainLog.Entry): String {
        val parts = ArrayList<String>()
        parts.add("seen ${e.count}x")
        if (e.game.isNotEmpty()) parts.add(labelOf(e.game))
        parts.add(
            DateUtils.getRelativeTimeSpanString(e.lastSeen, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(),
        )
        return parts.joinToString(" · ")
    }

    private fun labelOf(pkg: String): String = gameLabels.getOrPut(pkg) {
        try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    // ---- actions -------------------------------------------------------------------------

    private fun actionButton(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 12.5f
        setOnClickListener { onClick() }
    }.also {
        it.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun chooseExport() {
        val checked = QueryLog.countChecked()
        val unchecked = QueryLog.countUnchecked()
        if (checked + unchecked == 0) {
            toast("The log is empty")
            return
        }
        val kinds = listOf(DomainLog.ExportKind.CHECKED, DomainLog.ExportKind.UNCHECKED, DomainLog.ExportKind.BOTH)
        val labels = arrayOf("Checked ($checked)", "Unchecked ($unchecked)", "Both lists in one file")
        AlertDialog.Builder(this)
            .setTitle("Save as .txt")
            .setItems(labels) { _, i -> export(kinds[i]) }
            .show()
    }

    /** Opens the system "save file" screen, so the person picks the folder or Drive account; no storage permission needed. */
    private fun export(kind: DomainLog.ExportKind) {
        if (kind == DomainLog.ExportKind.CHECKED && QueryLog.countChecked() == 0) {
            toast("Nothing checked yet")
            return
        }
        if (kind == DomainLog.ExportKind.UNCHECKED && QueryLog.countUnchecked() == 0) {
            toast("No unchecked domains")
            return
        }
        val text = QueryLog.exportText(kind)
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TITLE, QueryLog.exportFileName(kind))
        pendingExport = text
        try {
            startActivityForResult(intent, REQ_EXPORT)
        } catch (_: ActivityNotFoundException) {
            pendingExport = null
            share(text) // no file picker on this phone: fall back to the share sheet
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_EXPORT) return
        val text = pendingExport
        pendingExport = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || text == null) return
        try {
            val out = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no output stream")
            out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            toast("Saved")
        } catch (_: IOException) {
            toast("Couldn't save the file")
        } catch (_: SecurityException) {
            toast("Couldn't save the file")
        }
    }

    private fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "ADieu - ad domains")
            .putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, "Share domains"))
    }

    private fun copyChecked() {
        val n = QueryLog.countChecked()
        if (n == 0) {
            toast("Nothing checked yet")
            return
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Ad domains", QueryLog.exportText()))
        toast("Copied $n domains")
    }

    private fun confirmClear() {
        val n = QueryLog.countUnchecked()
        if (n == 0) {
            toast("No unchecked domains to clear")
            return
        }
        AlertDialog.Builder(this)
            .setMessage("Remove $n unchecked domains from the log? Checked domains are kept.")
            .setPositiveButton("Clear") { _, _ ->
                QueryLog.clearUnchecked()
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private companion object {
        const val REQ_EXPORT = 1
    }
}
