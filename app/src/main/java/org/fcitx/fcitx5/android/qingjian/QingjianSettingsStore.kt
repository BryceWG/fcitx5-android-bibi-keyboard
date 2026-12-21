/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.qingjian

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class QingjianSettings(
    val page_size: Int = 9,
    val preedit: String = "both",
    val layout: String = "vertical",
    val english_candidates: Boolean = true,
    val chinese_first: Boolean = false,
    val spelling_correction: Boolean = true,
    val zero_initial_abbreviation: Boolean = false,
    val full_width_punctuation: Boolean = true,
    val english_full_width_punctuation: Boolean = false,
    val download_source: String = QingjianDownloadSource.AUTO,
) {
    fun normalized(): QingjianSettings = copy(
        page_size = page_size.coerceIn(1, 10),
        preedit = preedit.takeIf { it in QINGJIAN_PREEDIT_MODES } ?: "both",
        layout = layout.takeIf { it in QINGJIAN_LAYOUT_MODES } ?: "vertical",
        download_source = QingjianDownloadSource.normalize(download_source),
    )
}

private val QINGJIAN_PREEDIT_MODES = setOf("both", "inline", "window")
private val QINGJIAN_LAYOUT_MODES = setOf("vertical", "horizontal")

object QingjianSettingsStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun file(userDir: File): File = File(userDir, "settings.json")

    fun read(userDir: File): QingjianSettings {
        val file = file(userDir)
        if (!file.isFile) return QingjianSettings()
        return try {
            json.decodeFromString<QingjianSettings>(file.readText()).normalized()
        } catch (_: Exception) {
            QingjianSettings()
        }
    }

    @Synchronized
    fun write(userDir: File, settings: QingjianSettings) {
        userDir.mkdirs()
        val target = file(userDir)
        val temporary = File(userDir, "settings.json.${System.nanoTime()}.part")
        try {
            temporary.writeText(json.encodeToString(settings.normalized()))
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    fun reset(userDir: File) {
        write(userDir, QingjianSettings())
    }

    fun downloadSource(userDir: File): String = read(userDir).download_source

    fun writeDownloadSource(userDir: File, source: String) {
        write(userDir, read(userDir).copy(download_source = QingjianDownloadSource.normalize(source)))
    }
}
