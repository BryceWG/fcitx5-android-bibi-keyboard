/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.ui.main.settings.qingjian

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.text.format.Formatter
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.fragment.app.activityViewModels
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.qingjian.QingjianDownloadNotifications
import org.fcitx.fcitx5.android.qingjian.QingjianDownloadService
import org.fcitx.fcitx5.android.qingjian.QingjianDownloadSnapshot
import org.fcitx.fcitx5.android.qingjian.QingjianDownloadState
import org.fcitx.fcitx5.android.qingjian.QingjianDownloadStatus
import org.fcitx.fcitx5.android.qingjian.QingjianModel
import org.fcitx.fcitx5.android.qingjian.QingjianModelStore
import org.fcitx.fcitx5.android.qingjian.QingjianSettings
import org.fcitx.fcitx5.android.qingjian.QingjianSettingsStore
import org.fcitx.fcitx5.android.qingjian.loadQingjianCatalog
import org.fcitx.fcitx5.android.qingjian.QingjianInputMethodPolicy
import org.fcitx.fcitx5.android.qingjian.QingjianInputMethods
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.utils.addCategory
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.addPreference
import org.fcitx.fcitx5.android.utils.toast
import java.io.File

class QingjianSettingsFragment : PaddingPreferenceFragment() {
    private lateinit var catalog: List<QingjianModel>
    private lateinit var userDir: File
    private lateinit var settings: QingjianSettings

    private var schemePreference: ListPreference? = null
    private var pageSizePreference: ListPreference? = null
    private var preeditPreference: ListPreference? = null
    private var layoutPreference: ListPreference? = null
    private var englishCandidatesPreference: SwitchPreferenceCompat? = null
    private var chineseFirstPreference: SwitchPreferenceCompat? = null
    private var spellingCorrectionPreference: SwitchPreferenceCompat? = null
    private var zeroInitialPreference: SwitchPreferenceCompat? = null
    private var fullWidthPreference: SwitchPreferenceCompat? = null
    private var englishFullWidthPreference: SwitchPreferenceCompat? = null
    private var contextMemoryPreference: EditTextPreference? = null
    private var modelStatusPreference: Preference? = null
    private var downloadSourcePreference: ListPreference? = null
    private var notificationPermissionPreference: Preference? = null
    private var storagePreference: Preference? = null
    private var nonePreference: Preference? = null
    private val modelPreferences = mutableMapOf<String, Preference>()
    private val deletePreferences = mutableMapOf<String, Preference>()
    private var openSettingsOnPermissionDenial = false

