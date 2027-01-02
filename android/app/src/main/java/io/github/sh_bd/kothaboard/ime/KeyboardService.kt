package io.github.sh_bd.kothaboard.ime

import android.Manifest
import android.app.KeyguardManager
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import io.github.sh_bd.kothaboard.R
import io.github.sh_bd.kothaboard.core.Clip
import io.github.sh_bd.kothaboard.core.ClipHistory
import io.github.sh_bd.kothaboard.core.CrashLog
import io.github.sh_bd.kothaboard.core.Preferences
import io.github.sh_bd.kothaboard.core.paintNavigationBar
import io.github.sh_bd.kothaboard.settings.SettingsActivity
import kotlin.concurrent.thread

class KeyboardService : InputMethodService(), KeyboardView.Actions, Dictation.Host {
    private lateinit var preferences: Preferences
    private lateinit var dictation: Dictation
    private lateinit var history: ClipHistory
    private lateinit var crashes: CrashLog
    private val onCopy = ClipboardManager.OnPrimaryClipChangedListener {
        history.record()
        keyboard?.refreshClips()
    }
    private val editor = Editor(this)
    private var keyboard: KeyboardView? = null
    private var symbols: Symbols? = null
    private var error: String? = null
    private var field: Field? = null
    private var isNewField = false
    // The previous keyboard comes back once the last words are written.
    private var returning = false

    // Inside a web page, moving to another field arrives as a restart of the same one.
    private data class Field(val id: Int, val kind: Int)

    override fun onCreate() {
        super.onCreate()
        preferences = Preferences(this)
        dictation = Dictation(this, this)
        history = ClipHistory(this)
        crashes = CrashLog(this)
        thread(name = "crashes") {
            crashes.collect()
            Handler(Looper.getMainLooper()).post(::showCrash)
        }
        clipboard().addPrimaryClipChangedListener(onCopy)
    }

    override fun onDestroy() {
        clipboard().removePrimaryClipChangedListener(onCopy)
        dictation.destroy()
        super.onDestroy()
    }

    override fun onCreateInputView(): View = KeyboardView(this, this).also {
        keyboard = it
        window.window?.paintNavigationBar(getColor(R.color.ime_background))
        showLanguage()
        showState()
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onStartInput(info: EditorInfo, restarting: Boolean) {
        val next = Field(info.fieldId, info.inputType and (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION))
        isNewField = !restarting || next != field
        field = next
        if (restarting) editor.settle()
        editor.attach(info)
        if (isNewField) returning = false
        if (isNewField) dictation.cancel() else if (dictation.isBusy) dictation.restart()
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        // Copied while another keyboard was in use.
        history.record()
        keyboard?.vibrate = preferences.vibrate
        showCrash()
        showLanguage()
        if (restarting && !isNewField) return
        error = null
        keyboard?.reset(preferences.miniBar)
        showState()
        if (preferences.listenOnOpen && !isPassword(info) && canRecord()) listen()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        returning = false
        editor.finishWords()
        dictation.close()
        editor.settle()
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(
        oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int, composingStart: Int, composingEnd: Int,
    ) {
        super.onUpdateSelection(oldStart, oldEnd, newStart, newEnd, composingStart, composingEnd)
        if (!editor.wasMoved(newStart, newEnd, composingStart, composingEnd)) return
        editor.settle()
        dictation.restart()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) dictation.unload()
    }

    override fun type(text: String) = press { editor.type(text) }

    override fun punctuate(mark: String) = press { editor.punctuate(mark, symbols?.automatic.orEmpty()) }

    override fun erase() = press { editor.erase() }

    override fun selectBack(words: Int) = drag { editor.selectBack(words) }

    override fun moveCursor(letters: Int) = drag { editor.moveCursor(letters) }

    override fun endDrag(completed: Boolean) = drag { editor.endDrag(completed) }

    override fun enter() = press { editor.enter() }

    override fun paste() {
        history.latest()?.takeIf { it.isNotEmpty() }?.let(::type)
    }

    override fun clips(): List<Clip>? = if (preferences.clipHistory && !isLocked()) history.all() else null

    override fun pinClip(clip: Clip) {
        history.pin(clip)
    }

    override fun removeClip(clip: Clip) {
        history.remove(clip)
    }

    override fun clearClips() {
        history.clear()
    }

    override fun reportCrash() {
        dismissCrash()
        openSettings { putExtra(SettingsActivity.SHOW_CRASH, true) }
    }

    override fun dismissCrash() {
        crashes.dismiss()
        showCrash()
    }

    override fun toggleVoice() {
        when {
            dictation.state != Dictation.State.IDLE -> {
                returning = preferences.returnAfter
                dictation.stop()
            }
            canRecord() -> listen()
            else -> openSettings()
        }
    }

    override fun toggleLanguage() {
        returning = false
        val other = other() ?: return openSettings()
        preferences.current = other
        dictation.switchLanguage(other)
        showLanguage()
        showState()
    }

    override fun otherKeyboard() {
        if (!switchBack()) chooseKeyboard()
    }

    private fun switchBack(): Boolean {
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            switchToPreviousInputMethod()
        } else {
            manager().switchToLastInputMethod(window.window?.attributes?.token)
        }
    }

    override fun chooseKeyboard() {
        returning = false
        manager().showInputMethodPicker()
    }

    override fun onText(committed: String, partial: String?) = editor.dictate(committed, partial)

    override fun onLevel(level: Float) {
        keyboard?.setLevel(level)
    }

    override fun onState(state: Dictation.State) {
        showState()
        if (state != Dictation.State.IDLE || !returning) return
        returning = false
        switchBack()
    }

    override fun onError(message: String) {
        returning = false
        error = message
        showState()
    }

    // Keys do nothing while another finger is dragging.
    private fun press(action: () -> Unit) {
        returning = false
        dictation.afterWords { if (!editor.isDragging) action() }
    }

    private fun drag(action: () -> Unit) {
        returning = false
        dictation.afterWords(held = editor.isDragging, action)
    }

    private fun listen() {
        error = null
        dictation.start(preferences.current)
    }

    private fun showLanguage() {
        val current = preferences.current
        val symbols = Symbols.of(current).also { symbols = it }
        keyboard?.setLanguage(current, other(), symbols)
    }

    private fun showCrash() {
        keyboard?.showCrash(crashes.isNew)
    }

    private fun showState() {
        keyboard?.setState(dictation.state, preferences.current, error)
    }

    private fun other() = if (preferences.current == preferences.first) preferences.second else preferences.first

    private fun canRecord() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun openSettings(extras: Intent.() -> Unit = {}) =
        startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply(extras))

    // Others may hold a locked phone, for example to answer a notification.
    private fun isLocked() = getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun clipboard() = getSystemService(ClipboardManager::class.java)

    private fun manager() = getSystemService(InputMethodManager::class.java)

    private fun isPassword(info: EditorInfo): Boolean {
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        return when (info.inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }
}
