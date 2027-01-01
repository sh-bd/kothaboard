package io.github.sh_bd.kothaboard.ime

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.concurrent.thread

// Reads the microphone on its own thread until stopped. The caller has checked the permission.
class Recorder(
    private val onChunk: (ShortArray, Int) -> Unit,
    private val onEnd: (failed: Boolean) -> Unit,
) {
    @Volatile private var recording = true
    @Volatile private var wanted = true
    private val worker = thread(start = false, name = "recorder") { record() }

    fun start() = worker.start()

    fun stop() {
        recording = false
    }

    // Stops and throws away what is still being read.
    fun discard() {
        wanted = false
        stop()
    }

    fun discardAndWait() {
        discard()
        worker.join()
    }

    private fun record() {
        val failed = runCatching { open() }.getOrNull()?.let { microphone ->
            try {
                read(microphone)
            } finally {
                microphone.release()
            }
        } ?: true
        onEnd(failed)
    }

    private fun read(microphone: AudioRecord): Boolean {
        val chunk = ShortArray(CHUNK)
        runCatching { microphone.startRecording() }.onFailure { return true }
        while (recording) {
            val count = microphone.read(chunk, 0, chunk.size)
            if (count <= 0) return true
            if (wanted) onChunk(chunk, count)
        }
        return false
    }

    @SuppressLint("MissingPermission")
    private fun open(): AudioRecord? {
        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)
        val size = maxOf(minimum, SAMPLE_RATE * Short.SIZE_BYTES)
        val microphone = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, CHANNEL, ENCODING, size)
        if (microphone.state == AudioRecord.STATE_INITIALIZED) return microphone
        microphone.release()
        return null
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val CHUNK = SAMPLE_RATE / 10
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }
}
