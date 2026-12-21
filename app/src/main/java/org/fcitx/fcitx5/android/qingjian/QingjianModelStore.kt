/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.qingjian

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

@Serializable
data class QingjianSelection(
    val enabled: Boolean = false,
    val name: String = "tongbian",
    val zhiyi_model: String = "zhiyi",
    val zhiyi_tier: String = "balanced",
    val scheme: String = "pinyin",
    val context_memory_seconds: Long = 60,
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

    /** Removes installed model files and any temporary download/backup directory for this model. */
    fun deleteModel(userDir: File, model: QingjianModel) {
        modelDir(userDir, model.id).deleteRecursively()
        File(modelsDir(userDir), ".${model.id}.old").deleteRecursively()
        File(modelsDir(userDir), ".${model.id}.download").deleteRecursively()
    }

    fun isInstalled(userDir: File, model: QingjianModel): Boolean =
        hasRequiredFiles(model, modelDir(userDir, model.id))

    /** Checks a model directory before it is swapped into the live `models/<id>` path. */
    fun hasRequiredFiles(model: QingjianModel, dir: File): Boolean = when (model.kind) {
        "tongbian" -> dir.listFiles()?.any { it.isFile && it.extension == "qjm" } == true
        "zhiyi" -> listOf("model.safetensors", "config.json", "tokenizer.json", "unified_vocab.json")
            .all { File(dir, it).isFile }
        else -> false
    }

    fun readScheme(userDir: File): String {
        val file = File(userDir, "model.json")
        if (!file.isFile) return "pinyin"
        return try {
            json.decodeFromString<QingjianSelection>(file.readText()).scheme.ifBlank { "pinyin" }
        } catch (_: Exception) {
            "pinyin"
        }
    }

    fun readContextMemorySeconds(userDir: File): Long {
        val file = File(userDir, "model.json")
        if (!file.isFile) return 60
        return try {
            json.decodeFromString<QingjianSelection>(file.readText())
                .context_memory_seconds.coerceAtLeast(0)
        } catch (_: Exception) {
            60
        }
    }

    fun writeContextMemorySeconds(userDir: File, seconds: Long) {
        val current = readRawSelection(userDir)
        writeJson(userDir, json.encodeToString(current.copy(context_memory_seconds = seconds.coerceAtLeast(0))))
    }

    private fun readRawSelection(userDir: File): QingjianSelection {
        val target = File(userDir, "model.json")
        if (!target.isFile) return QingjianSelection()
        return try {
            json.decodeFromString<QingjianSelection>(target.readText())
        } catch (_: Exception) {
            QingjianSelection()
        }
    }

    fun writeScheme(userDir: File, scheme: String) {
        val current = readRawSelection(userDir)
        writeJson(userDir, json.encodeToString(current.copy(scheme = scheme)))
    }

    fun writeSelection(userDir: File, model: QingjianModel?) {
        val scheme = readScheme(userDir)
        val contextMemory = readContextMemorySeconds(userDir)
        val text = if (model == null) {
            buildJsonObject {
                put("enabled", false)
                put("scheme", scheme)
                put("context_memory_seconds", contextMemory)
            }.toString()
        } else {
            json.encodeToString(
                QingjianSelection(
                    enabled = true,
                    name = model.kind,
                    zhiyi_model = if (model.kind == "zhiyi") model.id else "zhiyi",
                    zhiyi_tier = model.tier ?: "balanced",
                    scheme = scheme,
                    context_memory_seconds = contextMemory,
                )
            )
        }
        writeJson(userDir, text)
    }

    private fun writeJson(userDir: File, text: String) {
        userDir.mkdirs()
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
