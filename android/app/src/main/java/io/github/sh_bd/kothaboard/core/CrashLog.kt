package io.github.sh_bd.kothaboard.core

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import io.github.sh_bd.kothaboard.BuildConfig
import io.github.sh_bd.kothaboard.R
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.util.Date

// The last crash, kept on this phone until the user sends or deletes it.
class CrashLog(private val context: Context) {
    private val file = File(context.filesDir, "crash.txt")
    private val preferences = Preferences(context)

    // Reports go here; without an address the feature is hidden.
    val address = context.getString(R.string.crash_email)
    val exists get() = address.isNotBlank() && file.exists()

    // Not yet dismissed on the keyboard.
    val isNew get() = exists && file.lastModified() != preferences.crashSeen

    val time: String get() = DateFormat.getDateTimeInstance().format(Date(file.lastModified()))

    fun install() {
        if (preferences.lastExit == 0L) preferences.lastExit = System.currentTimeMillis()
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { file.writeText("$HEADER\nThread: ${thread.name}\n${Log.getStackTraceString(error)}".take(MAX_LENGTH)) }
            next?.uncaughtException(thread, error)
        }
        Native.reportPanics(file.path, HEADER)
    }

    // Looks for crashes in native code, which only Android itself can note. Slow: call it off the main thread.
    fun collect() = synchronized(LOCK) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@synchronized
        val exits = context.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(null, 0, 0)
            .filter { it.timestamp > preferences.lastExit }
        val last = exits.maxOfOrNull { it.timestamp } ?: return@synchronized
        preferences.lastExit = last
        val crash = exits.firstOrNull { it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE } ?: return@synchronized
        // A Rust panic ends as a native crash too, but has left a better note. So has any later crash.
        if (crash.timestamp < file.lastModified() + SAME_CRASH_MS) return@synchronized
        try {
            // Android 11 gives no trace.
            val trace = crash.traceInputStream?.use { Native.nativeTrace(it.readBytes()) } ?: "Native crash: signal ${crash.status}\n"
            val updated = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            val version = if (crash.timestamp < updated) "$HEADER\nFrom before the last update" else HEADER
            file.writeText("$version\n$trace".take(MAX_LENGTH))
            file.setLastModified(crash.timestamp)
        } catch (_: IOException) {
            // The next crash gets another chance.
        }
    }

    fun read(): String = try {
        "$time\n${file.readText()}"
    } catch (_: IOException) {
        ""
    }

    fun dismiss() {
        preferences.crashSeen = file.lastModified()
    }

    fun delete() {
        file.delete()
    }

    private companion object {
        val LOCK = Any()
        const val SAME_CRASH_MS = 10_000L
        // What fits in the link that opens the mail app.
        const val MAX_LENGTH = 16_000
        val HEADER = "Kothaboard ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
            "Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}, ${Build.SUPPORTED_ABIS.first()}"
    }
}
