package io.github.sh_bd.kothaboard.core

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.net.Uri
import java.io.File
import java.io.IOException
import java.util.Locale

class Model(val path: String, val languages: List<String>, val bytes: Long, val builtin: Boolean)

class SuggestedModel(val url: String, val languages: List<String>)

// Speech models on this phone. install and import are slow: call them off the main thread.
class Models(context: Context) {
    private val context = context.applicationContext
    val root: String = File(context.filesDir, "models").path

    // Unpacks the models shipped in the APK, once per app update.
    @Throws(IOException::class)
    fun installBuiltin() = synchronized(LOCK) {
        val stamp = File(context.filesDir, "builtin.stamp")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        if (stamp.exists() && stamp.readText() == version) return@synchronized
        install(context.assets.openFd(VAD_ASSET), Native.VAD)
        MODEL_ASSETS.forEach { install(context.assets.openFd(it), Native.BUILTIN) }
        stamp.writeText(version)
    }

    // Returns the languages the file brings.
    @Throws(IOException::class)
    fun import(uri: Uri): List<String> {
        installBuiltin()
        return install(open(uri), Native.IMPORTED)
    }

    fun all(): List<Model> =
        Native.models(root).toList().chunked(4) { (path, languages, bytes, builtin) ->
            Model(path, languages.split(SEPARATOR), bytes.toLong(), builtin.toBoolean())
        }

    fun languages(): List<String> = all().flatMap { it.languages }.distinct()

    @Throws(IOException::class)
    fun remove(model: Model) = Native.remove(root, model.path)

    // Exceptions of any kind can come back from the app that owns the file.
    private fun open(uri: Uri): AssetFileDescriptor {
        val file = try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")
        } catch (error: RuntimeException) {
            throw IOException("Cannot open the file", error)
        }
        return file ?: throw IOException("Cannot open the file")
    }

    private fun install(file: AssetFileDescriptor, kind: Int): List<String> = file.use {
        Native.install(root, kind, it.parcelFileDescriptor.detachFd(), it.startOffset, it.declaredLength).toList()
    }

    companion object {
        private val LOCK = Any()
        private const val SEPARATOR = '+'
        private const val VAD_ASSET = "silero_vad.model"
        private val MODEL_ASSETS = listOf("en-ru-uk.model", "bn.model")

        fun suggested(): List<SuggestedModel> =
            Native.catalog().toList().chunked(2) { (url, languages) -> SuggestedModel(url, languages.split(SEPARATOR)) }

        // "zh-hant" and "sr_latn" give "zh" and "sr".
        fun base(code: String): String = code.split('-', '_').first()

        // "bn" gives "বাংলা" in its own language, or "Bangla" in the given one.
        fun name(code: String, locale: Locale = Locale.forLanguageTag(base(code))): String {
            val language = Locale.forLanguageTag(base(code)).getDisplayLanguage(locale).ifEmpty { base(code) }
            val variant = code.drop(base(code).length + 1)
            val name = language.replaceFirstChar { it.titlecase(locale) }
            return if (variant.isEmpty()) name else "$name ($variant)"
        }
    }
}
