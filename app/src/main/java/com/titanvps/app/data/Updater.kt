package com.titanvps.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.titanvps.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-app updates from the update storage (Yandex Object Storage, the contract is in
 * [UpdateManifest]), straight over the phone's own network: the storage is reachable without the
 * VPN, and our app is left out of its own tunnel anyway. An APK is installed only once its size
 * and SHA-256 match the manifest; one that doesn't is deleted.
 *
 * [manifestUrl] null: this build has no update source (BuildConfig.UPDATES_URL empty), and the
 * update dialog says so. The Android side ([Device]) is apart, so the rest runs in unit tests.
 */
class Updater internal constructor(
    private val manifestUrl: HttpUrl?,
    private val installed: Int,
    private val abis: List<String>,
    private val dir: () -> File,
    private val device: Device,
    private val client: OkHttpClient = defaultClient,
    private val log: (String, Throwable) -> Unit = { _, _ -> },
) {

    constructor(context: Context) : this(
        manifestUrl = UpdateManifest.manifestUrl(BuildConfig.UPDATES_URL),
        installed = BuildConfig.VERSION_CODE,
        abis = Build.SUPPORTED_ABIS.toList(),
        dir = { File(context.applicationContext.getExternalFilesDir(null), "update") },
        device = AndroidDevice(context.applicationContext),
        log = { message, e -> Log.w("Titan", message, e) },
    )

    /** What only Android does: the "install unknown apps" permission and the installer. */
    interface Device {
        fun canInstall(): Boolean
        fun openInstallPermission()
        fun install(apk: File)
    }

    data class Release(
        val versionCode: Int,
        val versionName: String,
        val apkUrl: HttpUrl,
        /** 0: not given in the manifest. */
        val sizeBytes: Long,
        val sha256: String,
    )

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val release: Release) : State
        /** "Install unknown apps" isn't allowed yet; asked before downloading anything. */
        data class NeedPermission(val release: Release) : State
        data class Downloading(val progress: Float) : State
        data class Error(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** A check or a download is running: another tap (or the notification) meanwhile starts nothing. */
    private val busy = AtomicBoolean(false)

    fun reset() { _state.value = State.Idle }

    suspend fun check() {
        if (!busy.compareAndSet(false, true)) return
        try {
            val url = manifestUrl
            if (url == null) {
                _state.value = State.Error(UNAVAILABLE)
                return
            }
            _state.value = State.Checking
            _state.value = try {
                latest(url)?.let { State.Available(it) } ?: State.UpToDate
            } catch (e: CancellationException) {
                _state.value = State.Idle
                throw e
            } catch (e: Exception) {
                log("update check failed", e)
                State.Error(CHECK_FAILED)
            }
        } finally {
            busy.set(false)
        }
    }

    /** A release newer than the installed one, or null (also when the build has no update source). No UI state. */
    suspend fun findNewer(): Release? = manifestUrl?.let { latest(it) }

    suspend fun downloadAndInstall(release: Release) {
        if (!busy.compareAndSet(false, true)) return
        try {
            // Permission first, so nothing is downloaded in vain.
            if (!device.canInstall()) {
                runCatching { device.openInstallPermission() }
                _state.value = State.NeedPermission(release)
                return
            }
            _state.value = State.Downloading(0f)
            val apk = try {
                download(release) { _state.value = State.Downloading(it) }
            } catch (e: CancellationException) {
                _state.value = State.Idle
                throw e
            } catch (e: Exception) {
                log("update download failed: ${release.apkUrl}", e)
                _state.value = State.Error(if (e is IntegrityException) CORRUPT else DOWNLOAD_FAILED)
                return
            }
            _state.value = try {
                device.install(apk)
                State.Idle
            } catch (e: Exception) {
                log("update install failed", e)
                State.Error(INSTALL_FAILED)
            }
        } finally {
            busy.set(false)
        }
    }

    fun canInstall(): Boolean = device.canInstall()

    fun openInstallPermission() = device.openInstallPermission()

    /** The manifest's release if it is newer than the installed app; throws when it can't be read. */
    private suspend fun latest(url: HttpUrl): Release? = withContext(Dispatchers.IO) {
        val manifest = UpdateManifest.parse(fetchManifest(url)) ?: throw IOException("not an update manifest")
        if (!UpdateManifest.isNewer(manifest, installed)) return@withContext null
        val apk = UpdateManifest.pick(manifest, abis) ?: throw IOException("no APK for ${abis.firstOrNull()}")
        val apkUrl = UpdateManifest.resolve(url, apk.file) ?: throw IOException("bad APK path")
        Release(manifest.versionCode, manifest.versionName, apkUrl, apk.size, apk.sha256)
    }

    private fun fetchManifest(url: HttpUrl): ByteArray {
        val request = Request.Builder().url(url)
            .header("User-Agent", UserAgent.titan)
            .header("Accept", "application/json")
            // Rewritten in place by every release: never an older copy from a cache on the way.
            .header("Cache-Control", "no-cache")
            .build()
        client.newCall(request).execute().use { r ->
            if (r.code != 200) throw IOException("HTTP ${r.code}")
            val source = r.body.source()
            if (source.request(UpdateManifest.MAX_BYTES + 1L)) throw IOException("not an update manifest: too big")
            return source.readByteArray()
        }
    }

    /** The APK, checked against the manifest, in [dir]; on any failure nothing is left there. */
    private suspend fun download(r: Release, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val folder = dir().apply { mkdirs() }
        // Only this attempt's APK stays: older ones and broken attempts go.
        folder.listFiles()?.forEach { it.delete() }
        val target = File(folder, "titan-vps-${r.versionCode}.apk")
        val part = File(folder, "${target.name}.part")
        try {
            fetchApk(r, part, onProgress)
            if (!part.renameTo(target)) throw IOException("rename failed")
            target
        } catch (e: Throwable) {
            part.delete()
            target.delete()
            throw e
        }
    }

    private suspend fun fetchApk(r: Release, part: File, onProgress: (Float) -> Unit) {
        val request = Request.Builder().url(r.apkUrl).header("User-Agent", UserAgent.titan).build()
        client.newCall(request).execute().use { resp ->
            if (resp.code != 200) throw IOException("HTTP ${resp.code}")
            val declared = resp.body.contentLength()
            if (r.sizeBytes > 0 && declared >= 0 && declared != r.sizeBytes) {
                throw IntegrityException("$declared bytes, the manifest says ${r.sizeBytes}")
            }
            val limit = if (r.sizeBytes > 0) r.sizeBytes else UpdateManifest.MAX_APK_BYTES
            val total = if (r.sizeBytes > 0) r.sizeBytes else declared
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            var lastReport = 0L
            resp.body.byteStream().use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        if (done > limit) throw IntegrityException("more than $limit bytes")
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                        val now = System.currentTimeMillis()
                        if (total > 0 && now - lastReport > 250) {
                            lastReport = now
                            onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            if (r.sizeBytes > 0 && done != r.sizeBytes) throw IntegrityException("$done bytes, the manifest says ${r.sizeBytes}")
            val sha256 = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (sha256 != r.sha256) throw IntegrityException("SHA-256 $sha256, the manifest says ${r.sha256}")
        }
    }

    /** The download isn't the file the manifest describes. */
    private class IntegrityException(message: String) : IOException(message)

    companion object {
        const val UNAVAILABLE = "В этой сборке проверка обновлений недоступна"
        const val CHECK_FAILED = "Не удалось проверить обновление. Попробуйте позже"
        const val DOWNLOAD_FAILED = "Не удалось скачать обновление. Проверьте подключение и попробуйте ещё раз"
        const val CORRUPT = "Файл обновления скачался с ошибкой и удалён. Попробуйте ещё раз"
        const val INSTALL_FAILED = "Не удалось открыть установку обновления. Попробуйте ещё раз"

        /** Straight to the update storage: no redirect to anywhere else, no cache. */
        internal val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }
    }
}

private class AndroidDevice(private val context: Context) : Updater.Device {

    override fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    override fun openInstallPermission() {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    override fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
