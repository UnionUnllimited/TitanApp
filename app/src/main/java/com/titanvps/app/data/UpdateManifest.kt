package com.titanvps.app.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/**
 * The in-app updater's side of the update storage (Yandex Object Storage, S3-compatible). CI
 * (.github/workflows/android.yml, scripts/publish-android-s3.sh) uploads a release's APKs to
 * `android/<versionCode>/` and then, last, `android/latest.json`:
 *
 *     {"versionCode": 340, "versionName": "0.1.340",
 *      "apks": {"arm64":     {"file": "340/titan-vps-arm64.apk", "sha256": "<64 lowercase hex>", "size": 123},
 *               "armv7":     {…},
 *               "universal": {…}}}
 *
 * The base URL is `https://storage.yandexcloud.net/<bucket>` (BuildConfig.UPDATES_URL, set by CI);
 * `file` is relative to the manifest's folder. Plain Kotlin, so all of it is checked by unit tests.
 */
object UpdateManifest {

    const val ARM64 = "arm64"
    const val ARMV7 = "armv7"
    const val UNIVERSAL = "universal"

    /** The manifest's path under the base URL. */
    const val PATH = "android/latest.json"

    /** A manifest is a few hundred bytes; anything this big is not one. */
    const val MAX_BYTES = 64 * 1024

    /** No APK of ours comes near this; a bigger one is refused before it fills the phone. */
    const val MAX_APK_BYTES = 512L * 1024 * 1024

    /** `<versionCode>/<name>`: one folder of digits, one plain file name, nothing else. */
    private val FILE = Regex("^[0-9]{1,9}/[A-Za-z0-9._-]{1,64}$")
    private val SHA256 = Regex("^[0-9a-f]{64}$")
    /** Shown in the update dialog and the notification. */
    private val VERSION_NAME = Regex("^[0-9A-Za-z][0-9A-Za-z.+_-]{0,31}$")

    /** One APK: [file] as written in the manifest; [size] 0: not given. */
    data class Apk(val file: String, val sha256: String, val size: Long)

    /** [apks] by CPU type ([ARM64], [ARMV7], [UNIVERSAL]); other keys are left out. */
    data class Manifest(val versionCode: Int, val versionName: String, val apks: Map<String, Apk>)

    /**
     * `<base>/android/latest.json`, or null: this build has no update source (an empty base) or
     * the base isn't a plain https URL (no user info, query or fragment).
     */
    fun manifestUrl(base: String): HttpUrl? {
        val b = base.trim().trimEnd('/')
        // A host right after "https://" (OkHttp would read "https:///x" as the host x).
        if (!b.startsWith("https://", ignoreCase = true) || b.length <= 8 || b[8] == '/') return null
        if (b.any { it.isWhitespace() || it == '\\' }) return null
        val url = "$b/$PATH".toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        if (url.query != null || url.fragment != null) return null
        return url
    }

    /** null: not a manifest of this format (bad JSON, a field missing or of the wrong type, a bad `file`…). */
    fun parse(body: ByteArray): Manifest? {
        if (body.size > MAX_BYTES) return null
        val o = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrNull() ?: return null
        val code = wholeNumber(o.opt("versionCode"))?.takeIf { it in 1..Int.MAX_VALUE.toLong() } ?: return null
        val name = (o.opt("versionName") as? String)?.takeIf { VERSION_NAME.matches(it) } ?: return null
        val list = o.opt("apks") as? JSONObject ?: return null
        val apks = mutableMapOf<String, Apk>()
        for (abi in listOf(ARM64, ARMV7, UNIVERSAL)) {
            if (!list.has(abi)) continue
            // A listed APK that can't be read makes the whole manifest suspect.
            apks[abi] = apk(list.opt(abi)) ?: return null
        }
        if (apks.isEmpty()) return null
        return Manifest(code.toInt(), name, apks)
    }

    fun parse(body: String): Manifest? = parse(body.toByteArray(Charsets.UTF_8))

    private fun apk(v: Any?): Apk? {
        val o = v as? JSONObject ?: return null
        val file = (o.opt("file") as? String)?.takeIf(::isPlainFile) ?: return null
        val sha256 = (o.opt("sha256") as? String)?.takeIf { SHA256.matches(it) } ?: return null
        // Optional; when given, a whole number of bytes.
        val size = when {
            !o.has("size") -> 0L
            else -> wholeNumber(o.opt("size"))?.takeIf { it in 0..MAX_APK_BYTES } ?: return null
        }
        return Apk(file, sha256, size)
    }

    /** `340/titan-vps-arm64.apk`; not `340/..`, an absolute URL, `\`, `%`, a second folder… */
    fun isPlainFile(file: String): Boolean {
        if (!FILE.matches(file)) return false
        val name = file.substringAfter('/')
        return name != "." && name != ".."
    }

    /** An integer JSON number (not 1.5, not "1"), as in [News]. */
    private fun wholeNumber(v: Any?): Long? = when (v) {
        is Int -> v.toLong()
        is Long -> v
        else -> null
    }

    /** The manifest's version is newer than the [installed] one: only then is it offered. */
    fun isNewer(manifest: Manifest, installed: Int): Boolean = manifest.versionCode > installed

    /**
     * The APK for a phone with [abis] (Build.SUPPORTED_ABIS, the preferred first): the one of its
     * CPU type, else the universal one; null: neither is in the manifest.
     */
    fun pick(manifest: Manifest, abis: List<String>): Apk? {
        val primary = abis.firstOrNull().orEmpty()
        val preferred = when {
            primary.startsWith("arm64") -> ARM64
            primary.startsWith("armeabi") -> ARMV7
            else -> UNIVERSAL
        }
        return manifest.apks[preferred] ?: manifest.apks[UNIVERSAL]
    }

    /**
     * [file] against [manifestUrl]: the same scheme, host and port, right under the manifest's
     * folder; null for anything else.
     */
    fun resolve(manifestUrl: HttpUrl, file: String): HttpUrl? {
        if (!isPlainFile(file)) return null
        val url = manifestUrl.resolve(file) ?: return null
        val folder = manifestUrl.encodedPath.substringBeforeLast('/') + "/"
        if (url.scheme != manifestUrl.scheme || url.host != manifestUrl.host || url.port != manifestUrl.port) return null
        if (!url.encodedPath.startsWith(folder) || url.encodedPath.length <= folder.length) return null
        if (url.query != null || url.fragment != null || url.username.isNotEmpty()) return null
        return url
    }
}
