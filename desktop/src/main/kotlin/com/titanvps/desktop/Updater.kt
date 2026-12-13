package com.titanvps.desktop

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.math.BigInteger
import java.net.Proxy
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.TimeUnit

/**
 * App updates from Yandex Object Storage: CI puts each release's installer (titan-vps-setup.exe,
 * our Inno Setup installer, run silently) in windows/<build>/ of a bucket anyone may read, then
 * windows/latest.json naming it, last. The installer runs only once its size and SHA-256 are the
 * manifest's. Asked directly, VPN on or off: the storage opens without it.
 *
 * The bucket's address comes from the build (CI's TITAN_UPDATES_URL, which Gradle writes into
 * [SOURCE_RESOURCE] in the app's jar); a build without one, a local one, has no updates.
 */
object Updater {
    /** What windows/latest.json offers: the installer at [url], [size] bytes (0: not given) with [sha256]. */
    data class Release(val build: Int, val version: String, val url: HttpUrl, val sha256: String, val size: Long)

    /** Not a manifest: not JSON, a field missing or of another type, a file outside its folder. */
    class BadManifest(message: String) : IllegalStateException(message)

    /** The download isn't the file the manifest names (its size or SHA-256): deleted, never run. */
    class Mismatch(message: String) : IllegalStateException(message)

    /** The update source's address, written by build.gradle.kts; empty when the build has none. */
    const val SOURCE_RESOURCE = "/com/titanvps/desktop/updates-url.txt"
    /** The manifest, under the source. */
    const val MANIFEST = "windows/latest.json"
    /** A manifest is some 150 bytes: one this big isn't one. */
    const val MAX_MANIFEST = 64 * 1024
    private const val MAX_URL = 2048
    /** The manifest's "file": its build's folder and the installer's name, nothing else. */
    private val FILE = Regex("[0-9]{1,9}/[A-Za-z0-9._-]{1,64}")
    private val SHA256 = Regex("[0-9a-f]{64}")
    private val VERSION = Regex("[0-9A-Za-z][0-9A-Za-z.+_-]{0,31}")

    /** "1.0.<build>" from jpackage; 0 when run from the IDE. */
    val currentBuild: Int
        get() = System.getProperty("jpackage.app-version")?.substringAfterLast('.')?.toIntOrNull() ?: 0

    /** This build's update source (https://storage.yandexcloud.net/<bucket>); null: none, no updates. */
    val source: HttpUrl? by lazy {
        sourceOf(runCatching { Updater::class.java.getResource(SOURCE_RESOURCE)?.readText() }.getOrNull())
    }

    /** This build's windows/latest.json; null: no update source. */
    val manifest: HttpUrl? get() = source?.let(::manifestUrl)

    private val http by lazy {
        OkHttpClient.Builder()
            // Directly, never through our own system proxy: the storage doesn't need the VPN.
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            // A redirect never leaves https (OkHttp would follow one to http otherwise).
            .followSslRedirects(false)
            .build()
    }

