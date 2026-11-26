package com.titanvps.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/** «Новости»: the feed read leniently (Titan Control's contract), and fetched with its ETag and cache. */
class NewsTest {

    @get:Rule val tmp = TemporaryFolder()

    // ------------------------------------------------------------ the feed's JSON

    @Test
    fun readsTheContractsExample() {
        val page = News.parse(
            """
            {"version":1,
             "items":[
               {"id":"42","at":1795000000,"edited":1795003600,"pinned":true,
                "title":"Новые направления","text":"Финляндия и Казахстан.\nУже в списке.",
                "button":"Тарифы","action":{"type":"tariffs"}},
               {"id":"41","at":1794900000,"title":"Как всё устроено","text":""}
             ],
             "next":"MTc5NDkwMDAwMC40MQ"}
            """.trimIndent(),
        )!!
        assertEquals(2, page.items.size)
        assertEquals("MTc5NDkwMDAwMC40MQ", page.next)
        val first = page.items[0]
        assertEquals("42", first.id)
        assertEquals(1795000000L, first.at)
        assertEquals(1795003600L, first.edited)
        assertTrue(first.pinned)
        assertEquals("Новые направления", first.title)
        assertEquals("Финляндия и Казахстан.\nУже в списке.", first.text)
        assertEquals("Тарифы", first.button)
        assertEquals(NewsAction.Tariffs, first.action)
        val second = page.items[1]
        assertFalse(second.pinned)
        assertEquals(0L, second.edited)
        assertEquals("", second.text)
        assertNull(second.button)
        assertNull(second.action)
    }

    @Test
    fun anEmptyFeedAndTheLastPage() {
        val page = News.parse("""{"version":1,"items":[]}""")!!
        assertTrue(page.items.isEmpty())
        assertNull(page.next)
    }

    @Test
    fun notAFeed() {
        for (bad in listOf(
            "", "null", "[]", "<html>502</html>", "{}",
            """{"items":[]}""",
            """{"version":0,"items":[]}""",
            """{"version":"1","items":[]}""",
            """{"version":1}""",
            """{"version":1,"items":{}}""",
        )) assertNull(bad, News.parse(bad))
    }

    @Test
    fun unknownFieldsAndANewerVersionAreRead() {
        val page = News.parse(
            """{"version":2,"cursorHint":5,"items":[{"id":"1","at":10,"title":"T","image":{"url":"/x.jpg"},"extra":[1]}]}""",
        )!!
        assertEquals(listOf("1"), page.items.map { it.id })
    }

    @Test
    fun aKeyTwiceDoesNotDropThePage() {
        // org.json refuses a duplicate key by default: the whole feed would go for one bad post.
        val page = News.parse(
            """{"version":1,"items":[{"id":"1","at":10,"title":"Раз","title":"Два"},{"id":"2","at":5,"title":"T"}]}""",
        )!!
        assertEquals(listOf("1", "2"), page.items.map { it.id })
        assertEquals("Два", page.items[0].title)
    }

    @Test
    fun badItemsAreDroppedOneByOne() {
        val page = News.parse(
            """
            {"version":1,"items":[
              {"id":"ok1","at":100,"title":"Хорошая"},
              {"id":7,"at":100,"title":"id не строка"},
              {"at":100,"title":"без id"},
              {"id":"","at":100,"title":"пустой id"},
              {"id":"${"i".repeat(129)}","at":100,"title":"длинный id"},
              {"id":"a","at":"100","title":"at строкой"},
              {"id":"b","at":100.5,"title":"at дробью"},
              {"id":"c","at":0,"title":"at ноль"},
              {"id":"d","title":"без at"},
              {"id":"e","at":100},
              {"id":"f","at":100,"title":"   "},
              {"id":"g","at":100,"title":5},
              "не объект",
              null,
              {"id":"ok2","at":99,"title":"Тоже","text":5,"pinned":"yes","edited":"x"},
              {"id":"ok1","at":50,"title":"Тот же id ещё раз"}
            ]}
            """.trimIndent(),
        )!!
        assertEquals(listOf("ok1", "ok2"), page.items.map { it.id })
        val ok2 = page.items[1]
        // Wrong types of the optional fields: as if absent.
        assertEquals("", ok2.text)
        assertFalse(ok2.pinned)
        assertEquals(0L, ok2.edited)
        // The first of two posts with one id stays.
        assertEquals("Хорошая", page.items[0].title)
    }

