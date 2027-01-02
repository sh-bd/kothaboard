package io.github.sh_bd.kothaboard.core

// The Rust library; see android/native/src. Failures arrive as IOException.
internal object Native {
    init {
        System.loadLibrary("kothaboard")
    }

    const val VAD = 0
    const val BUILTIN = 1
    const val IMPORTED = 2

    // Called on the dictation thread.
    interface Listener {
        fun onText(run: Long, committed: String, partial: String?)
        fun onFlushed(run: Long)
        fun onStopped(run: Long)
        fun onFailed(run: Long, message: String)
    }

    @JvmStatic external fun install(root: String, kind: Int, fd: Int, offset: Long, length: Long): Array<String>
    @JvmStatic external fun models(root: String): Array<String>
    @JvmStatic external fun remove(root: String, path: String)
    @JvmStatic external fun catalog(): Array<String>
    @JvmStatic external fun symbols(code: String): Array<String>

    @JvmStatic external fun clips(file: String): Array<String>
    @JvmStatic external fun addClip(file: String, text: String, time: Long)
    @JvmStatic external fun pinClip(file: String, text: String, pinned: Boolean)
    @JvmStatic external fun removeClip(file: String, text: String)
    @JvmStatic external fun clearClips(file: String)

    @JvmStatic external fun reportPanics(file: String, header: String)
    @JvmStatic external fun nativeTrace(tombstone: ByteArray): String

    @JvmStatic external fun create(root: String, listener: Listener): Long
    @JvmStatic external fun start(handle: Long, run: Long, language: String)
    @JvmStatic external fun push(handle: Long, pcm: ShortArray, count: Int): Float
    @JvmStatic external fun flush(handle: Long, run: Long, language: String)
    @JvmStatic external fun stop(handle: Long, run: Long)
    @JvmStatic external fun cancel(handle: Long)
    @JvmStatic external fun unload(handle: Long)
    @JvmStatic external fun destroy(handle: Long)
}
