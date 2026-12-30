package personal.cartalk

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A voice made of square pixels, like the lights of the car this was built for. It shows what the app is doing, not what
 * the microphone hears.
 */
class PixelWave(context: Context) : View(context) {
    enum class Mood { QUIET, LISTENING, STARTING, TALKING, TROUBLE }

    var mood = Mood.QUIET
        set(mood) {
            if (field == mood) return
            field = mood
            invalidate()
        }

    private val lit = Paint().apply { color = context.getColor(R.color.pixel) }
    private val unlit = Paint().apply { color = context.getColor(R.color.pixel_off) }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO // the words below it say the same
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val most = (420 * resources.displayMetrics.density).roundToInt()
        val width = minOf(MeasureSpec.getSize(widthSpec), most)
        val pitch = pitch(width)
        setMeasuredDimension(width, (ROWS * pitch - GAP * pitch).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        val pitch = pitch(width)
        val size = pitch * (1 - GAP)
        val moves = mood != Mood.QUIET && mood != Mood.TROUBLE && ValueAnimator.areAnimatorsEnabled()
        val step = if (moves) SystemClock.uptimeMillis() / STEP else 0
        for (x in 0 until COLUMNS) {
            val reach = reach(x, step.toInt())
            for (y in 0 until ROWS) {
                val left = x * pitch
                val top = y * pitch
                val paint = if (abs(y - ROWS / 2) <= reach) lit else unlit
                canvas.drawRoundRect(left, top, left + size, top + size, size / 6, size / 6, paint)
            }
        }
        // Drawing asks for the next drawing, so this stops by itself while nobody can see it.
        if (moves) postInvalidateDelayed(STEP)
    }

    /** How many pixels are lit above and below the middle one. Less than 0 is none at all. */
    private fun reach(x: Int, step: Int): Int {
        val fromMiddle = (x - COLUMNS / 2) / 5.5
        val fade = exp(-fromMiddle * fromMiddle)
        return when (mood) {
            Mood.QUIET -> 0
            Mood.TROUBLE -> if (x % 2 == 0) 0 else -1
            Mood.LISTENING -> (fade * 2.4 * (0.55 + 0.45 * sin(x * 0.9 - step * 0.16) * sin(x * 0.37 + step * 0.07))).roundToInt()
            Mood.TALKING -> (fade * 3.6 * abs(sin(x * 1.3 + step * 0.45) * sin(x * 0.5 - step * 0.21)) + 0.3).roundToInt()
            Mood.STARTING -> 2 - abs(x - step % (COLUMNS + 6) + 2)
        }.coerceIn(if (mood == Mood.TROUBLE) -1 else 0, ROWS / 2)
    }

    private fun pitch(width: Int) = width / (COLUMNS - GAP)

    private companion object {
        const val COLUMNS = 23
        const val ROWS = 7
        const val GAP = 0.2f
        const val STEP = 70L
    }
}