    @Test
    fun aPostTimeBeyondAnyPublishingIsBad() {
        // Milliseconds or garbage: seenAt and notifiedAt never go back, so one such post would
        // keep every real one from being new for good; and drawing its date would throw.
        assertThrows(java.time.DateTimeException::class.java) { Fmt.postDate(Long.MAX_VALUE) }
        val page = News.parse(
            """{"version":1,"items":[{"id":"1","at":1795000000000,"title":"T"},{"id":"2","at":9223372036854775807,"title":"T"},""" +
                """{"id":"3","at":4102444800,"title":"1 января 2100 года"}]}""",
        )!!
        assertEquals(listOf("3"), page.items.map { it.id })
        Fmt.postDate(page.items.single().at)
        assertEquals(4_102_444_800L, News.seen(page.items, 0))
    }

    @Test
    fun titleOnOneLineTextAsSent() {
        val item = News.parse(
            """{"version":1,"items":[{"id":"1","at":10,"title":" Две\nстроки ","text":"Раз\r\n\r\nдва **не жирный** https://example.com\n\n"}]}""",
        )!!.items.single()
        assertEquals("Две строки", item.title)
        // Plain text: no markup read, no link found.
        assertEquals("Раз\n\nдва **не жирный** https://example.com", item.text)
    }

    @Test
    fun editedOnlyAfterPublishing() {
        val item = News.parse("""{"version":1,"items":[{"id":"1","at":10,"edited":5,"title":"T"}]}""")!!.items.single()
        assertEquals(0L, item.edited)
    }

    @Test
    fun anUnknownActionKeepsThePostWithoutItsButton() {
        for (action in listOf(
            """{"type":"teleport"}""",
            """{"type":"url"}""",
            """{"type":"url","value":"http://example.com/x"}""",
            """{"type":"url","value":"javascript:alert(1)"}""",
            """{"type":"url","value":"file:///C:/Windows/notepad.exe"}""",
            """{"type":"url","value":"https://example.com/${"a".repeat(2048)}"}""",
            // Readable for OkHttp, not for java.net.URI (the click would throw).
            """{"type":"url","value":"https://example.com/a b"}""",
            """{"type":"url","value":"https://example.com/{x}"}""",
            """{"type":"screen","value":"settings"}""",
            """{"type":"copy","value":""}""",
            """{"type":"copy","value":"${"x".repeat(201)}"}""",
            """{"type":"deeplink","value":"titanvps://import/https://example.com/key"}""",
            """{"type":"deeplink","value":"https://example.com/tariffs"}""",
            """{"value":"https://example.com"}""",
            """"tariffs"""",
        )) {
            val item = News.parse(
                """{"version":1,"items":[{"id":"1","at":10,"title":"T","button":"Открыть","action":$action}]}""",
            )!!.items.single()
            assertNull(action, item.action)
            assertNull(action, item.button)
        }
    }

    @Test
    fun aButtonNeedsAnActionAndBack() {
        val noAction = News.parse("""{"version":1,"items":[{"id":"1","at":10,"title":"T","button":"Тарифы"}]}""")!!.items.single()
        assertNull(noAction.button)
        val noButton = News.parse("""{"version":1,"items":[{"id":"1","at":10,"title":"T","action":{"type":"bot"}}]}""")!!.items.single()
        assertNull(noButton.action)
        val blank = News.parse("""{"version":1,"items":[{"id":"1","at":10,"title":"T","button":"  ","action":{"type":"bot"}}]}""")!!.items.single()
        assertNull(blank.action)
    }

