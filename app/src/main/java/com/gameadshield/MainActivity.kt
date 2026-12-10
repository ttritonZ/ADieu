package com.gameadshield

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Setup screen: three permissions, a master switch, and the game picker. */
class MainActivity : Activity() {

    private class Step(val done: () -> Boolean, val button: Button, val doneLabel: TextView)

    private val steps = ArrayList<Step>()
    private lateinit var master: Switch
    private lateinit var statusText: TextView
    private lateinit var gamesButton: Button
    private lateinit var logButton: Button
    private var syncing = false

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        QueryLog.init(applicationContext)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(32))
        }

        column.addView(label("ADieu", 28f, bold = true))
        column.addView(label("Say goodbye to ads in the apps you choose.", 15f, color = GRAY).also { margin(it, bottom = 16) })

        // Master switch
        master = Switch(this).apply {
            text = "Turn on ADieu"
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
        }
        statusText = label("", 14f, color = GRAY)
        column.addView(card(master, statusText))
        master.setOnCheckedChangeListener { _, on ->
            if (syncing) return@setOnCheckedChangeListener
            if (on) {
                if (!Perms.allGranted(this)) {
                    Toast.makeText(this, "Finish the setup steps below first", Toast.LENGTH_SHORT).show()
                    setMaster(false)
                    return@setOnCheckedChangeListener
                }
                Prefs.setEnabled(this, true)
                ShieldService.start(this)
            } else {
                Prefs.setEnabled(this, false)
                ShieldService.stop(this)
            }
            refresh()
        }

        // Setup steps
        column.addView(label("Setup", 18f, bold = true).also { margin(it, top = 20, bottom = 8) })
        addStep(column, "Display over other apps", "Lets the shield head float on top of your apps.", Perms::overlay) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        addStep(column, "Usage access", "Lets the app notice when one of your chosen apps is open. It reads nothing else.", Perms::usage) {
            try {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName")))
            } catch (_: ActivityNotFoundException) {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
        }
        addStep(column, "VPN connection", "Used only as a local DNS filter on this phone. Game traffic does not pass through it.", Perms::vpn) {
            val intent = VpnService.prepare(this)
            if (intent != null) startActivityForResult(intent, REQ_VPN) else refresh()
        }
        if (Build.VERSION.SDK_INT >= 33) {
            addStep(column, "Notifications (optional)", "Shows a small status line while the shield is running.", Perms::notifications) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
            }
        }

        // Games
        column.addView(label("Apps", 18f, bold = true).also { margin(it, top = 20, bottom = 8) })
        gamesButton = Button(this).apply {
            setOnClickListener { startActivity(Intent(this@MainActivity, GamePickerActivity::class.java)) }
        }
        val auto = Switch(this).apply {
            text = "Also protect apps that Android lists as games"
            isChecked = Prefs.autoDetect(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Prefs.setAutoDetect(this@MainActivity, on) }
        }
        column.addView(card(gamesButton, auto))

        // Floating head
        column.addView(label("Floating head", 18f, bold = true).also { margin(it, top = 20, bottom = 8) })
        val hideFull = Switch(this).apply {
            text = "Hide in full-screen video"
            isChecked = Prefs.hideInFullscreen(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Prefs.setHideInFullscreen(this@MainActivity, on) }
        }
        column.addView(
            card(
                hideFull,
                note("The head fades to a faint icon when idle; touch it to wake it. Apps that Android lists as games keep the head in full screen, because games always run full screen."),
            ),
        )

        // Ad domain log
        column.addView(label("Ad domains", 18f, bold = true).also { margin(it, top = 20, bottom = 8) })
        logButton = Button(this).apply {
            isAllCaps = false
            setOnClickListener { startActivity(Intent(this@MainActivity, QueryLogActivity::class.java)) }
        }
        column.addView(
            card(
                note("Still seeing ads in an app? Use it with ADieu on, then open the log to see which websites it contacted. Tick the ones that serve ads and they are blocked from then on."),
                logButton,
            ),
        )

        // Notes
        column.addView(label("Good to know", 18f, bold = true).also { margin(it, top = 20, bottom = 8) })
        column.addView(
            card(
                note("Ads are blocked by filtering DNS lookups. That covers most ad networks, but ads delivered from a game's own servers can't be stopped this way."),
                note("Set Private DNS to Off or Automatic (Settings > Network). A fixed Private DNS host bypasses the filter."),
                note("Only one VPN can run at a time. Starting another VPN app pauses this one."),
                note("Rewarded videos may stop paying out while ads are blocked. Tap the shield head and switch on \"Allow ads\" when you want one."),
            ),
        )

        setContentView(ScrollView(this).apply { addView(column) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
        // Self-heal: switched on and fully set up, but the service is not running (e.g. after an update).
        if (Prefs.enabled(this) && Perms.allGranted(this) && !ShieldService.running) {
            ShieldService.start(this)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        refresh()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    // ---- state ---------------------------------------------------------------------------

    private fun refresh() {
        for (s in steps) {
            val ok = s.done()
            s.button.visibility = if (ok) View.GONE else View.VISIBLE
            s.doneLabel.visibility = if (ok) View.VISIBLE else View.GONE
        }
        val ready = Perms.allGranted(this)
        val on = Prefs.enabled(this) && ready
        setMaster(on)
        statusText.text = when {
            !ready -> "Finish the setup steps below to switch this on."
            on -> "On. Ads are blocked while one of your chosen apps is in front."
            else -> "Off."
        }
        val count = Prefs.games(this).size
        gamesButton.text = if (Prefs.hasSelection(this)) "Choose apps ($count selected)" else "Choose apps"
        logButton.text = "Ad domain log (${QueryLog.countUnchecked()} to review, ${QueryLog.countChecked()} blocked)"
    }

    private fun setMaster(on: Boolean) {
        syncing = true
        master.isChecked = on
        syncing = false
    }

    // ---- small view helpers --------------------------------------------------------------

    private fun addStep(parent: LinearLayout, title: String, desc: String, done: (android.content.Context) -> Boolean, grant: () -> Unit) {
        val button = Button(this).apply {
            text = "Grant"
            setOnClickListener { grant() }
        }
        val doneLabel = label("Done", 14f, bold = true, color = 0xFF2E7D32.toInt())
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(title, 16f, bold = true))
            addView(label(desc, 13f, color = GRAY))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(button)
            addView(doneLabel)
        }
        steps.add(Step({ done(this) }, button, doneLabel))
        parent.addView(card(row).also { margin(it, bottom = 8) })
    }

    private fun label(text: String, size: Float, bold: Boolean = false, color: Int = Color.BLACK) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun note(text: String) = label(text, 13.5f, color = 0xFF37474F.toInt()).also { margin(it, bottom = 8) }

    private fun card(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(Color.WHITE)
            setStroke(dp(1), 0xFFE0E4E1.toInt())
        }
        views.forEach { addView(it) }
    }

    private fun margin(v: View, top: Int = 0, bottom: Int = 0) {
        v.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
        }
    }

    private companion object {
        const val REQ_VPN = 1
        const val REQ_NOTIF = 2
        const val GRAY = 0xFF5F6B66.toInt()
    }
}
