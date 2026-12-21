/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.qingjian

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads a catalog model, verifies every part and the joined archive, then extracts it into
 * `downloads/models/<id>/`. All writes stay in app-private storage.
 */
class QingjianModelDownloader(
    private val userDir: File,
    private val hosts: List<String> = listOf(
        "https://github.com/qingjian-team/qingjian-models/releases/download",
        "https://gitee.com/qingjian-team/qingjian-models/releases/download",
    ),
) {

    fun install(model: QingjianModel, onProgress: (downloaded: Long, total: Long) -> Unit) {
        if (QingjianModelStore.isInstalled(userDir, model)) return
        val work = File(QingjianModelStore.modelsDir(userDir), ".${model.id}.download")
        work.deleteRecursively()
        work.mkdirs()
        try {
            val archive = File(work, "archive.tar.gz")
            var downloaded = 0L
            for (part in model.parts) {
                val partFile = File(work, part.name)
                val count = downloadPart(model, part, partFile, archive, downloaded, model.bytes, onProgress)
                downloaded += count
            }
            val archiveHash = sha256(archive)
            require(archiveHash == model.sha256) { "archive checksum mismatch for ${model.id}" }
            val extracted = File(work, "extract")
            archive.inputStream().use { QingjianTarGz.extract(it, extracted) }
            val target = QingjianModelStore.modelDir(userDir, model.id)
            target.deleteRecursively()
            target.mkdirs()
            extracted.listFiles()?.filter { it.isFile }?.forEach { file ->
                val destination = File(target, file.name)
                if (!file.renameTo(destination)) {
                    file.copyTo(destination, overwrite = true)
                    file.delete()
                }
            }
            require(QingjianModelStore.isInstalled(userDir, model)) {
                "model files missing after extracting ${model.id}"
            }
            onProgress(model.bytes, model.bytes)
        } finally {
            work.deleteRecursively()
        }
    }

    private fun downloadPart(
        model: QingjianModel,
        part: QingjianModelPart,
        partFile: File,
        archive: File,
        alreadyDownloaded: Long,
        total: Long,
        onProgress: (Long, Long) -> Unit,
    ): Long {
        var lastError: Exception? = null
        for (host in hosts) {
            val url = "$host/${model.tag}/${part.name}"
            try {
                download(url, partFile) { read ->
                    onProgress(alreadyDownloaded + read, total)
                }
                if (sha256(partFile) != part.sha256) {
                    throw IllegalStateException("part checksum mismatch for ${part.name}")
                }
                partFile.inputStream().use { input ->
                    FileOutputStream(archive, true).use { output -> input.copyTo(output) }
                }
                val size = partFile.length()
                partFile.delete()
                return size
            } catch (error: Exception) {
                lastError = error
                partFile.delete()
            }
        }
        throw lastError ?: IllegalStateException("cannot download ${part.name}")
    }

    private fun download(url: String, target: File, onRead: (Long) -> Unit) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "fcitx5-android-qingjian")
        }
        try {
            val code = connection.responseCode
            require(code in 200..299) { "HTTP $code for $url" }
            var total = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count > 0) {
                            output.write(buffer, 0, count)
                            total += count
                            onRead(total)
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
