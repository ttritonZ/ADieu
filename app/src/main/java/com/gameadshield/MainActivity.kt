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
    private lateinit var heroIcon: View
    private lateinit var setupTitle: TextView
    private lateinit var setupToggle: TextView
    private lateinit var setupBlock: LinearLayout
    private lateinit var setupList: LinearLayout
    private lateinit var topSlot: LinearLayout
    private lateinit var lowSlot: LinearLayout
    private var setupExpanded = false
    private lateinit var levelDetail: LinearLayout
    private lateinit var levelName: TextView
    private lateinit var levelBlurb: TextView
    private lateinit var levelRisk: TextView
    private lateinit var levelTag: TextView
    private val levelBars = ArrayList<View>()
    private lateinit var sideloadCard: LinearLayout
    private lateinit var appsSummary: TextView
    private lateinit var logButton: TextView
    private lateinit var logSummary: TextView
    private val levelRows = LinkedHashMap<Level, LevelRow>()
    private lateinit var listStatus: TextView
    private lateinit var updateButton: TextView
    private var lastListTry = 0L
    private val pollRunnable = Runnable { refresh() }

    private class LevelRow(val pill: TextView)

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
            setBackgroundColor(Ui.PAGE)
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
            heroIcon = ui.badge(R.drawable.ic_shield, 0x33FFFFFF, 46)
            addView(ui.row(heroIcon, ui.stretch(heroTitle, heroSub)))
            addView(ui.gap(18))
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

        // Slot for the setup checklist: right under the big button until the required steps are done, lower afterwards.
        topSlot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(topSlot)

        // Protection level and filters
        column.addView(ui.section("Protection", "Pick how strict the filter is. Your own blocklist is always on."))
        column.addView(buildProtection())

        // Apps
        column.addView(ui.section("Apps", "Ads are blocked only in the apps you choose."))
        appsSummary = ui.text("", 14.5f, Ui.INK, bold = true)
        val autoSwitch = ui.switch("Also protect apps that Android lists as games", Prefs.autoDetect(this)) { on ->
            Prefs.setAutoDetect(this, on)
            ShieldService.reload()
            refresh()
        }
        column.addView(
            ui.card(
                ui.row(
                    ui.badge(R.drawable.ic_apps, Ui.GREEN, 40),
                    ui.stretch(appsSummary, ui.text("Tap Choose apps to pick them, or select everything except browsers.", 13f, Ui.MUTED)),
                ),
                ui.gap(12),
                ui.button("Choose apps") { startActivity(Intent(this, GamePickerActivity::class.java)) },
                ui.gap(14),
                autoSwitch,
            ),
        )

        lowSlot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(lowSlot)

        // Setup checklist (moved between the two slots by refresh())
        setupTitle = ui.text("", 17f, Ui.INK, bold = true)
        setupToggle = ui.chip("Show") {
            setupExpanded = !setupExpanded
            refresh()
        }
        val setupHeader = ui.row(
            setupTitle.also { it.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) },
            setupToggle,
        )
        setupList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addStep(setupList, "VPN connection", "Required. ADieu uses a local VPN only to filter ad lookups. Your traffic stays on your phone.",
            optional = false, icon = R.drawable.ic_key, done = Perms::vpn, label = "Allow") { Grants.vpn(this) }
        addStep(setupList, "Apps to protect", "Required. Ads are blocked only in the apps you choose.",
            optional = false, icon = R.drawable.ic_apps, done = { Protected.resolve(it).isNotEmpty() }, label = "Choose") {
            startActivity(Intent(this, GamePickerActivity::class.java))
        }
        addStep(setupList, "Floating button", "Optional. A round button over your apps to switch ads on or off.",
            optional = true, icon = R.drawable.ic_layers, done = Perms::overlay, label = "Grant", helpIfBlocked = true) { Grants.overlay(this) }
        addStep(setupList, "Show it only in your apps", "Optional. Usage access lets the button appear only in the apps you chose.",
            optional = true, icon = R.drawable.ic_insights, done = Perms::usage, label = "Grant", helpIfBlocked = true) { Grants.usage(this) }
        if (Build.VERSION.SDK_INT >= 33) {
            addStep(setupList, "Notifications", "Optional. A status line with ads on/off and turn-off buttons.",
                optional = true, icon = R.drawable.ic_bell, done = Perms::notifications, label = "Allow") { Grants.notifications(this) }
        }
        setupBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = ui.dp(24) }
            addView(setupHeader)
            addView(ui.gap(10))
            addView(setupList)
        }
        topSlot.addView(setupBlock)

        // Floating button settings
        column.addView(ui.section("Floating button", "The round shield that floats over your apps."))
        val hideFull = ui.switch("Hide it in full-screen video", Prefs.hideInFullscreen(this)) { on ->
            Prefs.setHideInFullscreen(this, on)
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
        column.addView(ui.section("Still seeing ads?", "Find the sites behind them and block those too."))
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
        column.addView(ui.section("Good to know", "A few things that help ADieu work well."))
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

        setupTitle.text = if (ready) "Set up \u00b7 all required steps done" else "Set up \u00b7 $requiredLeft required left"
        setupToggle.visibility = if (ready) View.VISIBLE else View.GONE
        setupToggle.text = if (setupExpanded) "Hide" else "Show"
        setupList.visibility = if (ready && !setupExpanded) View.GONE else View.VISIBLE
        val slot = if (ready) lowSlot else topSlot
        if (setupBlock.parent !== slot) {
            (setupBlock.parent as? ViewGroup)?.removeView(setupBlock)
            slot.addView(setupBlock)
        }
        (heroIcon as ViewGroup).getChildAt(0).let { (it as android.widget.ImageView).setImageResource(if (blocking || !on) R.drawable.ic_shield else R.drawable.ic_shield_off) }
        appsSummary.text = if (count == 0) "No apps chosen yet." else "$count ${if (count == 1) "app is" else "apps are"} protected."
        sideloadCard.visibility =
            if (Install.isSideloaded(this) && !(Perms.overlay(this) && Perms.usage(this))) View.VISIBLE else View.GONE
        refreshLevels()
        logSummary.text = "${QueryLog.countUnchecked()} to review \u00b7 ${QueryLog.countChecked()} blocked"
    }

    // ---- protection level ----------------------------------------------------------------

    private fun buildProtection(): View {
        val out = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Five coloured pills, lightest to strongest.
        val pills = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (lv in Level.entries) {
            val pill = TextView(this).apply {
                text = lv.label
                textSize = 11.5f
                gravity = Gravity.CENTER
                maxLines = 1
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(ui.dp(2), ui.dp(12), ui.dp(2), ui.dp(12))
                isClickable = true
                isFocusable = true
                setOnClickListener { chooseLevel(lv) }
            }
            levelRows[lv] = LevelRow(pill)
            pills.addView(pill, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = ui.dp(2); marginEnd = ui.dp(2)
            })
        }

        // Strength meter under the pills: one bar per level up to the chosen one.
        val meter = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (lv in Level.entries) {
            val bar = View(this)
            levelBars.add(bar)
            meter.addView(bar, LinearLayout.LayoutParams(0, ui.dp(5), 1f).apply {
                marginStart = ui.dp(3); marginEnd = ui.dp(3)
            })
        }

        levelName = ui.text("", 18f, Ui.INK, bold = true)
        levelTag = ui.text("Recommended", 11.5f, Color.WHITE, bold = true).apply {
            setPadding(ui.dp(9), ui.dp(3), ui.dp(9), ui.dp(3))
        }
        levelBlurb = ui.text("", 14f, Ui.INK)
        levelRisk = ui.text("", 13f, Ui.MUTED)
        levelDetail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14))
            addView(ui.row(levelName.also { it.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }, levelTag))
            addView(ui.gap(6))
            addView(levelBlurb)
            addView(ui.gap(6))
            addView(levelRisk)
        }
        out.addView(
            ui.card(
                pills,
                ui.gap(10),
                meter,
                ui.gap(12),
                levelDetail,
            ),
        )

        // Extra filters, each one a row with its own switch.
        val popup = ui.switch("", Prefs.popupFake(this)) { on ->
            Prefs.setPopupFake(this, on)
            startListUpdate()
            ShieldService.reloadLists()
        }
        val nsfw = ui.switch("", Prefs.nsfw(this)) { on ->
            Prefs.setNsfw(this, on)
            startListUpdate()
            ShieldService.reloadLists()
        }
        out.addView(ui.gap(10))
        out.addView(
            ui.card(
                filterRow(R.drawable.ic_popup, 0xFF8E5BD0.toInt(), "Pop-ups and fake sites", "Blocks pop-up ads, scam and look-alike sites.", popup),
                ui.gap(12),
                View(this).apply {
                    setBackgroundColor(Ui.LINE)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
                },
                ui.gap(12),
                filterRow(R.drawable.ic_adult, 0xFFD6456B.toInt(), "Adult (NSFW) sites", "Blocks adult websites, including their fake and pop-up pages.", nsfw),
            ),
        )

        // Lists status and manual refresh.
        listStatus = ui.text("", 12.5f, Ui.MUTED)
        updateButton = ui.chip("Update lists") {
            lastListTry = android.os.SystemClock.elapsedRealtime()
            startListUpdate(force = true)
        }
        out.addView(ui.gap(10))
        out.addView(
            ui.row(
                listStatus.also { it.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(10) } },
                updateButton,
            ),
        )
        return out
    }

    private fun filterRow(icon: Int, color: Int, title: String, sub: String, toggle: android.widget.Switch): View =
        ui.row(
            ui.badge(icon, color, 40),
            ui.stretch(ui.text(title, 15f, bold = true), ui.text(sub, 12.5f, Ui.MUTED)),
            toggle,
        )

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
            val color = Ui.levelColor(lv)
            r.pill.setTextColor(if (on) Ui.levelOn(lv) else Ui.INK)
            r.pill.background = if (on) ui.rounded(color, 14) else ui.rounded(Ui.levelTint(lv), 14, color)
        }
        Level.entries.forEachIndexed { i, lv ->
            levelBars[i].background = ui.rounded(if (lv.ordinal <= current.ordinal) Ui.levelColor(lv) else Ui.LINE, 3)
        }
        levelDetail.background = ui.rounded(Ui.levelTint(current), 16)
        levelName.text = current.label
        levelBlurb.text = current.blurb
        levelRisk.text = "Risk: " + current.risk
        levelTag.visibility = if (current == Level.DEFAULT) View.VISIBLE else View.GONE
        levelTag.background = ui.rounded(Ui.levelColor(current), 12)
        levelTag.setTextColor(Ui.levelOn(current))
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
