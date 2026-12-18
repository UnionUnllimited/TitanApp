package com.titanvps.app

import com.titanvps.app.data.DeepLinks
import com.titanvps.app.data.SubscriptionLinkFinder
import com.titanvps.app.data.TitanControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinksTest {

    private val links = DeepLinks(setOf("sub.titan.test"))

    @Test
    fun configuredSubscriptionHosts() {
        val hosts = DeepLinks.parseHosts(BuildConfig.SUB_HOSTS)
        val configured = DeepLinks(hosts)
        val finder = SubscriptionLinkFinder(configured, hosts)
        for (host in listOf("api1.titanvps.su", "api2.titanvps.online", "api.titanvps.vip")) {
            val url = "https://$host/sub/ExampleKey_123"
            assertEquals(url, configured.extractSubscriptionUrl(url))
            assertEquals(url, configured.extractSubscriptionUrl("titanvps://import/$url"))
            assertEquals(url, finder.find("Ключ: $url"))
            assertEquals(host, TitanControl.newsUrl(null, url, hosts)?.url?.host)
        }
        assertEquals(
            "https://api.titanvps.vip/sub/ExampleKey_123",
            configured.extractSubscriptionUrl("titanvps://import?url=https%3A%2F%2Fapi.titanvps.vip%2Fsub%2FExampleKey_123"),
        )
        val invalidLinks = listOf(
            "http://api.titanvps.vip/key", "https://api.titanvps.vip/",
            "https://api.titanvps.vip.example.org/key", "https://other.titanvps.vip/key",
            "https://user@api.titanvps.vip/key",
        )
        for (invalid in invalidLinks) {
            assertNull(configured.extractSubscriptionUrl(invalid))
            assertNull(finder.find(invalid))
        }
    }

    @Test
    fun onlyExistingMirrorsShareKeys() {
        val mirrors = listOf("api1.titanvps.su", "api2.titanvps.online")
        assertEquals(mirrors, DeepLinks.requestHosts("https://api1.titanvps.su/sub/key"))
        assertEquals(mirrors.reversed(), DeepLinks.requestHosts("https://api2.titanvps.online/sub/key"))
        assertEquals(listOf("api.titanvps.vip"), DeepLinks.requestHosts("https://API.TITANVPS.VIP/sub/key"))
        assertEquals(emptyList<String>(), DeepLinks.requestHosts("https://other.titanvps.vip/sub/key"))
    }

    @Test
    fun customSchemeWithAppendedUrl() {
        assertEquals(
            "https://sub.titan.test/AbCd123",
            links.extractSubscriptionUrl("titanvps://import/https://sub.titan.test/AbCd123"),
        )
    }

    @Test
    fun customSchemeWithEncodedUrl() {
        assertEquals(
            "https://sub.titan.test/AbCd123",
            links.extractSubscriptionUrl("titanvps://import?url=https%3A%2F%2Fsub.titan.test%2FAbCd123"),
        )
        assertEquals(
            "https://sub.titan.test/AbCd123",
            links.extractSubscriptionUrl("titanvps://add/https%3A%2F%2Fsub.titan.test%2FAbCd123"),
        )
    }

    @Test
    fun appLink() {
        assertEquals("https://sub.titan.test/x1", links.extractSubscriptionUrl("https://sub.titan.test/x1"))
    }

    @Test
    fun rejectsForeignHosts() {
        assertNull(links.extractSubscriptionUrl("titanvps://import/https://evil.test/abc"))
        assertNull(links.extractSubscriptionUrl("https://sub.titan.test.evil.test/abc"))
        assertNull(links.extractSubscriptionUrl("https://evil.test@sub.titan.test/abc"))
        assertNull(links.extractSubscriptionUrl("http://sub.titan.test/abc"))
        assertNull(links.extractSubscriptionUrl("https://sub.titan.test/"))
        assertNull(links.extractSubscriptionUrl("titanvps://other/https://sub.titan.test/abc"))
    }
}
