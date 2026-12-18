package com.titanvps.app

import com.titanvps.app.data.DeepLinks
import com.titanvps.app.data.SubscriptionImport
import org.junit.Assert.*
import org.junit.Test

class SubscriptionImportTest {
    private val url = "https://api.titanvps.vip/sub/ExampleKey_123+x?ref=qr&tag=a%2Bb"
    private fun parse(s: String) = SubscriptionImport.parse(s, DeepLinks(DeepLinks.parseHosts(BuildConfig.SUB_HOSTS))::isAllowed)

    @Test fun cabinetAndExistingButtons() {
        for (host in listOf("api1.titanvps.su", "api2.titanvps.online", "api.titanvps.vip")) {
            val key = url.replace("api.titanvps.vip", host)
            for (prefix in listOf("", "titan://import/", "titanvps://import/", "TITAN://ADD/")) {
                assertEquals(key, parse(prefix + key))
            }
            val encoded = java.net.URLEncoder.encode(key, "UTF-8")
            assertEquals(key, parse("titan://import/" + encoded))
            assertEquals(key, parse("titan://import?url=" + encoded))
        }
    }

    @Test fun refusesUnrelatedOrMalformedInput() {
        for (bad in listOf(
            "titan://import/", "titan://import/https%3A%zz", "titan://import?url=%",
            "titan://imported/$url", "titan://import/https://evil.example/?next=$url",
            "titan://import/https://api.titanvps.vip.evil.example/key", "titan://import/http://api.titanvps.vip/key",
            "titan://import/https://user@api.titanvps.vip/key", "not a link $url",
            "https://api.titanvps.vip/", "other://import/$url", "titan://import/$url --elevated",
        )) assertNull(bad, parse(bad))
    }

    @Test fun qrFromAnotherDeviceAndInvertedScreenshot() {
        val matrix = checkNotNull(SubscriptionImport.qr(url))
        val scale = 6
        val w = matrix.width * scale
        val pixels = IntArray(w * w) { i -> if (matrix[i % w / scale, i / w / scale]) 0xff000000.toInt() else -1 }
        for (colors in listOf(pixels, IntArray(pixels.size) { pixels[it].inv() })) {
            val decoded = checkNotNull(SubscriptionImport.read(w, w, colors))
            assertEquals("titan://import/" + url, decoded)
            assertEquals(url, parse(decoded))
        }
        assertNull(SubscriptionImport.read(w, w, IntArray(pixels.size)))
    }
}
