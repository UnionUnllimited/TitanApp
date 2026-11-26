package com.titanvps.desktop

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONParserConfiguration
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/** A post of Titan Control's «Новости» (Titan Control's docs/NEWS-CONTRACT.md, as on Android). */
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
    /** https only: the browser (Windows has no in-app browser, so `inApp` changes nothing). */
    data class Url(val url: String) : NewsAction
    /** Тарифы, the GB packs and the cabinet: all the in-app cabinet on Windows. */
    data object Tariffs : NewsAction
    data object Packs : NewsAction
    data object Cabinet : NewsAction
    data object Support : NewsAction
    data object Bot : NewsAction
    /** A section: Главная, Подписка, Профиль. */
    data class Screen(val tab: Tab) : NewsAction
    data class Copy(val text: String) : NewsAction

    /** The feed's names (iOS's tabs): route → Главная, pass → Подписка, profile → Профиль. */
    enum class Tab(val wire: String) { HOME("route"), SUBSCRIPTION("pass"), PROFILE("profile") }
}

/**
 * The first page and what «Показать ещё» added. [older] lives in memory only and goes when the
 * first page changes or Новости is left.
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

    /** Back to the first page alone (Новости left). */
    fun firstOnly(): NewsFeed = copy(older = emptyList(), next = firstNext)
}

/** What the device keeps about reading (state.json; never sent anywhere). */
data class NewsMarks(
    /** The newest `at` the user has seen. */
    val seenAt: Long = 0,
    /** seenAt set on the first fetch (now − 7 days); 0: no feed has come yet. */
    val baseline: Long = 0,
    /** The newest `at` a balloon was raised for (or would have been, with them off). */
    val notifiedAt: Long = 0,
)

/**
 * The feed's JSON (version 1), read leniently as iOS reads the config: unknown fields are
 * ignored, a bad item is dropped on its own, an action the app doesn't know (or a bad value)
 * keeps the post without its button. And unread: what is new since seenAt. Android's rules.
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

    /**
     * The latest `at` read (2100-01-01): no post is published later. One in milliseconds (a broken
     * server) would move seenAt and notifiedAt past every real post for good, as they never go
     * back; one past java.time's range would throw while Новости draws its date.
     */
    private const val MAX_AT = 4_102_444_800L

    /** A key twice in an object: the last one, as other JSON readers do, not the whole page refused. */
    private val lenient = JSONParserConfiguration().withOverwriteDuplicateKey(true)

    data class Page(val items: List<NewsItem>, val next: String?)

    fun parse(body: String): Page? = parse(body.toByteArray(Charsets.UTF_8))

    /** null: not a feed (too big, not JSON, no version, no items). */
    fun parse(body: ByteArray): Page? {
        if (body.size > MAX_BYTES) return null
        val o = runCatching { JSONObject(String(body, Charsets.UTF_8), lenient) }.getOrNull() ?: return null
        val version = wholeNumber(o.opt("version")) ?: return null
        if (version < 1) return null
        val arr = o.opt("items") as? JSONArray ?: return null
        val items = (0 until arr.length()).mapNotNull { item(arr.opt(it) as? JSONObject) }.distinctBy { it.id }
        val next = (o.opt("next") as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_CURSOR }
        return Page(items, next)
    }

    /** null: no string id, whole-number at (a time a post can have) or string title. */
    internal fun item(o: JSONObject?): NewsItem? {
        o ?: return null
        val id = (o.opt("id") as? String)?.takeIf { it.isNotBlank() && it.length <= MAX_ID } ?: return null
        val at = wholeNumber(o.opt("at"))?.takeIf { it in 1..MAX_AT } ?: return null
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
            "url" -> value?.trim()?.takeIf { it.length <= MAX_URL }?.let(::httpsUrl)?.let(NewsAction::Url)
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
     * The address a `url` button opens, or null: https («https» in lower case, as Android sends it
     * on), no user info (the panel refuses it too), no «\», which OkHttp reads as «/» but Windows'
     * browsers and java.net may not; and java.net.URI, which the browser is opened with, must
     * read it (a bad one would throw on the click) with the host OkHttp found.
     */
    private fun httpsUrl(raw: String): String? {
        val url = raw.toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() || '\\' in raw) return null
        if (!raw.startsWith("https:", ignoreCase = true)) return null
        val open = "https:" + raw.substring("https:".length)
        val uri = runCatching { URI(open) }.getOrNull() ?: return null
        if (uri.rawUserInfo != null || uri.host?.lowercase() != url.host) return null
        return open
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
     * (IllegalArgumentException, not an IOException), so a kept one would fail every later fetch.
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
     * answer's Date) caps a PC clock that runs ahead: seenAt never goes back, so a baseline in the
     * future would keep every post published before it from ever being new or notified.
     */
    fun baseline(nowSec: Long, serverSec: Long? = null): Long = min(nowSec, serverSec ?: nowSec) - NEW_INSTALL_SEC

    /**
     * [marks] once a first page came: the first time ever, the baseline (the last week unread)
     * and notifiedAt at the newest post there, so what is there already raises no balloon.
     */
    fun arrived(marks: NewsMarks, items: List<NewsItem>, nowSec: Long, serverSec: Long? = null): NewsMarks {
        if (marks.baseline != 0L) return marks
        val baseline = baseline(nowSec, serverSec)
        return NewsMarks(
            seenAt = max(marks.seenAt, baseline),
            baseline = baseline,
            notifiedAt = max(marks.notifiedAt, items.maxOfOrNull { it.at } ?: 0),
        )
    }

    /** The first page's posts published after [seenAt]; an edit doesn't count. */
    fun unread(items: List<NewsItem>, seenAt: Long): List<NewsItem> = items.filter { it.at > seenAt }

    /** seenAt once the user has looked at [items] (never back). */
    fun seen(items: List<NewsItem>, seenAt: Long): Long = max(seenAt, items.maxOfOrNull { it.at } ?: seenAt)

    /** The newest post neither seen nor notified yet: the one balloon to raise. */
    fun toNotify(items: List<NewsItem>, seenAt: Long, notifiedAt: Long): NewsItem? =
        items.filter { it.at > max(seenAt, notifiedAt) }.maxByOrNull { it.at }

    /** The count on «Новости»: «9+» from ten on; null for none. */
    fun badge(count: Int): String? = when {
        count <= 0 -> null
        count > 9 -> "9+"
        else -> "$count"
    }

    /** «1 новая», «3 новых» (screen readers). */
    fun unreadLabel(count: Int): String {
        val n100 = count % 100
        return if (count % 10 == 1 && n100 != 11) "$count новая" else "$count новых"
    }
}

