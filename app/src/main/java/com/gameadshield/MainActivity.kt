package com.gameadshield

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Home screen: one big on/off card, a short setup checklist, and a few settings. */
class MainActivity : Activity() {

    private class Step(
        val title: String,
        val optional: Boolean,
        val done: () -> Boolean,
        val action: TextView,
        val doneLabel: TextView,
        val badge: View,
    )

    private lateinit var ui: Ui
    private val handler = Handler(Looper.getMainLooper())
    private val steps = ArrayList<Step>()

    private lateinit var hero: LinearLayout
    private lateinit var heroTitle: TextView
    private lateinit var heroSub: TextView
    private lateinit var heroButton: TextView
    private lateinit var segment: LinearLayout
    private lateinit var segBlock: TextView
    private lateinit var segAllow: TextView
    private lateinit var setupTitle: TextView
    private lateinit var sideloadCard: LinearLayout
    private lateinit var appsSummary: TextView
    private lateinit var logButton: TextView
    private lateinit var logSummary: TextView
    private val levelRows = LinkedHashMap<Level, LevelRow>()
    private lateinit var listStatus: TextView
    private lateinit var updateButton: TextView
    private var lastListTry = 0L
    private val pollRunnable = Runnable { refresh() }

    private class LevelRow(val root: LinearLayout, val dot: View, val name: TextView)

    /** Title of the permission step the person just tapped Grant on; checked when they come back. */
    private var helpFor: String? = null

