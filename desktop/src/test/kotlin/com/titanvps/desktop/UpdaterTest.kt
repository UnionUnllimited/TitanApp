package com.titanvps.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * «Обновление приложения»: the build's update source (Yandex Object Storage, https only), its
 * windows/latest.json and the file it names, which build is offered, the download checked against
 * the manifest (from a local server on 127.0.0.1), a disk error told from a network one, the
 * update script's waits, and the one-time reconnect after an update saved in state.json.
 */
class UpdaterTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // ------------------------------------------------------------ the update source

    @Test
    fun noSourceMeansNoUpdates() {
        // A local build: Gradle wrote an empty resource, or there is none at all.
        for (raw in listOf(null, "", "   ", "\n", "/")) assertNull(raw.toString(), Updater.sourceOf(raw))
    }

    @Test
    fun onlyAnHttpsAddressIsASource() {
        for (raw in listOf(
            "http://storage.yandexcloud.net/example-bucket",
            "ftp://storage.yandexcloud.net/example-bucket",
            "storage.yandexcloud.net/example-bucket",
            "https://",
            "https://user:secret@storage.yandexcloud.net/example-bucket",
            "https://storage.yandexcloud.net/example-bucket?list-type=2",
            "https://storage.yandexcloud.net/example-bucket#x",
            "https://storage.yandexcloud.net\\@example.com/example-bucket",
            "https://storage.yandexcloud.net/example bucket",
            "https://хранилище.example/example-bucket",
        )) assertNull(raw, Updater.sourceOf(raw))
    }

    @Test
    fun theManifestIsUnderTheSource() {
        val expected = "https://storage.yandexcloud.net/example-bucket/windows/latest.json"
        // As the build writes it (a line of text), with a slash at the end or without.
        for (raw in listOf("https://storage.yandexcloud.net/example-bucket", "https://storage.yandexcloud.net/example-bucket/\n")) {
            val source = Updater.sourceOf(raw)
            assertNotNull(raw, source)
            assertEquals(expected, Updater.manifestUrl(source!!).toString())
        }
    }

    @Test
    fun theBuildsSourceIsTheOneItWasBuiltWith() {
        // Gradle writes TITAN_UPDATES_URL (CI's bucket; empty here) into the jar's resource.
        assertNotNull(javaClass.getResource(Updater.SOURCE_RESOURCE))
        assertEquals(Updater.sourceOf(System.getenv("TITAN_UPDATES_URL")), Updater.source)
        assertEquals(Updater.source?.let(Updater::manifestUrl), Updater.manifest)
    }

    // ------------------------------------------------------------ the manifest

    private val manifestUrl = "https://storage.yandexcloud.net/example-bucket/windows/latest.json".toHttpUrl()
    private val sha = "0123456789abcdef".repeat(4)

    private fun manifest(
        build: Any? = 95, version: Any? = "1.0.95", file: Any? = "95/titan-vps-setup.exe", sha256: Any? = sha, size: Any? = 125484974,
    ) = JSONObject().apply {
        // A null leaves the field out.
        build?.let { put("build", it) }
        version?.let { put("version", it) }
        file?.let { put("file", it) }
        sha256?.let { put("sha256", it) }
        size?.let { put("size", it) }
    }.toString()

    private fun parse(text: String, at: HttpUrl = manifestUrl) = Updater.parseManifest(text, at)

    private fun assertBad(text: String) {
        try {
            parse(text)
            fail("taken: $text")
        } catch (e: Updater.BadManifest) {
            // as it should
        }
    }

    @Test
    fun aManifestAsCiWritesIt() {
        val r = parse("""{"build":95,"version":"1.0.95","file":"95/titan-vps-setup.exe","sha256":"$sha","size":125484974}""")
        assertEquals(95, r.build)
        assertEquals("1.0.95", r.version)
        assertEquals("https://storage.yandexcloud.net/example-bucket/windows/95/titan-vps-setup.exe", r.url.toString())
        assertEquals(sha, r.sha256)
        assertEquals(125484974L, r.size)
    }

    @Test
    fun whatAManifestMayAlsoHave() {
        // Fields a later CI may add are left alone; spaces, a BOM; no size or 0: not checked.
        val more = JSONObject(manifest()).put("channel", "release").put("notes", JSONObject().put("ru", "…")).toString()
        assertEquals(95, parse(more).build)
        assertEquals(95, parse("\uFEFF { \"build\" : 95, \"version\" : \"1.0.95\", \"file\" : \"95/titan-vps-setup.exe\", \"sha256\" : \"$sha\" }\n").build)
        assertEquals(0L, parse(manifest(size = null)).size)
        assertEquals(0L, parse(manifest(size = 0)).size)
        // Large builds and files.
        assertEquals(999_999_999, parse(manifest(build = 999_999_999, file = "999999999/titan-vps-setup.exe")).build)
        assertEquals(5_000_000_000L, parse(manifest(size = 5_000_000_000L)).size)
    }

    @Test
    fun notJsonIsNoManifest() {
        for (text in listOf("", " ", "not json", "{", "[]", "[${manifest()}]", "null", "95", "\"95\"", "<html>NoSuchKey</html>")) assertBad(text)
        assertBad(manifest().dropLast(5))
    }

    @Test
    fun aFieldOfAnotherTypeIsNoManifest() {
        for (build in listOf("95", 95.5, true, JSONObject.NULL, -1, 0, 1_000_000_000, 99_999_999_999L)) assertBad(manifest(build = build))
        // Written as the text has it (a Double 95.0 would be written «95»).
        for (text in listOf("95.0", "9.5e1", "095", "\"95\"", "[95]", "{}")) {
            val raw = manifest().replace("\"build\":95", "\"build\":$text")
            assertTrue(raw, "\"build\":$text" in raw)
            assertBad(raw)
        }
        for (version in listOf(1.095, 95, true, JSONObject.NULL, "", " ", "1.0.95 beta", "<b>1.0.95</b>", "1".repeat(33))) assertBad(manifest(version = version))
        for (file in listOf(95, true, JSONObject.NULL, JSONObject().put("name", "titan-vps-setup.exe"))) assertBad(manifest(file = file))
        for (sha256 in listOf(sha.uppercase(), sha.dropLast(1), sha + "0", sha.replaceFirst('0', 'g'), " $sha", 42, JSONObject.NULL)) assertBad(manifest(sha256 = sha256))
        for (size in listOf("125484974", -1, 1.5, true, JSONObject.NULL)) assertBad(manifest(size = size))
    }

    @Test
    fun aMissingFieldIsNoManifest() {
        assertBad(manifest(build = null))
        assertBad(manifest(version = null))
        assertBad(manifest(file = null))
        assertBad(manifest(sha256 = null))
        assertBad("{}")
    }

    /** Anything but «<build>/<name>» in the manifest's folder. */
    private val badFiles = listOf(
        "https://example.com/95/titan-vps-setup.exe", "http://example.com/titan-vps-setup.exe", "//example.com/95/titan-vps-setup.exe",
        "/95/titan-vps-setup.exe", "/example-bucket/windows/95/titan-vps-setup.exe",
        "../95/titan-vps-setup.exe", "95/..", "95/.", "95/../latest.json", "../../other-bucket/x.exe", "95/%2e%2e", "%2e%2e/x.exe",
        "95\\titan-vps-setup.exe", "95/titan-vps\\setup.exe", "..\\..\\x.exe",
        "95/" + "a".repeat(65), "1234567890/titan-vps-setup.exe",
        "", "95", "95/", "titan-vps-setup.exe", "95/sub/titan-vps-setup.exe", "95/titan vps.exe", "95/titan-vps-setup.exe?x=1",
        "95/titan-vps-setup.exe#x", "95/titan-vps-setup.exe\n", " 95/titan-vps-setup.exe", "٩٥/titan-vps-setup.exe", "95/тест.exe",
        "javascript:alert(1)", "file:///C:/Windows/notepad.exe",
    )

    @Test
    fun theFileIsOnlyAFileInTheManifestsFolder() {
        for (file in badFiles) {
            assertNull(file, Updater.fileUrl(manifestUrl, file))
            assertBad(manifest(file = file))
        }
    }

    @Test
    fun theFileResolvesAgainstTheManifest() {
        fun url(file: String, at: String = manifestUrl.toString()) = Updater.fileUrl(at.toHttpUrl(), file)?.toString()
        assertEquals("https://storage.yandexcloud.net/example-bucket/windows/95/titan-vps-setup.exe", url("95/titan-vps-setup.exe"))
        assertEquals("https://storage.yandexcloud.net/example-bucket/windows/1/a", url("1/a"))
        val longest = "123456789/" + "a".repeat(60) + ".exe"
        assertEquals("https://storage.yandexcloud.net/example-bucket/windows/$longest", url(longest))
        // A name of dots that isn't «.» or «..» is only a name.
        assertEquals("https://storage.yandexcloud.net/example-bucket/windows/95/...exe", url("95/...exe"))
        // Its port and folder, whatever they are (here a test server's).
        assertEquals("http://127.0.0.1:8080/b/windows/95/titan-vps-setup.exe", url("95/titan-vps-setup.exe", "http://127.0.0.1:8080/b/windows/latest.json"))
    }

    // ------------------------------------------------------------ from a server (127.0.0.1)

    /** A plain HTTP server on 127.0.0.1 (a port of its own): [route]s and what was asked. */
    private class TestServer : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        private val routes = ConcurrentHashMap<String, (HttpExchange) -> Unit>()
        val asked = CopyOnWriteArrayList<Pair<String, Map<String, String>>>()

        init {
            server.createContext("/") { ex ->
                asked += ex.requestURI.path to ex.requestHeaders.mapValues { it.value.joinToString(",") }.mapKeys { it.key.lowercase() }
                try {
                    routes[ex.requestURI.path]?.invoke(ex) ?: ex.sendResponseHeaders(404, -1)
                } catch (_: IOException) {
                    // a body cut short on purpose
                } finally {
                    ex.close()
                }
            }
            server.start()
        }

        fun url(path: String) = "http://127.0.0.1:${server.address.port}$path".toHttpUrl()

        fun route(path: String, handle: (HttpExchange) -> Unit) {
            routes[path] = handle
        }

        /** [body] at [path]: with its length, or chunked (no length) when [chunked]. */
        fun serve(path: String, body: ByteArray, chunked: Boolean = false, type: String = "application/octet-stream") = route(path) { ex ->
            ex.responseHeaders.add("Content-Type", type)
            ex.sendResponseHeaders(200, if (chunked) 0 else body.size.toLong())
            ex.responseBody.write(body)
        }

        override fun close() = server.stop(0)
    }

    private val setup = ByteArray(300_000) { (it * 31 % 253).toByte() }
    private val setupSha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(setup))

    private fun manifestFor(build: Int, sha256: String = setupSha, size: Long = setup.size.toLong()) =
        manifest(build = build, version = "1.0.$build", file = "$build/titan-vps-setup.exe", sha256 = sha256, size = size)

    /** A bucket on [TestServer] with build 95 in it; [block] gets its manifest's address. */
    private fun bucket(manifest: String = manifestFor(95), chunked: Boolean = false, block: (TestServer, HttpUrl) -> Unit) =
        TestServer().use { s ->
            s.serve("/example-bucket/windows/latest.json", manifest.toByteArray(), type = "application/json")
            s.serve("/example-bucket/windows/95/titan-vps-setup.exe", setup, chunked)
            block(s, s.url("/example-bucket/windows/latest.json"))
        }

    @Test
    fun onlyANewerBuildIsOffered() = bucket { s, at ->
        val offered = Updater.findNewer(at, current = 94)
        assertNotNull(offered)
        assertEquals(95, offered!!.build)
        assertEquals("1.0.95", offered.version)
        assertEquals(s.url("/example-bucket/windows/95/titan-vps-setup.exe"), offered.url)
        // The same build or a newer one (a test build): nothing.
        assertNull(Updater.findNewer(at, current = 95))
        assertNull(Updater.findNewer(at, current = 96))
        // Every time the manifest itself, not a copy kept on the way; our User-Agent.
        assertEquals(3, s.asked.size)
        for ((path, headers) in s.asked) {
            assertEquals("/example-bucket/windows/latest.json", path)
            assertEquals("no-cache", headers["cache-control"])
            assertEquals(Config.TITAN_UA, headers["user-agent"])
        }
    }

    @Test
    fun aManifestThatCantBeReadIsNotTakenForNoUpdate() {
        TestServer().use { s ->
            // No manifest (404), the storage's error page, a page that isn't one, one too big.
            s.route("/forbidden/windows/latest.json") { it.sendResponseHeaders(403, -1) }
            s.serve("/html/windows/latest.json", "<html>Access Denied</html>".toByteArray(), type = "text/html")
            s.serve("/big/windows/latest.json", (" ".repeat(Updater.MAX_MANIFEST) + manifestFor(95)).toByteArray())
            for (bucket in listOf("missing", "forbidden", "html", "big")) {
                val e = runCatching { Updater.findNewer(s.url("/$bucket/windows/latest.json"), current = 1) }.exceptionOrNull()
                assertNotNull(bucket, e)
                assertTrue("$bucket: $e", e is IllegalStateException)
            }
        }
        // Nothing listening there: the network's error.
        val closed = TestServer().run { close(); url("/b/windows/latest.json") }
        assertTrue(runCatching { Updater.findNewer(closed, current = 1) }.exceptionOrNull() is IOException)
    }

    @Test
    fun theInstallerIsDownloadedWhole() = bucket { _, at ->
        val dir = tmp.newFolder("update")
        File(dir, "titan-vps-setup-90.exe").writeText("an older one") // gone with this update
        val progress = mutableListOf<Float>()
        val file = Updater.download(Updater.findNewer(at, current = 94)!!, dir) { progress += it }
        assertEquals(File(dir, "titan-vps-setup-95.exe"), file)
        assertTrue(setup.contentEquals(file.readBytes()))
        assertEquals(listOf(file), dir.listFiles()!!.toList())
        assertEquals(1f, progress.last(), 0f)
    }

    @Test
    fun aDownloadWithoutItsLengthIsCheckedToo() = bucket(chunked = true) { _, at ->
        val dir = tmp.newFolder("update")
        val progress = mutableListOf<Float>()
        val file = Updater.download(Updater.findNewer(at, current = 94)!!, dir) { progress += it }
        assertTrue(setup.contentEquals(file.readBytes()))
        // The manifest's size gives the progress then.
        assertEquals(1f, progress.last(), 0f)
    }

    /** [release]'s download into a fresh folder fails with [T]: then nothing is left there to install. */
    private inline fun <reified T : Throwable> assertNothingInstalled(release: Updater.Release) {
        val dir = tmp.newFolder()
        val e = runCatching { Updater.download(release, dir) {} }.exceptionOrNull()
        assertTrue(e.toString(), e is T)
        // No installer, no update script: nothing runs.
        assertEquals(emptyList<File>(), dir.listFiles()!!.toList())
    }

    @Test
    fun anotherSha256IsNeverInstalled() = bucket(manifestFor(95, sha256 = "f".repeat(64))) { _, at ->
        assertNothingInstalled<Updater.Mismatch>(Updater.findNewer(at, current = 1)!!)
    }

    @Test
    fun anotherSizeIsNeverInstalled() {
        // The server says another length: not downloaded at all.
        bucket(manifestFor(95, size = setup.size + 1L)) { _, at -> assertNothingInstalled<Updater.Mismatch>(Updater.findNewer(at, current = 1)!!) }
        bucket(manifestFor(95, size = setup.size - 1L)) { _, at -> assertNothingInstalled<Updater.Mismatch>(Updater.findNewer(at, current = 1)!!) }
        // Without a length: stopped as soon as it is longer, or found shorter at the end.
        bucket(manifestFor(95, size = setup.size - 1000L), chunked = true) { _, at -> assertNothingInstalled<Updater.Mismatch>(Updater.findNewer(at, current = 1)!!) }
        bucket(manifestFor(95, size = setup.size + 1000L), chunked = true) { _, at -> assertNothingInstalled<Updater.Mismatch>(Updater.findNewer(at, current = 1)!!) }
    }

    @Test
    fun noSizeInTheManifestStillNeedsItsSha256() {
        bucket(manifest(file = "95/titan-vps-setup.exe", sha256 = setupSha, size = null)) { _, at ->
            val file = Updater.download(Updater.findNewer(at, current = 1)!!, tmp.newFolder()) {}
            assertTrue(setup.contentEquals(file.readBytes()))
        }
        bucket(manifest(file = "95/titan-vps-setup.exe", sha256 = "e".repeat(64), size = 0)) { _, at ->
            assertNothingInstalled<Updater.Mismatch>(Updater.findNewer(at, current = 1)!!)
        }
    }

    @Test
    fun aFailedDownloadLeavesNothing() = TestServer().use { s ->
        // Cut short by the network: its IOException, the part saved is gone.
        s.route("/b/windows/95/titan-vps-setup.exe") { ex ->
            ex.sendResponseHeaders(200, setup.size.toLong())
            ex.responseBody.write(setup, 0, setup.size / 2)
            ex.responseBody.flush()
            throw IOException("cut")
        }
        s.route("/b/windows/96/titan-vps-setup.exe") { it.sendResponseHeaders(403, -1) }
        val at = s.url("/b/windows/latest.json")
        fun release(build: Int) = Updater.parseManifest(manifestFor(build), at)
        assertNothingInstalled<IOException>(release(95))
        assertNothingInstalled<IllegalStateException>(release(96))
    }

    @Test
    fun theDownloadedFileIsCheckedOnDisk() {
        val file = tmp.newFile("titan-vps-setup-95.exe").apply { writeBytes(setup) }
        val url = "https://storage.yandexcloud.net/example-bucket/windows/95/titan-vps-setup.exe".toHttpUrl()
        fun release(sha256: String = setupSha, size: Long = setup.size.toLong()) = Updater.Release(95, "1.0.95", url, sha256, size)
        Updater.verify(file, release())
        Updater.verify(file, release(size = 0))
        assertTrue(file.exists())
        for (wrong in listOf(release(sha256 = "0".repeat(64)), release(size = 1))) {
            val copy = tmp.newFile().apply { writeBytes(setup) }
            assertTrue(runCatching { Updater.verify(copy, wrong) }.exceptionOrNull() is Updater.Mismatch)
            assertFalse(copy.exists())
        }
        // SHA-256 as the manifest writes it: 64 lowercase hex digits.
        val abc = tmp.newFile().apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Updater.sha256(abc))
    }

    // ------------------------------------------------------------ saving the download

    /** What [Updater.save] threw, or null. */
    private fun saveError(input: InputStream, open: () -> OutputStream): Throwable? =
        runCatching { Updater.save(input, open, total = 1024, onProgress = {}) }.exceptionOrNull()

    private val bytes = ByteArray(200_000) { (it % 251).toByte() }

    @Test
    fun aFullDiskIsADiskErrorNotANetworkOne() {
        // «Освободите место на диске», not «Не удалось скачать»: the disk, not the network.
        val full = object : OutputStream() {
            override fun write(b: Int) = throw IOException("There is not enough space on the disk")
            override fun write(b: ByteArray, off: Int, len: Int) = throw IOException("There is not enough space on the disk")
        }
        val e = saveError(ByteArrayInputStream(bytes)) { full }
        assertTrue(e.toString(), e is Updater.DiskError)
        assertFalse(e is IOException)
        assertTrue(e!!.cause is IOException)
    }

    @Test
    fun aFileThatCantBeOpenedIsADiskError() {
        // Locked by another process, or the folder not writable.
        val e = saveError(ByteArrayInputStream(bytes)) { throw FileNotFoundException("locked") }
        assertTrue(e.toString(), e is Updater.DiskError)
        assertFalse(e is IOException)
    }

    @Test
    fun aFailedCloseIsADiskError() {
        // What the file still held goes to the disk on close.
        val out = object : OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off: Int, len: Int) {}
            override fun close() = throw IOException("There is not enough space on the disk")
        }
        assertTrue(saveError(ByteArrayInputStream(bytes)) { out } is Updater.DiskError)
    }

    @Test
    fun aNetworkFailureStaysAnIOException() {
        // The storage no longer answering mid-download: the network's error.
        val dropped = object : InputStream() {
            private var sent = 0
            override fun read(): Int = throw IOException("unexpected end of stream")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (sent > 0) throw IOException("unexpected end of stream")
                sent = minOf(len, 1000)
                return sent
            }
        }
        var closed = false
        val out = object : ByteArrayOutputStream() {
            override fun close() { closed = true }
        }
        val e = saveError(dropped) { out }
        assertTrue(e.toString(), e is IOException)
        assertFalse(e is Updater.DiskError)
        // The file isn't left open (Windows would keep it locked).
        assertTrue(closed)
    }

    @Test
    fun everyByteIsSavedWithItsProgress() {
        val out = ByteArrayOutputStream()
        val progress = mutableListOf<Float>()
        assertEquals(bytes.size.toLong(), Updater.save(ByteArrayInputStream(bytes), { out }, bytes.size.toLong()) { progress += it })
        assertTrue(bytes.contentEquals(out.toByteArray()))
        assertTrue(progress.isNotEmpty())
        assertEquals(1f, progress.last(), 0f)
        assertEquals(progress.sorted(), progress)
        // An unknown length: no progress, the file still whole.
        val unknown = ByteArrayOutputStream()
        val none = mutableListOf<Float>()
        Updater.save(ByteArrayInputStream(bytes), { unknown }, -1) { none += it }
        assertTrue(bytes.contentEquals(unknown.toByteArray()))
        assertTrue(none.isEmpty())
    }

    @Test
    fun nothingPastTheManifestsSizeIsWritten() {
        // A longer file than the manifest's: stopped before the bytes too many reach the disk.
        val out = ByteArrayOutputStream()
        val e = runCatching { Updater.save(ByteArrayInputStream(bytes), { out }, bytes.size.toLong(), limit = 100_000) {} }.exceptionOrNull()
        assertTrue(e.toString(), e is Updater.Mismatch)
        assertTrue(out.size() <= 100_000)
        // Exactly as long: whole.
        val exact = ByteArrayOutputStream()
        assertEquals(bytes.size.toLong(), Updater.save(ByteArrayInputStream(bytes), { exact }, bytes.size.toLong(), limit = bytes.size.toLong()) {})
        assertTrue(bytes.contentEquals(exact.toByteArray()))
    }

    // ------------------------------------------------------------ the update script

    private val script = Updater.updateScript(
        pid = 4242, coreDir = "C:\\Titan\\core", exe = "C:\\Titan\\Titan VPS.exe",
        logo = "C:\\Temp\\titan-logo.png", setup = "C:\\Temp\\titan-vps-setup-90.exe",
    )

    @Test
    fun theScriptGoesOnWhenTheInstallerNeverStarted() {
        // Start-Process gives nothing when Windows refuses the file: "-not $null.HasExited" was
        // true forever, and the window stayed with the app never back.
        assertFalse(script.contains("while (-not \$setup.HasExited)"))
        assertTrue(script.contains("while (\$setup -and -not \$setup.HasExited -and (Get-Date) -lt \$deadline)"))
        // Then the installed app is started again.
        assertTrue(script.contains("if (-not (Get-Process 'Titan VPS')) { Start-Process -FilePath 'C:\\Titan\\Titan VPS.exe' }"))
    }

    @Test
    fun theScriptWaitsAtMostItsDeadline() {
        assertTrue(script.contains("\$deadline = (Get-Date).AddMinutes(${Updater.WAIT_MINUTES})"))
        assertTrue(script.contains("while ((Get-Process -Id 4242 -ErrorAction SilentlyContinue) -and (Get-Date) -lt \$deadline)"))
        // An installer still running then: the window goes, the app isn't started over it.
        val giveUp = script.indexOf("if (\$setup -and -not \$setup.HasExited) { \$form.Close(); exit }")
        assertTrue(giveUp > 0)
        assertTrue(giveUp < script.indexOf("Start-Process -FilePath 'C:\\Titan\\Titan VPS.exe'"))
        // No other wait without an end (the last one is the 45 s for the new version's window).
        val waits = Regex("while \\(([^\\n]*)\\)").findAll(script).map { it.groupValues[1] }.toList()
        assertTrue(waits.isNotEmpty())
        waits.forEach { assertTrue(it, "\$deadline" in it || "\$until" in it || "\$end" in it) }
    }

    @Test
    fun pathsAreQuotedForPowerShell() {
        val s = Updater.updateScript(1, "C:\\Users\\O'Brien\\core", null, "C:\\l.png", "C:\\Users\\O'Brien\\setup.exe")
        assertTrue(s.contains("-FilePath 'C:\\Users\\O''Brien\\setup.exe'"))
        assertTrue(s.contains("-like 'C:\\Users\\O''Brien\\core*'"))
        // A curly apostrophe is a quote mark for PowerShell too.
        val curly = Updater.updateScript(1, "C:\\Users\\O\u2019Brien\\core", null, "C:\\l.png", "C:\\Users\\O\u2019Brien\\setup.exe")
        assertTrue(curly.contains("-FilePath 'C:\\Users\\O\u2019\u2019Brien\\setup.exe'"))
        // No installed exe known: nothing to start by hand.
        assertFalse(s.contains("Get-Process 'Titan VPS')) { Start-Process"))
    }

    // ------------------------------------------------------------ reconnect after the update

    @Test
    fun theReconnectAfterAnUpdateIsSavedAndReadBack() {
        val state = Repository.State(null, null, "dark", reconnectAfterUpdate = true)
        val text = StateJson.encode(state)
        assertTrue(StateJson.decode(text)!!.reconnectAfterUpdate)
        // Cleared once used: the next save leaves it out.
        val cleared = StateJson.encode(state.copy(reconnectAfterUpdate = false))
        assertFalse(JSONObject(cleared).has("reconnectAfterUpdate"))
        assertFalse(StateJson.decode(cleared)!!.reconnectAfterUpdate)
    }

    @Test
    fun aFileFromBeforeHasNoReconnect() {
        val old = StateJson.decode("""{"theme":"system","selected":"","mode":"tun","autoConnect":false}""")
        assertNotNull(old)
        assertFalse(old!!.reconnectAfterUpdate)
        assertEquals("tun", old.mode)
        assertNull(StateJson.decode("not json"))
    }
}
