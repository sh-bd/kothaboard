package io.github.sh_bd.kothaboard.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import io.github.sh_bd.kothaboard.R
import kotlin.math.abs

// Five bars that follow the loudness of the voice.
class LevelView(context: Context) : View(context) {
    var level = 0f
        set(value) {
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.ime_text) }
    private val bar = resources.getDimension(R.dimen.ime_bar)
    private val shown = FloatArray(WEIGHTS.size)

    override fun onDraw(canvas: Canvas) {
        val left = (width - bar * (2 * WEIGHTS.size - 1)) / 2
        var moving = false
        WEIGHTS.forEachIndexed { i, weight ->
            val target = level * weight
            shown[i] += (target - shown[i]) * EASING
            moving = moving || abs(target - shown[i]) > SETTLED
            val half = bar + (height / 2f - bar) * shown[i]
            val x = left + 2 * bar * i
            canvas.drawRoundRect(x, height / 2f - half, x + bar, height / 2f + half, bar / 2, bar / 2, paint)
        }
        if (moving) postInvalidateOnAnimation()
    }

    private companion object {
        val WEIGHTS = floatArrayOf(0.5f, 0.8f, 1f, 0.7f, 0.45f)
        const val EASING = 0.25f
        const val SETTLED = 0.01f
    }
}
