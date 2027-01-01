package io.github.sh_bd.kothaboard.settings

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import io.github.sh_bd.kothaboard.core.Models
import io.github.sh_bd.kothaboard.core.Preferences
import java.io.IOException
import kotlin.concurrent.thread

// The one import that can run at a time. It outlives the settings screen, which may be recreated meanwhile.
object ModelImport {
    private val main = Handler(Looper.getMainLooper())
    private var result: Result<List<String>>? = null

    var isRunning = false
        private set

    // Told on the main thread when an import ends.
    var onEnd: (() -> Unit)? = null

    fun start(context: Context, file: Uri) {
        if (isRunning) return
        isRunning = true
        val application = context.applicationContext
        thread(name = "import") {
            val imported = try {
                Result.success(import(application, file))
            } catch (error: IOException) {
                Result.failure(error)
            }
            main.post {
                isRunning = false
                result = imported
                onEnd?.invoke()
            }
        }
    }

    // The languages of the finished import, handed out once.
    fun takeResult(): Result<List<String>>? = result.also { result = null }

    private fun import(context: Context, file: Uri): List<String> {
        val models = Models(context)
        val before = models.languages()
        val added = models.import(file)
        val preferences = Preferences(context)
        val first = preferences.first
        preferences.keepOnly(models.languages())
        if (preferences.second == null && preferences.first == first) {
            val others = added - first
            preferences.second = (others - before.toSet() + others).firstOrNull()
        }
        return added
    }
}
