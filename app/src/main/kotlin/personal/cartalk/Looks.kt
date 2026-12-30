package personal.cartalk

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

/** The few pieces the app's own screen is made of. */
fun Context.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

fun Context.text(content: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
    text = content
    textSize = size.toFloat()
    setTextColor(getColor(color))
    if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
}

fun box(color: Int, vararg corners: Float) = GradientDrawable().apply {
    setColor(color)
    if (corners.size == 1) cornerRadius = corners[0] else cornerRadii = corners
}

/** Rows that belong together. */
class Card(context: Context) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        background = box(context.getColor(R.color.card), context.dp(22).toFloat())
        clipToOutline = true
        showDividers = SHOW_DIVIDER_MIDDLE
        dividerDrawable = GradientDrawable().apply {
            setSize(0, maxOf(1, context.dp(1)))
            setColor(context.getColor(R.color.line))
        }
    }
}

/** One thing to read or to change: what it is, how it stands, and on the right what a tap does. The whole row reacts. */
class Row(context: Context, title: String, private val onTap: (() -> Unit)?) : LinearLayout(context) {
    private val below = context.text("", 14, R.color.dim)
    private var switch: Switch? = null
    private var end: TextView? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(68)
        setPadding(context.dp(18), context.dp(13), context.dp(18), context.dp(13))
        val words = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(context.text(title, 17, R.color.ink).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) })
            addView(below.apply { setPadding(0, context.dp(2), 0, 0) })
        }
        addView(words, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (onTap != null) {
            background = RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.line)), null, box(-1, 0f))
            setOnClickListener { onTap.invoke() }
        }
    }

    fun say(what: String, trouble: Boolean = false) {
        below.text = what
        below.visibility = if (what.isEmpty()) View.GONE else View.VISIBLE
        below.setTextColor(context.getColor(if (trouble) R.color.warn else R.color.dim))
    }

    /** Shows [on] at the end of the row. The row does the reacting, so the switch never disagrees with what is stored. */
    fun turn(on: Boolean) {
        val switch = switch ?: context.pill().also {
            switch = it
            addView(it, endLayout())
        }
        if (switch.isChecked != on) switch.isChecked = on
    }

    fun end(word: String, color: Int = R.color.accent) {
        val view = end ?: context.text("", 15, color, bold = true).also {
            end = it
            addView(it, endLayout())
        }
        view.text = word
        view.setTextColor(context.getColor(color))
    }

    private fun endLayout() =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = context.dp(14) }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val switch = switch ?: return
        info.className = Switch::class.java.name
        info.isCheckable = true
        @Suppress("DEPRECATION") // the replacement needs Android 16
        info.isChecked = switch.isChecked
    }
}

/** Android's switch in our colours. Phone makers draw their own otherwise, in theirs. */
private fun Context.pill() = Switch(this).apply {
    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
    fun colors(on: Int, off: Int) = ColorStateList(states, intArrayOf(getColor(on), getColor(off)))
    fun shape(width: Int, height: Int, colors: ColorStateList) = GradientDrawable().apply {
        setSize(dp(width), dp(height))
        cornerRadius = dp(height) / 2f
        color = colors
    }
    // Not an InsetDrawable: Android would shrink the track to match the knob.
    thumbDrawable = LayerDrawable(arrayOf(shape(20, 20, colors(R.color.knob_on, R.color.knob_off))))
        .apply { setLayerInset(0, dp(4), dp(4), dp(4), dp(4)) }
    trackDrawable = shape(52, 28, colors(R.color.on, R.color.off))
    switchMinWidth = dp(52)
    thumbTextPadding = 0
    showText = false
    splitTrack = false
    background = null
    isClickable = false
    isFocusable = false
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}
