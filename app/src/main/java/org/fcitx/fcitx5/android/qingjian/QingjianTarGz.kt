/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.qingjian

import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * Minimal tar.gz reader for the qingjian model archives. Only regular files and GNU long names
 * are materialized; directories, PAX extension records, and xattr records are skipped. Files are
 * flattened by basename because qingjian expects model files directly in `downloads/models/<id>/`.
 */
object QingjianTarGz {
    private const val BLOCK = 512

    fun extract(input: InputStream, targetDir: File) {
        require(targetDir.mkdirs() || targetDir.isDirectory) { "cannot create ${targetDir.path}" }
        GZIPInputStream(input).use { gzip ->
            val header = ByteArray(BLOCK)
            var pendingLongName: String? = null
            while (readBlock(gzip, header)) {
                if (header.all { it == 0.toByte() }) break
                val type = header[156].toInt().toChar()
                val size = parseOctal(header, 124, 12)
                val padded = size + (BLOCK - size % BLOCK) % BLOCK
                when (type) {
                    'L' -> pendingLongName = readUtf8(gzip, size)
                    'x', 'g', '5', 'K' -> skip(gzip, padded)
                    '0', '\u0000' -> {
                        val fullName = pendingLongName ?: nameOf(header)
                        val leaf = fullName.substringAfterLast('/')
                        require(leaf.isNotEmpty() && leaf != "." && leaf != "..") { "bad tar entry: $fullName" }
                        val target = File(targetDir, leaf)
                        target.outputStream().use { output -> copy(gzip, output, size) }
                        skip(gzip, (BLOCK - size % BLOCK) % BLOCK)
                        pendingLongName = null
                    }
                    else -> skip(gzip, padded)
                }
            }
        }
    }

    private fun nameOf(header: ByteArray): String {
        val name = cString(header, 0, 100)
        val prefix = cString(header, 345, 155)
        return if (prefix.isEmpty()) name else "$prefix/$name"
    }

    private fun cString(header: ByteArray, offset: Int, length: Int): String {
        var end = offset
        while (end < offset + length && header[end] != 0.toByte()) end++
        return String(header, offset, end - offset)
    }

    private fun parseOctal(header: ByteArray, offset: Int, length: Int): Long {
        val text = String(header, offset, length).trim { it == '\u0000' || it == ' ' }
        return if (text.isEmpty()) 0L else text.toLong(8)
    }

    private fun readBlock(input: InputStream, block: ByteArray): Boolean {
        var offset = 0
        while (offset < BLOCK) {
            val count = input.read(block, offset, BLOCK - offset)
            if (count < 0) {
                if (offset == 0) return false
                throw IllegalStateException("truncated tar header")
            }
            offset += count
        }
        return true
    }

    private fun readUtf8(input: InputStream, size: Long): String {
        require(size in 0..(1 shl 20)) { "unsupported tar metadata size: $size" }
        val bytes = ByteArray(size.toInt())
        var offset = 0
        while (offset < bytes.size) {
            val count = input.read(bytes, offset, bytes.size - offset)
            if (count < 0) throw IllegalStateException("truncated tar metadata")
            offset += count
        }
        skip(input, (BLOCK - size % BLOCK) % BLOCK)
        return bytes.toString(Charsets.UTF_8).trimEnd('\u0000')
    }

    private fun copy(input: InputStream, output: java.io.OutputStream, size: Long) {
        var remaining = size
        val buffer = ByteArray(64 * 1024)
        while (remaining > 0) {
            val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (count < 0) throw IllegalStateException("truncated tar file")
            output.write(buffer, 0, count)
            remaining -= count
        }
    }

    private fun skip(input: InputStream, size: Long) {
        var remaining = size
        val buffer = ByteArray(64 * 1024)
        while (remaining > 0) {
            val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (count < 0) throw IllegalStateException("truncated tar data")
            remaining -= count
        }
    }
}
