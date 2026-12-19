package app.halo.vpn.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

class SiteProbeTest {
    @Test
    fun measuresSuccessfulPageWithoutReadingBody() {
        for (code in listOf(200, 204, 206)) {
            val connection = FakeConnection { code }
            val ticks = listOf(0L, 42_000_000L).iterator()
            val elapsed = probeSite(ticks::next) { connection }
            assertEquals(42L, elapsed?.toLong() ?: -1L)
            assertEquals("GET", connection.requestMethod)
            assertTrue(connection.instanceFollowRedirects)
            assertTrue(connection.closed)
        }
    }

    @Test
    fun rejectsUnresolvedRedirectsAndHttpErrors() {
        for (code in listOf(302, 403, 404, 429, 451, 500, 503)) {
            val connection = FakeConnection { code }
            assertNull("HTTP $code", probeSite { connection })
            assertTrue("HTTP $code", connection.closed)
        }
    }

    @Test
    fun disconnectsAfterResponseTimeout() {
        val connection = FakeConnection { throw SocketTimeoutException() }
        assertNull(probeSite { connection })
        assertTrue(connection.closed)
    }

    private class FakeConnection(private val status: () -> Int) : HttpURLConnection(URL("https://example.test/")) {
        var closed = false
            private set

        override fun getResponseCode(): Int = status()
        override fun getInputStream(): java.io.InputStream = throw AssertionError("Probe must not read the response body")
        override fun connect() = Unit
        override fun usingProxy(): Boolean = false
        override fun disconnect() { closed = true }
    }
}
