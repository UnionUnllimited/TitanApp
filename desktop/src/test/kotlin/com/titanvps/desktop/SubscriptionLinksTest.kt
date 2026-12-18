package com.titanvps.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionLinksTest {
    @Test
    fun acceptsAllThreeHostsAndEncodedImports() {
        for (host in listOf("api1.titanvps.su", "api2.titanvps.online", "api.titanvps.vip")) {
            val url = "https://$host/sub/ExampleKey_123"
            assertTrue(Links.isAllowed(url))
            assertEquals(url, Links.find("Ключ: $url"))
            assertEquals(url, Links.find("titanvps://import/$url"))
            assertEquals(host, TitanControl.newsUrl(null, url)?.url?.host)
        }
        assertEquals(
            "https://api.titanvps.vip/sub/ExampleKey_123",
            Links.find("titanvps://import?url=https%3A%2F%2Fapi.titanvps.vip%2Fsub%2FExampleKey_123"),
        )
    }

    @Test
    fun onlyExistingMirrorsShareKeys() {
        val a = "https://api1.titanvps.su/sub/key?tag=test"
        val b = "https://api2.titanvps.online/sub/key?tag=test"
        val vip = "https://API.TITANVPS.VIP/sub/key?tag=test"
        assertEquals(listOf(b), Links.alternates(a))
        assertEquals(listOf(a), Links.alternates(b))
        assertEquals(listOf("api.titanvps.vip"), Links.requestHosts(vip))
        assertTrue(Links.alternates(vip).isEmpty())
        assertTrue(Links.requestHosts("https://other.titanvps.vip/key").isEmpty())
    }

    @Test
    fun rejectsLookalikesAndInvalidLinks() {
        val invalidLinks = listOf(
            "http://api.titanvps.vip/key", "https://api.titanvps.vip/",
            "https://api.titanvps.vip.example.org/key", "https://other.titanvps.vip/key",
            "https://user@api.titanvps.vip/key",
        )
        for (invalid in invalidLinks) {
            assertFalse(Links.isAllowed(invalid))
            assertNull(Links.find(invalid))
        }
    }
}
