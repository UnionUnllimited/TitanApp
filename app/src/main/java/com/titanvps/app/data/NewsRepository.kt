package com.titanvps.app.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.titanvps.app.BuildConfig
import com.titanvps.app.vpn.VpnStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * «Новости» from Titan Control (docs/BACKEND-NEWS.md): the first page cached in filesDir/news.json
 * with its ETag, so most requests end in a 304 without a body. What was read never leaves the
 * device: SharedPreferences "news" keep url, etag, fetchedAt, seenAt, baseline and notifiedAt, and
 * are kept across Выйти, as iOS keeps its config.
 *
 * Requests carry only the User-Agent, x-device-os and If-None-Match: no hwid, no device model, no
 * key. Direct first (the app is left out of its own tunnel); through the core's local HTTP inbound
 * if that fails while connected, as AccountApi.
 */
class NewsRepository(context: Context, private val subscription: () -> Subscription?) {

    /** How the last request went (Технический режим). */
    data class Diagnostics(
        val source: TitanControl.Source?,
        val etag: String?,
        val count: Int,
        /** ms; 0: never. */
        val fetchedAt: Long,
        val result: String?,
    )

    private val prefs = context.getSharedPreferences("news", Context.MODE_PRIVATE)
    private val cache = AtomicFile(File(context.filesDir, "news.json"))
    private val hosts = DeepLinks.parseHosts(BuildConfig.SUB_HOSTS)
    private val lock = Mutex()

    private val _feed = MutableStateFlow(loadCache())
    val feed: StateFlow<NewsFeed> = _feed.asStateFlow()

    /** The first page is being fetched (pull to refresh). */
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _loadingMore = MutableStateFlow(false)
    val loadingMore: StateFlow<Boolean> = _loadingMore.asStateFlow()

    /** The last fetch failed (no network, the server's error): said only while nothing is cached. */
    private val _failed = MutableStateFlow(false)
    val failed: StateFlow<Boolean> = _failed.asStateFlow()

    /** The URL and time (ms) of the last request, for the once-a-minute limit. */
    @Volatile private var lastTry: Pair<String, Long>? = null
    @Volatile private var lastResult: String? = null

