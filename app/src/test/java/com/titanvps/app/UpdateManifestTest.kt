package com.titanvps.app

import com.titanvps.app.data.UpdateManifest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateManifestTest {

    private val sha = "0123456789abcdef".repeat(4)

    private fun apk(abi: String) = JSONObject().put("file", "340/titan-vps-$abi.apk").put("sha256", sha).put("size", 123)

    /** The contract's example, to be spoilt by each test. */
    private fun example() = JSONObject()
        .put("versionCode", 340)
        .put("versionName", "0.1.340")
        .put("apks", JSONObject().put("arm64", apk("arm64")).put("armv7", apk("armv7")).put("universal", apk("universal")))

    private fun parse(o: JSONObject) = UpdateManifest.parse(o.toString())

    @Test
    fun readsTheContractsExample() {
        val m = UpdateManifest.parse(
            """
            {"versionCode": 340, "versionName": "0.1.340",
             "apks": {"arm64": {"file": "340/titan-vps-arm64.apk", "sha256": "$sha", "size": 123},
                      "armv7": {"file": "340/titan-vps-armv7.apk", "sha256": "$sha", "size": 124},
                      "universal": {"file": "340/titan-vps-universal.apk", "sha256": "$sha", "size": 125}}}
            """.trimIndent(),
        )!!
        assertEquals(340, m.versionCode)
        assertEquals("0.1.340", m.versionName)
        assertEquals(UpdateManifest.Apk("340/titan-vps-arm64.apk", sha, 123), m.apks[UpdateManifest.ARM64])
        assertEquals(UpdateManifest.Apk("340/titan-vps-armv7.apk", sha, 124), m.apks[UpdateManifest.ARMV7])
        assertEquals(UpdateManifest.Apk("340/titan-vps-universal.apk", sha, 125), m.apks[UpdateManifest.UNIVERSAL])
    }

    @Test
    fun notAManifest() {
        for (bad in listOf("", "not json", "[]", "{", "null", "<html></html>", "\"latest\"", "{}")) {
            assertNull(bad, UpdateManifest.parse(bad))
        }
        // More than a manifest can be, even if it parses.
        val padded = example().put("note", "x".repeat(UpdateManifest.MAX_BYTES)).toString()
        assertNull(UpdateManifest.parse(padded))
    }

    @Test
    fun fieldsOfTheWrongType() {
        for (code in listOf<Any>("340", 340.5, true, JSONObject.NULL, 0, -1, 3_000_000_000L, JSONObject())) {
            assertNull("versionCode $code", parse(example().put("versionCode", code)))
        }
        for (name in listOf<Any>(340, "", " 0.1.340", "0.1.340\n", "0.1 340", "<b>0.1</b>", "1".repeat(33), JSONObject.NULL)) {
            assertNull("versionName $name", parse(example().put("versionName", name)))
        }
        for (apks in listOf<Any>("340/titan-vps-arm64.apk", 1, org.json.JSONArray().put(apk("arm64")), JSONObject.NULL)) {
            assertNull("apks $apks", parse(example().put("apks", apks)))
        }
        // An entry of a known CPU type that can't be read spoils the manifest.
        for (entry in listOf<Any>("340/titan-vps-arm64.apk", 1, JSONObject.NULL, org.json.JSONArray())) {
            assertNull("arm64 $entry", parse(example().apply { getJSONObject("apks").put("arm64", entry) }))
        }
        for (file in listOf<Any>(340, true, JSONObject.NULL)) {
            assertNull("file $file", parse(example().apply { getJSONObject("apks").getJSONObject("arm64").put("file", file) }))
        }
        for (hash in listOf<Any>(sha.uppercase(), sha.dropLast(1), sha + "0", "z".repeat(64), " $sha".take(64), 12345, JSONObject.NULL)) {
            assertNull("sha256 $hash", parse(example().apply { getJSONObject("apks").getJSONObject("arm64").put("sha256", hash) }))
        }
        for (size in listOf<Any>("123", -1, 1.5, true, JSONObject.NULL, UpdateManifest.MAX_APK_BYTES + 1)) {
            assertNull("size $size", parse(example().apply { getJSONObject("apks").getJSONObject("arm64").put("size", size) }))
        }
    }

    @Test
    fun missingFields() {
        for (field in listOf("versionCode", "versionName", "apks")) {
            assertNull(field, parse(example().apply { remove(field) }))
        }
        for (field in listOf("file", "sha256")) {
            assertNull(field, parse(example().apply { getJSONObject("apks").getJSONObject("armv7").remove(field) }))
        }
        // No APK at all.
        assertNull(parse(example().put("apks", JSONObject())))
        // The size may be left out: then only the SHA-256 is checked.
        val m = parse(example().apply { getJSONObject("apks").getJSONObject("arm64").remove("size") })!!
        assertEquals(0L, m.apks.getValue(UpdateManifest.ARM64).size)
        assertEquals(123L, m.apks.getValue(UpdateManifest.UNIVERSAL).size)
    }

    @Test
    fun otherCpuTypesAreLeftOutButOneOfOursIsNeeded() {
        val withMore = example().apply {
            getJSONObject("apks").put("x86_64", "anything").put("riscv", JSONObject().put("file", "../x"))
        }
        assertEquals(setOf("arm64", "armv7", "universal"), parse(withMore)!!.apks.keys)
        assertNull(parse(example().put("apks", JSONObject().put("x86_64", apk("universal")))))
        val onlyUniversal = parse(example().put("apks", JSONObject().put("universal", apk("universal"))))!!
        assertEquals(setOf("universal"), onlyUniversal.apks.keys)
    }

    @Test
    fun onlyAPlainFileUnderAVersionFolder() {
        for (good in listOf("340/titan-vps-arm64.apk", "1/a", "123456789/titan_vps.1-2.apk", "340/" + "a".repeat(64))) {
            assertTrue(good, UpdateManifest.isPlainFile(good))
            assertNotNull(good, parse(example().apply { getJSONObject("apks").getJSONObject("arm64").put("file", good) }))
        }
        val bad = listOf(
            "https://example.com/340/titan-vps-arm64.apk", "//example.com/340/titan-vps-arm64.apk",
            "/340/titan-vps-arm64.apk", "titan-vps-arm64.apk", "../titan-vps-arm64.apk", "340/..", "340/.",
            "340/../titan-vps-arm64.apk", "../340/titan-vps-arm64.apk", "340\\titan-vps-arm64.apk",
            "340/titan\\vps.apk", "340/sub/titan-vps-arm64.apk", "340/" + "a".repeat(65), "1234567890/titan.apk",
            "340/titan-vps-arm64.apk?x=1", "340/titan-vps-arm64.apk#x", "340/titan%2e.apk", "340/titan vps.apk",
            "340/тitan.apk", "٣٤٠/titan.apk", "340/", "", "340/titan.apk\n",
        )
        for (file in bad) {
            assertFalse(file, UpdateManifest.isPlainFile(file))
            assertNull(file, parse(example().apply { getJSONObject("apks").getJSONObject("universal").put("file", file) }))
            assertNull(file, UpdateManifest.resolve(MANIFEST_URL.toHttpUrl(), file))
        }
    }

    @Test
    fun theApkOfThePhonesCpuElseTheUniversalOne() {
        val m = parse(example())!!
        fun pick(vararg abis: String) = UpdateManifest.pick(m, abis.toList())?.file
        assertEquals("340/titan-vps-arm64.apk", pick("arm64-v8a", "armeabi-v7a", "armeabi"))
        assertEquals("340/titan-vps-armv7.apk", pick("armeabi-v7a", "armeabi"))
        assertEquals("340/titan-vps-armv7.apk", pick("armeabi"))
        assertEquals("340/titan-vps-universal.apk", pick("x86_64", "arm64-v8a"))
        assertEquals("340/titan-vps-universal.apk", pick())

        // Not in the manifest: the universal one (not the 32-bit one on a 64-bit phone).
        val noSplits = parse(example().apply { getJSONObject("apks").remove("arm64"); getJSONObject("apks").remove("armv7") })!!
        assertEquals("340/titan-vps-universal.apk", UpdateManifest.pick(noSplits, listOf("arm64-v8a", "armeabi-v7a"))?.file)
        assertEquals("340/titan-vps-universal.apk", UpdateManifest.pick(noSplits, listOf("armeabi-v7a"))?.file)
        val noUniversal = parse(example().apply { getJSONObject("apks").remove("universal") })!!
        assertNull(UpdateManifest.pick(noUniversal, listOf("x86_64")))
        val armv7Only = parse(example().put("apks", JSONObject().put("armv7", apk("armv7"))))!!
        assertNull(UpdateManifest.pick(armv7Only, listOf("arm64-v8a", "armeabi-v7a")))
    }

    @Test
    fun theManifestUrlComesFromAnHttpsBaseOnly() {
        assertEquals(
            "https://storage.yandexcloud.net/bucket/android/latest.json",
            UpdateManifest.manifestUrl("https://storage.yandexcloud.net/bucket")?.toString(),
        )
        assertEquals(
            "https://storage.yandexcloud.net/bucket/android/latest.json",
            UpdateManifest.manifestUrl(" https://storage.yandexcloud.net/bucket/ ")?.toString(),
        )
        assertEquals("https://example.com/android/latest.json", UpdateManifest.manifestUrl("https://example.com")?.toString())
        assertEquals("https://example.com/bucket/android/latest.json", UpdateManifest.manifestUrl("HTTPS://Example.com/bucket")?.toString())
        // No update source in this build, or not one to trust.
        val refused = listOf(
            "", "   ", "http://storage.yandexcloud.net/bucket", "ftp://example.com/bucket", "storage.yandexcloud.net/bucket",
            "https://", "https:///bucket", "https://user:secret@example.com/bucket", "https://example.com/bucket?x=1",
            "https://example.com/bucket#x", "https://example.com/my bucket", "https://example.com\\bucket", "javascript:alert(1)",
        )
        for (base in refused) assertNull(base, UpdateManifest.manifestUrl(base))
    }

    @Test
    fun aFileIsResolvedNextToTheManifest() {
        assertEquals(
            "https://storage.yandexcloud.net/bucket/android/340/titan-vps-arm64.apk",
            UpdateManifest.resolve(MANIFEST_URL.toHttpUrl(), "340/titan-vps-arm64.apk").toString(),
        )
        assertEquals(
            "https://example.com/android/7/a.apk",
            UpdateManifest.resolve("https://example.com/android/latest.json".toHttpUrl(), "7/a.apk").toString(),
        )
    }

    @Test
    fun onlyANewerVersionIsOffered() {
        val m = parse(example())!!
        assertTrue(UpdateManifest.isNewer(m, 339))
        assertTrue(UpdateManifest.isNewer(m, 1))
        assertFalse(UpdateManifest.isNewer(m, 340))
        assertFalse(UpdateManifest.isNewer(m, 341))
    }

    private companion object {
        const val MANIFEST_URL = "https://storage.yandexcloud.net/bucket/android/latest.json"
    }
}
