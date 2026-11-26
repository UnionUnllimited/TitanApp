package com.titanvps.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where «Новости» are asked: the subscription's titan-config-url only on our hosts, else the subscription's host. */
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
            TitanControl.newsUrl("https://sub1.example.com/titan/v1/config?platform=windows", sub, hosts)!!.url.toString(),
        )
        // Another prefix stays: the feed is a sibling of the config; the host in any case.
        assertEquals(
            "https://sub1.example.com/panel/titan/v1/news",
            TitanControl.newsUrl("https://SUB1.example.com/panel/titan/v1/config", sub, hosts)!!.url.toString(),
        )
        assertEquals(
            "https://sub2.example.org:8443/titan/v1/news",
            TitanControl.newsUrl(" https://sub2.example.org:8443/titan/v1/config ", sub, hosts)!!.url.toString(),
        )
    }

    @Test
    fun aHeaderThatIsNotOursFallsBackToTheSubscriptionsHost() {
        for (bad in listOf(
            "http://sub1.example.com/titan/v1/config",
            "https://evil.example.net/titan/v1/config",
            "https://sub1.example.com.evil.example.net/titan/v1/config",
            "https://evil.example.net/sub1.example.com/titan/v1/config",
            "https://user:pass@sub1.example.com/titan/v1/config",
            "https://user@sub1.example.com/titan/v1/config",
            "https://sub1.example.com@evil.example.net/titan/v1/config",
            // Read as two different hosts by different parsers.
            "https://evil.example.net\\@sub1.example.com/titan/v1/config",
            "https://sub1.example.com\\@evil.example.net/titan/v1/config",
            "https://sub1.example.com\\titan\\v1\\config",
            "https://evil.example.net#@sub1.example.com/titan/v1/config",
            "https://sub1.example.com/titan/v1/config#x",
            "https://evil.example.net%2F@sub1.example.com/titan/v1/config",
            "https://sub1.example.com/titan%2Fv1/config",
            "https://sub1.example.com/titan%5cv1/config",
            "https://sub1.example.com./titan/v1/config",
            "https://sub1.example.com /titan/v1/config",
            "https://sub1.example.com/titan/v1/конфиг",
            "https://sub1.example.com/titan/v1/config\u0000",
            "ftp://sub1.example.com/titan/v1/config",
            "javascript:alert(1)",
            "/titan/v1/config",
            "not a url",
            "",
            "https://sub1.example.com/" + "a".repeat(2048),
        )) {
            assertNull(bad, TitanControl.configUrl(bad, hosts))
            val place = TitanControl.newsUrl(bad, sub, hosts)!!
            assertEquals(bad, "https://sub1.example.com/titan/v1/news", place.url.toString())
            assertEquals(bad, TitanControl.Source.SUBSCRIPTION, place.source)
        }
    }

    @Test
    fun withoutTheHeaderTheSubscriptionHost() {
        val place = TitanControl.newsUrl(null, "https://sub2.example.org/AbCdEf123456?x=1#Titan", hosts)!!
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
        assertNull(TitanControl.newsUrl(null, "https://user@sub1.example.com/AbCd", hosts))
        assertNull(TitanControl.newsUrl(null, "https://evil.example.net\\@sub1.example.com/AbCd", hosts))
        assertNull(TitanControl.newsUrl("https://evil.example.net/titan/v1/config", "http://sub1.example.com/AbCd", hosts))
        assertNull(TitanControl.newsUrl(null, sub, emptySet()))
    }
}
