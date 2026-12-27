package com.gameadshield

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/** Lists launchable apps (games first) with checkboxes. The ticked ones are treated as games. */
class GamePickerActivity : Activity() {

    private class Item(val pkg: String, val label: String, val isGame: Boolean)

    private var items: List<Item> = emptyList()
    private lateinit var list: ListView

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), 0)
        }
        column.addView(TextView(this).apply {
            text = "Pick your apps"
            textSize = 24f
            setTextColor(Color.BLACK)
            setTypeface(typeface, Typeface.BOLD)
        })
        column.addView(TextView(this).apply {
            text = "ADieu blocks ads in the apps you tick. Apps Android lists as games come first."
            textSize = 14f
            setTextColor(0xFF5F6B66.toInt())
            setPadding(0, dp(4), 0, dp(12))
        })
        list = ListView(this).apply { choiceMode = ListView.CHOICE_MODE_MULTIPLE }
        column.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(column)

        Thread {
            val pm = packageManager
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val seen = HashSet<String>()
            val found = ArrayList<Item>()
            for (ri in pm.queryIntentActivities(launcher, 0)) {
                val ai = ri.activityInfo.applicationInfo
                if (ai.packageName == packageName || !seen.add(ai.packageName)) continue
                found.add(Item(ai.packageName, ri.loadLabel(pm).toString(), Games.isMarked(ai)))
            }
            found.sortWith(compareBy({ !it.isGame }, { it.label.lowercase() }))
            runOnUiThread { bind(found) }
        }.start()
    }

    private fun bind(found: List<Item>) {
        items = found
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_multiple_choice, found.map { it.label })
        val saved = Prefs.games(this)
        val firstTime = !Prefs.hasSelection(this)
        found.forEachIndexed { i, item ->
            list.setItemChecked(i, if (firstTime) item.isGame else item.pkg in saved)
        }
    }

    override fun onPause() {
        super.onPause()
        if (items.isEmpty()) return // still loading: nothing to save
        val games = HashSet<String>()
        for (i in items.indices) if (list.isItemChecked(i)) games.add(items[i].pkg)
        Prefs.saveSelection(this, games, items.map { it.pkg }.toSet())
        ShieldService.reload() // rebuild the VPN for the new list if ADieu is running
    }
}
