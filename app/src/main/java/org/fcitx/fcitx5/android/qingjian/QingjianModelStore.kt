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

/** Runtime state written by the Rust bridge at <user>/model-status.json. */
@Serializable
data class QingjianRuntimeStatus(
    val version: Int = 1,
    val enabled: Boolean = false,
    val name: String = "",
    val zhiyi_model: String = "zhiyi",
    val zhiyi_tier: String = "balanced",
    val sentence_loaded: Boolean = false,
    val generative: Boolean = false,
    val choice_loaded: Boolean = false,
    val updated_at: Long = 0,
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
        modelsDir(userDir).listFiles()?.filter { it.name.startsWith(".${model.id}.") }?.forEach {
            it.deleteRecursively()
        }
    }

    fun isInstalled(userDir: File, model: QingjianModel): Boolean =
        hasRequiredFiles(model, modelDir(userDir, model.id))

    /** Checks a model directory before it is swapped into the live `models/<id>` path. */
    fun hasRequiredFiles(model: QingjianModel, dir: File): Boolean = when (model.kind) {
        "tongbian" -> dir.listFiles()?.any { isValidQjm(it) } == true
        "zhiyi" -> listOf("model.safetensors", "config.json", "tokenizer.json", "unified_vocab.json")
            .all { File(dir, it).isFile && File(dir, it).length() > 0 }
        else -> false
    }

    /** The .qjm container starts with QINGJIAN; reject truncated/placeholder files. */
    private fun isValidQjm(file: File): Boolean {
        if (!file.isFile || file.extension != "qjm" || file.length() < QJM_MIN_BYTES) return false
        return try {
            file.inputStream().use { input ->
                val magic = ByteArray(8)
                input.read(magic) == 8 && magic.contentEquals(QJM_MAGIC)
            }
        } catch (_: Exception) {
            false
        }
    }

    private val QJM_MAGIC = "QINGJIAN".toByteArray(Charsets.US_ASCII)
    private const val QJM_MIN_BYTES = 1L * 1024 * 1024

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

    @Synchronized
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

    @Synchronized
    fun writeScheme(userDir: File, scheme: String) {
        val current = readRawSelection(userDir)
        writeJson(userDir, json.encodeToString(current.copy(scheme = scheme)))
    }

    @Synchronized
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

    /** Restore the previous selection after a cancel that raced a finished download. */
    @Synchronized
    fun restoreSelection(userDir: File, selected: QingjianSelectedModel?) {
        val model = selected?.let {
            QingjianModel(
                id = it.id,
                tag = "",
                kind = it.kind,
                tier = it.tier,
                title = "",
                summary = "",
                bytes = 0,
                sha256 = "",
                parts = emptyList(),
            )
        }
        writeSelection(userDir, model)
    }

    private fun writeJson(userDir: File, text: String) {
        userDir.mkdirs()
        val target = File(userDir, "model.json")
        val temporary = File(userDir, "model.json.${System.nanoTime()}.part")
        try {
            temporary.writeText(text)
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    /**
     * Returns the bridge's loaded state only when it matches the selected model and is fresh.
     * A stale file means fcitx is not running (or has not picked up the current selection yet).
     */
    fun readRuntimeStatus(
        userDir: File,
        selected: QingjianSelectedModel?,
        nowSeconds: Long = System.currentTimeMillis() / 1000,
    ): QingjianRuntimeStatus? {
        if (selected == null) return null
        val file = File(userDir, "model-status.json")
        if (!file.isFile) return null
        val status = try {
            json.decodeFromString<QingjianRuntimeStatus>(file.readText())
        } catch (_: Exception) {
            return null
        }
        if (!status.enabled || status.name != selected.kind) return null
        if (selected.kind == "zhiyi" && status.zhiyi_model != selected.id) return null
        val age = nowSeconds - status.updated_at
        if (age < 0 || age > STATUS_MAX_AGE_SECONDS) return null
        return status
    }

    private const val STATUS_MAX_AGE_SECONDS = 60L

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
