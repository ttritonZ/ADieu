package com.gameadshield

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * First-run tutorial: what ADieu does, how to grant each permission (including the "restricted
 * settings" step Android adds for apps installed from a file), and how to use the floating button.
 * Also reachable any time from the "?" button on the home screen.
 */
class OnboardingActivity : Activity() {

    private class Page(
        val icon: Int,
        val color: Int,
        val title: String,
        val body: String,
        val build: ((LinearLayout) -> Unit)? = null,
    )

    private lateinit var ui: Ui
    private lateinit var pages: List<Page>
    private lateinit var content: FrameLayout
    private lateinit var dots: LinearLayout
    private lateinit var back: TextView
    private lateinit var next: TextView
    private lateinit var skip: TextView
    private var index = 0

    /** Run on every return to the screen so status lines show the permission's current state. */
    private val refreshers = ArrayList<() -> Unit>()
    private var helpFor: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        index = savedInstanceState?.getInt("page") ?: 0

        val l = ArrayList<Page>()
        run {
            l.add(Page(R.drawable.ic_shield, Ui.GREEN, "Say goodbye to ads",
                "ADieu blocks ads inside the apps and games you choose, so nothing interrupts you.\n\nThis quick tour takes about a minute and helps you set everything up."))
            l.add(Page(R.drawable.ic_key, 0xFF1565C0.toInt(), "A private filter on your phone",
                "ADieu sets up a local VPN connection that handles only the apps you pick. It looks at the names of the sites those apps contact and quietly blocks known ad servers.\n\n" +
                    "Nothing is sent to us or anyone else, and your apps' real traffic doesn't go through ADieu. A key icon shows in the status bar while it runs. That's expected."))
            l.add(Page(R.drawable.ic_layers, 0xFF00695C.toInt(), "Pick a protection level",
                "ADieu uses block lists from HaGeZi, downloaded to your phone and refreshed daily. Your own list is always on too. You can change the level any time on the home screen.") { col ->
                for (lv in Level.entries) col.addView(bullet(lv.label + if (lv == Level.DEFAULT) " (recommended)" else "", lv.risk + ". " + lv.blurb))
                col.addView(bullet("Pop-ups and fake sites", "Also blocked by default. You can switch that off on the home screen."))
                col.addView(bullet("Adult (NSFW) sites", "Blocked by default too, using HaGeZi's adult-site list. Switch it off on the home screen if you don't want it."))
            })
            l.add(Page(R.drawable.ic_apps, 0xFF6A1B9A.toInt(), "1. Choose your apps",
                "Pick the apps to protect. Games Android knows about are already ticked. Tick or untick anything you like, and change it again any time.") { col ->
                val status = statusLine { "${Protected.resolve(this).size} apps protected" to Protected.resolve(this).isNotEmpty() }
                col.addView(status)
                col.addView(ui.withMargin(ui.button("Choose apps") {
                    startActivity(Intent(this, GamePickerActivity::class.java))
                }, top = 12))
            })
            l.add(Page(R.drawable.ic_key, 0xFF1565C0.toInt(), "2. Allow the VPN connection",
                "Android will ask you to confirm the VPN connection. Tap OK.\n\nThis is the one required permission: it's how ADieu can filter ad lookups.") { col ->
                col.addView(statusLine { (if (Perms.vpn(this)) "VPN allowed" else "Not allowed yet") to Perms.vpn(this) })
                col.addView(ui.withMargin(ui.button("Allow VPN") { Grants.vpn(this) }, top = 12))
            })
            l.add(Page(R.drawable.ic_layers, 0xFFEF6C00.toInt(), "3. The floating button (optional)",
                "A small round button floats over your apps so you can switch ads on or off with one tap.\n\nIt needs \"Display over other apps\". Tap the button below, find ADieu in the list and switch it on.") { col ->
                col.addView(statusLine { (if (Perms.overlay(this)) "Allowed" else "Not allowed yet") to Perms.overlay(this) })
                col.addView(ui.withMargin(ui.button("Open setting") {
                    helpFor = "Display over other apps"
                    Grants.overlay(this)
                }, top = 12))
                col.addView(ui.withMargin(restrictedTip(), top = 14))
            })
            l.add(Page(R.drawable.ic_insights, 0xFF00897B.toInt(), "4. Show it only in your apps (optional)",
                "With \"Usage access\", ADieu knows which app is open, so the button appears only in the apps you chose and disappears elsewhere.\n\n" +
                    "Without it, ad blocking still works. The button just stays on screen all the time.") { col ->
                col.addView(statusLine { (if (Perms.usage(this)) "Allowed" else "Not allowed yet") to Perms.usage(this) })
                col.addView(ui.withMargin(ui.button("Open setting") {
                    helpFor = "Usage access"
                    Grants.usage(this)
                }, top = 12))
                col.addView(ui.withMargin(restrictedTip(), top = 14))
            })
            l.add(Page(R.drawable.ic_shield, Ui.GREEN, "Using the button",
                "") { col ->
                col.addView(bullet("Tap", "Switch ads on or off. Green shield means ads are blocked, amber crossed shield means ads are allowed."))
                col.addView(bullet("Drag", "Move it anywhere. It snaps to the nearest edge."))
                col.addView(bullet("Idle", "It fades to a faint icon after a moment. Touch it to wake it."))
                col.addView(bullet("Full screen", "It hides during full-screen video and returns afterwards."))
                col.addView(bullet("No button?", "Add the ADieu tile to your Quick Settings panel, or use the buttons in ADieu's notification."))
            })
            l.add(Page(R.drawable.ic_help, 0xFF5D4037.toInt(), "Ads still showing?",
                "Some ads come from an app's own servers, or from sites that aren't on ADieu's list yet.") { col ->
                col.addView(bullet("Find them", "Use the app for a bit, then open the ad domain log from the home screen. It lists the sites each app contacted."))
                col.addView(bullet("Block them", "Tick the ones that serve ads. They are blocked from then on, and you can export the list."))
                col.addView(bullet("Rewarded videos", "Switch to \"Allow ads\" when you want one, then back to \"Block ads\"."))
                col.addView(bullet("Private DNS", "Set it to Off or Automatic in Android's network settings, or ADieu can't see the lookups."))
            })
            l.add(Page(R.drawable.ic_check, Ui.GREEN, "You're all set",
                "Tap Finish, then press \"Turn on ADieu\" on the home screen.\n\nOne last optional thing: notifications show a status line with quick Allow / Block and Turn off buttons.") { col ->
                if (Build.VERSION.SDK_INT >= 33) {
                    col.addView(statusLine { (if (Perms.notifications(this)) "Notifications allowed" else "Notifications off") to Perms.notifications(this) })
                    col.addView(ui.withMargin(ui.button("Allow notifications", filled = false) { Grants.notifications(this) }, top = 12))
                }
            })
        }
        pages = l

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(24), ui.dp(16), ui.dp(24), ui.dp(16))
        }
        skip = ui.text("Skip", 15f, Ui.MUTED, bold = true).apply {
            gravity = Gravity.END
            setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8))
            setOnClickListener { finishTour() }
        }
        root.addView(skip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        dots = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        root.addView(dots, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(28)))

        back = ui.button("Back", filled = false) { go(index - 1) }
        next = ui.button("Next") { if (index == pages.lastIndex) finishTour() else go(index + 1) }
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(back, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(8) })
            addView(next, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ui.dp(8) })
        }
        root.addView(nav)
        setContentView(root)
        show(index)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("page", index)
    }

    override fun onResume() {
        super.onResume()
        Protected.invalidate()
        refreshers.forEach { it() }
        val asked = helpFor
        helpFor = null
        val ok = when (asked) {
            "Display over other apps" -> Perms.overlay(this)
            "Usage access" -> Perms.usage(this)
            else -> true
        }
        if (asked != null && !ok) Grants.showBlockedHelp(this, asked)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        refreshers.forEach { it() }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshers.forEach { it() }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (index > 0) go(index - 1) else finishTour()
    }

    // ---- paging --------------------------------------------------------------------------

    private fun go(to: Int) {
        if (to !in pages.indices) return
        index = to
        show(to)
    }

    private fun finishTour() {
        Prefs.setOnboarded(this, true)
        finish()
    }

    private fun show(i: Int) {
        refreshers.clear()
        val page = pages[i]
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, ui.dp(8), 0, ui.dp(16))
        }
        col.addView(ui.badge(page.icon, page.color, 88).also {
            (it.layoutParams as LinearLayout.LayoutParams).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = ui.dp(22) }
        })
        col.addView(ui.text(page.title, 26f, bold = true).apply { gravity = Gravity.CENTER })
        if (page.body.isNotEmpty()) {
            col.addView(ui.withMargin(ui.text(page.body, 16f, Ui.MUTED).apply { gravity = Gravity.CENTER }, top = 12))
        }
        val extra = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        page.build?.invoke(extra)
        col.addView(ui.withMargin(extra, top = 18))
        refreshers.forEach { it() }

        content.removeAllViews()
        content.addView(ScrollView(this).apply { addView(col) })
        content.alpha = 0f
        content.animate().alpha(1f).setDuration(180).start()

        dots.removeAllViews()
        for (n in pages.indices) {
            dots.addView(View(this).apply {
                background = ui.rounded(if (n == i) Ui.GREEN else Ui.LINE, 8)
                layoutParams = LinearLayout.LayoutParams(ui.dp(if (n == i) 22 else 8), ui.dp(8)).apply {
                    marginStart = ui.dp(4); marginEnd = ui.dp(4)
                }
            })
        }
        back.visibility = if (i == 0) View.INVISIBLE else View.VISIBLE
        next.text = if (i == pages.lastIndex) "Finish" else "Next"
        skip.visibility = if (i == pages.lastIndex) View.INVISIBLE else View.VISIBLE
    }

    // ---- page pieces ---------------------------------------------------------------------

    /** A coloured status line that follows the permission: green with a tick when done, grey otherwise. */
    private fun statusLine(state: () -> Pair<String, Boolean>): TextView {
        val tv = ui.text("", 15f, bold = true).apply { gravity = Gravity.CENTER }
        val update = {
            val (text, ok) = state()
            tv.text = if (ok) "\u2713  $text" else text
            tv.setTextColor(if (ok) Ui.GREEN else Ui.MUTED)
        }
        update()
        refreshers.add(update)
        return tv
    }

    private fun bullet(head: String, body: String): View {
        val h = ui.text(head, 15f, Ui.GREEN_DARK, bold = true)
        val b = ui.text(body, 14.5f, Ui.MUTED)
        return ui.withMargin(
            ui.card(h, b, pad = 14).apply { background = ui.rounded(Color.WHITE, 16, Ui.LINE) },
            bottom = 8,
        )
    }

    /** The "restricted settings" fix, shown on the pages for the two settings Android can lock. */
    private fun restrictedTip(): View = ui.card(
        ui.text("Switch greyed out, or says \"Restricted setting\"?", 14.5f, Ui.AMBER, bold = true),
        ui.gap(6),
        ui.text(
            "Android locks this for apps installed from a file or a browser. To unlock it:\n" +
                "1. Tap Open app info below.\n" +
                "2. Tap the three-dot menu at the top right.\n" +
                "3. Tap \"Allow restricted settings\" and confirm with your PIN or fingerprint.\n" +
                "4. Come back and open the setting again.\n\n" +
                "The menu item may only appear after you've tried the setting once.",
            13.5f, Ui.MUTED,
        ),
        ui.gap(10),
        ui.button("Open app info", filled = false) { Install.openAppInfo(this) },
        pad = 14,
    ).apply { background = ui.rounded(Ui.AMBER_LIGHT, 16) }
}
