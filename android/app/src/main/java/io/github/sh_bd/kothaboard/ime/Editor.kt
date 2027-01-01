package io.github.sh_bd.kothaboard.ime

import android.icu.text.BreakIterator
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import kotlin.math.abs

// Writes into the app's text field. Words still being recognized are kept as composing text.
class Editor(private val service: InputMethodService) {
    private val connection: InputConnection? get() = service.currentInputConnection
    private var composing = ""
    private var spaced = false
    private var lastCommit = ""
    // A terminal or similar: it takes finished text only and cannot be read back.
    private var plain = false
    private var arrows = 0
    private var drag: Drag? = null
    val isDragging get() = drag != null

    // A drag on Backspace or Space, and what was dictated meanwhile.
    private class Drag(val start: Int, val end: Int, val before: String, val after: String) {
        val isRightToLeft = (before.reversed() + after).firstNotNullOfOrNull(::direction) ?: false
        var words = 0
        var committed = ""
        var partial: String? = null
    }

    fun attach(info: EditorInfo) {
        drag = null
        composing = ""
        lastCommit = ""
        spaced = false
        plain = info.inputType == InputType.TYPE_NULL
        arrows = 0
    }

    fun dictate(committed: String, partial: String?) {
        val held = drag ?: return write(committed, partial)
        held.committed += committed
        if (committed.isNotEmpty() || partial != null) held.partial = partial
    }

    private fun write(committed: String, partial: String?) = edit {
        if (composing.isEmpty() && !plain) spaced = needsSpace(getTextBeforeCursor(1, 0))
        if (committed.isNotEmpty()) {
            lastCommit = fit(committed)
            commitText(lastCommit, 1)
            composing = ""
            spaced = true
        }
        if (partial != null && !plain) {
            val text = fit(partial)
            if (text != composing) setComposingText(text, 1)
            composing = text
        }
    }

    fun settle() {
        endDrag(false)
        finishWords()
    }

    // Leaves the words on screen as they are.
    fun finishWords() {
        if (composing.isNotEmpty()) connection?.finishComposingText()
        composing = ""
    }

    fun type(text: String) = edit {
        commitText(text, 1)
        spaced = needsSpace(text)
        lastCommit = ""
    }

    // The engine ends sentences itself, so a mark typed right after one takes its place.
    fun punctuate(mark: String, automatic: Collection<String>) {
        if (lastCommit.takeLast(1) in automatic && isBeforeCursor(lastCommit)) connection?.deleteSurroundingText(1, 0)
        type(mark)
    }

    fun erase() {
        service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        lastCommit = ""
    }

    // Selects this many words before the cursor, for endDrag to delete.
    fun selectBack(words: Int) {
        val drag = drag ?: startDrag() ?: return
        drag.words = words
        connection?.setSelection(drag.start - lengthOfWords(drag.before, words), drag.end)
    }

    // Moves the cursor to the right by letters from where the drag began, or to the left if negative.
    fun moveCursor(steps: Int) {
        if (plain) return pressArrows(steps)
        val drag = drag ?: startDrag() ?: return
        val letters = if (drag.isRightToLeft) -steps else steps
        val from = if (letters < 0) drag.start else drag.end
        val at = from + distance(drag.before, drag.after, letters)
        connection?.setSelection(if (letters == 0) drag.start else at, at)
    }

    private fun pressArrows(steps: Int) {
        val key = if (steps < arrows) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        repeat(abs(steps - arrows)) { service.sendDownUpKeyEvents(key) }
        arrows = steps
    }

    fun endDrag(completed: Boolean) {
        arrows = 0
        val ended = drag ?: return
        drag = null
        when {
            !completed -> connection?.setSelection(ended.start, ended.end)
            ended.words > 0 -> connection?.commitText("", 1)
        }
        lastCommit = ""
        write(ended.committed, ended.partial)
    }

    fun enter() {
        val options = service.currentInputEditorInfo?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        val newline = options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 ||
            action == EditorInfo.IME_ACTION_NONE || action == EditorInfo.IME_ACTION_UNSPECIFIED
        when {
            !newline -> connection?.performEditorAction(action)
            plain -> service.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            else -> return type("\n")
        }
        spaced = false
        lastCommit = ""
    }

    // True when the cursor left the composing words, or the app cleared or ended them.
    fun wasMoved(start: Int, end: Int, composingStart: Int, composingEnd: Int): Boolean = when {
        composing.isEmpty() -> false
        composingStart >= 0 -> start != composingEnd || end != composingEnd
        // Some editors never report the region, and some reports are late.
        else -> !isBeforeCursor(composing)
    }

    private fun startDrag(): Drag? {
        if (plain) return null
        val connection = connection ?: return null
        val text = connection.getExtractedText(ExtractedTextRequest(), 0) ?: return null
        val before = connection.getTextBeforeCursor(DRAG_REACH, 0) ?: return null
        val after = connection.getTextAfterCursor(DRAG_REACH, 0) ?: return null
        val (start, end) = listOf(text.selectionStart, text.selectionEnd).sorted().map { it + text.startOffset }
        if (start < before.length) return null
        return Drag(start, end, before.toString(), after.toString()).also { drag = it }
    }

    // Punctuation goes with the word before it.
    private fun lengthOfWords(text: String, words: Int): Int {
        val breaks = BreakIterator.getWordInstance().apply { setText(text) }
        var at = text.length
        repeat(words) {
            at = text.substring(0, at).trimEnd().length
            while (at > 0 && !text[at - 1].isWhitespace()) {
                val end = at
                at = breaks.preceding(end).coerceAtLeast(0)
                if (text.substring(at, end).any { it.isLetterOrDigit() }) break
            }
        }
        return text.length - at
    }

    // The way over this many letters, each taken whole with its signs.
    private fun distance(before: String, after: String, letters: Int): Int {
        val text = before + after
        val breaks = BreakIterator.getCharacterInstance().apply { setText(text) }
        var at = before.length
        repeat(abs(letters)) {
            do {
                at = if (letters < 0) breaks.preceding(at).coerceAtLeast(0) else breaks.following(at).takeIf { it >= 0 } ?: text.length
            } while (isInsideConjunct(text, at))
        }
        return at - before.length
    }

    // Older Android versions stop between the joined consonants of Bangla and its relatives.
    private fun isInsideConjunct(text: String, at: Int) = at in 1 until text.length &&
        text[at - 1] in JOINERS && text[at].isLetter()

    private fun isBeforeCursor(text: String): Boolean =
        connection?.getTextBeforeCursor(text.length, 0)?.let { it.toString() == text } ?: false

    private fun needsSpace(before: CharSequence?) =
        !before.isNullOrEmpty() && !before.last().isWhitespace() && before.last() !in OPENING

    private fun fit(text: String) = if (spaced) text else text.removePrefix(" ")

    private inline fun edit(block: InputConnection.() -> Unit) {
        val connection = connection ?: return
        connection.beginBatchEdit()
        connection.block()
        connection.endBatchEdit()
    }

    private companion object {
        // True for right to left, null for a character without a direction of its own.
        fun direction(character: Char): Boolean? = when (Character.getDirectionality(character)) {
            // Half of an emoji counts as a letter here.
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> if (character.isSurrogate()) null else false
            Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> true
            else -> null
        }

        const val DRAG_REACH = 2000
        // The signs that join consonants in Devanagari, Bangla, Gujarati, Odia, Telugu and Malayalam.
        const val JOINERS = "\u094D\u09CD\u0ACD\u0B4D\u0C4D\u0D4D"
        const val OPENING = "([{\"'“‘«/@#"
    }
}
