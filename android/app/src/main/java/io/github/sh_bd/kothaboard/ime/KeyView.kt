package io.github.sh_bd.kothaboard.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import io.github.sh_bd.kothaboard.R
import kotlin.math.abs
import kotlin.math.sign

// One key: a label or an icon, with an optional second symbol on long press.
@SuppressLint("ViewConstructor")
class KeyView(
    context: Context,
    private val repeats: Boolean = false,
    bold: Boolean = false,
    size: Int = R.dimen.ime_text,
    private val onLongPress: (KeyView.() -> Unit)? = null,
    private val swipe: Swipe? = null,
    private val onPress: () -> Unit,
) : View(context) {
    // A drag along the keyboard, in steps from where it began; those to the left are negative.
    abstract class Swipe(val start: Float, val step: Float, val bothWays: Boolean) {
        abstract fun move(steps: Int)
        abstract fun end(completed: Boolean)
    }

    var label = ""
        set(value) {
            field = value
            if (contentDescription == null || icon == null) contentDescription = value
            invalidate()
        }
    var hint = ""
        set(value) {
            field = value
            invalidate()
        }
    var icon: Drawable? = null
        private set

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.ime_text)
        textAlign = Paint.Align.CENTER
        textSize = resources.getDimension(size)
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
    private val small = Paint(text).apply {
        color = context.getColor(R.color.ime_hint)
        textSize = resources.getDimension(R.dimen.ime_text_hint)
    }
    private val iconSize = resources.getDimensionPixelSize(R.dimen.ime_icon)
    private val hintInset = resources.getDimension(R.dimen.ime_hint_inset)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var held = false
    private var downX = 0f
    private var finger = NO_FINGER
    private var steps = 0
    private var swiping = false
    private val hold = object : Runnable {
        override fun run() {
            held = true
            if (repeats) {
                onPress()
                postDelayed(this, REPEAT_MS)
            } else {
                onLongPress?.invoke(this@KeyView)
            }
        }
    }

    init {
        isClickable = true
        isLongClickable = onLongPress != null
        setBackgroundResource(R.drawable.ime_key)
    }

    fun setIcon(resource: Int, description: Int, tint: Int = R.color.ime_text) {
        icon = context.getDrawable(resource)?.mutate()?.apply { setTint(context.getColor(tint)) }
        contentDescription = context.getString(description)
        invalidate()
    }

    fun clearIcon() {
        icon = null
        contentDescription = label
        invalidate()
    }

    // A drag from a key at the edge of the screen must not count as the back gesture.
    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (swipe != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            systemGestureExclusionRects = listOf(Rect(0, 0, width, height))
        }
    }

    override fun onDraw(canvas: Canvas) {
        val (x, y) = width / 2f to height / 2f
        icon?.let {
            val half = iconSize / 2
            it.setBounds(x.toInt() - half, y.toInt() - half, x.toInt() + half, y.toInt() + half)
            it.draw(canvas)
            return
        }
        canvas.drawText(label, x, y - (text.ascent() + text.descent()) / 2, text)
        if (hint.isNotEmpty()) canvas.drawText(hint, width - hintInset, hintInset - small.ascent() / 2, small)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) finger = event.getPointerId(0)
        val index = event.findPointerIndex(finger)
        if (index < 0) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> press(event.x)
            MotionEvent.ACTION_MOVE -> slide(event.getX(index), event.getY(index))
            MotionEvent.ACTION_UP -> lift()
            MotionEvent.ACTION_POINTER_UP -> if (event.actionIndex == index) lift()
            MotionEvent.ACTION_CANCEL -> drop()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        onPress()
        return true
    }

    // For accessibility services; touches are timed here instead.
    override fun performLongClick(): Boolean {
        onLongPress?.invoke(this) ?: return super.performLongClick()
        return true
    }

    override fun onDetachedFromWindow() {
        drop()
        super.onDetachedFromWindow()
    }

    private fun press(x: Float) {
        isPressed = true
        held = false
        downX = x
        steps = 0
        if (repeats || onLongPress != null) postDelayed(hold, HOLD_MS)
    }

    private fun slide(x: Float, y: Float) {
        val moved = travel(x)
        // A finger on its way no longer counts as holding the key.
        if (abs(moved) > slop) removeCallbacks(hold)
        when {
            swiping || isPressed && swipe != null && (repeats || !held) && abs(moved) >= swipe.start -> moveSwipe(swipe ?: return, moved)
            // Sliding off a key takes the press back.
            isPressed && !isInside(x, y) -> {
                release()
                held = true
            }
        }
    }

    private fun lift() {
        finger = NO_FINGER
        release()
        if (swiping) endSwipe(true) else if (!held) performClick()
    }

    private fun moveSwipe(swipe: Swipe, moved: Float) {
        swiping = true
        // The first step comes as soon as the drag starts.
        val now = (moved.sign * ((abs(moved) - swipe.start) / swipe.step + 1).coerceAtLeast(0f)).toInt()
        if (now != steps) swipe.move(now)
        steps = now
    }

    private fun travel(x: Float) = when {
        swipe == null -> 0f
        swipe.bothWays -> x - downX
        else -> (x - downX).coerceAtMost(0f)
    }

    private fun endSwipe(completed: Boolean) {
        swiping = false
        swipe?.end(completed)
    }

    private fun isInside(x: Float, y: Float): Boolean {
        val reach = swipe?.start ?: slop
        return x in -reach..width + (if (swipe?.bothWays == true) reach else slop) && y in -slop..height + slop
    }

    private fun drop() {
        finger = NO_FINGER
        release()
        if (swiping) endSwipe(false)
    }

    private fun release() {
        isPressed = false
        removeCallbacks(hold)
    }

    private companion object {
        const val NO_FINGER = -1
        const val HOLD_MS = 350L
        const val REPEAT_MS = 50L
    }
}