/**
 * «Новости» over the network: the first page cached in news.json (with the URL it came from and
 * its ETag, in one file replaced in one step), so most requests end in a 304 without a body.
 * Requests carry only the User-Agent, x-device-os and If-None-Match: no hwid, no device model, no
 * key. Direct first (in TUN the app goes around its own tunnel); through the core's local HTTP
 * inbound if that fails while connected, as [Account.fetch]. Not for two callers at once.
 */
class NewsClient(private val file: File = File(AppPaths.dataDir, "news.json")) {

    /** The first page as cached: where it came from, its ETag (null: none to send), when, and the page. */
    data class Cache(val url: String, val etag: String?, val savedAt: Long, val page: News.Page)

    sealed interface First {
        /** A new first page; [date]: the answer's Date (seconds). */
        data class Changed(val page: News.Page, val date: Long?) : First
        /**
         * 304: what is cached is still the first page. [date]: the answer's Date (seconds), for a
         * baseline set only now (state.json lost while news.json stayed).
         */
        data class Same(val date: Long?) : First
        /** 404: an older Titan Control without news. */
        data object Gone : First
        data class Failed(val reason: String) : First
    }

    sealed interface Older {
        data class Ok(val page: News.Page) : Older
        /** [code]: the server's status (400: a cursor it refuses), 0: none. */
        data class Failed(val reason: String, val code: Int = 0) : Older
    }

    /** What is on disk (or, when news.json couldn't be written, in memory without its ETag). */
    @Volatile var cache: Cache? = load()
        private set