    private val restartHandler = Handler(Looper.getMainLooper())
    private val viewModel: MainViewModel by activityViewModels()
    private val restartScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var imePreference: Preference? = null
    private val restartRunnable = Runnable {
        restartScope.launch {
            val restarted = try {
                FcitxDaemon.restartFcitxBlocking()
            } catch (_: Exception) {
                false
            }
            if (!restarted) {
                Handler(Looper.getMainLooper()).post {
                    appContext.toast(R.string.qingjian_restart_failed)
                }
            }
        }
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val openSettings = openSettingsOnPermissionDenial
            openSettingsOnPermissionDenial = false
            refreshNotificationPermission()
            if (!granted && openSettings) {
                openNotificationSettings()
            }
        }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        userDir = QingjianModelStore.userDir(requireContext())
        settings = QingjianSettingsStore.read(userDir)
        catalog = loadQingjianCatalog(requireContext()).models

        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            addCategory(R.string.qingjian_scheme_category) {
                schemePreference = listPreference(
                    key = QingjianPreferenceKeys.SCHEME,
                    titleRes = R.string.qingjian_scheme,
                    entriesRes = R.array.qingjian_scheme_entries,
                    valuesRes = R.array.qingjian_scheme_values,
                    value = QingjianModelStore.readScheme(userDir),
                ) { value ->
                    QingjianModelStore.writeScheme(userDir, value)
                    settingsSaved()
                }.also { addPreference(it) }
            }
            addCategory(R.string.qingjian_models_category) {
                nonePreference = Preference(context).apply {
                    key = QingjianPreferenceKeys.MODEL_NONE
                    isPersistent = false
                    title = context.getString(R.string.qingjian_models_none)
                    isSingleLineTitle = false
                    setOnPreferenceClickListener {
                        choose(null)
                        true
                    }
                }.also { addPreference(it) }
                for (model in catalog) {
                    val preference = Preference(context).apply {
                        key = QingjianPreferenceKeys.model(model.id)
                        isPersistent = false
                        title = model.title
                        isSingleLineTitle = false
                        setOnPreferenceClickListener {
                            onModelClicked(model)
                            true
                        }
                    }
                    modelPreferences[model.id] = preference
                    addPreference(preference)
                }
                contextMemoryPreference = EditTextPreference(context).apply {
                    key = QingjianPreferenceKeys.CONTEXT_MEMORY_SECONDS
                    isPersistent = false
                    title = context.getString(R.string.qingjian_context_memory)
                    isSingleLineTitle = false
                    text = QingjianModelStore.readContextMemorySeconds(userDir).toString()
                    summary = context.getString(
                        R.string.qingjian_context_memory_summary,
                        QingjianModelStore.readContextMemorySeconds(userDir),
                    )
                    setOnBindEditTextListener { editText ->
                        editText.inputType = InputType.TYPE_CLASS_NUMBER
                    }
                    setOnPreferenceChangeListener { pref, newValue ->
                        val seconds = (newValue as? String)?.toLongOrNull()
                        if (seconds == null || seconds < 0) {
                            context.toast(R.string.qingjian_context_memory_invalid)
                            false
                        } else {
                            QingjianModelStore.writeContextMemorySeconds(userDir, seconds)
                            (pref as EditTextPreference).summary =
                                context.getString(R.string.qingjian_context_memory_summary, seconds)
                            settingsSaved()
                            true
                        }
                    }
                }.also { addPreference(it) }
                imePreference = Preference(context).apply {
                    key = QingjianPreferenceKeys.INPUT_METHOD
                    isPersistent = false
                    title = context.getString(R.string.qingjian_model_ime_title)
                    isSingleLineTitle = false
                    setOnPreferenceClickListener {
                        switchToQingjianInputMethod()
                        true
                    }
                }.also { addPreference(it) }
                modelStatusPreference = Preference(context).apply {
                    key = QingjianPreferenceKeys.MODEL_STATUS
                    isPersistent = false
                    title = context.getString(R.string.qingjian_model_status_title)
                    isSingleLineTitle = false
                }.also { addPreference(it) }
                addPreference(Preference(context).apply {
                    key = QingjianPreferenceKeys.MODEL_HELP
                    isPersistent = false
                    title = context.getString(R.string.qingjian_model_help_title)
                    summary = context.getString(R.string.qingjian_model_help_summary)
                    isSingleLineTitle = false
                    setOnPreferenceClickListener {
                        showModelHelp()
                        true
                    }
                })
            }
            addCategory(R.string.qingjian_behavior_category) {
                pageSizePreference = listPreference(
                    key = QingjianPreferenceKeys.PAGE_SIZE,
                    titleRes = R.string.qingjian_page_size,
                    entries = (1..10).map { it.toString() }.toTypedArray(),
                    values = (1..10).map { it.toString() }.toTypedArray(),
                    value = settings.page_size.toString(),
                ) { value ->
                    val pageSize = value.toIntOrNull()?.coerceIn(1, 10) ?: 9
                    saveSettings(settings.copy(page_size = pageSize))
                }.also { addPreference(it) }
                preeditPreference = listPreference(
                    key = QingjianPreferenceKeys.PREEDIT,
                    titleRes = R.string.qingjian_preedit,
                    entriesRes = R.array.qingjian_preedit_entries,
                    valuesRes = R.array.qingjian_preedit_values,
                    value = settings.preedit,
                ) { value ->
                    saveSettings(settings.copy(preedit = value))
                }.also { addPreference(it) }
                layoutPreference = listPreference(
                    key = QingjianPreferenceKeys.LAYOUT,
                    titleRes = R.string.qingjian_layout,
                    entriesRes = R.array.qingjian_layout_entries,
                    valuesRes = R.array.qingjian_layout_values,
                    value = settings.layout,
                ) { value ->
                    saveSettings(settings.copy(layout = value))
                }.also { addPreference(it) }
                englishCandidatesPreference = switchPreference(
                    key = QingjianPreferenceKeys.ENGLISH_CANDIDATES,
                    titleRes = R.string.qingjian_english_candidates,
                    summaryRes = R.string.qingjian_english_candidates_summary,
                    value = settings.english_candidates,
                ) { value ->
                    saveSettings(settings.copy(english_candidates = value))
                }.also { addPreference(it) }
                chineseFirstPreference = switchPreference(
                    key = QingjianPreferenceKeys.CHINESE_FIRST,
                    titleRes = R.string.qingjian_chinese_first,
                    summaryRes = R.string.qingjian_chinese_first_summary,
                    value = settings.chinese_first,
                ) { value ->
                    saveSettings(settings.copy(chinese_first = value))
                }.also { addPreference(it) }
                spellingCorrectionPreference = switchPreference(
                    key = QingjianPreferenceKeys.SPELLING_CORRECTION,
                    titleRes = R.string.qingjian_spelling_correction,
                    summaryRes = R.string.qingjian_spelling_correction_summary,
                    value = settings.spelling_correction,
                ) { value ->
                    saveSettings(settings.copy(spelling_correction = value))
                }.also { addPreference(it) }
                zeroInitialPreference = switchPreference(
                    key = QingjianPreferenceKeys.ZERO_INITIAL_ABBREVIATION,
                    titleRes = R.string.qingjian_zero_initial_abbreviation,
                    summaryRes = R.string.qingjian_zero_initial_abbreviation_summary,
                    value = settings.zero_initial_abbreviation,
                ) { value ->
                    saveSettings(settings.copy(zero_initial_abbreviation = value))
                }.also { addPreference(it) }
                fullWidthPreference = switchPreference(
                    key = QingjianPreferenceKeys.FULL_WIDTH_PUNCTUATION,
                    titleRes = R.string.qingjian_full_width_punctuation,
                    summaryRes = R.string.qingjian_full_width_punctuation_summary,
                    value = settings.full_width_punctuation,
                ) { value ->
                    saveSettings(settings.copy(full_width_punctuation = value))
                }.also { addPreference(it) }
                englishFullWidthPreference = switchPreference(
                    key = QingjianPreferenceKeys.ENGLISH_FULL_WIDTH_PUNCTUATION,
                    titleRes = R.string.qingjian_english_full_width_punctuation,
                    summaryRes = R.string.qingjian_english_full_width_punctuation_summary,
                    value = settings.english_full_width_punctuation,
                ) { value ->
                    saveSettings(settings.copy(english_full_width_punctuation = value))
                }.also { addPreference(it) }
            }
            addCategory(R.string.qingjian_download_category) {
                downloadSourcePreference = listPreference(
                    key = QingjianPreferenceKeys.DOWNLOAD_SOURCE,
                    titleRes = R.string.qingjian_download_source,
                    entriesRes = R.array.qingjian_download_source_entries,
                    valuesRes = R.array.qingjian_download_source_values,
                    value = settings.download_source,
                ) { value ->
                    settings = settings.copy(download_source = value)
                    QingjianSettingsStore.writeDownloadSource(userDir, value)
                }.also { addPreference(it) }
                notificationPermissionPreference = Preference(context).apply {
                    key = QingjianPreferenceKeys.NOTIFICATION_PERMISSION
                    isPersistent = false
                    title = context.getString(R.string.qingjian_notification_permission)
                    isSingleLineTitle = false
                    setOnPreferenceClickListener {
                        onNotificationPermissionClicked()
                        true
                    }
                }.also { addPreference(it) }
            }
            addCategory(R.string.qingjian_manage_category) {
                storagePreference = Preference(context).apply {
                    key = QingjianPreferenceKeys.STORAGE
                    isPersistent = false
                    title = context.getString(R.string.qingjian_storage_title)
                    isSingleLineTitle = false
                }.also { addPreference(it) }
                for (model in catalog) {
                    val preference = Preference(context).apply {
                        key = QingjianPreferenceKeys.delete(model.id)
                        isPersistent = false
                        title = context.getString(R.string.qingjian_delete_model_title, model.title)
                        summary = context.getString(R.string.qingjian_delete_model_summary)
                        isSingleLineTitle = false
                        setOnPreferenceClickListener {
                            confirmDelete(model)
                            true
                        }
                    }
                    deletePreferences[model.id] = preference
                    addPreference(preference)
                }
                addPreference(Preference(context).apply {
                    key = QingjianPreferenceKeys.RESET
                    isPersistent = false
                    title = context.getString(R.string.qingjian_reset_title)
                    summary = context.getString(R.string.qingjian_reset_summary)
                    isSingleLineTitle = false
                    setOnPreferenceClickListener {
                        confirmReset()
                        true
                    }
                })
            }
            addPreference(Preference(context).apply {
                key = QingjianPreferenceKeys.NOTE
                isPersistent = false
                title = context.getString(R.string.qingjian_models_note)
                isSingleLineTitle = false
                isEnabled = false
            })
        }
        refreshNotificationPermission()
        refreshModels()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                QingjianDownloadState.state.collect { snapshot ->
                    refreshModels(snapshot)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshNotificationPermission()
        refreshInputMethodStatus()
        refreshModels()
    }

    private fun listPreference(
        key: String,
        titleRes: Int,
        value: String,
        entriesRes: Int? = null,
        valuesRes: Int? = null,
        entries: Array<String>? = null,
        values: Array<String>? = null,
        onChange: (String) -> Unit,
    ): ListPreference = ListPreference(requireContext()).apply {
        this.key = key
        isPersistent = false
        title = context.getString(titleRes)
        isSingleLineTitle = false
        this.entries = entriesRes?.let { resources.getStringArray(it) } ?: entries ?: arrayOf()
        entryValues = valuesRes?.let { resources.getStringArray(it) } ?: values ?: arrayOf()
        this.value = value
        summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
        setOnPreferenceChangeListener { _, newValue ->
            onChange(newValue as String)
            true
        }
    }

    private fun switchPreference(
        key: String,
        titleRes: Int,
        summaryRes: Int,
        value: Boolean,
        onChange: (Boolean) -> Unit,
    ): SwitchPreferenceCompat = SwitchPreferenceCompat(requireContext()).apply {
        this.key = key
        isPersistent = false
        title = context.getString(titleRes)
        summary = context.getString(summaryRes)
        isSingleLineTitle = false
        isChecked = value
        setOnPreferenceChangeListener { _, newValue ->
            onChange(newValue as Boolean)
            true
        }
    }

    private fun saveSettings(updated: QingjianSettings) {
        settings = updated
        QingjianSettingsStore.write(userDir, updated)
        settingsSaved()
    }

    private fun settingsSaved() {
        context?.toast(R.string.qingjian_settings_saved)
        scheduleRestart()
    }

    private fun scheduleRestart() {
        restartHandler.removeCallbacks(restartRunnable)
        restartHandler.postDelayed(restartRunnable, 500)
    }

    private fun refreshInputMethodStatus() {
        restartScope.launch {
            val ime = try {
                viewModel.fcitx.runOnReady { currentIme() }
            } catch (_: Exception) {
                null
            }
            Handler(Looper.getMainLooper()).post {
                imePreference?.summary = when {
                    ime == null -> getString(R.string.qingjian_model_ime_unavailable)
                    ime.uniqueName == QingjianInputMethods.QINGJIAN ->
                        getString(R.string.qingjian_model_ime_current, ime.displayName)
                    else -> getString(R.string.qingjian_model_ime_wrong, ime.displayName)
                }
            }
        }
    }

    private fun switchToQingjianInputMethod() {
        restartScope.launch {
            val result = try {
                viewModel.fcitx.runOnReady { ensureInputMethod(QingjianInputMethods.QINGJIAN) }
            } catch (_: Exception) {
                QingjianInputMethodPolicy.FAILED
            }
            Handler(Looper.getMainLooper()).post {
                appContext.toast(
                    when {
                        QingjianInputMethodPolicy.isActive(result) ->
                            R.string.qingjian_model_ime_switched
                        result == QingjianInputMethodPolicy.ENABLED_ONLY ->
                            R.string.qingjian_model_ime_enabled
                        else -> R.string.qingjian_model_ime_failed
                    }
                )
                refreshInputMethodStatus()
            }
        }
    }

    private fun refreshModels(snapshot: QingjianDownloadSnapshot = QingjianDownloadState.state.value) {
        val selected = QingjianModelStore.readSelection(userDir)
        nonePreference?.summary = if (selected == null) {
            getString(R.string.qingjian_models_selected)
        } else {
            getString(R.string.qingjian_models_none_summary)
        }
        for (model in catalog) {
            val preference = modelPreferences[model.id] ?: continue
            preference.summary = when {
                snapshot.status == QingjianDownloadStatus.RUNNING && snapshot.modelId == model.id -> {
                    val percent = if (snapshot.total <= 0) 0 else {
                        (snapshot.downloaded * 100 / snapshot.total).toInt().coerceIn(0, 100)
                    }
                    getString(
                        R.string.qingjian_models_downloading,
                        percent,
                        Formatter.formatShortFileSize(requireContext(), snapshot.downloaded),
                        Formatter.formatShortFileSize(requireContext(), snapshot.total),
                    )
                }
                snapshot.status == QingjianDownloadStatus.FAILED && snapshot.modelId == model.id ->
                    getString(
                        R.string.qingjian_models_failed,
                        snapshot.error ?: getString(R.string.qingjian_download_unknown_error),
                    )
                snapshot.status == QingjianDownloadStatus.CANCELLED && snapshot.modelId == model.id ->
                    getString(R.string.qingjian_download_cancelled)
                selected?.id == model.id -> getString(
                    if (QingjianModelStore.isInstalled(userDir, model)) R.string.qingjian_models_selected
                    else R.string.qingjian_models_selected_missing
                )
                QingjianModelStore.isInstalled(userDir, model) -> getString(R.string.qingjian_models_installed)
                else -> getString(
                    R.string.qingjian_models_download,
                    model.summary,
                    Formatter.formatShortFileSize(requireContext(), model.bytes),
                )
            }
            deletePreferences[model.id]?.isVisible = QingjianModelStore.isInstalled(userDir, model)
        }
        val used = catalog.sumOf { model ->
            QingjianModelStore.modelDir(userDir, model.id).walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length() }
        }
        storagePreference?.summary =
            getString(R.string.qingjian_storage_used, Formatter.formatShortFileSize(requireContext(), used))
        modelStatusPreference?.summary = when {
            selected == null -> getString(R.string.qingjian_model_status_none)
            else -> {
                val model = catalog.firstOrNull { it.id == selected.id }
                val name = model?.title ?: selected.id
                val installed = model != null && QingjianModelStore.isInstalled(userDir, model)
                val runtime = QingjianModelStore.readRuntimeStatus(userDir, selected)
                val state = when {
                    !installed -> R.string.qingjian_model_status_missing
                    runtime != null && (runtime.sentence_loaded || runtime.choice_loaded) ->
                        R.string.qingjian_model_status_loaded
                    runtime != null -> R.string.qingjian_model_status_loading
                    else -> R.string.qingjian_model_status_not_loaded
                }
                getString(R.string.qingjian_model_status_summary, name, getString(state))
            }
        }
    }

    private fun showModelHelp() {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.qingjian_model_help_title)
            .setMessage(R.string.qingjian_model_help_message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun onModelClicked(model: QingjianModel) {
        val snapshot = QingjianDownloadState.state.value
        if (snapshot.status == QingjianDownloadStatus.RUNNING) {
            if (snapshot.modelId == model.id) {
                confirmCancelDownload(model)
            } else {
                context?.toast(R.string.qingjian_download_busy)
            }
            return
        }
        if (QingjianModelStore.isInstalled(userDir, model)) {
            choose(model)
            return
        }
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.qingjian_models_confirm_title)
            .setMessage(
                getString(
                    R.string.qingjian_models_confirm,
                    model.title,
                    Formatter.formatShortFileSize(requireContext(), model.bytes),
                )
            )
            .setPositiveButton(android.R.string.ok) { _, _ -> requestDownload(model) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun requestDownload(model: QingjianModel) {
        // Start the download regardless of notification permission. The prompt only controls
        // whether progress is visible in the notification shade; it never gates the transfer.
        startDownload(model)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.qingjian_notification_rationale_title)
                .setMessage(R.string.qingjian_notification_rationale)
                .setPositiveButton(R.string.qingjian_notification_rationale_ok) { _, _ ->
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun startDownload(model: QingjianModel) {
        val context = context ?: return
        val intent = Intent(context, QingjianDownloadService::class.java).apply {
            action = QingjianDownloadService.ACTION_DOWNLOAD
            putExtra(QingjianDownloadNotifications.EXTRA_MODEL_ID, model.id)
        }
        ContextCompat.startForegroundService(context.applicationContext, intent)
    }

    private fun confirmCancelDownload(model: QingjianModel) {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.qingjian_download_cancel_confirm_title)
            .setMessage(getString(R.string.qingjian_download_cancel_confirm, model.title))
            .setPositiveButton(R.string.qingjian_download_cancel) { _, _ ->
                context?.startService(
                    Intent(requireContext(), QingjianDownloadService::class.java).apply {
                        action = QingjianDownloadNotifications.ACTION_CANCEL
                        putExtra(QingjianDownloadNotifications.EXTRA_MODEL_ID, model.id)
                    }
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun choose(model: QingjianModel?) {
        QingjianModelStore.writeSelection(userDir, model)
        context?.toast(R.string.qingjian_models_switched)
        refreshModels()
        scheduleRestart()
    }

    private fun confirmDelete(model: QingjianModel) {
        AlertDialog.Builder(requireContext())
            .setTitle(getString(R.string.qingjian_delete_model_title, model.title))
            .setMessage(getString(R.string.qingjian_delete_model_confirm, model.title))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val selected = QingjianModelStore.readSelection(userDir)
                QingjianModelStore.deleteModel(userDir, model)
                if (selected?.id == model.id) {
                    QingjianModelStore.writeSelection(userDir, null)
                    scheduleRestart()
                }
                context?.toast(R.string.qingjian_delete_model_done)
                refreshModels()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmReset() {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.qingjian_reset_title)
            .setMessage(R.string.qingjian_reset_confirm)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                QingjianSettingsStore.reset(userDir)
                QingjianModelStore.writeScheme(userDir, "pinyin")
                QingjianModelStore.writeContextMemorySeconds(userDir, 60)
                settings = QingjianSettingsStore.read(userDir)
                syncSettingValues()
                context?.toast(R.string.qingjian_reset_done)
                refreshModels()
                scheduleRestart()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun syncSettingValues() {
        schemePreference?.value = QingjianModelStore.readScheme(userDir)
        pageSizePreference?.value = settings.page_size.toString()
        preeditPreference?.value = settings.preedit
        layoutPreference?.value = settings.layout
        englishCandidatesPreference?.isChecked = settings.english_candidates
        chineseFirstPreference?.isChecked = settings.chinese_first
        spellingCorrectionPreference?.isChecked = settings.spelling_correction
        zeroInitialPreference?.isChecked = settings.zero_initial_abbreviation
        fullWidthPreference?.isChecked = settings.full_width_punctuation
        englishFullWidthPreference?.isChecked = settings.english_full_width_punctuation
        contextMemoryPreference?.text = QingjianModelStore.readContextMemorySeconds(userDir).toString()
        contextMemoryPreference?.summary = getString(
            R.string.qingjian_context_memory_summary,
            QingjianModelStore.readContextMemorySeconds(userDir),
        )
        downloadSourcePreference?.value = settings.download_source
    }

    private fun refreshNotificationPermission() {
        notificationPermissionPreference?.summary = buildString {
            append(
                when {
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ->
                        getString(R.string.qingjian_notification_unsupported)
                    NotificationManagerCompat.from(requireContext()).areNotificationsEnabled() ->
                        getString(R.string.qingjian_notification_granted)
                    else -> getString(R.string.qingjian_notification_denied)
                }
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                append(" · ")
                append(
                    if (NotificationManagerCompat.from(requireContext()).areNotificationsEnabled()) {
                        getString(R.string.qingjian_notification_tap_settings)
                    } else {
                        getString(R.string.qingjian_notification_tap_grant)
                    }
                )
            }
        }
    }

    private fun onNotificationPermissionClicked() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            context?.toast(R.string.qingjian_notification_unsupported)
            return
        }
        if (ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            openNotificationSettings()
        } else if (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            openSettingsOnPermissionDenial = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openNotificationSettings()
        }
    }

    private fun openNotificationSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().packageName)
            )
        } catch (_: ActivityNotFoundException) {
            // Some custom ROMs do not expose the per-app notification settings page.
        }
    }
}
