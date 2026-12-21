package org.fcitx.fcitx5.android.qingjian

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

class QingjianModelDownloaderTest {
    private fun header(name: String, size: Long, type: Char = '0'): ByteArray {
        val header = ByteArray(512)
        name.toByteArray().copyInto(header, 0)
        "0000644\u0000".toByteArray().copyInto(header, 100)
        size.toString(8).padStart(11, '0').plus("\u0000").toByteArray().copyInto(header, 124)
        header[156] = type.code.toByte()
        "ustar\u0000".toByteArray().copyInto(header, 257)
        "00".toByteArray().copyInto(header, 263)
        for (i in 148 until 156) header[i] = ' '.code.toByte()
        var checksum = 0
        for (byte in header) checksum += byte.toInt() and 0xff
        checksum.toString(8).padStart(6, '0').plus("\u0000 ").toByteArray().copyInto(header, 148)
        return header
    }

    private fun archive(): ByteArray {
        val tar = ByteArrayOutputStream()
        for ((name, content) in listOf(
            "test/model.safetensors" to "weights",
            "test/config.json" to "{}",
            "test/tokenizer.json" to "{}",
            "test/unified_vocab.json" to "{}",
            "test/LICENSE" to "license",
        )) {
            val bytes = content.toByteArray()
            tar.write(header(name, bytes.size.toLong()))
            tar.write(bytes)
            repeat((512 - bytes.size % 512) % 512) { tar.write(0) }
        }
        repeat(1024) { tar.write(0) }
        val gz = ByteArrayOutputStream()
        GZIPOutputStream(gz).use { it.write(tar.toByteArray()) }
        return gz.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun downloadsVerifiesAndExtractsModel() {
        val payload = archive()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/tag/part1") { exchange ->
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.start()
        try {
            val user = Files.createTempDirectory("qj-download").toFile()
            val model = QingjianModel(
                id = "zhiyi-test",
                tag = "tag",
                kind = "zhiyi",
                tier = "saver",
                title = "测试",
                summary = "s",
                bytes = payload.size.toLong(),
                sha256 = sha256(payload),
                parts = listOf(QingjianModelPart("part1", payload.size.toLong(), sha256(payload))),
            )
            QingjianModelDownloader(user, listOf("http://127.0.0.1:${server.address.port}"))
                .install(model) { _, _ -> }

            val dir = QingjianModelStore.modelDir(user, model.id)
            assertTrue(QingjianModelStore.isInstalled(user, model))
            assertEquals("weights", File(dir, "model.safetensors").readText())
            assertEquals("{}", File(dir, "config.json").readText())
            assertEquals("{}", File(dir, "tokenizer.json").readText())
            assertEquals("{}", File(dir, "unified_vocab.json").readText())
            assertEquals("license", File(dir, "LICENSE").readText())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun failedDownloadLeavesNoInstalledModel() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/tag/part1") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.start()
        try {
            val user = Files.createTempDirectory("qj-download-fail").toFile()
            val model = QingjianModel(
                id = "zhiyi-missing",
                tag = "tag",
                kind = "zhiyi",
                tier = "saver",
                title = "测试",
                summary = "s",
                bytes = 1,
                sha256 = "0".repeat(64),
                parts = listOf(QingjianModelPart("part1", 1, "0".repeat(64))),
            )
            assertThrows(Exception::class.java) {
                QingjianModelDownloader(user, listOf("http://127.0.0.1:${server.address.port}"))
                    .install(model) { _, _ -> }
            }
            assertFalse(QingjianModelStore.isInstalled(user, model))
            assertFalse(File(QingjianModelStore.modelsDir(user), ".${model.id}.download").exists())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun cancelledDownloadDoesNotInstall() {
        val payload = archive()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/tag/part1") { exchange ->
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.start()
        try {
            val user = Files.createTempDirectory("qj-download-cancel").toFile()
            val model = QingjianModel(
                id = "zhiyi-cancel",
                tag = "tag",
                kind = "zhiyi",
                tier = "saver",
                title = "测试",
                summary = "s",
                bytes = payload.size.toLong(),
                sha256 = sha256(payload),
                parts = listOf(QingjianModelPart("part1", payload.size.toLong(), sha256(payload))),
            )
            var sawProgress = false
            assertThrows(CancellationException::class.java) {
                QingjianModelDownloader(user, listOf("http://127.0.0.1:${server.address.port}"))
                    .install(model, cancelled = { sawProgress }) { _, _ -> sawProgress = true }
            }
            assertFalse(QingjianModelStore.isInstalled(user, model))
            assertFalse(File(QingjianModelStore.modelsDir(user), ".${model.id}.download").exists())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun disconnectCancelIsNotReportedAsFailure() {
        val payload = archive()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/tag/part1") { exchange ->
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { body ->
                val first = minOf(64, maxOf(0, payload.size - 1))
                body.write(payload, 0, first)
                body.flush()
                Thread.sleep(5_000)
            }
        }
        server.start()
        try {
            val user = Files.createTempDirectory("qj-download-disconnect").toFile()
            val model = QingjianModel(
                id = "zhiyi-disconnect",
                tag = "tag",
                kind = "zhiyi",
                tier = "saver",
                title = "测试",
                summary = "s",
                bytes = payload.size.toLong(),
                sha256 = sha256(payload),
                parts = listOf(QingjianModelPart("part1", payload.size.toLong(), sha256(payload))),
            )
            val control = QingjianDownloadControl()
            val canceller = Thread {
                Thread.sleep(200)
                control.cancel()
            }
            canceller.start()
            try {
                assertThrows(CancellationException::class.java) {
                    QingjianModelDownloader(user, listOf("http://127.0.0.1:${server.address.port}"))
                        .install(model, cancelled = { control.isCancelled }, control = control) { _, _ -> }
                }
            } finally {
                canceller.join()
            }
            assertTrue(control.isCancelled)
            assertFalse(QingjianModelStore.isInstalled(user, model))
            val leftovers = QingjianModelStore.modelsDir(user).listFiles()
                ?.filter { it.name.startsWith(".${model.id}.") } ?: emptyList()
            assertTrue("work directories left behind: $leftovers", leftovers.isEmpty())
        } finally {
            server.stop(0)
        }
    }
}
