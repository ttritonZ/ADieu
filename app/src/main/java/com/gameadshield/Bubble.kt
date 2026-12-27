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
import kotlin.math.abs

/**
 * The floating ads on/off button: one round button.
 *  - Tap it to switch ad blocking off or on. Green shield = ads blocked, amber crossed shield = ads allowed.
 *  - Drag it anywhere; it snaps to the nearest screen edge.
 *  - When idle it fades to a faint icon; touching it wakes it up.
 *  - While the app in front is full screen (system bars hidden, e.g. a video) it is removed from the
 *    screen, and it comes back when the bars return. Detected by a 1-pixel invisible "probe" window
 *    that watches the status bar.
 */
class Bubble(
    appContext: Context,
    private val onToggle: (blockAds: Boolean) -> Unit,
) {
    private val service = appContext
    private val ctx = ContextThemeWrapper(appContext, android.R.style.Theme_Material)
    private val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())

    private fun dp(v: Int): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

    private val size = dp(54)
    private val edgeMargin = dp(6)
    private val slop = dp(8)

    /** The button should be on screen (unless hidden for full screen). */
    private var wanted = false
    private var attached = false
    private var probeAttached = false
    private var fullscreen = false
    private var candidateFullscreen = false
    private var x = 0
    private var y = 0

    /** Remove the button while the foreground app is full screen. Set by the service. */
    var hideInFullscreen = true
        set(value) {
            if (field != value) {
                field = value
                sync()
            }
        }

    private val bg = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(GREEN)
        setStroke(dp(2), Color.WHITE)
    }

    private val icon = ImageView(ctx).apply {
        setImageResource(R.drawable.ic_shield)
        setPadding(dp(14), dp(14), dp(14), dp(14))
    }

    private val head = FrameLayout(ctx).apply {
        background = bg
        alpha = ACTIVE_ALPHA
        elevation = dp(6).toFloat()
        contentDescription = "ADieu ads switch"
        addView(icon, FrameLayout.LayoutParams(size, size))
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

    private val dimRunnable = Runnable { head.animate().alpha(IDLE_ALPHA).setDuration(400).start() }
    private val applyFullscreen = Runnable {
        if (fullscreen != candidateFullscreen) {
            fullscreen = candidateFullscreen
            sync()
        }
    }

    init {
        head.setOnClickListener {
            // The service decides and calls setMode back, so the button, notification and tile always agree.
            onToggle(!ShieldService.blocking)
            head.animate().scaleX(0.85f).scaleY(0.85f).setDuration(80).withEndAction {
                head.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }.start()
        }
        head.setOnTouchListener(DragListener())
        setMode(block = true)
    }

    // ---- public API ----------------------------------------------------------------------

    /** Starts showing the button. Safe to call repeatedly. */
    fun show() {
        if (wanted) return
        wanted = true
        applyStoredPosition()
        attachProbe()
        sync()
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

    /** Green shield when ads are blocked, amber crossed shield when allowed. */
    fun setMode(block: Boolean) {
        bg.setColor(if (block) GREEN else AMBER)
        icon.setImageResource(if (block) R.drawable.ic_shield else R.drawable.ic_shield_off)
        head.contentDescription = if (block) "Ads blocked. Tap to allow ads" else "Ads allowed. Tap to block ads"
        if (attached) {
            wake()
            scheduleDim()
        }
    }

    /** Call after a rotation so the button stays on screen. */
    fun reposition() {
        if (!attached) return
        applyStoredPosition()
        update()
    }

    // ---- showing and hiding --------------------------------------------------------------

    private fun sync() {
        val shouldShow = wanted && !(hideInFullscreen && fullscreen)
        if (shouldShow && !attached) attachHead() else if (!shouldShow && attached) detachHead()
    }

    private fun attachHead() {
        lp.x = x
        lp.y = y
        try {
            wm.addView(head, lp)
            attached = true
            wake()
            scheduleDim()
        } catch (_: Exception) {
            attached = false // overlay permission missing or the window manager refused
        }
    }

    private fun detachHead() {
        handler.removeCallbacks(dimRunnable)
        if (!attached) return
        try {
            wm.removeView(head)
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
            // Without the probe the button simply never hides for full screen.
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
        // Wait a moment so a brief swipe-down of the status bar does not make the button flicker.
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

    // ---- position ------------------------------------------------------------------------

    private fun update() {
        if (!attached) return
        try {
            wm.updateViewLayout(head, lp)
        } catch (_: Exception) {
        }
    }

    private fun applyStoredPosition() {
        val (w, h) = screenSize()
        x = if (Prefs.bubbleRight(service)) w - size - edgeMargin else edgeMargin
        y = (Prefs.bubbleYFraction(service) * h).toInt().coerceIn(0, (h - size).coerceAtLeast(0))
        lp.x = x
        lp.y = y
    }

    private fun moveTo(nx: Int, ny: Int) {
        val (w, h) = screenSize()
        x = nx.coerceIn(0, (w - size).coerceAtLeast(0))
        y = ny.coerceIn(0, (h - size).coerceAtLeast(0))
        lp.x = x
        lp.y = y
        update()
    }

    private fun snapToEdge() {
        val (w, h) = screenSize()
        val right = x + size / 2 >= w / 2
        x = if (right) w - size - edgeMargin else edgeMargin
        lp.x = x
        update()
        Prefs.saveBubble(service, right, y.toFloat() / h)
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
                    startX = x
                    startY = y
                    dragging = false
                    wake()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) moveTo(startX + dx.toInt(), startY + dy.toInt())
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) snapToEdge() else v.performClick()
                    scheduleDim()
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
        const val IDLE_MS = 2500L
        const val ACTIVE_ALPHA = 0.95f
        const val IDLE_ALPHA = 0.25f
        const val FULLSCREEN_DEBOUNCE_MS = 250L
    }
}