    @Test
    fun actions() {
        fun action(json: String) = News.action(JSONObject(json))
        assertEquals(NewsAction.Url("https://example.com/a?b=1"), action("""{"type":"url","value":"https://example.com/a?b=1"}"""))
        assertEquals(NewsAction.Url("https://example.com/"), action("""{"type":"url","value":"https://example.com/","inApp":true}"""))
        // «HTTPS://» (the panel takes it) in lower case; the rest as sent.
        assertEquals(NewsAction.Url("https://Example.com/A?b=C"), action("""{"type":"url","value":"HTTPS://Example.com/A?b=C"}"""))
        assertEquals(NewsAction.Url("https://example.com/pay?x=%2B#top"), action("""{"type":"url","value":" Https://example.com/pay?x=%2B#top "}"""))
        // No user info (as the panel), no «\» (OkHttp reads it as «/», a browser may not).
        assertNull(action("""{"type":"url","value":"https://user@example.com/"}"""))
        assertNull(action("""{"type":"url","value":"https://user:pass@example.com/"}"""))
        assertNull(action("""{"type":"url","value":"https://example.com\\@example.org/"}"""))
        assertNull(action("""{"type":"url","value":"https://example.org\\@example.com/"}"""))
        assertEquals(NewsAction.Tariffs, action("""{"type":"tariffs"}"""))
        assertEquals(NewsAction.Packs, action("""{"type":"packs"}"""))
        assertEquals(NewsAction.Cabinet, action("""{"type":"cabinet"}"""))
        assertEquals(NewsAction.Support, action("""{"type":"support"}"""))
        assertEquals(NewsAction.Bot, action("""{"type":"bot","value":"ignored"}"""))
        assertEquals(NewsAction.Tariffs, action("""{"type":" Tariffs "}"""))
        assertEquals(NewsAction.Screen(NewsAction.Tab.HOME), action("""{"type":"screen","value":"route"}"""))
        assertEquals(NewsAction.Screen(NewsAction.Tab.SUBSCRIPTION), action("""{"type":"screen","value":"pass"}"""))
        assertEquals(NewsAction.Screen(NewsAction.Tab.PROFILE), action("""{"type":"screen","value":"Profile"}"""))
        assertEquals(NewsAction.Copy("PROMO2026"), action("""{"type":"copy","value":"PROMO2026"}"""))
        // A deeplink does what the action of its name does, never a key import.
        assertEquals(NewsAction.Tariffs, action("""{"type":"deeplink","value":"titanvps://tariffs"}"""))
        assertEquals(NewsAction.Screen(NewsAction.Tab.SUBSCRIPTION), action("""{"type":"deeplink","value":"titanvps://pass"}"""))
        assertEquals(NewsAction.Bot, action("""{"type":"deeplink","value":"TitanVPS://bot/"}"""))
        assertNull(action("""{"type":"deeplink","value":"titanvps://copy"}"""))
        assertNull(action("""{"type":"deeplink","value":"titanvps://import"}"""))
        assertNull(News.action(null))
    }

    @Test
    fun aUrlButtonOpensWithJavaNet() {
        // LocalUriHandler opens it as java.net.URI: whatever is kept must read there, with the same host.
        val url = (News.action(JSONObject("""{"type":"url","value":"https://example.com/news/42?utm=app"}""")) as NewsAction.Url).url
        assertEquals("example.com", java.net.URI(url).host)
    }

    @Test
    fun cappedAt512Kb() {
        val head = """{"version":1,"items":[{"id":"1","at":10,"title":"T","text":""""
        val tail = """"}]}"""
        val fits = head + "x".repeat(News.MAX_BYTES - head.length - tail.length) + tail
        assertEquals(News.MAX_BYTES, fits.toByteArray().size)
        assertNotNull(News.parse(fits))
        val over = head + "x".repeat(News.MAX_BYTES - head.length - tail.length + 1) + tail
        assertNull(News.parse(over))
        // Counted in bytes: Cyrillic takes two each.
        val cyrillic = head + "ж".repeat(News.MAX_BYTES / 2) + tail
        assertNull(News.parse(cyrillic))
    }

    @Test
    fun cursorLimits() {
        assertNull(News.parse("""{"version":1,"items":[],"next":""}""")!!.next)
        assertNull(News.parse("""{"version":1,"items":[],"next":5}""")!!.next)
        assertNull(News.parse("""{"version":1,"items":[],"next":"${"a".repeat(65)}"}""")!!.next)
    }

