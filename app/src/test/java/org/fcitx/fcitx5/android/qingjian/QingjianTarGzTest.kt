package org.fcitx.fcitx5.android.qingjian

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

class QingjianTarGzTest {
    private fun tarHeader(name: String, size: Long, type: Char = '0'): ByteArray {
        val header = ByteArray(512)
        name.toByteArray().copyInto(header, 0)
        "0000644\u0000".toByteArray().copyInto(header, 100)
        "0000000\u0000".toByteArray().copyInto(header, 108)
        "0000000\u0000".toByteArray().copyInto(header, 116)
        size.toString(8).padStart(11, '0').plus("\u0000").toByteArray().copyInto(header, 124)
        "00000000000\u0000".toByteArray().copyInto(header, 136)
        header[156] = type.code.toByte()
        "ustar\u0000".toByteArray().copyInto(header, 257)
        "00".toByteArray().copyInto(header, 263)
        for (i in 148 until 156) header[i] = ' '.code.toByte()
        var checksum = 0
        for (byte in header) checksum += byte.toInt() and 0xff
        checksum.toString(8).padStart(6, '0').plus("\u0000 ").toByteArray().copyInto(header, 148)
        return header
    }

    private fun archive(entries: List<Pair<String, String>>, withPax: Boolean): ByteArray {
        val tar = ByteArrayOutputStream()
        if (withPax) {
            val pax = "a=1\n".toByteArray()
            tar.write(tarHeader("PaxHeaders/x", pax.size.toLong(), 'x'))
            tar.write(pax)
            repeat((512 - pax.size % 512) % 512) { tar.write(0) }
        }
        for ((name, content) in entries) {
            val bytes = content.toByteArray()
            tar.write(tarHeader(name, bytes.size.toLong()))
            tar.write(bytes)
            repeat((512 - bytes.size % 512) % 512) { tar.write(0) }
        }
        repeat(1024) { tar.write(0) }
        val gz = ByteArrayOutputStream()
        GZIPOutputStream(gz).use { it.write(tar.toByteArray()) }
        return gz.toByteArray()
    }

    @Test
    fun extractsFlatFilesAndIgnoresPaxHeaders() {
        val dir = Files.createTempDirectory("qj-tar").toFile()
        QingjianTarGz.extract(
            ByteArrayInputStream(
                archive(
                    listOf(
                        "model/sub/model.safetensors" to "weights",
                        "model/LICENSE" to "license",
                    ),
                    withPax = true,
                )
            ),
            dir,
        )
        assertEquals("weights", File(dir, "model.safetensors").readText())
        assertEquals("license", File(dir, "LICENSE").readText())
        assertEquals(setOf("model.safetensors", "LICENSE"), dir.listFiles()?.map { it.name }?.toSet())
    }
}
