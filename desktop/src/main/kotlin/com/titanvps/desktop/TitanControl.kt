package com.titanvps.desktop

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI

/**
 * Where Titan Control (the owner's panel behind the subscription hosts) is asked. Windows reads
 * only its «Новости» so far (as Android), not the config iOS reads.
 *
 * The address comes from the subscription's `titan-config-url` header, used only when it is https
 * on one of our own subscription hosts ([Config.HOSTS], as [Links.isAllowed]): stricter than iOS,
 * so no header can send the app's requests anywhere else. Without a usable header: the same path
 * on the subscription's own host, whose proxy passes all of /titan/ to Titan Control.
 */
object TitanControl {

    const val NEWS_PATH = "/titan/v1/news"

    /** Where the news address came from (Технический режим: the kind only, never the address). */
    enum class Source(val title: String) {
        HEADER("titan-config-url подписки"),
        SUBSCRIPTION("хост подписки"),
    }

    data class Place(val url: HttpUrl, val source: Source)

    /**
     * [raw] (the `titan-config-url` header) if it may be asked: https, no user info, one of
     * [hosts]. Nothing that two parsers could read as different hosts: a «\» (OkHttp takes it for
     * «/», Windows' own and java.net's don't), a fragment, an encoded «/» or «\», anything but
     * printable ASCII, a host ending in a dot; and java.net.URI must find the same host OkHttp does.
     */
    fun configUrl(raw: String?, hosts: Set<String> = Config.HOSTS): HttpUrl? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_URL } ?: return null
        if (text.any { it !in '!'..'~' || it == '\\' || it == '#' }) return null
        if (ENCODED_SLASH.containsMatchIn(text)) return null
        val url = text.toHttpUrlOrNull()?.takeIf { isOurs(it, hosts) } ?: return null
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        if (uri.rawUserInfo != null || uri.host?.lowercase() != url.host) return null
        return url
    }

    /**
     * The news feed: `news` resolved against the config URL (…/titan/v1/config → …/titan/v1/news),
     * else /titan/v1/news on the subscription's host (its port too); null when neither is ours.
     */
    fun newsUrl(configUrl: String?, subscriptionUrl: String?, hosts: Set<String> = Config.HOSTS): Place? {
        configUrl(configUrl, hosts)?.resolve("news")?.takeIf { isOurs(it, hosts) }?.let {
            return Place(it, Source.HEADER)
        }
        val text = subscriptionUrl?.trim()?.takeIf { '\\' !in it } ?: return null
        val sub = text.toHttpUrlOrNull()?.takeIf { isOurs(it, hosts) } ?: return null
        return sub.resolve(NEWS_PATH)?.takeIf { isOurs(it, hosts) }?.let { Place(it, Source.SUBSCRIPTION) }
    }

    /** https on one of [hosts], without user info (as [Links.isAllowed], any path). */
    fun isOurs(url: HttpUrl, hosts: Set<String> = Config.HOSTS): Boolean =
        url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.host.lowercase() in hosts

    private const val MAX_URL = 2048
    private val ENCODED_SLASH = Regex("%(2f|5c)", RegexOption.IGNORE_CASE)
}
