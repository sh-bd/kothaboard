package io.github.sh_bd.kothaboard.ime

import android.annotation.SuppressLint
import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import android.widget.TextView
import io.github.sh_bd.kothaboard.R
import io.github.sh_bd.kothaboard.core.Models

// The button that starts and stops listening. The flat one fits a single row of keys.
@SuppressLint("ViewConstructor")
class VoicePanel(context: Context, private val flat: Boolean, onPress: () -> Unit) : LinearLayout(context) {
    private val level = LevelView(context)
    private val status = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextColor(context.getColor(R.color.ime_text))
        val largest = resources.getDimensionPixelSize(R.dimen.ime_text_status)
        setAutoSizeTextTypeUniformWithConfiguration(largest / 2, largest, 1, TypedValue.COMPLEX_UNIT_PX)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    init {
        orientation = if (flat) HORIZONTAL else VERTICAL
        setBackgroundResource(R.drawable.ime_panel)
        val padding = 2 * resources.getDimensionPixelSize(R.dimen.ime_gap)
        setPadding(padding, padding, padding, padding)
        addView(level, share(2f))
        addView(status, share(3f))
        setOnClickListener { onPress() }
    }

    fun setState(state: Dictation.State, language: String, error: String?) {
        val active = state == Dictation.State.LISTENING || state == Dictation.State.PREPARING
        level.visibility = if (error == null) VISIBLE else GONE
        status.text = error ?: when (state) {
            Dictation.State.IDLE -> context.getString(R.string.ime_tap_to_speak)
            Dictation.State.PREPARING -> context.getString(R.string.ime_preparing)
            Dictation.State.LISTENING -> listening(language)
            Dictation.State.FINISHING -> context.getString(R.string.ime_finishing)
        }
        if (!active) setLevel(0f)
        isEnabled = state != Dictation.State.FINISHING
        isActivated = active
    }

    fun setLevel(value: Float) {
        level.level = value
    }

    private fun listening(language: String): String {
        val stop = context.getString(R.string.ime_tap_to_stop)
        return if (flat) stop else "${context.getString(R.string.ime_listening, Models.name(language))}\n$stop"
    }

    private fun share(weight: Float) =
        if (flat) LayoutParams(0, MATCH_PARENT, weight) else LayoutParams(MATCH_PARENT, 0, weight)
}
