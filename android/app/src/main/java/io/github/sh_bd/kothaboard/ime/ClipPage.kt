package io.github.sh_bd.kothaboard.ime

import android.annotation.SuppressLint
import android.content.Context
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import io.github.sh_bd.kothaboard.R
import io.github.sh_bd.kothaboard.core.Clip

// The copied texts as cards, two in a row. A long press on one offers to pin or delete it.
@SuppressLint("ViewConstructor")
class ClipPage(context: Context, private val actions: Actions) : ScrollView(context) {
    interface Actions {
        fun choose(clip: Clip)
        fun pin(clip: Clip)
        fun remove(clip: Clip)
        fun onHold()
    }

    private val gap = resources.getDimensionPixelSize(R.dimen.ime_gap)
    private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var clips = emptyList<Clip>()
    private var selected: Clip? = null

    init {
        isFillViewport = true
        addView(list)
    }

    fun show(clips: List<Clip>) {
        this.clips = clips
        select(null)
    }

    private fun select(clip: Clip?) {
        selected = clip
        list.removeAllViews()
        if (clips.isEmpty()) list.addView(label(context.getString(R.string.ime_no_clips), R.color.ime_hint), LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        clips.chunked(COLUMNS).forEach { line ->
            addRow(R.dimen.ime_clip_height, List(COLUMNS) { line.getOrNull(it)?.let(::card) ?: Space(context) })
            if (clip != null && clip in line) addChoices(clip)
        }
    }

    private fun addChoices(clip: Clip) {
        val row = addRow(
            R.dimen.ime_key_height,
            listOf(
                choice(if (clip.pinned) R.string.ime_unpin else R.string.ime_pin, R.drawable.ic_key_pin) { actions.pin(clip) },
                choice(R.string.ime_delete, R.drawable.ic_key_delete) { actions.remove(clip) },
            ),
        )
        post { smoothScrollTo(0, (row.bottom - height).coerceAtLeast(scrollY)) }
    }

    private fun card(clip: Clip) = FrameLayout(context).apply {
        setBackgroundResource(R.drawable.ime_panel)
        isActivated = clip === selected
        val text = label(clip.text.take(PREVIEW), R.color.ime_text).apply {
            gravity = Gravity.START or Gravity.TOP
            maxLines = PREVIEW_LINES
            ellipsize = TextUtils.TruncateAt.END
        }
        val side = resources.getDimensionPixelSize(R.dimen.ime_clip_padding)
        val pin = resources.getDimensionPixelSize(R.dimen.ime_clip_pin)
        addView(text, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(side, side, if (clip.pinned) side + pin else side, 0) })
        if (clip.pinned) addView(pinMark(), FrameLayout.LayoutParams(pin, pin, Gravity.END or Gravity.TOP).apply { setMargins(0, side, side / 2, 0) })
        setOnClickListener { if (clip === selected) select(null) else actions.choose(clip) }
        setOnLongClickListener {
            actions.onHold()
            select(clip.takeIf { it !== selected })
            true
        }
    }

    private fun pinMark() = ImageView(context).apply {
        setImageResource(R.drawable.ic_key_pin)
        setColorFilter(context.getColor(R.color.ime_accent))
        contentDescription = context.getString(R.string.ime_pinned)
    }

    private fun choice(text: Int, icon: Int, onPress: () -> Unit) = FrameLayout(context).apply {
        setBackgroundResource(R.drawable.ime_key)
        val label = label(context.getString(text), R.color.ime_text).apply {
            val size = resources.getDimensionPixelSize(R.dimen.ime_clip_pin)
            val image = context.getDrawable(icon)?.mutate()?.apply {
                setTint(context.getColor(R.color.ime_text))
                setBounds(0, 0, size, size)
            }
            setCompoundDrawables(image, null, null, null)
            compoundDrawablePadding = 2 * gap
        }
        addView(label, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        setOnClickListener { onPress() }
    }

    private fun label(text: String, color: Int) = TextView(context).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextColor(context.getColor(color))
        setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.ime_text_small))
    }

    private fun addRow(height: Int, cells: List<View>) = LinearLayout(context).also { row ->
        cells.forEach { cell -> row.addView(cell, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { setMargins(gap, gap, gap, gap) }) }
        list.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, resources.getDimensionPixelSize(height)))
    }

    private companion object {
        const val COLUMNS = 2
        const val PREVIEW = 200
        const val PREVIEW_LINES = 3
    }
}
