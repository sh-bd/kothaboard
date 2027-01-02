package io.github.sh_bd.kothaboard.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.sh_bd.kothaboard.R
import io.github.sh_bd.kothaboard.core.Clip
import io.github.sh_bd.kothaboard.core.Models
import io.github.sh_bd.kothaboard.core.padForSystemBars

@SuppressLint("ViewConstructor")
class KeyboardView(context: Context, private val actions: Actions) : LinearLayout(context) {
    interface Actions {
        fun type(text: String)
        fun punctuate(mark: String)
        fun erase()
        fun selectBack(words: Int)
        fun moveCursor(letters: Int)
        fun endDrag(completed: Boolean)
        fun enter()
        fun paste()
        // Null when the history is off or the phone is locked.
        fun clips(): List<Clip>?
        fun pinClip(clip: Clip)
        fun removeClip(clip: Clip)
        fun clearClips()
        fun reportCrash()
        fun dismissCrash()
        fun toggleVoice()
        fun toggleLanguage()
        fun otherKeyboard()
        fun chooseKeyboard()
    }

    private enum class Page { VOICE, SYMBOLS, CLIPS }

    private val gap = resources.getDimensionPixelSize(R.dimen.ime_gap)
    private val eraser = drag(R.dimen.ime_word_step, R.dimen.ime_word_step, bothWays = false) { actions.selectBack(-it) }
    private val cursor = drag(R.dimen.ime_cursor_start, R.dimen.ime_cursor_step, bothWays = true) { actions.moveCursor(it) }
    private val padDigits = digits(R.dimen.ime_text_digit)
    private val pageDigits = digits(R.dimen.ime_text)
    private val question = mark { question }
    private val comma = mark { comma }
    private val stop = mark { stop }
    private val pageKey = KeyView(context, bold = true, size = R.dimen.ime_text_small) { act { showPage(if (shown == Page.SYMBOLS) Page.VOICE else Page.SYMBOLS) } }
    private val currency = key { type(symbols.currency) }
    private val languages = chip { actions.toggleLanguage() }
    private val miniLanguage = KeyView(context, bold = true, size = R.dimen.ime_text_small) { act(actions::toggleLanguage) }
    private val collapse = iconKey(R.drawable.ic_key_collapse, R.string.ime_collapse) { showMiniBar(true) }
    private val clipboard = iconKey(R.drawable.ic_key_clipboard, R.string.ime_clipboard, long = actions::paste) { toggleClips() }
    private val clipTitle = title()
    private val clear = chip(::clearClips)
    private val panel = VoicePanel(context, flat = false) { act(actions::toggleVoice) }
    private val miniPanel = VoicePanel(context, flat = true) { act(actions::toggleVoice) }
    private val crashBar = crashBar()
    private val topBar = topBar()
    private val miniBar = miniBar()
    private val voicePage = voicePage()
    private val symbolPage = symbolPage()
    private val clipPage = ClipPage(context, object : ClipPage.Actions {
        override fun choose(clip: Clip) = act {
            actions.type(clip.text)
            showPage(Page.VOICE)
        }

        override fun pin(clip: Clip) = act {
            actions.pinClip(clip)
            refreshClips()
        }

        override fun remove(clip: Clip) = act {
            actions.removeClip(clip)
            refreshClips()
        }

        override fun onHold() = act {}
    })
    private val pages = FrameLayout(context).apply {
        addView(voicePage)
        addView(symbolPage)
        addView(clipPage)
    }
    private var symbols = Symbols(List(10) { it.toString() }, ".", ",", "?", "€")
    private var shown = Page.VOICE
    private var isClearing = false
    var vibrate = true

    init {
        orientation = VERTICAL
        // Number pads read left to right in every language.
        layoutDirection = LAYOUT_DIRECTION_LTR
        setBackgroundColor(context.getColor(R.color.ime_background))
        setPadding(gap, gap, gap, gap)
        padForSystemBars(gap)
        addRow(R.dimen.ime_bar_height, crashBar)
        showCrash(false)
        addRow(R.dimen.ime_bar_height, topBar)
        addRow(R.dimen.ime_page_height, pages)
        addRow(R.dimen.ime_key_height, miniBar)
        addRow(R.dimen.ime_key_height, row(listOf(pageKey to 1.4f, question to 1.1f, comma to 1.1f, space() to 4f, stop to 1.2f, enter() to 1.6f)))
        reset(mini = false)
    }

