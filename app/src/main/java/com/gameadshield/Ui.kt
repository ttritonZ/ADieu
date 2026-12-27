package com.gameadshield

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Small view-building helpers shared by the screens, so they all look the same. */
class Ui(val c: Context) {

    companion object {
        const val INK = 0xFF14211A.toInt()
        const val MUTED = 0xFF5F6B66.toInt()
        const val GREEN = 0xFF2E7D32.toInt()
        const val GREEN_DARK = 0xFF14532D.toInt()
        const val GREEN_LIGHT = 0xFFE6F2E8.toInt()
        const val AMBER = 0xFFEF6C00.toInt()
        const val AMBER_LIGHT = 0xFFFFF0E0.toInt()
        const val GREY = 0xFF8A948F.toInt()
        const val LINE = 0xFFE1E8E3.toInt()
    }

    fun dp(v: Int): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()

    fun text(t: CharSequence, size: Float = 15f, color: Int = INK, bold: Boolean = false) = TextView(c).apply {
        text = t
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setLineSpacing(0f, 1.12f)
    }

    fun gap(h: Int) = View(c).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }

    fun rounded(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(color)
        if (stroke != null) setStroke(dp(1), stroke)
    }

    fun card(vararg views: View, pad: Int = 16) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(pad), dp(pad - 2), dp(pad), dp(pad - 2))
        background = rounded(Color.WHITE, 20, LINE)
        views.forEach { addView(it) }
    }

    /** A pill-shaped button. [filled] gives a solid green button, otherwise a soft green one. */
    fun button(label: String, filled: Boolean = true, onClick: () -> Unit) = TextView(c).apply {
        text = label
        textSize = 14.5f
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (filled) Color.WHITE else GREEN_DARK)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        minHeight = dp(40)
        background = RippleDrawable(
            ColorStateList.valueOf(0x33000000),
            rounded(if (filled) GREEN else GREEN_LIGHT, 24),
            null,
        )
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    /** A round badge with a white icon on a coloured background. */
    fun badge(icon: Int, color: Int, size: Int = 44): View = FrameLayout(c).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        addView(
            ImageView(c).apply {
                setImageResource(icon)
                setColorFilter(Color.WHITE)
                val p = dp(size / 4 + 1)
                setPadding(p, p, p, p)
            },
            FrameLayout.LayoutParams(dp(size), dp(size)),
        )
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    fun title(t: String) = text(t, 17f, INK, bold = true).also {
        it.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(22); bottomMargin = dp(8) }
    }

    fun row(vararg views: View) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        views.forEach { addView(it) }
    }

    /** A vertical stack that takes the remaining width inside a [row]. */
    fun stretch(vararg views: View) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            .apply { marginStart = dp(12); marginEnd = dp(8) }
        views.forEach { addView(it) }
    }

    fun withMargin(v: View, top: Int = 0, bottom: Int = 0): View {
        v.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(top); bottomMargin = dp(bottom) }
        return v
    }
}