    /**
     * [raw] (what the build wrote) as the update source: https, no user info, query or fragment,
     * nothing two parsers could read differently (a «\», anything but printable ASCII); a trailing
     * «/» dropped. Null when empty or anything else: such a build has no updates.
     */
    internal fun sourceOf(raw: String?): HttpUrl? {
        val text = raw?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() && it.length <= MAX_URL } ?: return null
        if (text.any { it !in '!'..'~' || it == '\\' || it == '#' || it == '?' }) return null
        val url = text.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        return url
    }

    /** [MANIFEST] under [source]. */
    fun manifestUrl(source: HttpUrl): HttpUrl = source.newBuilder().addPathSegments(MANIFEST).build()

    /**
     * The manifest's [file] ("95/titan-vps-setup.exe") as an address: in the folder of [manifest],
     * on its host, never anywhere else; null for anything but «<build>/<name>» (an address, a
     * path from the root, «..», a «\», a name longer than 64).
     */
    internal fun fileUrl(manifest: HttpUrl, file: String): HttpUrl? {
        if (!FILE.matches(file)) return null
        if (file.substringAfter('/') in setOf(".", "..")) return null
        val url = manifest.resolve(file) ?: return null
        val folder = manifest.encodedPath.substringBeforeLast('/') + "/"
        if (url.scheme != manifest.scheme || url.host != manifest.host || url.port != manifest.port) return null
        return url.takeIf { it.encodedPath == folder + file && it.query == null && it.fragment == null }
    }

    /**
     * windows/latest.json, read at [manifest]: {"build": 95, "version": "1.0.95", "file":
     * "95/titan-vps-setup.exe", "sha256": "<64 lowercase hex>", "size": 125484974}. Every field
     * but size (0 or none: not checked) is required, of its own type; others are left for later
     * versions. [BadManifest] for anything else.
     */
    internal fun parseManifest(text: String, manifest: HttpUrl): Release {
        val o = runCatching { JSONObject(text.removePrefix("\uFEFF")) }.getOrElse { throw BadManifest("not JSON") }
        val build = o.whole("build")?.takeIf { it in 1..999_999_999 }?.toInt() ?: throw BadManifest("build")
        val version = (o.opt("version") as? String)?.takeIf(VERSION::matches) ?: throw BadManifest("version")
        val file = o.opt("file") as? String ?: throw BadManifest("file")
        val url = fileUrl(manifest, file) ?: throw BadManifest("file")
        val sha256 = (o.opt("sha256") as? String)?.takeIf(SHA256::matches) ?: throw BadManifest("sha256")
        val size = if (!o.has("size")) 0L else o.whole("size")?.takeIf { it >= 0 } ?: throw BadManifest("size")
        return Release(build, version, url, sha256, size)
    }

    /** A whole JSON number (not "95", 95.0 or true), null otherwise. */
    private fun JSONObject.whole(key: String): Long? = when (val v = opt(key)) {
        is Int -> v.toLong()
        is Long -> v
        is BigInteger -> v.takeIf { it.bitLength() < 64 }?.toLong()
        else -> null
    }

    /**
     * The release the manifest at [manifest] offers if its build is newer than [current], else
     * null. Throws when it can't be read (an IOException: no connection) or isn't one (an HTTP
     * status, [BadManifest]): never taken for «У вас последняя версия».
     */
    fun findNewer(manifest: HttpUrl, current: Int = currentBuild): Release? {
        val request = Request.Builder().url(manifest)
            .header("User-Agent", Config.TITAN_UA)
            // The manifest CI wrote last, not a copy kept on the way.
            .header("Cache-Control", "no-cache")
            .build()
        val text = http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            val body = r.body.source()
            if (body.request(MAX_MANIFEST + 1L)) throw BadManifest("larger than $MAX_MANIFEST bytes")
            body.readUtf8()
        }
        return parseManifest(text, manifest).takeIf { it.build > current }
    }

    /** Where the installer is saved (emptied first: one update at a time). */
    private val updateDir: File get() = File(System.getProperty("java.io.tmpdir"), "TitanVPS-update")

    /**
     * [release]'s installer into [dir], [onProgress] with the share done. Returned only once it is
     * the file the manifest names ([verify]); anything else, a download cut short or failed
     * included, is deleted and throws: [Mismatch], [DiskError], an IOException (the network).
     */
    fun download(release: Release, dir: File = updateDir, onProgress: (Float) -> Unit): File {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "titan-vps-setup-${release.build}.exe")
        try {
            val client = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()
            client.newCall(Request.Builder().url(release.url).header("User-Agent", Config.TITAN_UA).build()).execute().use { r ->
                if (!r.isSuccessful) error("HTTP ${r.code}")
                val expected = release.size.takeIf { it > 0 }
                val length = r.body.contentLength()
                // Another file than the manifest's: not downloaded at all.
                if (expected != null && length >= 0 && length != expected) throw Mismatch("$length bytes, not $expected")
                r.body.byteStream().use { input ->
                    save(input, { file.outputStream() }, expected ?: length, expected ?: Long.MAX_VALUE, onProgress)
                }
            }
            verify(file, release)
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
        return file
    }

    /** [file] is [release]'s installer: its size (when the manifest gives one) and SHA-256; else deleted, [Mismatch]. */
    internal fun verify(file: File, release: Release) {
        val problem = when {
            release.size > 0 && file.length() != release.size -> "${file.length()} bytes, not ${release.size}"
            sha256(file) != release.sha256 -> "SHA-256 differs"
            else -> return
        }
        file.delete()
        throw Mismatch(problem)
    }

    /** SHA-256 of [file], 64 lowercase hex digits (as the manifest has it). */
    internal fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return HexFormat.of().formatHex(digest.digest())
    }

    /**
     * The disk failed (full, the file locked or not created), not the network: said so (free some
     * space), not taken for a failed download.
     */
    class DiskError(cause: java.io.IOException) : IllegalStateException("disk: ${cause.message}", cause)

    private inline fun <T> disk(block: () -> T): T =
        try { block() } catch (e: java.io.IOException) { throw DiskError(e) }

    /**
     * [input] (the network) into the file [open] gives: a failed read stays an IOException, a
     * failed file a [DiskError]; more than [limit] bytes, a [Mismatch] before they are written.
     * [onProgress] with the share of [total] done (none when unknown). The bytes saved.
     */
    internal fun save(
        input: java.io.InputStream, open: () -> java.io.OutputStream, total: Long, limit: Long = Long.MAX_VALUE,
        onProgress: (Float) -> Unit,
    ): Long {
        val out = disk(open)
        try {
            val buf = ByteArray(64 * 1024)
            var done = 0L
            while (true) {
                val n = input.read(buf) // the network: IOException
                if (n < 0) break
                if (n > limit - done) throw Mismatch("more than $limit bytes")
                disk { out.write(buf, 0, n) } // the disk (no space): DiskError
                done += n
                if (total > 0) onProgress(done.toFloat() / total)
            }
            disk { out.close() } // what is still buffered goes to the disk here
            return done
        } finally {
            runCatching { out.close() }
        }
    }

    /**
     * Installs [setup] silently after this app exits; the installer starts the new
     * version. The caller must quit right after (the running app's files are locked).
     *
     * A PowerShell script does it with no console window (Java starts it with
     * CREATE_NO_WINDOW), showing its own "Обновляем Titan VPS…" window instead until the
     * new version is up.
     */
    fun installAndRestart(setup: File, logoResource: String) {
        // Where the installer puts the app (DefaultDirName in titan.iss); else this exe.
        val installed = File(System.getenv("LOCALAPPDATA") ?: "", "Programs\\Titan VPS\\Titan VPS.exe")
        val exe = installed.takeIf { it.isFile }?.absolutePath
            ?: ProcessHandle.current().info().command().orElse(null)
        // Our logo for the window (the app's resources are gone once it quits).
        val logo = File(setup.parentFile, "titan-logo.png")
        runCatching { Updater::class.java.getResourceAsStream("/$logoResource")?.use { input -> logo.outputStream().use { input.copyTo(it) } } }
        val script = File(setup.parentFile, "update.ps1")
        script.writeText(
            "\uFEFF" + // UTF-8 with BOM: Windows PowerShell reads Cyrillic paths right
                updateScript(ProcessHandle.current().pid(), AppPaths.coreDir.absolutePath, exe, logo.absolutePath, setup.absolutePath),
            Charsets.UTF_8,
        )
        ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-File", script.absolutePath)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
    }

    /** How long the script waits for the app to quit, then for the installer, before it gives up. */
    const val WAIT_MINUTES = 15

    /**
     * The update script: waits for the app (process [pid]) to quit, stops our cores in
     * [coreDir], runs [setup] silently, then makes sure [exe] (the installed app) is running.
     */
    internal fun updateScript(pid: Long, coreDir: String, exe: String?, logo: String, setup: String): String {
        fun q(path: String) = psQuoted(path)
        return """
                ${'$'}ErrorActionPreference = 'SilentlyContinue'
                Add-Type -AssemblyName System.Windows.Forms, System.Drawing
                # Sharp at any display scale (else Windows stretches the window and blurs it), and
                # Windows 11's rounded corners.
                Add-Type @'
                using System;
                using System.Runtime.InteropServices;
                public static class TitanWin {
                    [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
                    [DllImport("dwmapi.dll")] public static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int value, int size);
                }
                '@
                [TitanWin]::SetProcessDPIAware() | Out-Null
                [System.Windows.Forms.Application]::EnableVisualStyles()
                ${'$'}g = [System.Drawing.Graphics]::FromHwnd([IntPtr]::Zero); ${'$'}k = ${'$'}g.DpiX / 96; ${'$'}g.Dispose()
                function S([double]${'$'}v) { [int][Math]::Round(${'$'}v * ${'$'}k) }
                ${'$'}bg = [System.Drawing.Color]::FromArgb(14, 19, 29)
                # Our own window: no system frame, the app's colours.
                ${'$'}form = New-Object System.Windows.Forms.Form
                ${'$'}form.Text = 'Titan VPS'
                ${'$'}form.FormBorderStyle = 'None'
                ${'$'}form.StartPosition = 'CenterScreen'
                ${'$'}form.TopMost = ${'$'}true
                ${'$'}form.ShowInTaskbar = ${'$'}true
                ${'$'}form.BackColor = ${'$'}bg
                ${'$'}form.ClientSize = New-Object System.Drawing.Size((S 440), (S 148))
                ${'$'}form.Add_Load({ ${'$'}round = 2; [TitanWin]::DwmSetWindowAttribute(${'$'}form.Handle, 33, [ref]${'$'}round, 4) | Out-Null })
                ${'$'}edge = New-Object System.Drawing.Pen([System.Drawing.Color]::FromArgb(40, 48, 64))
                ${'$'}form.Add_Paint({ ${'$'}_.Graphics.DrawRectangle(${'$'}edge, 0, 0, ${'$'}form.ClientSize.Width - 1, ${'$'}form.ClientSize.Height - 1) })
                # Titan's icon in the taskbar; the logo scaled smoothly to its exact size.
                ${'$'}src = [System.Drawing.Image]::FromFile(${q(logo)})
                ${'$'}appIcon = ${if (exe != null) "[System.Drawing.Icon]::ExtractAssociatedIcon(${q(exe)})" else "${'$'}null"}
                if (-not ${'$'}appIcon -and ${'$'}src) { ${'$'}appIcon = [System.Drawing.Icon]::FromHandle((New-Object System.Drawing.Bitmap(${'$'}src, 64, 64)).GetHicon()) }
                if (${'$'}appIcon) { ${'$'}form.Icon = ${'$'}appIcon }
                ${'$'}size = S 64
                ${'$'}logo = New-Object System.Drawing.Bitmap(${'$'}size, ${'$'}size)
                ${'$'}lg = [System.Drawing.Graphics]::FromImage(${'$'}logo)
                ${'$'}lg.InterpolationMode = 'HighQualityBicubic'
                ${'$'}lg.SmoothingMode = 'HighQuality'
                ${'$'}lg.PixelOffsetMode = 'HighQuality'
                if (${'$'}src) { ${'$'}lg.DrawImage(${'$'}src, 0, 0, ${'$'}size, ${'$'}size) }
                ${'$'}lg.Dispose()
                ${'$'}pic = New-Object System.Windows.Forms.PictureBox
                ${'$'}pic.Image = ${'$'}logo
                ${'$'}pic.BackColor = ${'$'}bg
                ${'$'}pic.Location = New-Object System.Drawing.Point((S 28), (S 30))
                ${'$'}pic.Size = New-Object System.Drawing.Size(${'$'}size, ${'$'}size)
                ${'$'}title = New-Object System.Windows.Forms.Label
                ${'$'}title.Text = 'Обновляем Titan VPS'
                ${'$'}title.Font = New-Object System.Drawing.Font('Segoe UI Semibold', 15)
                ${'$'}title.ForeColor = [System.Drawing.Color]::White
                ${'$'}title.BackColor = ${'$'}bg
                ${'$'}title.Location = New-Object System.Drawing.Point((S 108), (S 32))
                ${'$'}title.Size = New-Object System.Drawing.Size((S 310), (S 34))
                ${'$'}sub = New-Object System.Windows.Forms.Label
                ${'$'}sub.Text = 'Подождите, приложение откроется само'
                ${'$'}sub.Font = New-Object System.Drawing.Font('Segoe UI', 10)
                ${'$'}sub.ForeColor = [System.Drawing.Color]::FromArgb(139, 149, 170)
                ${'$'}sub.BackColor = ${'$'}bg
                ${'$'}sub.Location = New-Object System.Drawing.Point((S 109), (S 68))
                ${'$'}sub.Size = New-Object System.Drawing.Size((S 310), (S 24))
                # Progress: a strip in the logo's colours running along a dark track.
                ${'$'}track = New-Object System.Windows.Forms.Panel
                ${'$'}track.BackColor = [System.Drawing.Color]::FromArgb(31, 38, 51)
                ${'$'}track.Location = New-Object System.Drawing.Point((S 28), (S 118))
                ${'$'}track.Size = New-Object System.Drawing.Size((S 384), (S 6))
                ${'$'}script:pos = 0.0
                ${'$'}track.Add_Paint({
                    ${'$'}w = ${'$'}track.ClientSize.Width; ${'$'}h = ${'$'}track.ClientSize.Height
                    ${'$'}seg = [int](${'$'}w * 0.35)
                    ${'$'}r = New-Object System.Drawing.Rectangle([int]((${'$'}script:pos - 0.35) * ${'$'}w), 0, ${'$'}seg, ${'$'}h)
                    ${'$'}brush = New-Object System.Drawing.Drawing2D.LinearGradientBrush(${'$'}r, [System.Drawing.Color]::FromArgb(34, 211, 238), [System.Drawing.Color]::FromArgb(168, 85, 247), [single]0)
                    ${'$'}_.Graphics.FillRectangle(${'$'}brush, ${'$'}r)
                    ${'$'}brush.Dispose()
                })
                ${'$'}timer = New-Object System.Windows.Forms.Timer
                ${'$'}timer.Interval = 15
                ${'$'}timer.Add_Tick({ ${'$'}script:pos = (${'$'}script:pos + 0.012) % 1.35; ${'$'}track.Invalidate() })
                ${'$'}form.Controls.AddRange(@(${'$'}pic, ${'$'}title, ${'$'}sub, ${'$'}track))
                ${'$'}form.Show()
                ${'$'}timer.Start()
                function Pump([double]${'$'}sec) {
                    ${'$'}end = (Get-Date).AddSeconds(${'$'}sec)
                    do { [System.Windows.Forms.Application]::DoEvents(); Start-Sleep -Milliseconds 15 } while ((Get-Date) -lt ${'$'}end)
                }
                # Never waits for good: past this the window goes and the app is left as it is.
                ${'$'}deadline = (Get-Date).AddMinutes($WAIT_MINUTES)
                # Wait for the app to quit, then make sure none of our xray.exe keep files
                # locked: a locked file makes the installer hang.
                while ((Get-Process -Id $pid -ErrorAction SilentlyContinue) -and (Get-Date) -lt ${'$'}deadline) { Pump 0.5 }
                if (Get-Process -Id $pid -ErrorAction SilentlyContinue) { ${'$'}form.Close(); exit }
                Get-Process xray, sing-box | Where-Object { ${'$'}_.Path -like ${q("$coreDir*")} } | Stop-Process -Force
                Pump 1
                # Null when Windows wouldn't start it (an antivirus took it): nothing was installed,
                # the old version opens again below.
                ${'$'}setup = Start-Process -FilePath ${q(setup)} -ArgumentList '/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART', '/CLOSEAPPLICATIONS' -PassThru
                while (${'$'}setup -and -not ${'$'}setup.HasExited -and (Get-Date) -lt ${'$'}deadline) { Pump 0.5 }
                # Still installing (hung, or a message hidden under this window): the app isn't
                # started over files being replaced.
                if (${'$'}setup -and -not ${'$'}setup.HasExited) { ${'$'}form.Close(); exit }
                Pump 3
                """.trimIndent() + "\n" +
                // The installer should start the new version itself, but doesn't always.
                (if (exe != null) "if (-not (Get-Process 'Titan VPS')) { Start-Process -FilePath ${q(exe)} }\n" else "") +
                """
                # The window stays until the new version starts: its own start-up window (the
                # splash) shows the progress from there, not under this one.
                ${'$'}until = (Get-Date).AddSeconds(45)
                while ((Get-Date) -lt ${'$'}until) {
                    if (Get-Process 'Titan VPS') { Pump 0.7; break }
                    Pump 0.3
                }
                ${'$'}form.Close()
                """.trimIndent() + "\n"
    }
}
