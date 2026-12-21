/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.ui.main.settings.qingjian

import android.os.Bundle
import android.text.format.Formatter
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.preference.ListPreference
import androidx.preference.Preference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.qingjian.QingjianModel
import org.fcitx.fcitx5.android.qingjian.QingjianModelDownloader
import org.fcitx.fcitx5.android.qingjian.QingjianModelStore
import org.fcitx.fcitx5.android.qingjian.loadQingjianCatalog
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.utils.addCategory
import org.fcitx.fcitx5.android.utils.addPreference
import org.fcitx.fcitx5.android.utils.toast

class QingjianModelsFragment : PaddingPreferenceFragment() {
    private lateinit var catalog: List<QingjianModel>
    private lateinit var userDir: java.io.File
    private lateinit var downloader: QingjianModelDownloader
    private val preferences = mutableMapOf<String, Preference>()
    private var none: Preference? = null
    private var job: Job? = null
    private var downloading: String? = null

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        userDir = QingjianModelStore.userDir(requireContext())
        downloader = QingjianModelDownloader(userDir)
        catalog = loadQingjianCatalog(requireContext()).models

        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            addCategory(R.string.qingjian_scheme_category) {
                addPreference(ListPreference(context).apply {
                    key = "qingjian_scheme"
                    title = context.getString(R.string.qingjian_scheme)
                    entries = resources.getStringArray(R.array.qingjian_scheme_entries)
                    entryValues = resources.getStringArray(R.array.qingjian_scheme_values)
                    value = QingjianModelStore.readScheme(userDir)
                    summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                    setOnPreferenceChangeListener { _, newValue ->
                        QingjianModelStore.writeScheme(userDir, newValue as String)
                        restartFcitx()
                        true
                    }
                })
            }
            addCategory(R.string.qingjian_models_local) {
                none = Preference(context).apply {
                    title = context.getString(R.string.qingjian_models_none)
                    isSingleLineTitle = false
                    setOnPreferenceClickListener {
                        choose(null)
                        true
                    }
                }.also { addPreference(it) }
                for (model in catalog) {
                    val preference = Preference(context).apply {
                        title = model.title
                        isSingleLineTitle = false
                        setOnPreferenceClickListener {
                            onModelClicked(model)
                            true
                        }
                    }
                    preferences[model.id] = preference
                    addPreference(preference)
                }
            }
            addPreference(Preference(context).apply {
                title = context.getString(R.string.qingjian_models_note)
                isSingleLineTitle = false
                isEnabled = false
            })
        }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val selected = QingjianModelStore.readSelection(userDir)
        none?.summary = if (selected == null) {
            getString(R.string.qingjian_models_selected)
        } else {
            getString(R.string.qingjian_models_none_summary)
        }
        for (model in catalog) {
            val preference = preferences[model.id] ?: continue
            if (downloading == model.id) continue
            preference.summary = when {
                selected?.id == model.id -> getString(R.string.qingjian_models_selected)
                QingjianModelStore.isInstalled(userDir, model) ->
                    getString(R.string.qingjian_models_installed)
                else -> getString(
                    R.string.qingjian_models_download,
                    Formatter.formatShortFileSize(requireContext(), model.bytes),
                )
            }
        }
    }

    private fun onModelClicked(model: QingjianModel) {
        if (job?.isActive == true) return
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
            .setPositiveButton(android.R.string.ok) { _, _ -> download(model) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun download(model: QingjianModel) {
        if (job?.isActive == true) return
        downloading = model.id
        val preference = preferences[model.id]
        val appContext = requireContext().applicationContext
        job = viewLifecycleOwner.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    downloader.install(model, cancelled = { !isActive }) { done, total ->
                        val percent = if (total <= 0) 0 else (done * 100 / total).toInt()
                        val summary = appContext.getString(
                            R.string.qingjian_models_downloading,
                            percent,
                            Formatter.formatShortFileSize(appContext, done),
                            Formatter.formatShortFileSize(appContext, total),
                        )
                        activity?.runOnUiThread {
                            if (downloading == model.id) preference?.summary = summary
                        }
                    }
                }
                downloading = null
                choose(model)
            } catch (error: CancellationException) {
                downloading = null
                refresh()
                throw error
            } catch (error: Exception) {
                downloading = null
                activity?.runOnUiThread {
                    refresh()
                    context?.toast(getString(R.string.qingjian_models_failed, error.message ?: "unknown"))
                }
            }
        }
    }

    private fun choose(model: QingjianModel?) {
        QingjianModelStore.writeSelection(userDir, model)
        requireContext().toast(R.string.qingjian_models_switched)
        refresh()
        restartFcitx()
    }

    private fun restartFcitx() {
        viewLifecycleOwner.lifecycleScope.launch {
            withContext(Dispatchers.IO) { FcitxDaemon.restartFcitx() }
        }
    }
}