    @Test
    fun onlyAnEtagThatCanBeSentBackIsKept() {
        assertEquals("\"5f2a\"", News.etag("\"5f2a\""))
        assertEquals("W/\"5f2a\"", News.etag(" W/\"5f2a\" "))
        assertNull(News.etag(null))
        assertNull(News.etag(" "))
        assertNull(News.etag("\"${"a".repeat(300)}\""))
        // OkHttp reads such a header but won't send it back, and not with an IOException.
        val odd = "\"é\""
        assertThrows(IllegalArgumentException::class.java) { Request.Builder().header("If-None-Match", odd) }
        assertNull(News.etag(odd))
        assertNull(News.etag("\"a\u0000b\""))
    }

    @Test
    fun olderPagesAddedOnceAndDroppedOnLeaving() {
        val first = News.parse(
            """{"version":1,"items":[{"id":"9","at":90,"title":"A","pinned":true},{"id":"8","at":80,"title":"B"}],"next":"c1"}""",
        )!!
        val feed = NewsFeed(first.items, first.next)
        assertEquals("c1", feed.next)
        val second = News.parse("""{"version":1,"items":[{"id":"8","at":80,"title":"B"},{"id":"7","at":70,"title":"C"}],"next":"c2"}""")!!
        val more = feed.plus(second)
        assertEquals(listOf("9", "8", "7"), more.all.map { it.id })
        assertEquals("c2", more.next)
        val last = more.plus(News.Page(emptyList(), null))
        assertNull(last.next)
        val left = last.firstOnly()
        assertEquals(listOf("9", "8"), left.all.map { it.id })
        assertEquals("c1", left.next)
    }

    @Test
    fun postDates() {
        val utc = java.time.ZoneId.of("UTC")
        // 2026-11-26 12:00 UTC.
        val now = 1_795_694_400_000L
        assertEquals("Сегодня, 09:05", Fmt.postDate(1_795_683_900, now, utc))
        assertEquals("Вчера, 23:59", Fmt.postDate(1_795_651_140, now, utc))
        assertEquals("3 ноября", Fmt.postDate(1_793_707_200, now, utc))
        assertEquals("31 декабря 2025", Fmt.postDate(1_767_182_400, now, utc))
        // The day is the PC's: the same moment is "today" further east.
        assertEquals("Сегодня, 02:59", Fmt.postDate(1_795_651_140, now, java.time.ZoneId.of("Europe/Moscow")))
    }

    // ------------------------------------------------------------ over the network

    /** A feed on 127.0.0.1 that records what it was asked. */
    private class Feed : AutoCloseable {
        class Asked(val uri: String, val headers: Map<String, String>)

        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val asked = CopyOnWriteArrayList<Asked>()
        @Volatile var answer: (HttpExchange) -> Unit = { it.send(200, PAGE, "\"v1\"") }

        init {
            server.createContext("/") { ex ->
                asked += Asked(ex.requestURI.toString(), ex.requestHeaders.mapKeys { it.key.lowercase() }.mapValues { it.value.joinToString(",") })
                try { answer(ex) } finally { ex.close() }
            }
            server.start()
        }

        val port: Int get() = server.address.port
        fun url(path: String = "/titan/v1/news"): HttpUrl = "http://127.0.0.1:$port$path".toHttpUrl()
        override fun close() = server.stop(0)
    }

    private val client get() = NewsClient(File(tmp.root, "news.json"))

    @Test
    fun asksWithOurUserAgentAndPlatformOnly() {
        Feed().use { feed ->
            val r = client.first(feed.url(), 0)
            assertEquals(listOf("2", "1"), (r as NewsClient.First.Changed).page.items.map { it.id })
            val asked = feed.asked.single()
            assertEquals(Config.TITAN_UA, asked.headers["user-agent"])
            assertEquals("Windows", asked.headers["x-device-os"])
            assertNull(asked.headers["if-none-match"])
            // Nothing about the device or the key: OkHttp's own connection headers only.
            assertEquals(setOf("user-agent", "x-device-os", "host", "connection", "accept-encoding"), asked.headers.keys)
            // The answer's Date: for the first fetch's baseline.
            assertTrue(r.date!! > System.currentTimeMillis() / 1000 - 600)
        }
    }