    private val direct = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).callTimeout(10, TimeUnit.SECONDS)
        // Never on to another host (nor to the same one: the feed doesn't move).
        .followRedirects(false).followSslRedirects(false)
        .build()

    private fun place(): TitanControl.Place? =
        subscription()?.let { TitanControl.newsUrl(it.info.configUrl, it.url, hosts) }

    /**
     * The first page again. [force] (Новости opened): even if asked less than a minute ago.
     * [byHand] (pull to refresh): also within the 6 hours after a 404. true: it changed.
     */
    suspend fun refresh(force: Boolean = false, byHand: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val place = place() ?: return@withLock false
            val url = place.url.toString()
            val now = System.currentTimeMillis()
            if (!force && !byHand && lastTry?.let { it.first == url && now - it.second < MIN_INTERVAL_MS } == true) {
                return@withLock false
            }
            // An older Titan Control has no feed: asked again only after a while.
            val goneAt = prefs.getLong(KEY_GONE_AT, 0)
            if (!byHand && prefs.getString(KEY_GONE_URL, null) == url && now >= goneAt && now - goneAt < GONE_RETRY_MS) {
                return@withLock false
            }
            lastTry = url to now
            _refreshing.value = true
            try {
                fetchFirst(place.url, now)
            } finally {
                _refreshing.value = false
            }
        }
    }

    private fun fetchFirst(url: HttpUrl, now: Long): Boolean {
        val sameUrl = prefs.getString(KEY_URL, null) == url.toString()
        // If-None-Match only to the URL the cached page came from.
        val etag = News.etag(prefs.getString(KEY_ETAG, null))?.takeIf { sameUrl && cache.baseFile.exists() }
        return when (val r = fetch(url, etag)) {
            is Result.Ok -> {
                val page = News.parse(r.body)
                if (page == null) {
                    fail("не лента новостей (${r.body.size} Б)")
                    return false
                }
                val cached = runCatching { cache.write(r.body) }.onFailure { Log.w("Titan", "news cache: $it") }.isSuccess
                // Not written: no ETag either, or an older file would pass for this page.
                val edit = prefs.edit().putString(KEY_URL, url.toString()).putString(KEY_ETAG, r.etag.takeIf { cached })
                    .putLong(KEY_FETCHED_AT, now).remove(KEY_GONE_URL).remove(KEY_GONE_AT)
                var seenAt = prefs.getLong(KEY_SEEN_AT, 0)
                if (!prefs.contains(KEY_BASELINE)) {
                    // The first fetch: the last week is new; posts older than what is here now never notify.
                    val baseline = News.baseline(now / 1000, r.date?.let { it / 1000 })
                    seenAt = maxOf(seenAt, baseline)
                    edit.putLong(KEY_BASELINE, baseline).putLong(KEY_SEEN_AT, seenAt)
                        .putLong(KEY_NOTIFIED_AT, maxOf(prefs.getLong(KEY_NOTIFIED_AT, 0), page.items.maxOfOrNull { it.at } ?: 0))
                }
                edit.apply()
                // A changed first page: what «Показать ещё» added goes.
                _feed.update { NewsFeed(page.items, page.next, seenAt = maxOf(it.seenAt, seenAt)) }
                done("200, постов: ${page.items.size}")
                true
            }
            Result.NotModified -> {
                prefs.edit().putLong(KEY_FETCHED_AT, now).remove(KEY_GONE_URL).remove(KEY_GONE_AT).apply()
                done("304")
                false
            }
            Result.Gone -> {
                // The cache stays (and its ETag stays the cached URL's).
                prefs.edit().putString(KEY_GONE_URL, url.toString()).putLong(KEY_GONE_AT, now).apply()
                done("404: новостей на сервере нет")
                false
            }
            is Result.Failed -> {
                fail(r.reason)
                false
            }
        }
    }

    /** «Показать ещё»: the next older page, kept in memory only. false: it didn't come. */
    suspend fun loadMore(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val cursor = _feed.value.next ?: return@withLock true
            val place = place() ?: return@withLock false
            _loadingMore.value = true
            try {
                val url = place.url.newBuilder().setQueryParameter("before", cursor).build()
                when (val r = fetch(url, null)) {
                    is Result.Ok -> {
                        val page = News.parse(r.body)
                        if (page == null) {
                            fail("не лента новостей")
                            return@withLock false
                        }
                        // Unless the first page was replaced meanwhile.
                        _feed.update { if (it.next == cursor) it.plus(page) else it }
                        done("200, ещё постов: ${page.items.size}")
                        true
                    }
                    is Result.Failed -> {
                        // A cursor the server refuses (400) is dropped: nothing more to show.
                        if (r.code == 400) _feed.update { if (it.next == cursor) it.copy(next = null) else it }
                        fail(r.reason)
                        false
                    }
                    else -> {
                        fail("нет страницы")
                        false
                    }
                }
            } finally {
                _loadingMore.value = false
            }
        }
    }

    /** Новости seen: everything on the first page is read. */
    fun markSeen() {
        val f = _feed.value
        val seen = News.seen(f.items, f.seenAt)
        if (seen == f.seenAt) return
        prefs.edit().putLong(KEY_SEEN_AT, seen).apply()
        _feed.update { it.copy(seenAt = maxOf(it.seenAt, seen)) }
    }

    /** Новости closed: back to the first page alone. */
    fun dropOlder() = _feed.update { it.firstOnly() }

    /**
     * The post to notify about (the newest one neither seen nor notified yet), marked as
     * notified; null: none.
     */
    fun takeNotification(): NewsItem? {
        val f = _feed.value
        val item = News.toNotify(f.items, f.seenAt, prefs.getLong(KEY_NOTIFIED_AT, 0)) ?: return null
        prefs.edit().putLong(KEY_NOTIFIED_AT, item.at).apply()
        return item
    }

    fun diagnostics(): Diagnostics = Diagnostics(
        source = place()?.source,
        etag = prefs.getString(KEY_ETAG, null),
        count = _feed.value.items.size,
        fetchedAt = prefs.getLong(KEY_FETCHED_AT, 0),
        result = lastResult,
    )

    private fun done(result: String) {
        lastResult = result
        _failed.value = false
    }

    private fun fail(reason: String) {
        Log.w("Titan", "news: $reason")
        lastResult = "ошибка: $reason"
        _failed.value = true
    }

    private fun loadCache(): NewsFeed {
        val page = runCatching { News.parse(cache.readFully()) }.getOrNull()
        val seenAt = prefs.getLong(KEY_SEEN_AT, 0)
        return if (page == null) NewsFeed(seenAt = seenAt) else NewsFeed(page.items, page.next, seenAt = seenAt)
    }

    private fun AtomicFile.write(bytes: ByteArray) {
        val out = startWrite()
        try {
            out.write(bytes)
            finishWrite(out)
        } catch (e: IOException) {
            failWrite(out)
            throw e
        }
    }

    // ---------------------------------------------------------------- http

    private sealed interface Result {
        /** [date]: the answer's Date, ms. */
        class Ok(val body: ByteArray, val etag: String?, val date: Long?) : Result
        data object NotModified : Result
        data object Gone : Result
        class Failed(val reason: String, val code: Int = 0) : Result
    }

    /** Direct, then through the VPN if the network failed (not when the server answered). */
    private fun fetch(url: HttpUrl, etag: String?): Result {
        var last: Result = Result.Failed("нет соединения")
        for (client in listOfNotNull(direct, viaVpn())) {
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
            .header("User-Agent", UserAgent.titan)
            .header("x-device-os", "Android")
            .apply { if (etag != null) header("If-None-Match", etag) }
            .build()
        client.newCall(request).execute().use { r ->
            return when {
                r.code == 304 -> Result.NotModified
                r.code == 404 -> Result.Gone
                r.code != 200 -> Result.Failed("HTTP ${r.code}", r.code)
                r.body.contentLength() > News.MAX_BYTES -> Result.Failed("больше 512 КБ")
                else -> {
                    val source = r.body.source()
                    // More than the cap: dropped whole, without reading the rest.
                    if (source.request(News.MAX_BYTES + 1L)) Result.Failed("больше 512 КБ")
                    else Result.Ok(source.readByteArray(), News.etag(r.header("ETag")), r.headers.getDate("Date")?.time)
                }
            }
        }
    }

    private fun viaVpn(): OkHttpClient? {
        val lp = VpnStatus.localProxy ?: return null
        return direct.newBuilder()
            .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", lp.port)))
            .proxyAuthenticator { _, response ->
                response.request.newBuilder().header("Proxy-Authorization", Credentials.basic(lp.user, lp.password)).build()
            }
            .build()
    }

    private companion object {
        const val KEY_URL = "url"
        const val KEY_ETAG = "etag"
        const val KEY_FETCHED_AT = "fetchedAt"
        const val KEY_SEEN_AT = "seenAt"
        const val KEY_BASELINE = "baseline"
        const val KEY_NOTIFIED_AT = "notifiedAt"
        /** The feed that last answered 404 (an older Titan Control), and when. */
        const val KEY_GONE_URL = "goneUrl"
        const val KEY_GONE_AT = "goneAt"
        const val MIN_INTERVAL_MS = 60_000L
        const val GONE_RETRY_MS = 6 * 60 * 60_000L
    }
}
