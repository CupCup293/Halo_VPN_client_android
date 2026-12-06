package app.halo.vpn.core

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Фоновые обновления: подписки (раз в N часов) и списки блокировок (раз в 3 дня, только по Wi-Fi и не на низком заряде). */
object Updates {
    private const val SUBS = "subs"
    private const val GEO = "geo"
    private const val GEO_NOW = "geo-now"

    /**
     * [changed] — пользователь поменял интервал: пересоздаём расписание. Иначе (запуск приложения) оставляем как есть:
     * раньше UPDATE с отсрочкой на N часов при каждом запуске сдвигал обновление — и оно могло не наступить никогда.
     */
    fun schedule(ctx: Context, changed: Boolean = false) {
        val store = Store(ctx)
        val wm = WorkManager.getInstance(ctx)
        val hours = store.subUpdateHours
        if (hours > 0) {
            val req = PeriodicWorkRequestBuilder<SubWorker>(hours.toLong(), TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(hours.toLong(), TimeUnit.HOURS)
                .build()
            wm.enqueueUniquePeriodicWork(SUBS, if (changed) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP, req)
        } else {
            wm.cancelUniqueWork(SUBS)
        }
        if (store.geoAutoUpdate) {
            val req = PeriodicWorkRequestBuilder<GeoWorker>(3, TimeUnit.DAYS)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build(),
                )
                .build()
            wm.enqueueUniquePeriodicWork(GEO, ExistingPeriodicWorkPolicy.KEEP, req)
        } else {
            wm.cancelUniqueWork(GEO)
        }
    }

    /** «Обновить сейчас» из настроек — без ограничения по Wi-Fi. */
    fun updateGeoNow(ctx: Context) {
        val request = OneTimeWorkRequestBuilder<GeoWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(GEO_NOW, ExistingWorkPolicy.KEEP, request)
    }
}

class SubWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val store = Store(applicationContext)
        val snapshot = store.subscriptions
        val active = store.activeSubs.map { it.id }.toSet()
        var activeChanged = false
        var failed = 0
        var retryable = 0
        for (sub in snapshot) {
            if (isStopped) return@withContext Result.failure()
            try {
                val meta = Subscriptions.fetch(applicationContext, sub)
                store.updateMeta(sub.id, meta)
                if (sub.id in active) activeChanged = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
                if (e !is Subscriptions.BadSubscription) retryable++
                // These exceptions can include a private subscription URL. Do not copy it to logs.
                HaloLog.w("подписка", "фоновое обновление одной подписки не удалось")
            }
        }
        HaloLog.i("подписка", "фоновое обновление: ошибок $failed из ${snapshot.size}")
        if (activeChanged && Engine.coreRunning) Engine.reapply(applicationContext)
        if (retryable > 0 && runAttemptCount < 2) Result.retry() else Result.success()
    }
}

class GeoWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            GeoUpdater.update(applicationContext)
            HaloLog.i("гео", "списки блокировок обновлены из сети")
            if (!isStopped && Engine.coreRunning) {
                Engine.reapply(applicationContext)?.let { HaloLog.w("гео", "ядро не перечитало списки; повторит при следующем запуске") }
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            HaloLog.w("гео", "списки блокировок не обновились; предыдущие файлы сохранены")
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}

/**
 * Loads the checksummed pair from one upstream release, without a GitHub API token.
 * The old pair and its timestamp remain intact if either download fails.
 */
object GeoUpdater {
    private const val RELEASES = "https://github.com/runetfreedom/russia-v2ray-rules-dat/releases/"
    private val hosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
    private val downloadLock = Any()
    private val filesLock = Any()
    private var lastCommitNanos: Long? = null

    fun <T> whileFilesStable(block: () -> T): T = synchronized(filesLock, block)

