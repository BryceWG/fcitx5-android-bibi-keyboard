/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.qingjian

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class QingjianSelection(
    val enabled: Boolean = false,
    val name: String = "tongbian",
    val zhiyi_model: String = "zhiyi",
    val zhiyi_tier: String = "balanced",
)

@Serializable
data class QingjianSelectedModel(
    val kind: String,
    val id: String,
    val tier: String?,
)

object QingjianModelStore {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Matches the fcitx `XDG_DATA_HOME` on this app (`extData/data`). */
    fun userDir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "data/qingjian")

    fun modelsDir(userDir: File): File = File(userDir, "downloads/models")

    fun modelDir(userDir: File, id: String): File = File(modelsDir(userDir), id)

    fun isInstalled(userDir: File, model: QingjianModel): Boolean {
        val dir = modelDir(userDir, model.id)
        return when (model.kind) {
            "tongbian" -> dir.listFiles()?.any { it.isFile && it.extension == "qjm" } == true
            "zhiyi" -> listOf("model.safetensors", "config.json", "tokenizer.json", "unified_vocab.json")
                .all { File(dir, it).isFile }
            else -> false
        }
    }

    fun writeSelection(userDir: File, model: QingjianModel?) {
        userDir.mkdirs()
        val text = if (model == null) {
            "{\"enabled\":false}"
        } else {
            json.encodeToString(
                QingjianSelection(
                    enabled = true,
                    name = model.kind,
                    zhiyi_model = if (model.kind == "zhiyi") model.id else "zhiyi",
                    zhiyi_tier = model.tier ?: "balanced",
                )
            )
        }
        val target = File(userDir, "model.json")
        val temporary = File(userDir, "model.json.part")
        temporary.writeText(text)
        if (!temporary.renameTo(target)) {
            temporary.copyTo(target, overwrite = true)
            temporary.delete()
        }
    }

    fun readSelection(userDir: File): QingjianSelectedModel? {
        val file = File(userDir, "model.json")
        if (!file.isFile) return null
        val selection = try {
            json.decodeFromString<QingjianSelection>(file.readText())
        } catch (_: Exception) {
            return null
        }
        if (!selection.enabled) return null
        if (selection.name != "tongbian" && selection.name != "zhiyi") return null
        return QingjianSelectedModel(
            kind = selection.name,
            id = if (selection.name == "zhiyi") selection.zhiyi_model else "hanzhang-tongbian",
            tier = selection.zhiyi_tier.takeIf { selection.name == "zhiyi" },
        )
    }
}