    @Test
    fun theEtagGoesBackOnlyToItsOwnUrlWhileItsFileIsThere() {
        Feed().use { feed ->
            val c = client
            assertTrue(c.first(feed.url(), 0) is NewsClient.First.Changed)
            assertEquals("\"v1\"", c.cache!!.etag)
            feed.answer = { it.sendResponseHeaders(304, -1) }
            assertTrue(c.first(feed.url(), 0) is NewsClient.First.Same)
            assertEquals("\"v1\"", feed.asked.last().headers["if-none-match"])
            // Kept across a restart: the same file, the same ETag.
            val again = client
            assertEquals(listOf("2", "1"), again.cache!!.page.items.map { it.id })
            assertTrue(again.first(feed.url(), 0) is NewsClient.First.Same)
            assertEquals("\"v1\"", feed.asked.last().headers["if-none-match"])
            // Another address (a new titan-config-url): asked without it.
            feed.answer = { it.send(200, PAGE, "\"v2\"") }
            assertTrue(again.first(feed.url("/panel/titan/v1/news"), 0) is NewsClient.First.Changed)
            assertNull(feed.asked.last().headers["if-none-match"])
            // The cache file gone: none either.
            File(tmp.root, "news.json").delete()
            again.first(feed.url("/panel/titan/v1/news"), 0)
            assertNull(feed.asked.last().headers["if-none-match"])
        }
    }

    @Test
    fun a304BringsTheAnswersDateToo() {
        Feed().use { feed ->
            val c = client
            c.first(feed.url(), 0)
            feed.answer = { it.sendResponseHeaders(304, -1) }
            // A first baseline can be set on a 304 too (state.json lost, news.json kept): a PC
            // clock that runs ahead is capped by the server's Date there as well.
            val date = (c.first(feed.url(), 0) as NewsClient.First.Same).date
            assertNotNull(date)
            assertTrue(Math.abs(date!! - System.currentTimeMillis() / 1000) < 600)
        }
    }

    @Test
    fun showMoreNeverSendsTheEtag() {
        Feed().use { feed ->
            val c = client
            c.first(feed.url(), 0)
            feed.answer = { it.send(200, """{"version":1,"items":[{"id":"0","at":1,"title":"Старая"}]}""", null) }
            val r = c.older(feed.url(), "MTAuMQ", 0)
            assertEquals(listOf("0"), (r as NewsClient.Older.Ok).page.items.map { it.id })
            assertEquals("/titan/v1/news?before=MTAuMQ", feed.asked.last().uri)
            assertNull(feed.asked.last().headers["if-none-match"])
            // A cursor the server refuses.
            feed.answer = { it.send(400, "bad cursor", null) }
            assertEquals(400, (c.older(feed.url(), "x", 0) as NewsClient.Older.Failed).code)
            // The first page stays what it was.
            assertEquals(listOf("2", "1"), c.cache!!.page.items.map { it.id })
        }
    }

    @Test
    fun anOlderTitanControlKeepsTheCache() {
        Feed().use { feed ->
            val c = client
            c.first(feed.url(), 0)
            feed.answer = { it.send(404, "404 page not found", null) }
            assertEquals(NewsClient.First.Gone, c.first(feed.url(), 0))
            assertEquals(listOf("2", "1"), c.cache!!.page.items.map { it.id })
            assertEquals("\"v1\"", client.cache!!.etag)
            // Not a feed, a server error: the same.
            feed.answer = { it.send(200, "<html>oops</html>", "\"x\"") }
            assertTrue(c.first(feed.url(), 0) is NewsClient.First.Failed)
            feed.answer = { it.send(503, "", null) }
            assertTrue(c.first(feed.url(), 0) is NewsClient.First.Failed)
            assertEquals("\"v1\"", client.cache!!.etag)
        }
    }

