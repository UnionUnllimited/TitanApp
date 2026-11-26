package com.titanvps.app

import com.titanvps.app.data.TitanControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TitanControlTest {

    private val hosts = setOf("sub1.example.com", "sub2.example.org")
    private val sub = "https://sub1.example.com/sub/AbCdEf123456"

    @Test
    fun newsNextToTheConfig() {
        val place = TitanControl.newsUrl("https://sub2.example.org/titan/v1/config", sub, hosts)!!
        assertEquals("https://sub2.example.org/titan/v1/news", place.url.toString())
        assertEquals(TitanControl.Source.HEADER, place.source)
        // The config's own query isn't carried over.
        assertEquals(
            "https://sub1.example.com/titan/v1/news",
            TitanControl.newsUrl("https://sub1.example.com/titan/v1/config?platform=android", sub, hosts)!!.url.toString(),
        )
        // Another prefix stays: the feed is a sibling of the config.
        assertEquals(
            "https://sub1.example.com/panel/titan/v1/news",
            TitanControl.newsUrl("https://SUB1.example.com/panel/titan/v1/config", sub, hosts)!!.url.toString(),
        )
    }

    @Test
    fun onlyHttpsOnOurHosts() {
        for (bad in listOf(
            "http://sub1.example.com/titan/v1/config",
            "https://evil.example.net/titan/v1/config",
            "https://sub1.example.com.evil.example.net/titan/v1/config",
            "https://user:pass@sub1.example.com/titan/v1/config",
            "https://user@sub1.example.com/titan/v1/config",
            "ftp://sub1.example.com/titan/v1/config",
            "javascript:alert(1)",
            "not a url",
            "",
        )) {
            assertNull(bad, TitanControl.configUrl(bad, hosts))
            // A header that isn't ours falls back to the subscription's own host.
            val place = TitanControl.newsUrl(bad, sub, hosts)!!
            assertEquals(bad, "https://sub1.example.com/titan/v1/news", place.url.toString())
            assertEquals(bad, TitanControl.Source.SUBSCRIPTION, place.source)
        }
    }

    @Test
    fun withoutTheHeaderTheSubscriptionHost() {
        val place = TitanControl.newsUrl(null, "https://sub2.example.org/AbCdEf123456?x=1", hosts)!!
        assertEquals("https://sub2.example.org/titan/v1/news", place.url.toString())
        assertEquals(TitanControl.Source.SUBSCRIPTION, place.source)
        // A port the subscription uses stays.
        assertEquals(
            "https://sub1.example.com:8443/titan/v1/news",
            TitanControl.newsUrl(null, "https://sub1.example.com:8443/AbCd", hosts)!!.url.toString(),
        )
    }

    @Test
    fun nothingWhenNeitherIsOurs() {
        assertNull(TitanControl.newsUrl(null, null, hosts))
        assertNull(TitanControl.newsUrl(null, "https://evil.example.net/AbCd", hosts))
        assertNull(TitanControl.newsUrl("https://evil.example.net/titan/v1/config", "http://sub1.example.com/AbCd", hosts))
        assertNull(TitanControl.newsUrl(null, sub, emptySet()))
    }
}
