package io.github.sh_bd.kothaboard.settings

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import io.github.sh_bd.kothaboard.BuildConfig
import io.github.sh_bd.kothaboard.R
import io.github.sh_bd.kothaboard.core.ClipHistory
import io.github.sh_bd.kothaboard.core.CrashLog
import io.github.sh_bd.kothaboard.core.Model
import io.github.sh_bd.kothaboard.core.Models
import io.github.sh_bd.kothaboard.core.Preferences
import io.github.sh_bd.kothaboard.core.padForSystemBars
import io.github.sh_bd.kothaboard.ime.KeyboardService
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors

class SettingsActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val models by lazy { Models(this) }
    private val preferences by lazy { Preferences(this) }
    private val crashes by lazy { CrashLog(this) }
    private val inputMethods by lazy { getSystemService(InputMethodManager::class.java) }
    private val onImportEnd = ::showImport
    private var crashDialog: AlertDialog? = null
    private var isUnpacking = true
    private var couldAskAgain = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.settings)
        findViewById<View>(R.id.root).padForSystemBars(keyboard = true)
        roundCards()
        bindLanguages()
        bindSwitches()
        bindLinks()
        bindAbout()
        showLanguages()
        ModelImport.onEnd = onImportEnd
        showImport()
        unpackModels()
        findCrash()
        if (savedInstanceState == null) answerKeyboard(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        answerKeyboard(intent)
    }

    override fun onDestroy() {
        // A newer screen may have taken over already.
        if (ModelImport.onEnd === onImportEnd) ModelImport.onEnd = null
        worker.shutdown()
        super.onDestroy()
    }

    // The keyboard picker is a dialog, so focus is what tells that it has closed.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) showSetup()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        val canAskAgain = canAskForMicrophone()
        if (results.firstOrNull() == PackageManager.PERMISSION_DENIED) {
            // After a real refusal Android may no longer show its question; only the app page helps then.
            if (preferences.microphoneRefused && !couldAskAgain && !canAskAgain) openAppPage()
            if (couldAskAgain || canAskAgain) preferences.microphoneRefused = true
        }
        showSetup()
    }

    @Deprecated("The platform Activity has no other result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val file = data?.data
        if (requestCode == PICK_MODEL && resultCode == RESULT_OK && file != null) {
            ModelImport.start(this, file)
            showImport()
        }
    }

    private fun showSetup() {
        val keyboard = ComponentName(this, KeyboardService::class.java)
        val enabled = inputMethods.enabledInputMethodList.any { it.component == keyboard }
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        val allowed = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (allowed) preferences.microphoneRefused = false
        step(R.id.enable, R.string.enable_title, R.string.enable_summary, R.string.step_open, enabled) {
            open(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        step(R.id.microphone, R.string.microphone_title, R.string.microphone_summary, R.string.step_allow, allowed) {
            couldAskAgain = canAskForMicrophone()
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), ASK_MICROPHONE)
        }
        val chosen = current?.let(ComponentName::unflattenFromString) == keyboard
        step(R.id.choose, R.string.choose_title, R.string.choose_summary, R.string.step_choose, chosen) {
            if (enabled) inputMethods.showInputMethodPicker() else open(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
    }

    private fun step(id: Int, title: Int, summary: Int, action: Int, done: Boolean, onClick: () -> Unit) {
        row(findViewById(id), getString(title), getString(summary), getString(if (done) R.string.step_done else action), onClick.takeUnless { done })
    }

    private fun bindLanguages() {
        row(findViewById(R.id.get_model), getString(R.string.get_title), getString(R.string.get_summary), onClick = ::showSuggestions)
    }

    private fun showLanguages() {
        val languages = models.languages()
        row(findViewById(R.id.first), getString(R.string.first_language), name(preferences.first), onClick = {
            chooseLanguage(R.string.first_language, languages) { code ->
                if (code == preferences.second) preferences.second = preferences.first
                preferences.first = code ?: return@chooseLanguage
            }
        }.takeIf { languages.isNotEmpty() })
        val second = preferences.second?.let(::name) ?: getString(R.string.no_language)
        row(findViewById(R.id.second), getString(R.string.second_language), second, onClick = {
            chooseLanguage(R.string.second_language, listOf(null) + (languages - preferences.first)) { code ->
                preferences.second = code
            }
        }.takeIf { languages.isNotEmpty() })
        val list = findViewById<ViewGroup>(R.id.models)
        list.removeAllViews()
        models.all().forEach { model ->
            val view = layoutInflater.inflate(R.layout.settings_row, list, false)
            val size = Formatter.formatShortFileSize(this, model.bytes)
            val summary = if (model.builtin) getString(R.string.model_builtin, size) else size
            if (isUnpacking) {
                row(view, names(model.languages), summary)
            } else {
                row(view, names(model.languages), summary, getString(R.string.model_remove)) { confirmRemoval(model) }
            }
            list.addView(view)
        }
    }

    private fun chooseLanguage(title: Int, codes: List<String?>, onChosen: (String?) -> Unit) {
        val labels = codes.map { it?.let(::name) ?: getString(R.string.no_language) }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels.toTypedArray()) { _, index ->
                onChosen(codes[index])
                showLanguages()
            }
            .show()
    }

    private fun confirmRemoval(model: Model) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.model_remove_question, names(model.languages)))
            .setMessage(R.string.model_remove_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.model_remove) { _, _ ->
                try {
                    models.remove(model)
                } catch (_: IOException) {
                    toast(getString(R.string.model_remove_failed))
                }
                preferences.keepOnly(models.languages())
                showLanguages()
            }
            .show()
    }

    private fun pickModel() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, PICK_MODEL)
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.no_app))
        }
    }

    private fun showImport() {
        val running = ModelImport.isRunning
        showProgress()
        val summary = getString(if (running) R.string.import_running else R.string.import_summary)
        row(findViewById(R.id.import_model), getString(R.string.import_title), summary, onClick = (::pickModel).takeUnless { running })
        ModelImport.takeResult()?.fold({
            showLanguages()
            toast(getString(R.string.import_done, names(it)))
        }) { showError(it.message.orEmpty()) }
    }

    private fun showProgress() {
        findViewById<View>(R.id.progress).visibility = if (isUnpacking || ModelImport.isRunning) View.VISIBLE else View.GONE
    }

    private fun showSuggestions() {
        val suggestions = Models.suggested().map { names(it.languages) to it.url }.sortedBy { it.first }
        AlertDialog.Builder(this)
            .setTitle(R.string.get_title)
            .setItems(suggestions.map { it.first }.toTypedArray()) { _, index -> openUrl(suggestions[index].second) }
            .show()
    }

    private fun bindSwitches() {
        switch(R.id.vibrate, R.string.vibrate_title, preferences.vibrate) { preferences.vibrate = it }
        switch(R.id.listen_on_open, R.string.listen_title, preferences.listenOnOpen) { preferences.listenOnOpen = it }
        switch(R.id.mini_bar, R.string.mini_bar_title, preferences.miniBar) { preferences.miniBar = it }
        switch(R.id.return_after, R.string.return_title, preferences.returnAfter) { preferences.returnAfter = it }
        switch(R.id.clip_history, R.string.clip_history_title, preferences.clipHistory) {
            preferences.clipHistory = it
            if (!it) ClipHistory(this).clear()
        }
    }

    private fun switch(id: Int, title: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
        findViewById<Switch>(id).apply {
            setText(title)
            isChecked = checked
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
    }

    private fun bindLinks() {
        link(R.id.developer, R.string.developer_title, R.string.developer_summary, R.string.url_developer)
        link(R.id.source, R.string.source_title, R.string.source_summary, R.string.url_source)
        link(R.id.report, R.string.report_title, R.string.report_summary, R.string.url_report)
        link(R.id.star, R.string.star_title, R.string.star_summary, R.string.url_source)
        link(R.id.sponsor, R.string.sponsor_title, R.string.sponsor_summary, R.string.url_sponsor)
        link(R.id.coffee, R.string.coffee_title, R.string.coffee_summary, R.string.url_coffee)
    }

    private fun link(id: Int, title: Int, summary: Int, url: Int) {
        val address = getString(url)
        val view = findViewById<View>(id)
        view.visibility = if (address.isBlank()) View.GONE else View.VISIBLE
        row(view, getString(title), getString(summary)) { openUrl(address) }
    }

    private fun bindAbout() {
        row(findViewById(R.id.version), getString(R.string.version_title), BuildConfig.VERSION_NAME)
        row(findViewById(R.id.privacy), getString(R.string.privacy_title), getString(R.string.privacy_summary))
        row(findViewById(R.id.licences), getString(R.string.licences_title), getString(R.string.licences_summary)) {
            AlertDialog.Builder(this)
                .setTitle(R.string.licences_title)
                .setMessage(resources.openRawResource(R.raw.notices).bufferedReader().use { it.readText() })
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    private fun row(view: View, title: String, summary: String, action: String? = null, onClick: (() -> Unit)? = null) {
        view.findViewById<TextView>(R.id.title).text = title
        view.findViewById<TextView>(R.id.summary).text = summary
        view.findViewById<TextView>(R.id.action).apply {
            text = action
            visibility = if (action == null) View.GONE else View.VISIBLE
        }
        view.setOnClickListener(onClick?.let { action -> View.OnClickListener { action() } })
        view.isClickable = onClick != null
    }

    private fun unpackModels() = worker.execute {
        val error = try {
            models.installBuiltin()
            null
        } catch (error: IOException) {
            error
        }
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            isUnpacking = false
            showProgress()
            showLanguages()
            if (error != null) showError(getString(R.string.model_unpack_failed, error.message))
        }
    }

    private fun findCrash() = worker.execute {
        crashes.collect()
        runOnUiThread { if (!isDestroyed) showCrashRow() }
    }

    private fun showCrashRow() {
        val view = findViewById<View>(R.id.crash)
        view.visibility = if (crashes.exists) View.VISIBLE else View.GONE
        if (crashes.exists) row(view, getString(R.string.crash_title), crashes.time, onClick = ::showCrash)
    }

    // The keyboard asks to show the crash.
    private fun answerKeyboard(intent: Intent) {
        // Android repeats the request when the screen is opened from the recent apps.
        val isRepeated = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (isRepeated || !intent.getBooleanExtra(SHOW_CRASH, false)) return
        showCrashRow()
        if (crashes.exists) showCrash()
    }

    private fun showCrash() {
        val report = crashes.read()
        crashDialog?.dismiss()
        crashDialog = AlertDialog.Builder(this)
            .setTitle(R.string.crash_title)
            .setMessage(getString(R.string.crash_message, report))
            .setPositiveButton(R.string.crash_send) { _, _ -> mail(report) }
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.crash_delete) { _, _ ->
                crashes.delete()
                showCrashRow()
            }
            .show()
    }

    // Opens the mail app with the report filled in; the user sends it.
    private fun mail(report: String) {
        val subject = Uri.encode(getString(R.string.crash_subject, BuildConfig.VERSION_NAME))
        open(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${crashes.address}?subject=$subject&body=${Uri.encode(report)}")))
    }

    private fun canAskForMicrophone() = shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)

    private fun openAppPage() =
        open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    // The XML attribute for this needs Android 12.
    private fun roundCards() =
        findViewById<ViewGroup>(R.id.content).children().filterIsInstance<LinearLayout>().forEach { it.clipToOutline = true }

    private fun ViewGroup.children() = List(childCount, ::getChildAt)

    private fun showError(message: String) {
        AlertDialog.Builder(this).setTitle(R.string.failed).setMessage(message).setPositiveButton(android.R.string.ok, null).show()
    }

    private fun name(code: String) = Models.name(code, Locale.getDefault())

    private fun names(codes: List<String>) = codes.joinToString { name(it) }

    private fun openUrl(url: String) = open(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.no_app))
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        const val SHOW_CRASH = "show_crash"
        private const val ASK_MICROPHONE = 1
        private const val PICK_MODEL = 2
    }
}