    private val direct = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).callTimeout(10, TimeUnit.SECONDS)
        // Never on to another host (nor to the same one: the feed doesn't move).
        .followRedirects(false).followSslRedirects(false)
        .build()

    /**
     * The first page at [url], with If-None-Match only if the cached page came from that same URL
     * and is there. [proxyPort]: the core's local HTTP inbound when connected, else 0.
     */
    fun first(url: HttpUrl, proxyPort: Int, nowMs: Long = System.currentTimeMillis()): First {
        // If-None-Match only to the URL the cached page came from, and only while its file is there.
        val etag = cache?.takeIf { it.url == url.toString() }?.etag?.takeIf { file.exists() }
        return when (val r = fetch(url, etag, proxyPort)) {
            is Result.Ok -> {
                val page = News.parse(r.body) ?: return First.Failed("не лента новостей (${r.body.size} Б)")
                val written = runCatching {
                    AtomicFile.write(file, encode(url.toString(), r.etag, nowMs, String(r.body, Charsets.UTF_8)))
                }.onFailure { System.err.println("news cache: $it") }.isSuccess
                // Not written: no ETag either, or the older file would pass for this page.
                cache = Cache(url.toString(), r.etag.takeIf { written }, nowMs, page)
                First.Changed(page, r.date)
            }
            is Result.NotModified -> if (etag != null) First.Same(r.date) else First.Failed("304 без If-None-Match")
            Result.Gone -> First.Gone
            is Result.Failed -> First.Failed(r.reason)
        }
    }

    /** «Показать ещё»: the page after [cursor], never with If-None-Match, kept in memory only. */
    fun older(url: HttpUrl, cursor: String, proxyPort: Int): Older {
        val page = url.newBuilder().setQueryParameter("before", cursor).build()
        return when (val r = fetch(page, null, proxyPort)) {
            is Result.Ok -> News.parse(r.body)?.let { Older.Ok(it) } ?: Older.Failed("не лента новостей")
            is Result.Failed -> Older.Failed(r.reason, r.code)
            Result.Gone -> Older.Failed("HTTP 404", 404)
            is Result.NotModified -> Older.Failed("HTTP 304", 304)
        }
    }

    private fun load(): Cache? = runCatching {
        val o = JSONObject(file.readText())
        val page = News.parse(o.getString("body")) ?: return null
        Cache(o.getString("url"), News.etag(o.optString("etag").ifEmpty { null }), o.optLong("savedAt"), page)
    }.getOrNull()

    private fun encode(url: String, etag: String?, savedAt: Long, body: String): String =
        JSONObject().put("url", url).put("etag", etag ?: "").put("savedAt", savedAt).put("body", body).toString()

    // ---------------------------------------------------------------- http

    private sealed interface Result {
        /** [date]: the answer's Date, seconds. */
        class Ok(val body: ByteArray, val etag: String?, val date: Long?) : Result
        class NotModified(val date: Long?) : Result
        data object Gone : Result
        class Failed(val reason: String, val code: Int = 0) : Result
    }

    /** Direct, then through the core's HTTP inbound if the network failed (not when the server answered). */
    private fun fetch(url: HttpUrl, etag: String?, proxyPort: Int): Result {
        var last: Result = Result.Failed("нет соединения")
        for (client in listOfNotNull(direct, viaCore(proxyPort))) {
            try {
                return call(client, url, etag)
            } catch (e: IOException) {
                last = Result.Failed(e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""))
            }
        }
        return last
    }

    private fun call(client: OkHttpClient, url: HttpUrl, etag: String?): Result {
        val request = Request.Builder().url(url)
            .header("User-Agent", Config.TITAN_UA)
            .header("x-device-os", "Windows")
            .apply { if (etag != null) header("If-None-Match", etag) }
            .build()
        client.newCall(request).execute().use { r ->
            return when {
                r.code == 304 -> Result.NotModified(r.date())
                r.code == 404 -> Result.Gone
                r.code != 200 -> Result.Failed("HTTP ${r.code}", r.code)
                r.body.contentLength() > News.MAX_BYTES -> Result.Failed("больше 512 КБ")
                else -> {
                    val source = r.body.source()
                    // More than the cap: dropped whole, without reading the rest.
                    if (source.request(News.MAX_BYTES + 1L)) Result.Failed("больше 512 КБ")
                    else Result.Ok(source.readByteArray(), News.etag(r.header("ETag")), r.date())
                }
            }
        }
    }

    /** The answer's Date, seconds. */
    private fun Response.date(): Long? = headers.getDate("Date")?.time?.div(1000)

    private fun viaCore(proxyPort: Int): OkHttpClient? =
        proxyPort.takeIf { it > 0 }?.let { direct.newBuilder().proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", it))).build() }
}
