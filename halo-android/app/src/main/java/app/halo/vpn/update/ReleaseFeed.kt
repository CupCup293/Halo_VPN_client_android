package app.halo.vpn.update

import org.json.JSONObject
import java.net.URI

internal const val repository = "https://github.com/CupCup293/Halo_VPN_client_android"
// Universal APKs carry three page-aligned native cores; the first preview is about 192 MiB.
internal const val maxApkBytes = 300L * 1024 * 1024
internal val versionPattern = Regex("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}")
internal val checksumPattern = Regex("[a-f0-9]{64}")

internal data class ReleaseApk(
    val version: String,
    val code: Long,
    val minSdk: Int,
    val name: String,
    val bytes: Long,
    val sha256: String,
) {
    val url: URI get() = URI("$repository/releases/download/tv-v$version/$name")
}

internal fun readReleaseFeed(text: String, television: Boolean): ReleaseApk {
    val feed = JSONObject(text)
    require(feed.getInt("schema") == 1)
    val version = feed.getString("version").also { require(versionPattern.matches(it)) }
    val item = feed.getJSONObject(if (television) "tv" else "android")
    val expectedName = "Halo-VPN-${if (television) "TV" else "Android"}-$version.apk"
    require(item.getString("name") == expectedName)
    val code = item.getLong("versionCode").also { require(it in 1..2_100_000_000L) }
    val minSdk = item.getInt("minSdk").also { require(it in 21..100) }
    val bytes = item.getLong("bytes").also { require(it in 1..maxApkBytes) }
    val sha256 = item.getString("sha256").also { require(checksumPattern.matches(it)) }
    return ReleaseApk(version, code, minSdk, expectedName, bytes, sha256)
}

internal fun trustedDownloadHost(url: URI): Boolean =
    url.scheme == "https" && url.rawUserInfo == null && (url.port == -1 || url.port == 443) &&
        url.host in setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
