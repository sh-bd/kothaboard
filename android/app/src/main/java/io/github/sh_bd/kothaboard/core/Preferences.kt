package io.github.sh_bd.kothaboard.core

import android.content.Context
import android.content.SharedPreferences

class Preferences(context: Context) {
    private val store: SharedPreferences = context.getSharedPreferences("kothaboard", Context.MODE_PRIVATE)

    // The two languages of the switch on the keyboard; the second is empty when there is none.
    var first: String
        get() = text(FIRST, DEFAULT_FIRST)
        set(value) = put(FIRST, value)

    var second: String?
        get() = text(SECOND, DEFAULT_SECOND).ifEmpty { null }
        set(value) = put(SECOND, value.orEmpty())

    // The side of the switch now in use.
    var current: String
        get() = text(CURRENT, first).takeIf { it == first || it == second } ?: first
        set(value) = put(CURRENT, value)

    // Takes languages that no model covers any more off the switch.
    fun keepOnly(available: List<String>) {
        if (available.isEmpty()) return
        if (second !in available) second = null
        if (first in available) return
        first = second ?: available.first()
        second = null
    }

    var vibrate: Boolean
        get() = flag(VIBRATE, true)
        set(value) = put(VIBRATE, value)

    var listenOnOpen: Boolean
        get() = flag(LISTEN_ON_OPEN)
        set(value) = put(LISTEN_ON_OPEN, value)

    var miniBar: Boolean
        get() = flag(MINI_BAR)
        set(value) = put(MINI_BAR, value)

    // Stopping dictation brings back the keyboard used before.
    var returnAfter: Boolean
        get() = flag(RETURN_AFTER)
        set(value) = put(RETURN_AFTER, value)

    var clipHistory: Boolean
        get() = flag(CLIP_HISTORY, true)
        set(value) = put(CLIP_HISTORY, value)

    // When the last text that the history has seen was copied.
    var lastCopy: Long
        get() = store.getLong(LAST_COPY, 0)
        set(value) = put(LAST_COPY, value)

    // Android has shown its microphone question and the user said no.
    var microphoneRefused: Boolean
        get() = flag(MICROPHONE_REFUSED)
        set(value) = put(MICROPHONE_REFUSED, value)

    // The crash the user dismissed on the keyboard, by its time.
    var crashSeen: Long
        get() = store.getLong(CRASH_SEEN, 0)
        set(value) = put(CRASH_SEEN, value)

    // The end of this app that was looked at last, for finding new crashes.
    var lastExit: Long
        get() = store.getLong(LAST_EXIT, 0)
        set(value) = put(LAST_EXIT, value)

    private fun text(key: String, default: String) = store.getString(key, null) ?: default

    private fun put(key: String, value: String) = store.edit().putString(key, value).apply()

    private fun flag(key: String, default: Boolean = false) = store.getBoolean(key, default)

    private fun put(key: String, value: Boolean) = store.edit().putBoolean(key, value).apply()

    private fun put(key: String, value: Long) = store.edit().putLong(key, value).apply()

    private companion object {
        const val DEFAULT_FIRST = "en"
        const val DEFAULT_SECOND = "bn"
        const val FIRST = "first"
        const val SECOND = "second"
        const val CURRENT = "current"
        const val VIBRATE = "vibrate"
        const val LISTEN_ON_OPEN = "listen_on_open"
        const val MINI_BAR = "mini_bar"
        const val RETURN_AFTER = "return_after"
        const val CLIP_HISTORY = "clip_history"
        const val LAST_COPY = "last_copy"
        const val CRASH_SEEN = "crash_seen"
        const val LAST_EXIT = "last_exit"
        const val MICROPHONE_REFUSED = "microphone_refused"
    }
}
