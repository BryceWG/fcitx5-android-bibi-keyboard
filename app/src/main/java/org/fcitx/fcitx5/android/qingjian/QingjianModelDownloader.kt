/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.qingjian

import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.nio.file.Files

/**
 * Downloads a catalog model, verifies every part and the joined archive, then extracts it into
 * `downloads/models/<id>/`. All writes stay in app-private storage.
 */
class QingjianModelDownloader(
    private val userDir: File,
    private val hosts: List<String> = QingjianDownloadSource.hosts(QingjianDownloadSource.AUTO),
) {

    fun install(
        model: QingjianModel,
        cancelled: () -> Boolean = { false },
        control: QingjianDownloadControl? = null,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ) {
        if (QingjianModelStore.isInstalled(userDir, model)) return
        checkCancelled(cancelled)
        val models = QingjianModelStore.modelsDir(userDir)
        models.mkdirs()
        // Unique per attempt: a cancelled attempt must never delete the retry's work directory.
        val work = Files.createTempDirectory(models.toPath(), ".${model.id}.").toFile()
        try {
            val archive = File(work, "archive.tar.gz")
            var downloaded = 0L
            for (part in model.parts) {
                val partFile = File(work, part.name)
                val count = downloadPart(
                    model, part, partFile, archive, downloaded, model.bytes, cancelled, control, onProgress
                )
                downloaded += count
                checkCancelled(cancelled)
            }
            checkCancelled(cancelled)
            val archiveHash = sha256(archive)
            require(archiveHash == model.sha256) { "archive checksum mismatch for ${model.id}" }
            checkCancelled(cancelled)
            val extracted = File(work, "extract")
            archive.inputStream().use { QingjianTarGz.extract(it, extracted) }
            checkCancelled(cancelled)
            require(QingjianModelStore.hasRequiredFiles(model, extracted)) {
                "model files missing after extracting ${model.id}"
            }
            checkCancelled(cancelled)
            val target = QingjianModelStore.modelDir(userDir, model.id)
            val backup = File(QingjianModelStore.modelsDir(userDir), ".${model.id}.old")
            backup.deleteRecursively()
            if (target.exists() && !target.renameTo(backup)) {
                target.deleteRecursively()
            }
            if (!extracted.renameTo(target)) {
                extracted.copyRecursively(target, overwrite = true)
                extracted.deleteRecursively()
            }
            backup.deleteRecursively()
            require(QingjianModelStore.isInstalled(userDir, model)) {
                "model files missing after installing ${model.id}"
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
        cancelled: () -> Boolean,
        control: QingjianDownloadControl?,
        onProgress: (Long, Long) -> Unit,
    ): Long {
        var lastError: Exception? = null
        for (host in hosts) {
            val url = "$host/${model.tag}/${part.name}"
            try {
                checkCancelled(cancelled)
                download(url, partFile, cancelled, control) { read ->
                    onProgress(alreadyDownloaded + read, total)
                }
                require(partFile.length() == part.bytes) { "part size mismatch for ${part.name}" }
                if (sha256(partFile) != part.sha256) {
                    throw IllegalStateException("part checksum mismatch for ${part.name}")
                }
                partFile.inputStream().use { input ->
                    FileOutputStream(archive, true).use { output -> input.copyTo(output) }
                }
                val size = partFile.length()
                partFile.delete()
                return size
            } catch (error: CancellationException) {
                partFile.delete()
                throw error
            } catch (error: Exception) {
                partFile.delete()
                if (cancelled() || control?.isCancelled == true) {
                    throw CancellationException("model download cancelled")
                }
                lastError = error
            }
        }
        throw lastError ?: IllegalStateException("cannot download ${part.name}")
    }

    private fun download(
        url: String,
        target: File,
        cancelled: () -> Boolean,
        control: QingjianDownloadControl?,
        onRead: (Long) -> Unit,
    ) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "fcitx5-android-qingjian")
        }
        control?.attach(connection)
        try {
            val code = connection.responseCode
            require(code in 200..299) { "HTTP $code for $url" }
            var total = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        checkCancelled(cancelled)
                        if (control?.isCancelled == true) {
                            throw CancellationException("model download cancelled")
                        }
                        val count = input.read(buffer)
                        // disconnect() often makes the blocked read return EOF instead of throwing;
                        // an EOF after cancellation is a cancel, not a complete part.
                        if (cancelled() || control?.isCancelled == true) {
                            throw CancellationException("model download cancelled")
                        }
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
            control?.detach(connection)
            connection.disconnect()
        }
    }

    private fun checkCancelled(cancelled: () -> Boolean) {
        if (cancelled()) throw CancellationException("model download cancelled")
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
