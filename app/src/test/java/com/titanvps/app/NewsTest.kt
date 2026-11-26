package com.titanvps.app

import com.titanvps.app.data.News
import com.titanvps.app.data.NewsAction
import com.titanvps.app.data.NewsFeed
import okhttp3.Request
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NewsTest {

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
    fun badItemsAreDroppedOneByOne() {
        val page = News.parse(
            """
            {"version":1,"items":[
              {"id":"ok1","at":100,"title":"Хорошая"},
              {"id":7,"at":100,"title":"id не строка"},
              {"at":100,"title":"без id"},
              {"id":"","at":100,"title":"пустой id"},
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
    fun titleOnOneLineTextAsSent() {
        val item = News.parse(
            """{"version":1,"items":[{"id":"1","at":10,"title":" Две\nстроки ","text":"Раз\r\n\r\nдва\n\n"}]}""",
        )!!.items.single()
        assertEquals("Две строки", item.title)
        assertEquals("Раз\n\nдва", item.text)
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
            """{"type":"url","value":"https://example.com/${"a".repeat(2048)}"}""",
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
        assertEquals(NewsAction.Url("https://example.com/a?b=1", false), action("""{"type":"url","value":"https://example.com/a?b=1"}"""))
        assertEquals(NewsAction.Url("https://example.com/", true), action("""{"type":"url","value":"https://example.com/","inApp":true}"""))
        // «HTTPS://» (the panel takes it) in lower case: Android matches the scheme case-sensitively.
        // The rest as sent.
        assertEquals(NewsAction.Url("https://Example.com/A?b=C", false), action("""{"type":"url","value":"HTTPS://Example.com/A?b=C"}"""))
        assertEquals(NewsAction.Url("https://example.com/pay?x=%2B", false), action("""{"type":"url","value":" Https://example.com/pay?x=%2B "}"""))
        // No user info (as the panel), no «\» (OkHttp reads it as «/», Android's Uri doesn't).
        assertNull(action("""{"type":"url","value":"https://user@example.com/"}"""))
        assertNull(action("""{"type":"url","value":"https://user:pass@example.com/"}"""))
        assertNull(action("""{"type":"url","value":"https://example.com\\@example.org/"}"""))
        assertEquals(NewsAction.Tariffs, action("""{"type":"tariffs"}"""))
        assertEquals(NewsAction.Packs, action("""{"type":"packs"}"""))
        assertEquals(NewsAction.Cabinet, action("""{"type":"cabinet"}"""))
        assertEquals(NewsAction.Support, action("""{"type":"support"}"""))
        assertEquals(NewsAction.Bot, action("""{"type":"bot","value":"ignored"}"""))
        assertEquals(NewsAction.Screen(NewsAction.Tab.HOME), action("""{"type":"screen","value":"route"}"""))
        assertEquals(NewsAction.Screen(NewsAction.Tab.SUBSCRIPTION), action("""{"type":"screen","value":"pass"}"""))
        assertEquals(NewsAction.Screen(NewsAction.Tab.PROFILE), action("""{"type":"screen","value":"profile"}"""))
        assertEquals(NewsAction.Copy("PROMO2026"), action("""{"type":"copy","value":"PROMO2026"}"""))
        // A deeplink does what the action of its name does.
        assertEquals(NewsAction.Tariffs, action("""{"type":"deeplink","value":"titanvps://tariffs"}"""))
        assertEquals(NewsAction.Screen(NewsAction.Tab.SUBSCRIPTION), action("""{"type":"deeplink","value":"titanvps://pass"}"""))
        assertEquals(NewsAction.Bot, action("""{"type":"deeplink","value":"TitanVPS://bot/"}"""))
        assertNull(action("""{"type":"deeplink","value":"titanvps://copy"}"""))
        assertNull(News.action(null))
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
    fun olderPagesAddedOnceAndDroppedOnClose() {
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
        val closed = last.firstOnly()
        assertEquals(listOf("9", "8"), closed.all.map { it.id })
        assertEquals("c1", closed.next)
    }
}
