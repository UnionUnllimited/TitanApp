package com.titanvps.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** «Новости»: what counts as unread and what raises a balloon (the same rules as Android). */
class NewsUnreadTest {

    private val day = 86_400L
    private val now = 1_800_000_000L

    private fun post(id: String, at: Long, edited: Long = 0) = NewsItem(id = id, at = at, edited = edited, title = "Пост $id")

    @Test
    fun aNewInstallSeesTheLastWeekAsUnread() {
        val seenAt = News.baseline(now)
        assertEquals(now - 7 * day, seenAt)
        val items = listOf(post("3", now - day), post("2", now - 6 * day), post("1", now - 8 * day))
        assertEquals(listOf("3", "2"), News.unread(items, seenAt).map { it.id })
        assertEquals(2, NewsFeed(items, seenAt = seenAt).unread)
    }

    @Test
    fun theFirstFeedSetsTheBaselineAndNoBalloonForWhatIsThere() {
        val items = listOf(post("3", now - day), post("2", now - 6 * day))
        val marks = News.arrived(NewsMarks(), items, now)
        assertEquals(NewsMarks(seenAt = now - 7 * day, baseline = now - 7 * day, notifiedAt = now - day), marks)
        // Unread, but not to be notified.
        assertEquals(2, News.unread(items, marks.seenAt).size)
        assertNull(News.toNotify(items, marks.seenAt, marks.notifiedAt))
        // Only once: a later feed changes nothing here.
        assertEquals(marks, News.arrived(marks, listOf(post("4", now + day)) + items, now + 2 * day))
        // A post after it raises one.
        assertEquals("4", News.toNotify(listOf(post("4", now + day)) + items, marks.seenAt, marks.notifiedAt)?.id)
        // An empty first feed: notifiedAt stays.
        assertEquals(NewsMarks(now - 7 * day, now - 7 * day, 0), News.arrived(NewsMarks(), emptyList(), now))
    }

    @Test
    fun aClockAheadOfTheServerDoesNotHideTheNextPosts() {
        // A month ahead: the server's Date counts, so a post published tomorrow is new.
        val seenAt = News.baseline(now + 30 * day, serverSec = now)
        assertEquals(now - 7 * day, seenAt)
        assertEquals(listOf("4"), News.unread(listOf(post("4", now + day)), seenAt).map { it.id })
        assertEquals(now - 7 * day, News.arrived(NewsMarks(), emptyList(), now + 30 * day, serverSec = now).seenAt)
        // Not ahead, or no Date: the PC's own clock.
        assertEquals(now - 7 * day, News.baseline(now, serverSec = now + 60))
        assertEquals(now - 7 * day, News.baseline(now, serverSec = null))
    }

    @Test
    fun aSeenAtAlreadyLaterStays() {
        // state.json had one (news.json lost): the baseline doesn't move it back.
        val marks = News.arrived(NewsMarks(seenAt = now), listOf(post("1", now - day)), now)
        assertEquals(now, marks.seenAt)
    }

    @Test
    fun openingMarksTheNewestAsSeen() {
        val items = listOf(post("2", now - 10), post("1", now - 100))
        val seen = News.seen(items, now - 7 * day)
        assertEquals(now - 10, seen)
        assertEquals(0, NewsFeed(items, seenAt = seen).unread)
        // A new post later is unread again.
        val later = listOf(post("3", now + 50)) + items
        assertEquals(listOf("3"), News.unread(later, seen).map { it.id })
    }

    @Test
    fun seenNeverGoesBack() {
        // The newest post taken down: what was seen stays seen.
        assertEquals(now, News.seen(listOf(post("1", now - 100)), now))
        assertEquals(now, News.seen(emptyList(), now))
    }

    @Test
    fun anEditDoesNotMakeAPostUnread() {
        val seen = now
        val edited = listOf(post("1", now - 100, edited = now + 3_600))
        assertEquals(0, News.unread(edited, seen).size)
        assertNull(News.toNotify(edited, seen, 0))
    }

    @Test
    fun oneBalloonForTheNewestNotYetNotified() {
        val items = listOf(post("3", now + 30), post("2", now + 20), post("1", now - 100))
        assertEquals("3", News.toNotify(items, seenAt = now - 7 * day, notifiedAt = now)?.id)
        // Once notified: nothing until a newer one.
        assertNull(News.toNotify(items, seenAt = now - 7 * day, notifiedAt = now + 30))
        // Seen in the app already: no balloon.
        assertNull(News.toNotify(items, seenAt = now + 30, notifiedAt = 0))
        assertNull(News.toNotify(emptyList(), 0, 0))
    }

    @Test
    fun onlyPostsOfTheFirstPageCount() {
        val feed = NewsFeed(listOf(post("2", now)), firstNext = "c", seenAt = now - day).plus(News.Page(listOf(post("1", now - 10)), null))
        assertEquals(1, feed.unread)
        assertEquals(2, feed.all.size)
    }

    @Test
    fun badgeAndLabel() {
        assertNull(News.badge(0))
        assertEquals("1", News.badge(1))
        assertEquals("9", News.badge(9))
        assertEquals("9+", News.badge(10))
        assertEquals("9+", News.badge(250))
        assertEquals("1 новая", News.unreadLabel(1))
        assertEquals("2 новых", News.unreadLabel(2))
        assertEquals("11 новых", News.unreadLabel(11))
        assertEquals("21 новая", News.unreadLabel(21))
    }

    @Test
    fun marksAndTheSwitchAreSaved() {
        val state = Repository.State(
            null, null, "system", newsSeenAt = now, newsBaseline = now - 7 * day, newsNotifiedAt = now + 5, newsNotify = false,
        )
        val back = StateJson.decode(StateJson.encode(state))!!
        assertEquals(now, back.newsSeenAt)
        assertEquals(now - 7 * day, back.newsBaseline)
        assertEquals(now + 5, back.newsNotifiedAt)
        assertEquals(false, back.newsNotify)
        // A state.json from before «Новости»: nothing seen yet, balloons on.
        val old = StateJson.decode("""{"theme":"system","selected":"","mode":"proxy","reminders":true}""")!!
        assertEquals(0L, old.newsSeenAt)
        assertEquals(0L, old.newsBaseline)
        assertEquals(0L, old.newsNotifiedAt)
        assertTrue(old.newsNotify)
    }
}
