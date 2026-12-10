package com.gameadshield

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import kotlin.math.abs

/**
 * The floating shield head.
 *  - Drag it anywhere (it snaps to the nearest screen edge); tap it for the Allow / Block panel.
 *  - When idle it fades to a faint icon; touching it wakes it up.
 *  - While the app in front is full screen (system bars hidden, e.g. a video) it is removed from the
 *    screen, and it comes back when the bars return. Detected by a 1-pixel invisible "probe" window
 *    that watches the status bar.
 */
class Bubble(
    appContext: Context,
    private val onModeChanged: (blockAds: Boolean) -> Unit,
) {
    private val service = appContext
    private val ctx = ContextThemeWrapper(appContext, android.R.style.Theme_Material)
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())

    private fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

    private val headSize = dp(52)
    private val edgeMargin = dp(6)
    private val panelWidth = dp(232)
    private val slop = dp(8)

    /** A session is running, so the head should be on screen (unless hidden for full screen). */
    private var wanted = false

    /** The head window currently exists. */
    private var attached = false
    private var probeAttached = false
    private var fullscreen = false
    private var candidateFullscreen = false
    private var expanded = false
    private var syncing = false
    private var headX = 0
    private var headY = 0

    /** Remove the head while the foreground app is full screen. Set per app by the service. */
    var hideInFullscreen = true
        set(value) {
            if (field != value) {
                field = value
                sync()
            }
        }

    private val headBg = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(GREEN)
        setStroke(dp(2), Color.WHITE)
    }

    private val head = FrameLayout(ctx).apply {
        background = headBg
        alpha = ACTIVE_ALPHA
        val icon = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_shield)
            setPadding(dp(13), dp(13), dp(13), dp(13))
        }
        addView(icon, FrameLayout.LayoutParams(headSize, headSize))
    }

    private val title = TextView(ctx).apply {
        text = "ADieu"
        setTextColor(Color.WHITE)
        textSize = 16f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private val status = TextView(ctx).apply {
        setTextColor(0xFFB8C0C8.toInt())
        textSize = 12.5f
        setPadding(0, dp(2), 0, dp(6))
    }

    private val allowSwitch = makeSwitch("Allow ads")
    private val blockSwitch = makeSwitch("Block ads")

    private val panel = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(10))
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(0xF2202428.toInt())
        }
        visibility = View.GONE
        addView(title)
        addView(status)
        addView(allowSwitch)
        addView(blockSwitch)
    }

    private val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(head, LinearLayout.LayoutParams(headSize, headSize))
        addView(
            panel,
            LinearLayout.LayoutParams(panelWidth, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            },
        )
    }

    private val lp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    // A 1x1 invisible window in the top-left corner. It never takes touches; it only receives
    // window insets, which tell us whether the status bar is currently visible.
    private val probe = View(ctx).apply {
        setOnApplyWindowInsetsListener { _, insets ->
            onInsets(insets)
            insets
        }
    }

    private val probeLp = WindowManager.LayoutParams(
        1,
        1,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private val autoCollapse = Runnable { collapse() }
    private val dimRunnable = Runnable {
        if (!expanded) head.animate().alpha(IDLE_ALPHA).setDuration(400).start()
    }
    private val applyFullscreen = Runnable {
        if (fullscreen != candidateFullscreen) {
            fullscreen = candidateFullscreen
            sync()
        }
    }

    init {
        allowSwitch.setOnCheckedChangeListener { _, on -> if (!syncing) choose(block = !on) }
        blockSwitch.setOnCheckedChangeListener { _, on -> if (!syncing) choose(block = on) }
        head.setOnClickListener { toggle() }
        head.setOnTouchListener(DragListener())
        setMode(block = true)
    }

    private fun makeSwitch(label: String) = Switch(ctx).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 15f
        setPadding(0, dp(6), 0, dp(6))
    }

    // ---- public API ----------------------------------------------------------------------

    /** Starts showing the head. Returns false if Android refuses (overlay permission missing). */
    fun show(): Boolean {
        if (wanted) return true
        wanted = true
        applyStoredPosition()
        attachProbe()
        sync()
        return attached || (hideInFullscreen && fullscreen)
    }

    fun hide() {
        if (!wanted) return
        wanted = false
        handler.removeCallbacks(applyFullscreen)
        detachHead()
        detachProbe()
        fullscreen = false
        candidateFullscreen = false
    }

    /** Updates colour, text and both switches to reflect whether ads are being blocked. */
    fun setMode(block: Boolean) {
        syncing = true
        allowSwitch.isChecked = !block
        blockSwitch.isChecked = block
        syncing = false
        headBg.setColor(if (block) GREEN else AMBER)
        status.text = if (block) "Ads are blocked" else "Ads are allowed"
    }

    /** Call after a rotation so the head stays on screen. */
    fun reposition() {
        if (!attached) return
        collapse()
        applyStoredPosition()
        update()
    }

    // ---- showing and hiding --------------------------------------------------------------

    /** Makes the head window match what should be on screen right now. Main thread only. */
    private fun sync() {
        val shouldShow = wanted && !(hideInFullscreen && fullscreen)
        if (shouldShow && !attached) attachHead() else if (!shouldShow && attached) detachHead()
    }

    private fun attachHead() {
        panel.visibility = View.GONE
        expanded = false
        lp.x = headX
        lp.y = headY
        try {
            wm.addView(root, lp)
            attached = true
            wake()
            scheduleDim()
        } catch (_: Exception) {
            attached = false // overlay permission missing or the window manager refused
        }
    }

    private fun detachHead() {
        handler.removeCallbacks(autoCollapse)
        handler.removeCallbacks(dimRunnable)
        panel.visibility = View.GONE
        expanded = false
        if (!attached) return
        try {
            wm.removeView(root)
        } catch (_: Exception) {
        }
        attached = false
    }

    private fun attachProbe() {
        if (probeAttached) return
        try {
            wm.addView(probe, probeLp)
            probeAttached = true
            probe.requestApplyInsets()
        } catch (_: Exception) {
            // Without the probe the head simply never hides for full screen.
        }
    }

    private fun detachProbe() {
        if (!probeAttached) return
        try {
            wm.removeView(probe)
        } catch (_: Exception) {
        }
        probeAttached = false
    }

    /** The status bar disappears when an app goes full screen (video, immersive mode) and returns afterwards. */
    @Suppress("DEPRECATION")
    private fun onInsets(insets: WindowInsets) {
        val statusBarVisible = if (Build.VERSION.SDK_INT >= 30) {
            insets.isVisible(WindowInsets.Type.statusBars())
        } else {
            insets.systemWindowInsetTop > 0
        }
        candidateFullscreen = !statusBarVisible
        // Wait a moment so a brief swipe-down of the status bar does not make the head flicker.
        handler.removeCallbacks(applyFullscreen)
        handler.postDelayed(applyFullscreen, FULLSCREEN_DEBOUNCE_MS)
    }

    // ---- fading --------------------------------------------------------------------------

    private fun wake() {
        handler.removeCallbacks(dimRunnable)
        head.animate().cancel()
        head.animate().alpha(ACTIVE_ALPHA).setDuration(120).start()
    }

    private fun scheduleDim() {
        handler.removeCallbacks(dimRunnable)
        handler.postDelayed(dimRunnable, IDLE_MS)
    }

    // ---- behaviour -----------------------------------------------------------------------

    private fun choose(block: Boolean) {
        setMode(block)
        onModeChanged(block)
        scheduleCollapse()
    }

    private fun toggle() {
        if (expanded) collapse() else expand()
    }

    private fun expand() {
        if (!attached || expanded) return
        val (w, h) = screenSize()
        val onRight = headX + headSize / 2 > w / 2
        head.layoutParams = (head.layoutParams as LinearLayout.LayoutParams).also {
            it.gravity = if (onRight) Gravity.END else Gravity.START
        }
        panel.visibility = View.VISIBLE
        val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        root.measure(spec, spec)
        val rw = root.measuredWidth
        val rh = root.measuredHeight
        lp.x = if (onRight) headX + headSize - rw else headX
        lp.y = headY.coerceAtMost(h - rh - edgeMargin).coerceAtLeast(0)
        update()
        expanded = true
        wake()
        scheduleCollapse()
    }

    private fun collapse() {
        handler.removeCallbacks(autoCollapse)
        if (!expanded) return
        panel.visibility = View.GONE
        lp.x = headX
        lp.y = headY
        expanded = false
        update()
        scheduleDim()
    }

    private fun scheduleCollapse() {
        handler.removeCallbacks(autoCollapse)
        handler.postDelayed(autoCollapse, PANEL_IDLE_MS)
    }

    private fun update() {
        if (!attached) return
        try {
            wm.updateViewLayout(root, lp)
        } catch (_: Exception) {
        }
    }

    private fun applyStoredPosition() {
        val (w, h) = screenSize()
        headX = if (Prefs.bubbleRight(service)) w - headSize - edgeMargin else edgeMargin
        headY = (Prefs.bubbleYFraction(service) * h).toInt().coerceIn(0, (h - headSize).coerceAtLeast(0))
        lp.x = headX
        lp.y = headY
    }

    private fun moveHead(x: Int, y: Int) {
        val (w, h) = screenSize()
        headX = x.coerceIn(0, (w - headSize).coerceAtLeast(0))
        headY = y.coerceIn(0, (h - headSize).coerceAtLeast(0))
        lp.x = headX
        lp.y = headY
        update()
    }

    private fun snapToEdge() {
        val (w, h) = screenSize()
        val right = headX + headSize / 2 >= w / 2
        headX = if (right) w - headSize - edgeMargin else edgeMargin
        lp.x = headX
        update()
        Prefs.saveBubble(service, right, headY.toFloat() / h)
    }

    private fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getMetrics(m)
            m.widthPixels to m.heightPixels
        }
    }

    private inner class DragListener : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = headX
                    startY = headY
                    dragging = false
                    wake()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        collapse()
                    }
                    if (dragging) moveHead(startX + dx.toInt(), startY + dy.toInt())
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        snapToEdge()
                        scheduleDim()
                    } else {
                        v.performClick() // opens or closes the panel, which wakes or dims the head
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) snapToEdge()
                    scheduleDim()
                }
                else -> return false
            }
            return true
        }
    }

    private companion object {
        const val GREEN = 0xFF2E7D32.toInt()
        const val AMBER = 0xFFEF6C00.toInt()
        const val PANEL_IDLE_MS = 6000L
        const val IDLE_MS = 2500L
        const val ACTIVE_ALPHA = 0.95f
        const val IDLE_ALPHA = 0.22f
        const val FULLSCREEN_DEBOUNCE_MS = 250L
    }
}
