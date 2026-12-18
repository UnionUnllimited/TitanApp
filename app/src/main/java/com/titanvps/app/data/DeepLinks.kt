package com.titanvps.app.data

import com.titanvps.app.BuildConfig
import java.net.URI

/**
 * Turns an incoming link into a subscription URL, accepting only our own hosts.
 *
 * Supported forms:
 *  - `titan://import/https://sub.host/abc`            (cabinet button, url appended)
 *  - `titanvps://import?url=https%3A%2F%2Fsub.host%2Fabc`
 *  - `https://sub.host/abc`                            (Android App Link)
 */
class DeepLinks(private val allowedHosts: Set<String>) {

    fun extractSubscriptionUrl(link: String): String? = SubscriptionImport.parse(link, ::isAllowed)

    fun isAllowed(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.rawUserInfo != null) return false
        val host = uri.host?.lowercase() ?: return false
        // Require at least a token in the path; the bare domain is not a subscription.
        if (uri.path.isNullOrEmpty() || uri.path == "/") return false
        return host in allowedHosts
    }

    companion object {
        fun parseHosts(csv: String): Set<String> =
            csv.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

        private val hosts = parseHosts(BuildConfig.SUB_HOSTS)
        private val mirrors = parseHosts(BuildConfig.SUB_MIRRORS).intersect(hosts)

        /** Accepting a new key domain doesn't make it a fallback for existing keys. */
        fun requestHosts(url: String): List<String> {
            val host = runCatching { URI(url).host?.lowercase() }.getOrNull()
                ?.takeIf { it in hosts } ?: return emptyList()
            return if (host in mirrors) listOf(host) + (mirrors - host) else listOf(host)
        }
    }
}