    fun setLanguage(current: String, other: String?, symbols: Symbols) {
        this.symbols = symbols
        listOf(padDigits, pageDigits).forEach { keys -> keys.zip(symbols.digits) { key, digit -> key.label = digit } }
        question.label = symbols.question
        question.hint = "!"
        comma.label = symbols.comma
        comma.hint = "-"
        stop.label = symbols.stop
        stop.hint = if (symbols.stop == ".") "…" else "."
        currency.label = symbols.currency
        miniLanguage.label = short(current)
        val description = if (other == null) {
            context.getString(R.string.ime_add_language, Models.name(current))
        } else {
            context.getString(R.string.ime_switch_language, Models.name(current), Models.name(other))
        }
        languages.contentDescription = description
        miniLanguage.contentDescription = description
        languages.text = SpannableStringBuilder().apply {
            append(short(current), StyleSpan(Typeface.BOLD), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val rest = if (other == null) "  +" else "  ⇄  ${short(other)}"
            append(rest, ForegroundColorSpan(context.getColor(R.color.ime_hint)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    fun setState(state: Dictation.State, language: String, error: String?) =
        listOf(panel, miniPanel).forEach { it.setState(state, language, error) }

    fun showCrash(visible: Boolean) = show(crashBar, visible)

    fun setLevel(value: Float) = listOf(panel, miniPanel).forEach { it.setLevel(value) }

    // Back to how the keyboard looks when it opens.
    fun reset(mini: Boolean) {
        show(collapse, mini)
        showPage(Page.VOICE)
        showMiniBar(mini)
    }

    private fun showMiniBar(show: Boolean) {
        show(miniBar, show)
        listOf(topBar, pages, pageKey).forEach { show(it, !show) }
    }

    // Shows texts copied or changed while the page is open.
    fun refreshClips() {
        if (shown != Page.CLIPS) return
        clipPage.show(actions.clips().orEmpty())
        askToClear(false)
    }

    private fun toggleClips() {
        when {
            shown == Page.CLIPS -> showPage(Page.VOICE)
            actions.clips() == null -> actions.paste()
            else -> showPage(Page.CLIPS)
        }
    }

    // The first tap asks, the second one clears.
    private fun clearClips() {
        if (!isClearing) return askToClear(true)
        actions.clearClips()
        refreshClips()
    }

    private fun askToClear(ask: Boolean) {
        isClearing = ask
        clear.setText(if (ask) R.string.ime_clear_sure else R.string.ime_clear)
    }

    private fun showPage(page: Page) {
        shown = page
        val symbols = page == Page.SYMBOLS
        val clips = page == Page.CLIPS
        show(voicePage, page == Page.VOICE)
        show(symbolPage, symbols)
        show(clipPage, clips)
        show(languages, !clips)
        show(clear, clips)
        clipTitle.text = if (clips) context.getString(R.string.ime_clipboard) else ""
        clipboard.setBackgroundResource(if (clips) R.drawable.ime_key_enter else R.drawable.ime_key)
        clipboard.setIcon(
            R.drawable.ic_key_clipboard, if (clips) R.string.ime_close_clips else R.string.ime_clipboard,
            if (clips) R.color.ime_on_enter else R.color.ime_text,
        )
        pageKey.label = context.getString(R.string.ime_symbols)
        if (symbols) pageKey.setIcon(R.drawable.ic_key_mic, R.string.ime_show_voice) else pageKey.clearIcon()
        clipPage.scrollTo(0, 0)
        if (clips) refreshClips() else clipPage.show(emptyList())
    }

    private fun show(view: View, visible: Boolean) {
        view.visibility = if (visible) VISIBLE else GONE
    }

    private fun short(code: String) = Models.base(code).uppercase()

    private fun act(action: () -> Unit) {
        if (vibrate) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        action()
    }

    private fun drag(start: Int, step: Int, bothWays: Boolean, onMove: (Int) -> Unit) =
        object : KeyView.Swipe(resources.getDimension(start), resources.getDimension(step), bothWays) {
            override fun move(steps: Int) = act { onMove(steps) }
            override fun end(completed: Boolean) = actions.endDrag(completed)
        }

    private fun key(size: Int = R.dimen.ime_text, press: Actions.() -> Unit) = KeyView(context, size = size) { act { actions.press() } }

    // The keys for 0 to 9, in that order.
    private fun digits(size: Int) = List(10) { i -> key(size) { type(symbols.digits[i]) } }

    private fun symbol(symbol: Char, size: Int = R.dimen.ime_text): KeyView {
        val text = symbol.toString()
        return key(size) { if (symbol in MARKS) punctuate(text) else type(text) }.apply { label = text }
    }

    // A punctuation key; a long press writes the mark shown as its hint.
    private fun mark(symbol: Symbols.() -> String) =
        KeyView(context, onLongPress = { act { actions.punctuate(hint) } }) { act { actions.punctuate(symbols.symbol()) } }

    private fun iconKey(
        icon: Int, description: Int, tint: Int = R.color.ime_text,
        long: (() -> Unit)? = null, press: () -> Unit,
    ) = KeyView(context, onLongPress = long?.let { { act(it) } }) { act(press) }.apply { setIcon(icon, description, tint) }

    private fun backspace() = KeyView(context, repeats = true, swipe = eraser) { act(actions::erase) }
        .apply { setIcon(R.drawable.ic_key_backspace, R.string.ime_backspace) }

    private fun space() = KeyView(context, onLongPress = { act(actions::chooseKeyboard) }, swipe = cursor) { act { actions.type(" ") } }
        .apply { setIcon(R.drawable.ic_key_space, R.string.ime_space, R.color.ime_hint) }

    private fun enter() = iconKey(R.drawable.ic_key_enter, R.string.ime_enter, tint = R.color.ime_on_enter) { actions.enter() }
        .apply { setBackgroundResource(R.drawable.ime_key_enter) }

    private fun title() = TextView(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(context.getColor(R.color.ime_text))
        setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.ime_text_status))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun chip(press: () -> Unit) = TextView(context).apply {
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(context.getColor(R.color.ime_text))
        setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.ime_text_small))
        setBackgroundResource(R.drawable.ime_pill)
        val side = resources.getDimensionPixelSize(R.dimen.ime_chip_padding)
        setPadding(side, 0, side, 0)
        setOnClickListener { act(press) }
    }

    private fun topBar() = LinearLayout(context).apply {
        val square = resources.getDimensionPixelSize(R.dimen.ime_bar_height)
        addView(iconKey(R.drawable.ic_key_keyboard, R.string.ime_other_keyboard, long = actions::chooseKeyboard) { actions.otherKeyboard() }, spaced(square))
        addView(clipboard, spaced(square))
        addView(collapse, spaced(square))
        addView(clipTitle, LayoutParams(0, MATCH_PARENT, 1f).apply { marginStart = 2 * gap })
        addView(languages, spaced(WRAP_CONTENT))
        addView(clear, spaced(WRAP_CONTENT))
    }

    private fun crashBar() = LinearLayout(context).apply {
        val title = title().apply { setText(R.string.ime_crashed) }
        addView(title, LayoutParams(0, MATCH_PARENT, 1f).apply { marginStart = 4 * gap })
        addView(chip(actions::reportCrash).apply { setText(R.string.ime_crash_report) }, spaced(WRAP_CONTENT))
        addView(chip(actions::dismissCrash).apply { setText(R.string.ime_crash_dismiss) }, spaced(WRAP_CONTENT))
    }

    private fun spaced(width: Int) = LayoutParams(width, MATCH_PARENT).apply { setMargins(gap, gap, gap, gap) }

    private fun miniBar() = row(
        listOf(
            symbol('—') to 1f, miniLanguage to 1f, miniPanel to 4f, backspace() to 1.2f,
            iconKey(R.drawable.ic_key_expand, R.string.ime_expand) { showMiniBar(false) } to 1f,
        ),
    )

    private fun voicePage() = LinearLayout(context).apply {
        val pad = (1..9).chunked(3).map { line -> line.map { padDigits[it] } } +
            listOf(listOf(padSymbol('-'), padDigits[0], padSymbol('.')))
        val side = rows(listOf(evenRow(listOf(padSymbol('@'), padSymbol('—'))), evenRow(listOf(backspace()))))
        side.addView(panel, 0, LayoutParams(MATCH_PARENT, 0, 2f).apply { setMargins(gap, gap, gap, gap) })
        addView(rows(pad.map { evenRow(it) }), LayoutParams(0, MATCH_PARENT, 3f))
        addView(side, LayoutParams(0, MATCH_PARENT, 2f))
    }

    private fun symbolPage() = rows(
        listOf(row((pageDigits.drop(1) + pageDigits[0]).map { it to 1f } + (backspace() to 1.35f))) +
            SYMBOLS.map { line -> evenRow(line.map { if (it == CURRENCY) currency else symbol(it) }) },
    )

    private fun padSymbol(symbol: Char) = symbol(symbol, R.dimen.ime_text_digit)

    private fun evenRow(keys: List<View>) = row(keys.map { it to 1f })

    private fun rows(rows: List<View>) = LinearLayout(context).apply {
        orientation = VERTICAL
        rows.forEach { addView(it, LayoutParams(MATCH_PARENT, 0, 1f)) }
    }

    private fun row(keys: List<Pair<View, Float>>) = LinearLayout(context).apply {
        keys.forEach { (key, weight) ->
            addView(key, LayoutParams(0, MATCH_PARENT, weight).apply { setMargins(gap, gap, gap, gap) })
        }
    }

    private fun addRow(height: Int, row: View) =
        addView(row, LayoutParams(MATCH_PARENT, resources.getDimensionPixelSize(height)))

    private companion object {
        const val CURRENCY = '¤'
        const val MARKS = "!:;-—.@"
        val SYMBOLS = listOf("@#$¤&-+()/", "*\"':;!=%_~", "|{}[]<>\\^•")
    }
}
