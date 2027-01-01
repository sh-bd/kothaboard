package io.github.sh_bd.kothaboard.core

import android.content.ClipboardManager
import android.content.Context
import java.io.File
import java.io.IOException

class Clip(val text: String, val pinned: Boolean)

// Recently copied texts, kept only on this phone. A change that fails is left undone.
class ClipHistory(context: Context) {
    private val file = File(context.filesDir, "clips").path
    private val clipboard = context.getSystemService(ClipboardManager::class.java)
    private val preferences = Preferences(context)

    // What a plain paste writes.
    fun latest(): String? = try {
        clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
    } catch (_: SecurityException) {
        // Older Android versions throw when the app that copied a picture has lost access to it.
        null
    }

    // Remembers the text on the clipboard, once per copy, so that a deleted one does not come back.
    fun record() {
        val copied = clipboard.primaryClipDescription ?: return
        if (copied.timestamp == preferences.lastCopy) return
        preferences.lastCopy = copied.timestamp
        if (!preferences.clipHistory || copied.extras?.getBoolean(SENSITIVE) == true) return
        val text = latest() ?: return
        attempt { Native.addClip(file, text, copied.timestamp) }
    }

    fun all(): List<Clip> =
        attempt { Native.clips(file) }.orEmpty().toList().chunked(2) { (text, pinned) -> Clip(text, pinned.toBoolean()) }

    fun pin(clip: Clip) = attempt { Native.pinClip(file, clip.text, !clip.pinned) }

    fun remove(clip: Clip) = attempt { Native.removeClip(file, clip.text) }

    // Pinned texts stay.
    fun clear() = attempt { Native.clearClips(file) }

    private fun <T> attempt(action: () -> T): T? = try {
        action()
    } catch (_: IOException) {
        null
    }

    private companion object {
        // ClipDescription.EXTRA_IS_SENSITIVE, which has a name only since Android 13.
        const val SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}