    /** The person tapped Block ads but the VPN needed approving first; finish the switch once they approve. */
    private var wantBlockAfterConsent = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        QueryLog.init(applicationContext)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(36))
        }

        // Header
        val help = ui.badge(R.drawable.ic_help, Ui.GREEN, 40).apply {
            isClickable = true
            contentDescription = "How to use ADieu"
            setOnClickListener { startActivity(Intent(this@MainActivity, OnboardingActivity::class.java)) }
        }
        val titles = ui.stretch(
            ui.text("ADieu", 30f, bold = true),
            ui.text("Say goodbye to ads in the apps you choose.", 14f, Ui.MUTED),
        ).apply { (layoutParams as LinearLayout.LayoutParams).marginStart = 0 }
        column.addView(ui.row(titles, help))

        // Hero card
        heroTitle = ui.text("", 24f, Color.WHITE, bold = true)
        heroSub = ui.text("", 14.5f, 0xDDFFFFFF.toInt())
        heroButton = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(ui.dp(20), ui.dp(13), ui.dp(20), ui.dp(13))
            isClickable = true
            setOnClickListener { onMasterTapped() }
        }
        segBlock = segmentLabel("Block ads") { setBlocking(true) }
        segAllow = segmentLabel("Allow ads") { setBlocking(false) }
        segment = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
            background = ui.rounded(0x33000000, 26)
            addView(segBlock, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(segAllow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(22), ui.dp(22), ui.dp(22), ui.dp(22))
            addView(heroTitle)
            addView(ui.gap(4))
            addView(heroSub)
            addView(ui.gap(16))
            addView(segment)
            addView(ui.gap(12))
            addView(heroButton)
        }
        column.addView(ui.withMargin(hero, top = 18))

        // Installed from a file? Show the restricted-settings tip, only while it matters.
        sideloadCard = ui.card(
            ui.text("Installed from a file?", 15f, bold = true),
            ui.gap(4),
            ui.text(
                "Android blocks \"Display over other apps\" and \"Usage access\" for apps installed from a browser, chat app or file manager. " +
                    "If a Grant button doesn't work: open App info, tap the three-dot menu at the top right, choose " +
                    "\"Allow restricted settings\", then come back and try again.",
                13.5f, Ui.MUTED,
            ),
            ui.gap(10),
            ui.button("Open app info", filled = false) { Install.openAppInfo(this) },
        ).apply { visibility = View.GONE }
        column.addView(ui.withMargin(sideloadCard, top = 14))

        // Setup checklist
        setupTitle = ui.title("Set up")
        column.addView(setupTitle)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addStep(list, "VPN connection", "Required. ADieu uses a local VPN only to filter ad lookups. Your traffic stays on your phone.",
            optional = false, icon = R.drawable.ic_key, done = Perms::vpn, label = "Allow") { Grants.vpn(this) }
        addStep(list, "Apps to protect", "Required. Ads are blocked only in the apps you choose.",
            optional = false, icon = R.drawable.ic_apps, done = { Protected.resolve(it).isNotEmpty() }, label = "Choose") {
            startActivity(Intent(this, GamePickerActivity::class.java))
        }
        addStep(list, "Floating button", "Optional. A round button over your apps to switch ads on or off.",
            optional = true, icon = R.drawable.ic_layers, done = Perms::overlay, label = "Grant", helpIfBlocked = true) { Grants.overlay(this) }
        addStep(list, "Show it only in your apps", "Optional. Usage access lets the button appear only in the apps you chose.",
            optional = true, icon = R.drawable.ic_insights, done = Perms::usage, label = "Grant", helpIfBlocked = true) { Grants.usage(this) }
        if (Build.VERSION.SDK_INT >= 33) {
            addStep(list, "Notifications", "Optional. A status line with ads on/off and turn-off buttons.",
                optional = true, icon = R.drawable.ic_bell, done = Perms::notifications, label = "Allow") { Grants.notifications(this) }
        }
        column.addView(list)

        // Protection level
        column.addView(ui.title("Protection level"))
        column.addView(buildLevels())

        // Apps
        column.addView(ui.title("Apps"))
        appsSummary = ui.text("", 14.5f, Ui.MUTED)
        val autoSwitch = Switch(this).apply {
            text = "Also protect apps that Android lists as games"
            textSize = 14.5f
            isChecked = Prefs.autoDetect(this@MainActivity)
            setOnCheckedChangeListener { _, on ->
                Prefs.setAutoDetect(this@MainActivity, on)
                ShieldService.reload()
                refresh()
            }
        }
        column.addView(
            ui.card(
                appsSummary,
                ui.gap(10),
                ui.button("Choose apps") { startActivity(Intent(this, GamePickerActivity::class.java)) },
                ui.gap(14),
                autoSwitch,
            ),
        )

        // Floating button settings
        column.addView(ui.title("Floating button"))
        val hideFull = Switch(this).apply {
            text = "Hide it in full-screen video"
            textSize = 14.5f
            isChecked = Prefs.hideInFullscreen(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Prefs.setHideInFullscreen(this@MainActivity, on) }
        }
        column.addView(
            ui.card(
                hideFull,
                ui.gap(6),
                ui.text(
                    "Tap the button to switch ads on or off, and drag it anywhere. It fades when idle. Games keep it visible, because games always run full screen. " +
                        "You can also add the ADieu tile to your Quick Settings panel.",
                    13.5f, Ui.MUTED,
                ),
            ),
        )

        // Ad domain log
        column.addView(ui.title("Still seeing ads?"))
        logSummary = ui.text("", 14f, Ui.INK, bold = true)
        logButton = ui.button("Domain Log Review", filled = false) {
            startActivity(Intent(this, QueryLogActivity::class.java))
        }
        column.addView(
            ui.card(
                ui.text(
                    "Use the app with ADieu on, then open the log to see which sites it contacted. Tick the ones that serve ads and they are blocked from then on.",
                    13.5f, Ui.MUTED,
                ),
                ui.gap(8),
                logSummary,
                ui.gap(10),
                logButton,
            ),
        )

        // Notes
        column.addView(ui.title("Good to know"))
        column.addView(
            ui.card(
                note("Ads are blocked by filtering DNS lookups. That covers most ad networks, but ads delivered from an app's own servers can't be stopped this way."),
                note("Set Private DNS to Off or Automatic (Settings > Network). A fixed Private DNS host bypasses the filter."),
                note("Only one VPN can run at a time. Starting another VPN app pauses ADieu."),
                note("Rewarded videos may stop paying out while ads are blocked. Switch to \"Allow ads\" when you want one."),
            ),
        )

        setContentView(ScrollView(this).apply {
            isFillViewport = true
            addView(column)
        })

        if (!Prefs.onboarded(this)) startActivity(Intent(this, OnboardingActivity::class.java))
    }

    override fun onResume() {
        super.onResume()
        val asked = helpFor
        helpFor = null
        Protected.invalidate()
        refresh()
        if (asked != null && steps.any { it.title == asked && !it.done() }) Grants.showBlockedHelp(this, asked)
        // Self-heal: switched on and set up, but the service is not running (e.g. after an update).
        if (Prefs.enabled(this) && Perms.allGranted(this) && !ShieldService.running) ShieldService.start(this)
        // Fetch the HaGeZi lists when they are missing or a day old (the running service also does this).
        val now = android.os.SystemClock.elapsedRealtime()
        if (ListUpdater.isStale(this) && !ListUpdater.busy && (lastListTry == 0L || now - lastListTry > 30 * 60 * 1000L)) {
            lastListTry = now
            startListUpdate()
        }
        // ...and the other way round: switched off, but the VPN is still up. Shut it down.
        if (!Prefs.enabled(this) && ShieldService.running) ShieldService.stop(this)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == Grants.REQ_VPN) {
            if (resultCode != RESULT_OK) {
                Toast.makeText(this, "ADieu needs the VPN permission to filter ads.", Toast.LENGTH_SHORT).show()
            } else if (wantBlockAfterConsent) {
                ShieldService.setBlocking(true)
            }
            wantBlockAfterConsent = false
        }
        refresh()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    // ---- actions -------------------------------------------------------------------------

    private fun onMasterTapped() {
        val ready = Perms.allGranted(this)
        when {
            Prefs.enabled(this) && ready -> {
                Prefs.setEnabled(this, false)
                ShieldService.stop(this)
            }
            ready -> {
                Prefs.setEnabled(this, true)
                ShieldService.start(this)
            }
            else -> {
                Toast.makeText(this, "Finish the required steps first", Toast.LENGTH_SHORT).show()
                return
            }
        }
        refresh()
        handler.postDelayed({ refresh() }, 400)
    }

    private fun setBlocking(block: Boolean) {
        if (block && !Perms.vpn(this)) {
            // Blocking needs the VPN, and Android's consent screen can only be shown from here.
            wantBlockAfterConsent = true
            Grants.vpn(this)
            return
        }
        ShieldService.setBlocking(block)
        handler.postDelayed({ refresh() }, 150)
    }

    // ---- state ---------------------------------------------------------------------------

    private fun refresh() {
        var requiredLeft = 0
        for (s in steps) {
            val ok = s.done()
            if (!ok && !s.optional) requiredLeft++
            s.action.visibility = if (ok) View.GONE else View.VISIBLE
            s.doneLabel.visibility = if (ok) View.VISIBLE else View.GONE
        }
        val ready = requiredLeft == 0
        val on = Prefs.enabled(this) && ready
        val blocking = ShieldService.blocking
        val count = Protected.resolve(this).size

        val (c1, c2) = when {
            !ready -> 0xFF455A64.toInt() to 0xFF263238.toInt()
            !on -> 0xFF4C7A5A.toInt() to 0xFF2F5640.toInt()
            blocking -> 0xFF2E9E4F.toInt() to 0xFF14532D.toInt()
            else -> 0xFFF08A2C.toInt() to 0xFFB45309.toInt()
        }
        hero.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2)).apply {
            cornerRadius = ui.dp(28).toFloat()
        }
        when {
            !ready -> {
                heroTitle.text = "Almost there"
                heroSub.text = "Finish the required step${if (requiredLeft == 1) "" else "s"} below to turn ADieu on."
            }
            !on -> {
                heroTitle.text = "ADieu is off"
                heroSub.text = "Ready to protect $count ${if (count == 1) "app" else "apps"}."
            }
            blocking -> {
                heroTitle.text = "Ads are blocked"
                heroSub.text = "Protecting $count ${if (count == 1) "app" else "apps"} right now."
            }
            else -> {
                heroTitle.text = "Ads are allowed"
                heroSub.text = "The VPN is off. Tap Block ads to turn the filter back on."
            }
        }
        segment.visibility = if (on) View.VISIBLE else View.GONE
        styleSegment(segBlock, selected = blocking)
        styleSegment(segAllow, selected = !blocking)

        heroButton.text = if (on) "Turn off" else "Turn on ADieu"
        val buttonColor = if (!on && ready) Color.WHITE else if (on) 0x33000000 else 0x44FFFFFF
        heroButton.setTextColor(if (!on && ready) 0xFF14532D.toInt() else Color.WHITE)
        heroButton.background = ui.rounded(buttonColor, 26)

        setupTitle.text = if (ready) "Set up" else "Set up ($requiredLeft required left)"
        appsSummary.text = if (count == 0) "No apps chosen yet." else "$count ${if (count == 1) "app is" else "apps are"} protected."
        sideloadCard.visibility =
            if (Install.isSideloaded(this) && !(Perms.overlay(this) && Perms.usage(this))) View.VISIBLE else View.GONE
        refreshLevels()
        logSummary.text = "${QueryLog.countUnchecked()} to review \u00b7 ${QueryLog.countChecked()} blocked"
    }

    // ---- protection level ----------------------------------------------------------------

    private fun buildLevels(): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(ui.text("Each level switches on one HaGeZi list. Your own blocklist is always on as well.", 13.5f, Ui.MUTED))
        col.addView(ui.gap(10))
        for (lv in Level.entries) {
            val dot = View(this)
            val name = ui.text(lv.label + if (lv == Level.DEFAULT) "  \u00b7 recommended" else "", 15.5f, bold = true)
            val texts = ui.stretch(name, ui.text(lv.blurb, 13f, Ui.MUTED), ui.text(lv.risk, 12.5f, Ui.MUTED))
            (texts.layoutParams as LinearLayout.LayoutParams).marginStart = ui.dp(12)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
                isClickable = true
                addView(dot, LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)))
                addView(texts)
                setOnClickListener { chooseLevel(lv) }
            }
            levelRows[lv] = LevelRow(row, dot, name)
            col.addView(ui.withMargin(row, bottom = 8))
        }
        val popup = Switch(this).apply {
            text = "Also block pop-up ads and fake sites"
            textSize = 14.5f
            isChecked = Prefs.popupFake(this@MainActivity)
            setOnCheckedChangeListener { _, on ->
                Prefs.setPopupFake(this@MainActivity, on)
                startListUpdate()
                ShieldService.reloadLists()
            }
        }
        val nsfw = Switch(this).apply {
            text = "Also block adult (NSFW) sites"
            textSize = 14.5f
            isChecked = Prefs.nsfw(this@MainActivity)
            setOnCheckedChangeListener { _, on ->
                Prefs.setNsfw(this@MainActivity, on)
                startListUpdate()
                ShieldService.reloadLists()
            }
        }
        col.addView(ui.gap(4))
        col.addView(popup)
        col.addView(ui.gap(8))
        col.addView(nsfw)
        col.addView(ui.gap(10))
        listStatus = ui.text("", 13.5f, Ui.MUTED)
        col.addView(listStatus)
        col.addView(ui.gap(8))
        updateButton = ui.button("Update lists now", filled = false) {
            lastListTry = android.os.SystemClock.elapsedRealtime()
            startListUpdate(force = true)
        }
        col.addView(updateButton)
        return ui.card(col)
    }

    private fun chooseLevel(lv: Level) {
        if (Prefs.level(this) == lv) return
        Prefs.setLevel(this, lv)
        ShieldService.reloadLists() // keeps the old list until the new one arrives
        startListUpdate()
        refresh()
    }

    /** Downloads the lists for the current settings in the background, then tells the running filter. */
    private fun startListUpdate(force: Boolean = false) {
        if (force) Protected.invalidate()
        ListUpdater.update(this) { _ ->
            ShieldService.reloadLists()
            runOnUiThread { refresh() }
        }
        refresh()
    }

    private fun refreshLevels() {
        val current = Prefs.level(this)
        for ((lv, r) in levelRows) {
            val on = lv == current
            r.root.background = ui.rounded(if (on) Ui.GREEN_LIGHT else Color.WHITE, 14, if (on) Ui.GREEN else Ui.LINE)
            r.dot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (on) Ui.GREEN else Color.WHITE)
                setStroke(ui.dp(2), if (on) Ui.GREEN else Ui.GREY)
            }
        }
        listStatus.text = ListUpdater.describe(this)
        updateButton.alpha = if (ListUpdater.busy) 0.5f else 1f
        handler.removeCallbacks(pollRunnable)
        if (ListUpdater.busy) handler.postDelayed(pollRunnable, 600) // follow the download's progress
    }

    private fun styleSegment(v: TextView, selected: Boolean) {
        v.setTextColor(if (selected) 0xFF14532D.toInt() else Color.WHITE)
        v.background = if (selected) ui.rounded(Color.WHITE, 22) else null
    }

    // ---- view helpers --------------------------------------------------------------------

    private fun segmentLabel(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 15f
        gravity = Gravity.CENTER
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(ui.dp(8), ui.dp(10), ui.dp(8), ui.dp(10))
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun note(t: String) = ui.text("\u2022  $t", 13.5f, Ui.MUTED).also {
        it.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = ui.dp(8) }
    }

    private fun addStep(
        parent: LinearLayout,
        title: String,
        desc: String,
        optional: Boolean,
        icon: Int,
        done: (android.content.Context) -> Boolean,
        label: String,
        helpIfBlocked: Boolean = false,
        grant: () -> Unit,
    ) {
        val action = ui.button(label) {
            if (helpIfBlocked) helpFor = title
            grant()
        }
        val doneLabel = ui.text("\u2713 Done", 14f, Ui.GREEN, bold = true)
        val badge = ui.badge(icon, if (optional) Ui.GREY else Ui.GREEN, 40)
        val card = ui.card(
            ui.row(
                badge,
                ui.stretch(ui.text(title, 15.5f, bold = true), ui.text(desc, 13f, Ui.MUTED)),
                action,
                doneLabel,
            ),
            pad = 14,
        )
        steps.add(Step(title, optional, { done(this) }, action, doneLabel, badge))
        parent.addView(ui.withMargin(card, bottom = 8))
    }
}
