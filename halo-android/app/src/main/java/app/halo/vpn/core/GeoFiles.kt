package app.halo.vpn.core

import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.Locale

/** Installs a complete pair. An unfinished journal is reverted before the core can reopen its files. */
internal class GeoFiles(private val home: File) {
    companion object {
        val names = listOf("GeoIP.dat", "GeoSite.dat")
    }

    private val journal = File(home, ".geo-previous")

    fun staging() = Files.createTempDirectory(home.toPath(), ".geo-tmp-").toFile()

    fun usable(): Boolean = names.all { File(home, it).length() > 0 }

    fun recover(): Boolean {
        if (!journal.exists()) return false
        val restored = staging()
        try {
            for (name in names) {
                val previous = File(journal, name)
                val target = File(home, name)
                if (previous.exists()) {
                    val copy = File(restored, name)
                    previous.inputStream().use { replaceData(copy, it) }
                    move(copy, target)
                } else {
                    Files.deleteIfExists(target.toPath())
                }
            }
            finish(restored)
            return true
        } finally {
            restored.deleteRecursively()
        }
    }

    fun install(pair: File) {
        check(names.all { File(pair, it).length() > 0 }) { "Неполный комплект геобаз" }
        recover()
        val previous = staging()
        try {
            for (name in names) {
                val current = File(home, name)
                if (current.isFile) current.inputStream().use { replaceData(File(previous, name), it) }
            }
            move(previous, journal)
            try {
                for (name in names) move(File(pair, name), File(home, name))
                finish(previous)
            } catch (error: IOException) {
                try { recover() } catch (recovery: IOException) { error.addSuppressed(recovery) }
                throw error
            }
        } finally {
            previous.deleteRecursively()
        }
    }

    // Rename the marker before deleting its contents. A crash during cleanup is then harmless.
    private fun finish(scratch: File) {
        val completed = File(home, "${scratch.name}.done")
        move(journal, completed)
        completed.deleteRecursively()
    }

    private fun move(from: File, to: File) = Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
}

internal fun replaceData(file: File, input: InputStream) {
    FileOutputStream(file).use { output ->
        input.copyTo(output)
        output.fd.sync()
    }
}

/** Streaming projection of the protobuf database. We never put an upstream record in memory. */
internal object GeoTrim {
    private const val MAX_DATABASE = 160L * 1024 * 1024
    private const val MAX_CODE = 128

    fun copy(input: InputStream, output: OutputStream, keep: Set<String>): Set<String> {
        val found = mutableSetOf<String>()
        val buffer = ByteArray(64 * 1024)
        var budget = MAX_DATABASE
        while (true) {
            val tag = readVarint(input, true) ?: break
            val length = readVarint(input) ?: error("Unreachable")
            budget -= tag.size + length.size
            if (tag.value != 10L || length.value !in 3..budget) throw IOException("Некорректный формат или размер геобазы")
            budget -= length.value
            val entryTag = readVarint(input) ?: error("Unreachable")
            val nameSize = readVarint(input) ?: error("Unreachable")
            val rest = length.value - entryTag.size - nameSize.size - nameSize.value
            if (entryTag.value != 10L || nameSize.value !in 1..MAX_CODE.toLong() || rest < 0) {
                throw IOException("Некорректная запись геобазы")
            }
            val name = ByteArray(nameSize.value.toInt())
            fill(input, name, name.size)
            val code = name.toString(Charsets.UTF_8).lowercase(Locale.ROOT)
            val wanted = code in keep
            if (wanted) {
                if (rest == 0L || !found.add(code)) throw IOException("Некорректная категория геобазы")
                writeVarint(output, tag.value)
                writeVarint(output, length.value)
                writeVarint(output, entryTag.value)
                writeVarint(output, nameSize.value)
                output.write(name)
            }
            var remaining = rest
            while (remaining > 0) {
                val n = minOf(remaining, buffer.size.toLong()).toInt()
                fill(input, buffer, n)
                if (wanted) output.write(buffer, 0, n)
                remaining -= n
            }
        }
        return found
    }

    private data class Varint(val value: Long, val size: Int)

    private fun readVarint(input: InputStream, endAllowed: Boolean = false): Varint? {
        var value = 0L
        for (i in 0..8) {
            val b = input.read()
            if (b < 0) {
                if (endAllowed && i == 0) return null
                throw EOFException("Загрузка геобазы оборвалась")
            }
            value = value or ((b and 127).toLong() shl (i * 7))
            if (b and 128 == 0) {
                if (i > 0 && b == 0) throw IOException("Неканоническая длина геобазы")
                return Varint(value, i + 1)
            }
        }
        throw IOException("Некорректная длина геобазы")
    }

    private fun writeVarint(output: OutputStream, value: Long) {
        var tail = value
        while (tail > 127) {
            output.write((tail.toInt() and 127) or 128)
            tail = tail ushr 7
        }
        output.write(tail.toInt())
    }

    private fun fill(input: InputStream, buffer: ByteArray, size: Int) {
        var offset = 0
        while (offset < size) {
            val n = input.read(buffer, offset, size - offset)
            if (n <= 0) throw EOFException("Загрузка геобазы оборвалась")
            offset += n
        }
    }
}
