package app.halo.vpn.core

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Standalone JVM suite; also checks real bundled databases, not just generated fixtures. */
fun main(args: Array<String>) {
    fun varint(value: Int): ByteArray = ByteArrayOutputStream().apply {
        var current = value
        while (current >= 128) {
            write((current and 127) or 128)
            current = current ushr 7
        }
        write(current)
    }.toByteArray()

    fun record(code: String): ByteArray {
        val name = code.toByteArray()
        val entry = byteArrayOf(10) + varint(name.size) + name + byteArrayOf(18, 1, 0)
        return byteArrayOf(10) + varint(entry.size) + entry
    }

    val wanted = record("CN")
    val extra = record("ignored")
    val selected = ByteArrayOutputStream()
    check(GeoTrim.copy((extra + wanted + extra).inputStream(), selected, setOf("cn")) == setOf("cn"))
    check(selected.toByteArray().contentEquals(wanted))
    check(runCatching { GeoTrim.copy(wanted.copyOf(wanted.size - 1).inputStream(), ByteArrayOutputStream(), setOf("cn")) }.exceptionOrNull() is IOException)
    check(runCatching { GeoTrim.copy((wanted + wanted).inputStream(), ByteArrayOutputStream(), setOf("cn")) }.exceptionOrNull() is IOException)
    check(runCatching {
        GeoTrim.copy((byteArrayOf(10) + varint(Int.MAX_VALUE)).inputStream(), ByteArrayOutputStream(), setOf("cn"))
    }.exceptionOrNull() is IOException)

    val work = Files.createTempDirectory("halo-geo-test").toFile()
    try {
        val files = GeoFiles(work)
        fun checkPair(ip: String, sites: String) {
            check(File(work, "GeoIP.dat").readText() == ip)
            check(File(work, "GeoSite.dat").readText() == sites)
        }
        File(work, "GeoIP.dat").writeText("old-ip")
        File(work, "GeoSite.dat").writeText("old-sites")
        val stage = files.staging()
        File(stage, "GeoIP.dat").writeText("new-ip")
        check(runCatching { files.install(stage) }.isFailure)
        checkPair("old-ip", "old-sites")
        File(stage, "GeoSite.dat").writeText("new-sites")
        files.install(stage)
        checkPair("new-ip", "new-sites")
        check(!files.recover())

        // A failure replacing the second file must roll back the already-renamed first one.
        val broken = files.staging()
        File(broken, "GeoIP.dat").writeText("broken-ip")
        File(broken, "GeoSite.dat").mkdir()
        check(runCatching { files.install(broken) }.isFailure)
        checkPair("new-ip", "new-sites")
        check(!files.recover())

        // Simulate process death after the first rename. Recovery must restore both old files.
        val journal = File(work, ".geo-previous").apply { mkdir() }
        File(journal, "GeoIP.dat").writeText("new-ip")
        File(journal, "GeoSite.dat").writeText("new-sites")
        File(work, "GeoIP.dat").writeText("partial-ip")
        check(files.recover())
        checkPair("new-ip", "new-sites")
        check(!files.recover())
    } finally {
        work.deleteRecursively()
    }

    for (name in GeoFiles.names) {
        val original = File(args.getOrNull(0) ?: "app/src/main/assets/geo", name)
        val out = ByteArrayOutputStream()
        val keep = if (name == "GeoIP.dat") setOf("cn", "ru", "telegram", "ru-blocked") else setOf(
            "ru-blocked", "ru-available-only-inside", "category-ru", "category-ads-all", "cn",
            "youtube", "instagram", "facebook", "twitter", "category-ai-!cn", "discord", "telegram", "spotify", "category-public-tracker",
            "netflix", "disney", "notion", "figma", "canva", "jetbrains", "docker", "intel", "nvidia", "autodesk", "soundcloud",
            "patreon", "medium", "tiktok",
        )
        val actual = original.inputStream().buffered().use { GeoTrim.copy(it, out, keep) }
        check(actual == keep) { "$name: found $actual" }
        check(GeoTrim.copy(out.toByteArray().inputStream(), ByteArrayOutputStream(), keep) == keep)
    }
    println("Geo database filtering, bounds, truncation, transaction recovery and bundled database checks passed")
}
