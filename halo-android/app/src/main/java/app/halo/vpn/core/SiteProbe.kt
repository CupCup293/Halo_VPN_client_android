package app.halo.vpn.core

import java.net.HttpURLConnection
import java.util.concurrent.TimeUnit

/** Measure a page request up to its response headers, not a download. */
internal fun probeSite(
    nanoTime: () -> Long = System::nanoTime,
    open: () -> HttpURLConnection,
): Int? {
    val startedAt = nanoTime()
    return try {
        val connection = open()
        try {
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.instanceFollowRedirects = true
            connection.requestMethod = "GET"
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) HaloVPN")
            if (connection.responseCode in 200..299) {
                TimeUnit.NANOSECONDS.toMillis(nanoTime() - startedAt).toInt()
            } else {
                null
            }
        } finally {
            connection.disconnect()
        }
    } catch (_: Exception) {
        null
    }
}
