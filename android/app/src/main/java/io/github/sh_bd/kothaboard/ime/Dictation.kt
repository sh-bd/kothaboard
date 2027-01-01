package io.github.sh_bd.kothaboard.ime

import android.content.Context
import android.os.Handler
import android.os.Looper
import io.github.sh_bd.kothaboard.R
import io.github.sh_bd.kothaboard.core.Models
import io.github.sh_bd.kothaboard.core.Native
import kotlin.concurrent.thread

// Connects the microphone to the Rust engine. Everything here runs on the main thread unless noted.
class Dictation(private val context: Context, private val host: Host) {
    enum class State { IDLE, PREPARING, LISTENING, FINISHING }

    interface Host {
        fun onText(committed: String, partial: String?)
        fun onLevel(level: Float)
        fun onState(state: State)
        fun onError(message: String)
    }

    var state = State.IDLE
        private set(value) {
            if (field == value) return
            field = value
            host.onState(value)
        }

    // Words or keys are still on their way to the editor.
    val isBusy get() = isWriting || hasPartial
    private val isWriting get() = state == State.FINISHING || waiting.isNotEmpty()

    private val main = Handler(Looper.getMainLooper())
    private val models = Models(context)
    private val silence = Runnable { stop() }
    private val waiting = ArrayDeque<() -> Unit>()
    private val recorders = mutableSetOf<Recorder>()
    private var recorder: Recorder? = null
    private var language = ""
    private var handle = 0L
    private var run = 0L
    private var hasPartial = false
    private var installing = false
    private var unpackError: Throwable? = null
    private var destroyed = false

    fun start(language: String) {
        if (state != State.IDLE) return
        this.language = language
        // A failed unpack is tried again once its language is needed.
        if (handle == 0L || (unpackError != null && !hasModel())) {
            state = State.PREPARING
            prepare()
        } else {
            listen()
        }
    }

    // Writes out what was heard, then goes idle.
    fun stop() {
        when (state) {
            State.PREPARING -> state = State.IDLE
            State.LISTENING -> {
                state = State.FINISHING
                main.removeCallbacks(silence)
                recorder?.stop()
            }
            else -> Unit
        }
    }

    // Drops whatever has not been shown yet.
    fun cancel() {
        main.removeCallbacks(silence)
        recorder?.discard()
        recorder = null
        leaveRun()
        if (handle != 0L) Native.cancel(handle)
        state = State.IDLE
    }

    // Like cancel, but keys already pressed still count.
    fun close() {
        val keys = waiting.toList()
        cancel()
        keys.forEach { it() }
    }

    // Starts a new sentence, for when the text around the cursor has changed.
    fun restart() {
        if (state == State.FINISHING) return cancel()
        if (state != State.LISTENING) return
        leaveRun()
        Native.start(handle, run, language)
    }

    // Runs the action after the words spoken before it; held means the editor keeps those back itself.
    fun afterWords(held: Boolean = false, action: () -> Unit) {
        val mustWait = if (held) isWriting else isBusy
        if (mustWait) flush(action) else action()
    }

    fun switchLanguage(language: String) {
        this.language = language
        if (state == State.LISTENING) flush {}
    }

    fun unload() {
        if (state == State.IDLE && handle != 0L) Native.unload(handle)
    }

    fun destroy() {
        destroyed = true
        cancel()
        // The recorders use the handle, so they have to end first.
        recorders.forEach { it.discardAndWait() }
        if (handle != 0L) Native.destroy(handle)
        handle = 0L
    }

    private fun flush(action: () -> Unit) {
        waiting.addLast(action)
        Native.flush(handle, run, language)
    }

    private fun leaveRun() {
        run++
        waiting.clear()
        hasPartial = false
    }

    private fun prepare() {
        if (installing) return
        installing = true
        val isNew = handle == 0L
        thread(name = "prepare") {
            // A full storage need not stop the models that are already there.
            val unpacked = runCatching { models.installBuiltin() }
            val created = if (isNew) runCatching { Native.create(models.root, listener) } else null
            main.post { prepared(unpacked.exceptionOrNull(), created) }
        }
    }

    // created is null when the engine was there before.
    private fun prepared(unpackError: Throwable?, created: Result<Long>?) {
        installing = false
        this.unpackError = unpackError
        val engine = created?.getOrDefault(0L) ?: 0L
        if (destroyed) {
            if (engine != 0L) Native.destroy(engine)
            return
        }
        if (created != null) handle = engine
        if (state != State.PREPARING) return
        if (handle == 0L) fail(created?.exceptionOrNull()?.message) else listen()
    }

    private fun hasModel() = language in models.languages()

    private fun listen() {
        if (!hasModel()) return fail(unpackError?.message ?: context.getString(R.string.ime_no_model, Models.name(language)))
        leaveRun()
        Native.start(handle, run, language)
        val engine = handle
        lateinit var mine: Recorder
        mine = Recorder(
            onChunk = { pcm, count ->
                val level = Native.push(engine, pcm, count)
                main.post { if (recorder === mine && state == State.LISTENING) host.onLevel(level) }
            },
            onEnd = { failed -> main.post { ended(mine, failed) } },
        )
        recorders += mine
        recorder = mine
        mine.start()
        state = State.LISTENING
        expectSpeech()
    }

    private fun ended(ended: Recorder, failed: Boolean) {
        recorders -= ended
        if (recorder !== ended) return
        recorder = null
        main.removeCallbacks(silence)
        state = State.FINISHING
        Native.stop(handle, run)
        if (failed) host.onError(context.getString(R.string.ime_microphone_busy))
    }

    private fun expectSpeech() {
        main.removeCallbacks(silence)
        main.postDelayed(silence, SILENCE_LIMIT_MS)
    }

    private fun fail(message: String?) {
        host.onError(message ?: context.getString(R.string.ime_failed))
        close()
    }

    // Called on the dictation thread; signals of a run already left are dropped.
    private val listener = object : Native.Listener {
        private fun deliver(from: Long, action: () -> Unit) {
            main.post { if (from == run && !destroyed) action() }
        }

        override fun onText(run: Long, committed: String, partial: String?) = deliver(run) {
            hasPartial = if (partial != null) partial.isNotEmpty() else hasPartial && committed.isEmpty()
            host.onText(committed, partial)
            if (state == State.LISTENING) expectSpeech()
        }

        override fun onFlushed(run: Long) = deliver(run) { waiting.removeFirstOrNull()?.invoke() }

        override fun onStopped(run: Long) = deliver(run) { state = State.IDLE }

        override fun onFailed(run: Long, message: String) = deliver(run) { fail(message) }
    }

    // Last, because the thread it starts uses the listener.
    init {
        prepare()
    }

    private companion object {
        // A forgotten microphone turns itself off.
        const val SILENCE_LIMIT_MS = 60_000L
    }
}