    @Test
    fun aRedirectIsNotFollowed() {
        Feed().use { feed ->
            feed.answer = { ex ->
                if (ex.requestURI.path == "/titan/v1/news") {
                    ex.responseHeaders.add("Location", "http://127.0.0.1:${feed.port}/elsewhere")
                    ex.sendResponseHeaders(302, -1)
                } else ex.send(200, PAGE, null)
            }
            assertTrue(client.first(feed.url(), 0) is NewsClient.First.Failed)
            assertEquals(listOf("/titan/v1/news"), feed.asked.map { it.uri })
        }
    }

    @Test
    fun aBodyOver512KbIsDroppedWhileReading() {
        val big = """{"version":1,"items":[{"id":"1","at":10,"title":"T","text":"${"x".repeat(600 * 1024)}"}]}"""
        Feed().use { feed ->
            // Without a length (chunked): stopped at the cap, not read to the end.
            feed.answer = { ex ->
                ex.sendResponseHeaders(200, 0)
                ex.responseBody.use { it.write(big.toByteArray()) }
            }
            assertEquals(NewsClient.First.Failed("больше 512 КБ"), client.first(feed.url(), 0))
            // With its length.
            feed.answer = { it.send(200, big, "\"big\"") }
            assertEquals(NewsClient.First.Failed("больше 512 КБ"), client.first(feed.url(), 0))
            assertNull(client.cache)
        }
    }

    @Test
    fun noEtagWhenTheCacheCouldNotBeWritten() {
        Feed().use { feed ->
            // A folder that isn't there: news.json can't be written.
            val c = NewsClient(File(tmp.root, "missing/news.json"))
            val r = c.first(feed.url(), 0)
            // The page is shown all the same; its ETag isn't kept, so the next one asks in full.
            assertEquals(listOf("2", "1"), (r as NewsClient.First.Changed).page.items.map { it.id })
            assertNull(c.cache!!.etag)
            c.first(feed.url(), 0)
            assertNull(feed.asked.last().headers["if-none-match"])
        }
    }

    @Test
    fun anEtagThatCanNotBeSentBackIsNotKept() {
        Feed().use { feed ->
            feed.answer = { it.send(200, PAGE, "\"${"a".repeat(300)}\"") }
            val c = client
            c.first(feed.url(), 0)
            assertNull(c.cache!!.etag)
            c.first(feed.url(), 0)
            assertNull(feed.asked.last().headers["if-none-match"])
        }
    }

    @Test
    fun throughTheCoreWhenDirectFails() {
        val closed = ServerSocket(0).use { it.localPort }
        Feed().use { proxy ->
            // Direct to a port nobody listens on; the core's HTTP inbound (here the feed itself) passes it on.
            val r = client.first("http://127.0.0.1:$closed/titan/v1/news".toHttpUrl(), proxy.port)
            assertTrue(r is NewsClient.First.Changed)
            assertEquals("http://127.0.0.1:$closed/titan/v1/news", proxy.asked.single().uri)
            assertEquals("Windows", proxy.asked.single().headers["x-device-os"])
        }
        // Not connected: direct only.
        assertTrue(client.first("http://127.0.0.1:$closed/titan/v1/news".toHttpUrl(), 0) is NewsClient.First.Failed)
    }

    @Test
    fun aBrokenCacheFileIsNoCache() {
        File(tmp.root, "news.json").writeText("{not json")
        assertNull(client.cache)
        File(tmp.root, "news.json").writeText(JSONObject().put("url", "https://example.com/titan/v1/news").put("etag", "\"e\"").put("body", "<html>").toString())
        assertNull(client.cache)
    }

    private companion object {
        const val PAGE = """{"version":1,"items":[{"id":"2","at":20,"title":"Вторая"},{"id":"1","at":10,"title":"Первая"}],"next":"MTAuMQ"}"""

        fun HttpExchange.send(code: Int, body: String, etag: String?) {
            val bytes = body.toByteArray()
            responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            if (etag != null) responseHeaders.add("ETag", etag)
            sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) responseBody.use { it.write(bytes) }
        }
    }
}
