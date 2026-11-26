package com.titanvps.app.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/** A post of Titan Control's news feed (docs/BACKEND-NEWS.md). */
data class NewsItem(
    /** Opaque and stable. */
    val id: String,
    /** Publish time, unix seconds; an edit never changes it. */
    val at: Long,
    /** Last edit after publishing, unix seconds; 0: never. Never makes a post unread again. */
    val edited: Long = 0,
    val pinned: Boolean = false,
    val title: String,
    /** Plain text with line breaks, shown as it is (no markup, no links). */
    val text: String = "",
    /** The button's text: only together with an [action] the app can run. */
    val button: String? = null,
    val action: NewsAction? = null,
)

/** What a post's button does; the same actions as the panel's blocks. */
sealed interface NewsAction {
    /** https only; [inApp] asks for the in-app browser, which Android has only for payments: the browser. */
    data class Url(val url: String, val inApp: Boolean) : NewsAction
    data object Tariffs : NewsAction
    data object Packs : NewsAction
    data object Cabinet : NewsAction
    data object Support : NewsAction
    data object Bot : NewsAction
    /** A tab: Главная, Подписка, Профиль. */
    data class Screen(val tab: Tab) : NewsAction
    data class Copy(val text: String) : NewsAction

    /** The feed's names (iOS's tabs): route → Главная, pass → Подписка, profile → Профиль. */
    enum class Tab(val wire: String) { HOME("route"), SUBSCRIPTION("pass"), PROFILE("profile") }
}

/**
 * The first page and what «Показать ещё» added. [older] lives in memory only and goes when the
 * first page changes or Новости closes.
 */
data class NewsFeed(
    val items: List<NewsItem> = emptyList(),
    /** The first page's cursor. */
    val firstNext: String? = null,
    val older: List<NewsItem> = emptyList(),
    /** Where «Показать ещё» goes on; null: nothing more. */
    val next: String? = firstNext,
    /** The newest `at` the user has seen. */
    val seenAt: Long = 0,
) {
    val all: List<NewsItem> get() = items + older
    val unread: Int get() = News.unread(items, seenAt).size

    /** An older page added under what is shown (a post already there isn't shown twice). */
    fun plus(page: News.Page): NewsFeed {
        val shown = all.mapTo(HashSet()) { it.id }
        return copy(older = older + page.items.filter { it.id !in shown }, next = page.next)
    }

    /** Back to the first page alone (Новости closed). */
    fun firstOnly(): NewsFeed = copy(older = emptyList(), next = firstNext)
}

/**
 * The feed's JSON (version 1, docs/BACKEND-NEWS.md), read leniently as iOS reads the config:
 * unknown fields are ignored, a bad item is dropped on its own, an action the app doesn't know (or
 * a bad value) keeps the post without its button. And unread: what is new since [seenAt].
 */
object News {

    /** Bigger bodies are dropped as a whole. */
    const val MAX_BYTES = 512 * 1024

    /** A new install shows the posts of the last week as unread. */
    const val NEW_INSTALL_SEC = 7 * 86_400L

    private const val MAX_ID = 128
    private const val MAX_URL = 2048
    private const val MAX_COPY = 200
    private const val MAX_CURSOR = 64
    private const val MAX_ETAG = 256

    data class Page(val items: List<NewsItem>, val next: String?)

    fun parse(body: String): Page? = parse(body.toByteArray(Charsets.UTF_8))

    /** null: not a feed (too big, not JSON, no version, no items). */
    fun parse(body: ByteArray): Page? {
        if (body.size > MAX_BYTES) return null
        val o = runCatching { JSONObject(String(body, Charsets.UTF_8)) }.getOrNull() ?: return null
        val version = wholeNumber(o.opt("version")) ?: return null
        if (version < 1) return null
        val arr = o.opt("items") as? JSONArray ?: return null
        val items = (0 until arr.length()).mapNotNull { item(arr.opt(it) as? JSONObject) }.distinctBy { it.id }
        val next = (o.opt("next") as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_CURSOR }
        return Page(items, next)
    }