    // Те же категории, что в tools/trim-geo.cjs. cn — ядро проверяет по ней, что база целая.
    private val KEEP = mapOf(
        "GeoIP.dat" to ("geoip.dat" to setOf("ru-blocked", "telegram", "ru", "cn")),
        "GeoSite.dat" to (
            "geosite.dat" to setOf(
                "ru-blocked", "ru-available-only-inside", "category-ru", "category-ads-all", "cn",
                "youtube", "instagram", "facebook", "twitter", "category-ai-!cn", "discord", "telegram", "spotify", "category-public-tracker",
                "netflix", "disney", "notion", "figma", "canva", "jetbrains", "docker", "intel", "nvidia", "autodesk", "soundcloud",
                "patreon", "medium", "tiktok",
            )
            ),
    )
    fun update(ctx: Context) = synchronized(downloadLock) {
        if (lastCommitNanos?.let { System.nanoTime() - it < TimeUnit.SECONDS.toNanos(30) } == true) return@synchronized
        val files = GeoFiles(Engine.home(ctx))
        val staged = files.staging()
        try {
            val tag = fetch(URL(RELEASES + "latest")) { _, responseUrl ->
                val prefix = URL(RELEASES).path + "tag/"
                val name = responseUrl.path.removePrefix(prefix)
                if (responseUrl.host != "github.com" || !responseUrl.path.startsWith(prefix) ||
                    !name.matches(Regex("[0-9A-Za-z._-]{1,80}")) || name in listOf(".", "..")) {
                    throw IOException("Не удалось определить версию геобаз")
                }
                name
            }
            for ((localName, source) in KEEP) {
                val (remoteName, required) = source
                val url = URL("${RELEASES}download/$tag/$remoteName")
                val expected = fetch(URL(url.toString() + ".sha256sum")) { connection, _ ->
                    val checksum = connection.inputStream.use { input ->
                        val bytes = ByteArrayOutputStream()
                        repeat(257) {
                            val b = input.read()
                            if (b >= 0) bytes.write(b)
                        }
                        bytes.toString("US-ASCII")
                    }
                    val match = Regex("^([0-9a-fA-F]{64})[ \t]+[*]?" + Regex.escape(remoteName) + "[\r\n]*$")
                        .matchEntire(checksum)
                    match?.groupValues?.get(1)?.lowercase() ?: throw IOException("Геобаза без контрольной суммы")
                }
                val file = File(staged, localName)
                fetch(url) { connection, _ ->
                    val hash = MessageDigest.getInstance("SHA-256")
                    val found = DigestInputStream(BufferedInputStream(connection.inputStream, 64 * 1024), hash).use { input ->
                        FileOutputStream(file).use { output ->
                            val buffered = output.buffered(64 * 1024)
                            GeoTrim.copy(input, buffered, required).also {
                                buffered.flush()
                                output.fd.sync()
                            }
                        }
                    }
                    val actual = hash.digest().joinToString("") { "%02x".format(it) }
                    if (actual != expected) throw IOException("Контрольная сумма $localName не совпадает")
                    if (!found.containsAll(required)) throw IOException("В $localName отсутствуют необходимые категории")
                }
            }
            synchronized(filesLock) {
                files.install(staged)
                Store(ctx).geoUpdatedAt = System.currentTimeMillis()
                lastCommitNanos = System.nanoTime()
            }
        } finally {
            staged.deleteRecursively()
        }
    }

    /** Invoked under Engine.apply's lock; never take that lock while holding filesLock. */
    fun ensureInstalled(ctx: Context, store: Store, home: File) = synchronized(filesLock) {
        val files = GeoFiles(home)
        files.recover()
        val version = ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode.toInt()
        if (!files.usable() || (store.geoVersion != version && store.geoUpdatedAt == 0L)) {
            val staged = files.staging()
            try {
                for (name in GeoFiles.names) {
                    ctx.assets.open("geo/$name").use { replaceData(File(staged, name), it) }
                }
                files.install(staged)
                store.geoUpdatedAt = 0L
            } finally {
                staged.deleteRecursively()
            }
        }
        store.geoVersion = version
    }

    /** Keep the existing app route first, then the running core's rules on connection failure. */
    private fun <T> fetch(start: URL, use: (HttpURLConnection, URL) -> T): T {
        try {
            return follow(start, Proxy.NO_PROXY, use)
        } catch (e: TemporaryGeoDownloadFailure) {
            // HTTP errors, including rate limits, retain the previous list and let WorkManager back off.
            throw e
        } catch (e: IOException) {
            if (!Engine.coreRunning || e !is java.net.SocketException && e !is java.net.SocketTimeoutException &&
                e !is java.net.UnknownHostException) throw e
            return follow(start, Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", Engine.mixedPort)), use)
        }
    }

    private fun <T> follow(start: URL, proxy: Proxy, use: (HttpURLConnection, URL) -> T): T {
        var url = start
        repeat(5) {
            if (url.protocol != "https" || url.host !in hosts || url.userInfo != null || url.port !in listOf(-1, 443)) {
                throw IOException("Недоверенный адрес геобазы")
            }
            val connection = url.openConnection(proxy) as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                connection.setRequestProperty("Accept-Encoding", "identity")
                val status = connection.responseCode
                when (status) {
                    HttpURLConnection.HTTP_OK -> return use(connection, url)
                    301, 302, 303, 307, 308 -> {
                        val target = connection.getHeaderField("Location") ?: throw IOException("Нет адреса перенаправления")
                        url = URL(url, target)
                    }
                    else -> throw TemporaryGeoDownloadFailure(status)
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Слишком много перенаправлений геобаз")
    }

    private class TemporaryGeoDownloadFailure(status: Int) : IOException("Сервер геобаз ответил HTTP $status")
}
