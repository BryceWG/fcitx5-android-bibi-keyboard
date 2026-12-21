/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.ui.main.settings.qingjian

/**
 * Stable preference keys for QingjianSettingsFragment.
 *
 * Every DialogPreference (ListPreference / EditTextPreference) must have a non-null key:
 * AndroidX PreferenceDialogFragmentCompat looks the preference up by key and throws
 * IllegalArgumentException("Key cannot be null") when it is missing. All keys are namespaced
 * to avoid collisions with the shared default SharedPreferences.
 */
object QingjianPreferenceKeys {
    const val SCHEME = "qingjian_scheme"
    const val MODEL_NONE = "qingjian_model_none"
    const val MODEL_PREFIX = "qingjian_model_"
    const val CONTEXT_MEMORY_SECONDS = "qingjian_context_memory_seconds"
    const val PAGE_SIZE = "qingjian_page_size"
    const val PREEDIT = "qingjian_preedit"
    const val LAYOUT = "qingjian_layout"
    const val ENGLISH_CANDIDATES = "qingjian_english_candidates"
    const val CHINESE_FIRST = "qingjian_chinese_first"
    const val SPELLING_CORRECTION = "qingjian_spelling_correction"
    const val ZERO_INITIAL_ABBREVIATION = "qingjian_zero_initial_abbreviation"
    const val FULL_WIDTH_PUNCTUATION = "qingjian_full_width_punctuation"
    const val ENGLISH_FULL_WIDTH_PUNCTUATION = "qingjian_english_full_width_punctuation"
    const val DOWNLOAD_SOURCE = "qingjian_download_source"
    const val NOTIFICATION_PERMISSION = "qingjian_notification_permission"
    const val STORAGE = "qingjian_storage"
    const val DELETE_PREFIX = "qingjian_delete_"
    const val RESET = "qingjian_reset"
    const val NOTE = "qingjian_note"
    const val MODEL_STATUS = "qingjian_model_status"
    const val INPUT_METHOD = "qingjian_input_method"
    const val MODEL_HELP = "qingjian_model_help"

    fun model(id: String): String = MODEL_PREFIX + id
    fun delete(id: String): String = DELETE_PREFIX + id

    val all: List<String> = listOf(
        SCHEME,
        MODEL_NONE,
        CONTEXT_MEMORY_SECONDS,
        PAGE_SIZE,
        PREEDIT,
        LAYOUT,
        ENGLISH_CANDIDATES,
        CHINESE_FIRST,
        SPELLING_CORRECTION,
        ZERO_INITIAL_ABBREVIATION,
        FULL_WIDTH_PUNCTUATION,
        ENGLISH_FULL_WIDTH_PUNCTUATION,
        DOWNLOAD_SOURCE,
        NOTIFICATION_PERMISSION,
        STORAGE,
        RESET,
        NOTE,
        MODEL_STATUS,
        INPUT_METHOD,
        MODEL_HELP,
    )
}