    /** null: no string id, whole-number at or string title. */
    internal fun item(o: JSONObject?): NewsItem? {
        o ?: return null
        val id = (o.opt("id") as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_ID } ?: return null
        val at = wholeNumber(o.opt("at"))?.takeIf { it > 0 } ?: return null
        // One line, whatever the panel sent.
        val title = (o.opt("title") as? String)?.replace(Regex("\\s*[\\r\\n]+\\s*"), " ")?.trim()
            ?.takeIf { it.isNotEmpty() } ?: return null
        val text = (o.opt("text") as? String)?.replace("\r\n", "\n")?.trimEnd().orEmpty()
        val button = (o.opt("button") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val action = action(o.opt("action") as? JSONObject)
        return NewsItem(
            id = id,
            at = at,
            edited = wholeNumber(o.opt("edited"))?.takeIf { it > at } ?: 0,
            pinned = o.opt("pinned") == true,
            title = title,
            text = text,
            button = button.takeIf { action != null },
            action = action.takeIf { button != null },
        )
    }

    /** null: unknown, or a value it can't use. */
    fun action(o: JSONObject?): NewsAction? {
        val type = (o?.opt("type") as? String)?.trim()?.lowercase() ?: return null
        val value = o.opt("value") as? String
        return when (type) {
            "url" -> value?.trim()?.takeIf { it.length <= MAX_URL }?.let(::httpsUrl)
                ?.let { NewsAction.Url(it, o.opt("inApp") == true) }
            "screen" -> NewsAction.Tab.entries.firstOrNull { it.wire == value?.trim()?.lowercase() }?.let(NewsAction::Screen)
            "copy" -> value?.takeIf { it.isNotBlank() && it.length <= MAX_COPY }?.let(NewsAction::Copy)
            // titanvps://<place>: does what the action of that name does, never anything else
            // (no titanvps://import from a post).
            "deeplink" -> deeplink(value)
            else -> named(type)
        }
    }

    private fun named(type: String): NewsAction? = when (type) {
        "tariffs" -> NewsAction.Tariffs
        "packs" -> NewsAction.Packs
        "cabinet" -> NewsAction.Cabinet
        "support" -> NewsAction.Support
        "bot" -> NewsAction.Bot
        else -> null
    }

    /**
     * The address a `url` button opens, or null. «https» in lower case: Android matches a link's
     * scheme case-sensitively, so «HTTPS://…», which the panel accepts, would find no browser and
     * open the bot instead. No user info (the panel refuses it too), and no «\», which OkHttp and
     * browsers read as «/» but Android's Uri doesn't.
     */
    private fun httpsUrl(raw: String): String? {
        val url = raw.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() || '\\' in raw) return null
        if (!raw.startsWith("https:", ignoreCase = true)) return null
        return "https:" + raw.substring("https:".length)
    }

    private fun deeplink(value: String?): NewsAction? {
        val v = value?.trim() ?: return null
        if (!v.startsWith("titanvps://", ignoreCase = true)) return null
        val place = v.substring("titanvps://".length).removeSuffix("/").lowercase()
        return NewsAction.Tab.entries.firstOrNull { it.wire == place }?.let(NewsAction::Screen) ?: named(place)
    }

    /**
     * An ETag that can be sent back as If-None-Match, or null: printable ASCII, at most 256
     * characters. OkHttp reads any header but refuses to send a value with other characters
     * (IllegalArgumentException, not an IOException), so a kept one would fail every later fetch,
     * and crash the app where the fetch is launched on opening it.
     */
    fun etag(raw: String?): String? =
        raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_ETAG && it.all { c -> c in ' '..'~' } }

    /** An integer JSON number (not 1.5, not "1"). */
    private fun wholeNumber(v: Any?): Long? = when (v) {
        is Int -> v.toLong()
        is Long -> v
        else -> null
    }

    // ---------------------------------------------------------------- unread

    /**
     * seenAt on the first successful fetch: the last week counts as unread. [serverSec] (the
     * answer's Date) caps a device clock that runs ahead: seenAt never goes back, so a baseline in
     * the future would keep every post published before it from ever being new or notified.
     */
    fun baseline(nowSec: Long, serverSec: Long? = null): Long = min(nowSec, serverSec ?: nowSec) - NEW_INSTALL_SEC

    /** The first page's posts published after [seenAt]; an edit doesn't count. */
    fun unread(items: List<NewsItem>, seenAt: Long): List<NewsItem> = items.filter { it.at > seenAt }

    /** seenAt once the user has looked at [items] (never back). */
    fun seen(items: List<NewsItem>, seenAt: Long): Long = max(seenAt, items.maxOfOrNull { it.at } ?: seenAt)

    /** The newest post neither seen nor notified yet: the one notification to raise. */
    fun toNotify(items: List<NewsItem>, seenAt: Long, notifiedAt: Long): NewsItem? =
        items.filter { it.at > max(seenAt, notifiedAt) }.maxByOrNull { it.at }

    /** The count on Профиль: «9+» from ten on; null for none. */
    fun badge(count: Int): String? = when {
        count <= 0 -> null
        count > 9 -> "9+"
        else -> "$count"
    }

    /** «1 новая», «3 новых» (TalkBack). */
    fun unreadLabel(count: Int): String {
        val n100 = count % 100
        return if (count % 10 == 1 && n100 != 11) "$count новая" else "$count новых"
    }
}
