package app.halo.vpn.update

import org.junit.Assert.*
import org.junit.Test
import java.net.URI

class ReleaseFeedTest {
    private val digest = "a".repeat(64)
    private fun feed() = """
        {"schema":1,"version":"1.1.0",
         "android":{"versionCode":11,"minSdk":29,"name":"Halo-VPN-Android-1.1.0.apk","bytes":123,"sha256":"$digest"},
         "tv":{"versionCode":2,"minSdk":29,"name":"Halo-VPN-TV-1.1.0.apk","bytes":567,"sha256":"$digest"}}
    """.trimIndent()

    @Test fun picksPhoneOrTvUsingCanonicalVersionedUrls() {
        val phone = readReleaseFeed(feed(), false)
        val television = readReleaseFeed(feed(), true)
        assertEquals(11L, phone.code)
        assertEquals(2L, television.code)
        assertEquals(29, television.minSdk)
        assertEquals(123L, phone.bytes)
        assertEquals("$repository/releases/download/tv-v1.1.0/Halo-VPN-Android-1.1.0.apk", phone.url.toString())
        assertEquals("$repository/releases/download/tv-v1.1.0/Halo-VPN-TV-1.1.0.apk", television.url.toString())
    }

    @Test fun rejectsBadSchemaSizeDigestNameAndTraversal() {
        val value = feed()
        listOf(
            value.replace("\"schema\":1", "\"schema\":0"),
            value.replace("\"bytes\":123", "\"bytes\":${maxApkBytes + 1}"),
            value.replace("\"bytes\":123", "\"bytes\":0"),
            value.replace(digest, "a".repeat(63)),
            value.replace("Halo-VPN-Android-1.1.0.apk", "Halo-VPN-TV-1.1.0.apk"),
            value.replace("Halo-VPN-Android-1.1.0.apk", "../Halo-VPN-Android-1.1.0.apk"),
            value.replace("\"version\":\"1.1.0\"", "\"version\":\"../1.1.0\""),
            value.replace("\"versionCode\":11", "\"versionCode\":0"),
        ).forEach { assertTrue(runCatching { readReleaseFeed(it, false) }.isFailure) }
    }

    @Test fun acceptsBothPublishedUniversalApkSizesWithoutUnboundedDownloads() {
        val universal = feed().replace("\"bytes\":123", "\"bytes\":200887978")
            .replace("\"bytes\":567", "\"bytes\":200887998")
        assertEquals(200887978L, readReleaseFeed(universal, false).bytes)
        assertEquals(200887998L, readReleaseFeed(universal, true).bytes)
        assertTrue(runCatching {
            readReleaseFeed(universal.replace("200887978", (maxApkBytes + 1).toString()), false)
        }.isFailure)
    }

    @Test fun redirectsMustStayOnExactHttpsReleaseHosts() {
        listOf("https://github.com/x", "https://release-assets.githubusercontent.com/a", "https://objects.githubusercontent.com/b")
            .forEach { assertTrue(trustedDownloadHost(URI(it))) }
        listOf("http://github.com/x", "https://github.com.evil.example/a", "https://evil.example/a",
            "https://x@github.com/x", "https://github.com:8443/x", "file:///tmp/evil.apk", "https://127.0.0.1/a")
            .forEach { assertFalse(trustedDownloadHost(URI(it))) }
    }
}
