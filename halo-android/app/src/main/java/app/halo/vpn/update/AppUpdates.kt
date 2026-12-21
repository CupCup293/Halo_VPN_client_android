package app.halo.vpn.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.halo.vpn.MainActivity
import app.halo.vpn.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

object AppUpdates {
    data class Ui(
        val automatic: Boolean = true,
        val checking: Boolean = false,
        val version: String? = null,
        val status: String = "",
    )

    private const val PERIOD = "halo.app-update.periodic"
    private const val AUTO_NOW = "halo.app-update.on-open"
    private const val MANUAL = "halo.app-update.manual"
    private const val CHANNEL = "halo.app-update"
    private const val NOTIFICATION_ID = 7852
    private const val APK = "halo-update.apk"
    private val lock = Mutex()
    private val mutableUi = MutableStateFlow(Ui())
    val ui = mutableUi.asStateFlow()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("halo_app_update", Context.MODE_PRIVATE)
    private fun dir(ctx: Context) = File(ctx.filesDir, "apk-updates")
    private fun apk(ctx: Context) = File(dir(ctx), APK)

    @Suppress("DEPRECATION")
    private fun installed(ctx: Context): PackageInfo =
        ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)

    private fun saved(ctx: Context): ReleaseApk? {
        val p = prefs(ctx)
        val version = p.getString("ready_version", null) ?: return null
        val code = p.getLong("ready_code", 0)
        val digest = p.getString("ready_digest", "").orEmpty()
        val size = p.getLong("ready_bytes", 0)
        if (!versionPattern.matches(version) || !checksumPattern.matches(digest) ||
            size !in 1..maxApkBytes || code <= installed(ctx).longVersionCode ||
            !apk(ctx).isFile || apk(ctx).length() != size
        ) return null
        return ReleaseApk(version, code, 0, APK, size, digest)
    }

    private fun publishUi(ctx: Context, status: String = "", busy: Boolean = false) {
        mutableUi.value = Ui(prefs(ctx).getBoolean("automatic", true), busy, saved(ctx)?.version, status)
    }

    private fun autoConstraints() = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.UNMETERED)
        .setRequiresBatteryNotLow(true)
        .setRequiresStorageNotLow(true).build()

    fun schedule(ctx: Context) {
        val wm = WorkManager.getInstance(ctx)
        if (!prefs(ctx).getBoolean("automatic", true)) {
            wm.cancelUniqueWork(PERIOD)
            wm.cancelUniqueWork(AUTO_NOW)
            return
        }
        val work = PeriodicWorkRequestBuilder<AppUpdateWorker>(CHECK_HOURS, TimeUnit.HOURS)
            .setConstraints(autoConstraints()).build()
        wm.enqueueUniquePeriodicWork(PERIOD, ExistingPeriodicWorkPolicy.UPDATE, work)
    }

    fun onOpen(ctx: Context) {
        removeInstalledPackage(ctx)
        if (!ui.value.checking) publishUi(ctx, ui.value.status)
        if (!prefs(ctx).getBoolean("automatic", true) || !due(ctx)) return
        val work = OneTimeWorkRequestBuilder<AppUpdateWorker>().setConstraints(autoConstraints()).build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(AUTO_NOW, ExistingWorkPolicy.KEEP, work)
    }

    /** The system has already replaced the app; the saved installer is no longer needed. */
    private fun removeInstalledPackage(ctx: Context) {
        val p = prefs(ctx)
        val ready = p.getLong("ready_code", 0)
        if (ready <= 0 || ready > installed(ctx).longVersionCode) return
        if (!lock.tryLock()) return
        try {
            // Check again under the same lock used to publish a downloaded file.
            if (p.getLong("ready_code", 0) != ready) return
            val file = apk(ctx)
            if (!file.exists() || file.delete()) {
                ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
                p.edit().remove("ready_version").remove("ready_code")
                    .remove("ready_digest").remove("ready_bytes").apply()
            }
        } finally {
            lock.unlock()
        }
    }

    fun openReleasePage(ctx: Context) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$repository/releases/latest")))
        } catch (_: Exception) {
            publishUi(ctx, "На устройстве нет приложения для открытия GitHub.")
        }
    }

    fun setAutomatic(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("automatic", enabled).apply()
        schedule(ctx)
        publishUi(ctx, ui.value.status, ui.value.checking)
        if (enabled) onOpen(ctx)
    }

    fun checkNow(ctx: Context) {
        publishUi(ctx, "Ожидаю подключение к интернету…", busy = true)
        val work = OneTimeWorkRequestBuilder<AppUpdateWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf("manual" to true)).build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(MANUAL, ExistingWorkPolicy.KEEP, work)
    }

    private fun due(ctx: Context): Boolean =
        checkDue(System.currentTimeMillis(), prefs(ctx).getLong("checked_at", 0))

    // Only claim an offer while the mobile activity is in the foreground.
    fun claimOffer(ctx: Context): Boolean {
        val p = prefs(ctx)
        if (!p.getBoolean("automatic", true)) return false
        val ready = saved(ctx) ?: return false
        if (!offerReady(ui.value.automatic, ready.code, p.getLong("offered_code", 0))) return false
        p.edit().putLong("offered_code", ready.code).apply()
        ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        return true
    }

    internal suspend fun refresh(ctx: Context, manual: Boolean, attempts: Int): Boolean = lock.withLock {
        val pref = prefs(ctx)
        if (!manual && (!pref.getBoolean("automatic", true) || !due(ctx))) return@withLock true
        publishUi(ctx, "Проверяю новый релиз…", busy = true)
        try {
            withContext(Dispatchers.IO) {
                val current = installed(ctx)
                val version = download(URI("$repository/releases/latest/download/halo-android-update.json"), missingIsNull = true) { input, _ ->
                    val bytes = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (bytes.size() + count > 32768) throw UpdateFailure("Файл версии слишком большой.")
                        bytes.write(buffer, 0, count)
                    }
                    val text = bytes.toString("UTF-8")
                    try { readReleaseFeed(text, ctx.packageName == "app.halo.vpn.tv") }
                    catch (_: Exception) { throw UpdateFailure("Не удалось прочитать данные о релизе.") }
                }
                val status = when {
                    version == null -> "Список обновлений пока недоступен. Попробуйте позже."
                    version.code <= current.longVersionCode -> "Установлена актуальная версия."
                    version.minSdk > Build.VERSION.SDK_INT -> "Новая версия требует Android API ${version.minSdk}."
                    else -> {
                        val existing = saved(ctx)
                        if (existing == null || existing.code != version.code || existing.sha256 != version.sha256) {
                            publishUi(ctx, "Скачиваю Halo VPN ${version.version}…", busy = true)
                            stage(ctx, current, version)
                            if (manual) pref.edit().putLong("offered_code", version.code).apply()
                            else if (pref.getBoolean("automatic", true)) notifyReady(ctx, version)
                        }
                        "Версия ${version.version} готова к установке."
                    }
                }
                pref.edit().putLong("checked_at", System.currentTimeMillis()).apply()
                publishUi(ctx, status)
            }
            true
        } catch (e: CancellationException) {
            publishUi(ctx)
            throw e
        } catch (e: UpdateFailure) {
            publishUi(ctx, e.message.orEmpty())
            true
        } catch (_: Exception) {
            publishUi(ctx, "Обновление не скачалось. Текущая версия не затронута.")
            manual || attempts >= 2
        }
    }

    private suspend fun stage(ctx: Context, current: PackageInfo, next: ReleaseApk) {
        val directory = dir(ctx)
        if (!directory.exists() && !directory.mkdirs()) throw UpdateFailure("Не удалось подготовить место для файла.")
        if (directory.usableSpace in 1 until (next.bytes + 16 * 1024 * 1024)) {
            throw UpdateFailure("Недостаточно места для обновления.")
        }
        val temp = File(directory, "halo-update.pending.apk")
        try {
            val hex = download(next.url) { source, len ->
                if (len >= 0 && len != next.bytes) throw UpdateFailure("Размер APK не совпадает с релизом.")
                val sha = MessageDigest.getInstance("SHA-256")
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var size = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = source.read(buffer)
                        if (count < 0) break
                        size += count
                        if (size > next.bytes) throw UpdateFailure("Размер APK превышает заявленный.")
                        sha.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                    if (size != next.bytes) throw IOException("Download was incomplete")
                    output.fd.sync()
                }
                sha.digest().hex()
            }
            if (hex != next.sha256) throw UpdateFailure("Контрольная сумма APK не совпала. Файл отклонён.")
            verifyArchive(ctx, temp, current, next)
            currentCoroutineContext().ensureActive()
            if (!temp.renameTo(apk(ctx))) throw UpdateFailure("Не удалось сохранить проверенный APK.")
            val saved = prefs(ctx).edit().putString("ready_version", next.version).putLong("ready_code", next.code)
                .putString("ready_digest", next.sha256).putLong("ready_bytes", next.bytes).commit()
            if (!saved) throw UpdateFailure("Не удалось сохранить данные об обновлении.")
        } finally {
            temp.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyArchive(ctx: Context, file: File, current: PackageInfo, expected: ReleaseApk) {
        val candidate = ctx.packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: throw UpdateFailure("Android не распознал скачанный APK.")
        val actualVersion = if (ctx.packageName.endsWith(".tv")) "${expected.version}-tv" else expected.version
        if (candidate.packageName != ctx.packageName || candidate.longVersionCode != expected.code ||
            candidate.versionName != actualVersion || expected.code <= current.longVersionCode
        ) throw UpdateFailure("APK не соответствует установленному приложению или версии.")
        if ((candidate.applicationInfo?.minSdkVersion ?: Int.MAX_VALUE) > Build.VERSION.SDK_INT) {
            throw UpdateFailure("Этот APK требует более новой версии Android.")
        }
        val currentSigners = current.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        val newSigners = candidate.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        if (newSigners.isEmpty() || currentSigners != newSigners) {
            throw UpdateFailure("Подпись APK отличается. Автообновление остановлено; инструкция есть на странице релиза.")
        }
    }

    suspend fun install(ctx: Context) {
        try {
            val file = withContext(Dispatchers.IO) {
                lock.withLock {
                    val ready = saved(ctx) ?: throw UpdateFailure("Сначала скачайте обновление.")
                    val file = apk(ctx)
                    val sha = MessageDigest.getInstance("SHA-256")
                    file.inputStream().use { input ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            sha.update(buffer, 0, count)
                        }
                    }
                    if (sha.digest().hex() != ready.sha256) {
                        file.delete()
                        prefs(ctx).edit().remove("ready_version").remove("checked_at").apply()
                        throw UpdateFailure("APK повреждён. Скачайте его снова.")
                    }
                    verifyArchive(ctx, file, installed(ctx), ready)
                    file
                }
            }
            if (!ctx.packageManager.canRequestPackageInstalls()) {
                publishUi(ctx, "Разрешите установку для Halo VPN, затем снова нажмите «Установить».")
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
                return
            }
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: CancellationException) {
            throw e
        } catch (e: UpdateFailure) {
            publishUi(ctx, e.message.orEmpty())
        } catch (_: Exception) {
            publishUi(ctx, "Не удалось открыть установщик Android. APK доступен на странице релиза.")
        }
    }

    private fun notifyReady(ctx: Context, version: ReleaseApk) {
        val manager = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Обновления Halo VPN", NotificationManager.IMPORTANCE_DEFAULT))
        val intent = Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_UPDATE, true)
        val pending = PendingIntent.getActivity(ctx, NOTIFICATION_ID, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching {
            manager.notify(NOTIFICATION_ID, NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("Halo VPN ${version.version} готов к установке")
                .setContentText("Откройте Halo VPN, чтобы подтвердить обновление в Android.")
                .setContentIntent(pending).setAutoCancel(true).build())
        }
    }

    private class UpdateFailure(text: String) : IOException(text)
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private suspend fun <T> download(
        first: URI, missingIsNull: Boolean = false, receive: suspend (InputStream, Long) -> T,
    ): T? {
        var next = first
        repeat(5) {
            currentCoroutineContext().ensureActive()
            if (!trustedDownloadHost(next)) throw UpdateFailure("Адрес загрузки APK не подтверждён.")
            val conn = next.toURL().openConnection() as HttpsURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 12_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Accept-Encoding", "identity")
            conn.setRequestProperty("User-Agent", "Halo-VPN-Android")
            try {
                when (val code = conn.responseCode) {
                    200 -> return conn.inputStream.buffered().use { receive(it, conn.contentLengthLong) }
                    301, 302, 303, 307, 308 -> next = next.resolve(conn.getHeaderField("Location") ?: throw IOException("Missing redirect location"))
                    404 -> if (missingIsNull) return null else throw UpdateFailure("APK ещё недоступен в релизе.")
                    403, 429 -> throw UpdateFailure("GitHub временно ограничил загрузку. Попробуйте позже.")
                    else -> throw IOException("HTTP $code")
                }
            } finally {
                conn.disconnect()
            }
        }
        throw UpdateFailure("Слишком много перенаправлений от GitHub.")
    }
}

class AppUpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result =
        if (AppUpdates.refresh(applicationContext, inputData.getBoolean("manual", false), runAttemptCount)) Result.success()
        else Result.retry()
}
