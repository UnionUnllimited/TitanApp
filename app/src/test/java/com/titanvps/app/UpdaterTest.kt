package com.titanvps.app

import com.titanvps.app.LocalHttpServer.Response
import com.titanvps.app.data.Updater
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.Proxy
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random

/** The whole update flow against a local HTTP server: check, download, checks, install. */
class UpdaterTest {

    private class FakeDevice(var allowed: Boolean = true) : Updater.Device {
        val installed = mutableListOf<ByteArray>()
        var permissionOpened = 0
        override fun canInstall() = allowed
        override fun openInstallPermission() { permissionOpened++ }
        override fun install(apk: File) { installed += apk.readBytes() }
    }

    private val server = LocalHttpServer()
    private val dir: File = Files.createTempDirectory("titan-updates").toFile()
    private val device = FakeDevice()
    private val client = Updater.defaultClient.newBuilder().proxy(Proxy.NO_PROXY).build()

    /** A 300 KB "APK": several reads and progress reports. */
    private val apk = Random(7).nextBytes(300_000)
    private val manifestPath = "/bucket/android/latest.json"

    @After
    fun tearDown() {
        server.close()
        dir.deleteRecursively()
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun manifest(code: Int = 340, sha: String = sha256(apk), size: Long? = apk.size.toLong()): String {
        fun entry(abi: String) = JSONObject().put("file", "$code/titan-vps-$abi.apk").put("sha256", sha)
            .apply { if (size != null) put("size", size) }
        return JSONObject().put("versionCode", code).put("versionName", "0.1.$code")
            .put("apks", JSONObject().put("arm64", entry("arm64")).put("armv7", entry("armv7")).put("universal", entry("universal")))
            .toString()
    }

    /** The storage: [manifest] and, at any `/bucket/android/<n>/<file>`, [served]. */
    private fun serve(manifest: String, served: () -> Response = { Response(200, apk) }) {
        server.handler = { r ->
            when {
                r.path == manifestPath -> Response(200, manifest.toByteArray(), mapOf("Content-Type" to "application/json"))
                r.path.startsWith("/bucket/android/") -> served()
                else -> Response(404)
            }
        }
    }

    private fun updater(
        installed: Int = 300,
        abis: List<String> = listOf("arm64-v8a", "armeabi-v7a", "armeabi"),
        url: HttpUrl? = server.url(manifestPath).toHttpUrl(),
    ) = Updater(url, installed, abis, { dir }, device, client)

    private fun available(u: Updater): Updater.Release {
        runBlocking { u.check() }
        val state = u.state.value
        assertTrue("$state", state is Updater.State.Available)
        return (state as Updater.State.Available).release
    }

    private fun apkRequests() = server.requests.count { it.path.endsWith(".apk") }

    @Test
    fun aNewerVersionIsOfferedDownloadedCheckedAndInstalled() {
        serve(manifest())
        val u = updater()
        val release = available(u)
        assertEquals(340, release.versionCode)
        assertEquals("0.1.340", release.versionName)
        assertEquals(apk.size.toLong(), release.sizeBytes)
        assertEquals(server.url("/bucket/android/340/titan-vps-arm64.apk"), release.apkUrl.toString())
        // The manifest is asked past any cache.
        val asked = server.requests.single { it.path == manifestPath }
        assertEquals("no-cache", asked.headers["cache-control"])
        assertTrue(asked.headers.getValue("user-agent").startsWith("Titan(Android/"))

        runBlocking { u.downloadAndInstall(release) }
        assertEquals(Updater.State.Idle, u.state.value)
        assertEquals(1, device.installed.size)
        assertArrayEquals(apk, device.installed.single())
        // Only the installed APK is left, no part file.
        assertEquals(listOf("titan-vps-340.apk"), dir.list()!!.toList())
    }

    @Test
    fun theApkOfThePhonesCpu() {
        serve(manifest())
        assertTrue(available(updater(abis = listOf("armeabi-v7a", "armeabi"))).apkUrl.toString().endsWith("/android/340/titan-vps-armv7.apk"))
        assertTrue(available(updater(abis = listOf("x86_64"))).apkUrl.toString().endsWith("/android/340/titan-vps-universal.apk"))
    }

    @Test
    fun theSameOrAnOlderVersionIsNotOffered() {
        serve(manifest(code = 340))
        for (installed in listOf(340, 341)) {
            val u = updater(installed = installed)
            runBlocking { u.check() }
            assertEquals(Updater.State.UpToDate, u.state.value)
            assertNull(runBlocking { u.findNewer() })
        }
        assertEquals(340, runBlocking { updater(installed = 339).findNewer() }?.versionCode)
        assertEquals(0, apkRequests())
    }

    @Test
    fun aBuildWithoutAnUpdateSourceSaysSoAndAsksNothing() {
        val u = updater(url = null)
        runBlocking { u.check() }
        assertEquals(Updater.State.Error(Updater.UNAVAILABLE), u.state.value)
        assertNull(runBlocking { u.findNewer() })
        assertTrue(server.requests.isEmpty())
    }

    @Test
    fun aChecksumMismatchDeletesTheFileAndInstallsNothing() {
        serve(manifest(sha = sha256(apk.copyOf().also { it[0] = (it[0] + 1).toByte() })))
        val u = updater()
        runBlocking { u.downloadAndInstall(available(u)) }
        assertEquals(Updater.State.Error(Updater.CORRUPT), u.state.value)
        assertTrue(device.installed.isEmpty())
        assertTrue(dir.list()!!.isEmpty())
        assertEquals(1, apkRequests())
    }

    @Test
    fun aSizeMismatchDeletesTheFileAndInstallsNothing() {
        // The storage says another length than the manifest: refused before the body.
        serve(manifest(size = apk.size + 1L))
        var u = updater()
        runBlocking { u.downloadAndInstall(available(u)) }
        assertEquals(Updater.State.Error(Updater.CORRUPT), u.state.value)
        // No length given and more bytes than the manifest's size: stopped there.
        serve(manifest(size = apk.size - 1L)) { Response(200, apk, length = false) }
        u = updater()
        runBlocking { u.downloadAndInstall(available(u)) }
        assertEquals(Updater.State.Error(Updater.CORRUPT), u.state.value)
        // Fewer bytes than the manifest's size.
        serve(manifest(size = apk.size + 1L)) { Response(200, apk, length = false) }
        u = updater()
        runBlocking { u.downloadAndInstall(available(u)) }
        assertEquals(Updater.State.Error(Updater.CORRUPT), u.state.value)
        assertTrue(device.installed.isEmpty())
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test
    fun withoutASizeTheChecksumStillDecides() {
        serve(manifest(size = null)) { Response(200, apk, length = false) }
        var u = updater()
        val release = available(u)
        assertEquals(0L, release.sizeBytes)
        runBlocking { u.downloadAndInstall(release) }
        assertArrayEquals(apk, device.installed.single())

        serve(manifest(size = null, sha = sha256(byteArrayOf(1, 2, 3))))
        u = updater()
        runBlocking { u.downloadAndInstall(available(u)) }
        assertEquals(Updater.State.Error(Updater.CORRUPT), u.state.value)
        assertEquals(1, device.installed.size)
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test
    fun aFailedDownloadInstallsNothingAndLeavesNoFile() {
        serve(manifest()) { Response(404) }
        val u = updater()
        runBlocking { u.downloadAndInstall(available(u)) }
        assertEquals(Updater.State.Error(Updater.DOWNLOAD_FAILED), u.state.value)
        assertTrue(device.installed.isEmpty())
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test
    fun anOlderDownloadIsClearedAway() {
        File(dir, "titan-vps-339.apk").writeText("old")
        File(dir, "titan-vps-340.apk.part").writeText("broken")
        serve(manifest())
        val u = updater()
        runBlocking { u.downloadAndInstall(available(u)) }
        assertEquals(listOf("titan-vps-340.apk"), dir.list()!!.toList())
    }

    @Test
    fun withoutTheInstallPermissionNothingIsDownloaded() {
        serve(manifest())
        device.allowed = false
        val u = updater()
        val release = available(u)
        runBlocking { u.downloadAndInstall(release) }
        assertEquals(Updater.State.NeedPermission(release), u.state.value)
        assertEquals(1, device.permissionOpened)
        assertEquals(0, apkRequests())
        // Allowed in the settings, «Продолжить»: now it goes.
        device.allowed = true
        runBlocking { u.downloadAndInstall(release) }
        assertArrayEquals(apk, device.installed.single())
    }

    @Test
    fun anUnreadableManifestIsAnError() {
        val answers = listOf(
            Response(404),
            Response(500),
            Response(200, "<html>not here</html>".toByteArray()),
            Response(200, manifest().replace("\"0.1.340\"", "340").toByteArray()),
            Response(200, ByteArray(70_000) { ' '.code.toByte() }),
            // Never followed: the manifest only comes from the storage itself.
            Response(302, headers = mapOf("Location" to server.url("/elsewhere/latest.json"))),
        )
        for (answer in answers) {
            server.handler = { r -> if (r.path == manifestPath) answer else Response(200, manifest().toByteArray()) }
            val u = updater()
            runBlocking { u.check() }
            assertEquals("HTTP ${answer.code}", Updater.State.Error(Updater.CHECK_FAILED), u.state.value)
            assertThrows(Exception::class.java) { runBlocking { u.findNewer() } }
        }
        assertTrue(server.requests.none { it.path.startsWith("/elsewhere") })
    }

    @Test
    fun anApkPathOutsideTheManifestsFolderIsRefused() {
        serve(manifest().replace("340/titan-vps-arm64.apk", "../titan-vps-arm64.apk"))
        val u = updater()
        runBlocking { u.check() }
        assertEquals(Updater.State.Error(Updater.CHECK_FAILED), u.state.value)
    }
}
