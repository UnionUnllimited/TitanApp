package com.titanvps.app.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Where Titan Control (the owner's panel behind the subscription hosts) is asked. Android reads
 * only its news so far (docs/BACKEND-NEWS.md), not the config iOS reads.
 *
 * The address comes from the subscription's `titan-config-url` header, used only when it is https
 * on one of our own subscription hosts ([hosts], BuildConfig.SUB_HOSTS) — stricter than iOS, so no
 * header can send the app's requests anywhere else. Without a usable header: the same path on the
 * subscription's own host, whose proxy passes all of /titan/ to Titan Control.
 */
object TitanControl {

    const val CONFIG_PATH = "/titan/v1/config"
    const val NEWS_PATH = "/titan/v1/news"

    /** Where the news address came from (Технический режим). */
    enum class Source { HEADER, SUBSCRIPTION }

    data class Place(val url: HttpUrl, val source: Source)

    /** [raw] (the `titan-config-url` header) if it may be asked: https, no user info, one of [hosts]. */
    fun configUrl(raw: String?, hosts: Set<String>): HttpUrl? {
        val url = raw?.trim()?.takeIf { it.isNotEmpty() }?.toHttpUrlOrNull() ?: return null
        return url.takeIf { isOurs(it, hosts) }
    }

    /**
     * The news feed: `news` resolved against the config URL (…/titan/v1/config → …/titan/v1/news),
     * else /titan/v1/news on the subscription's host; null when neither is ours.
     */
    fun newsUrl(configUrl: String?, subscriptionUrl: String?, hosts: Set<String>): Place? {
        configUrl(configUrl, hosts)?.resolve("news")?.takeIf { isOurs(it, hosts) }?.let {
            return Place(it, Source.HEADER)
        }
        val sub = subscriptionUrl?.trim()?.toHttpUrlOrNull()?.takeIf { isOurs(it, hosts) } ?: return null
        return sub.resolve(NEWS_PATH)?.let { Place(it, Source.SUBSCRIPTION) }
    }

    /** https on one of [hosts], without user info (as DeepLinks.isAllowed, any path). */
    fun isOurs(url: HttpUrl, hosts: Set<String>): Boolean =
        url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.host.lowercase() in hosts
}
