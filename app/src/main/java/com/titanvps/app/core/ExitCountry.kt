package com.titanvps.app.core

import java.net.InetAddress
import java.util.Locale
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

/** One BrowserLeaks report through the VPN. Never infer the exit from the selected server. */
internal data class ExitCountry(val ip: String, val country: String?) {
    companion object {
        private const val URL = "https://browserleaks.com/ip"
        private val countries = Locale.getISOCountries().toSet() + "XK"
        private val ipv6 = Regex("[0-9A-Fa-f:.]{2,45}")

        fun fetch(client: OkHttpClient, userAgent: String): ExitCountry? {
            val request = Request.Builder().url(URL)
                .header("User-Agent", userAgent)
                .header("Cache-Control", "no-cache")
                .build()
            return client.newCall(request).execute().use { r ->
                if (!r.isSuccessful || r.request.url != request.url) return null
                parse(r.peekBody(128L * 1024).string())
            }
        }

        // Parse just the main address. Flags elsewhere may refer to another IP or its registrar.
        fun parse(html: String): ExitCountry? {
            val doc = Jsoup.parse(html)
            val client = doc.selectFirst("#client-ipv4[data-ip], #client-ipv6[data-ip]") ?: return null
            val ip = client.attr("data-ip").trim()
            if (!isAddress(ip)) return null
            val iso = client.attr("data-iso_code").ifBlank {
                doc.getElementById("lookup-flag")?.attr("data-iso_code").orEmpty()
            }
            return ExitCountry(ip, iso.trim().uppercase(Locale.ROOT).takeIf { it in countries })
        }

        private fun isAddress(ip: String): Boolean {
            if (':' in ip) return ipv6.matches(ip) && runCatching { InetAddress.getByName(ip) }.isSuccess
            val parts = ip.split('.')
            return parts.size == 4 && parts.all { part ->
                part.length in 1..3 && part.all { it in '0'..'9' } && part.toInt() <= 255
            }
        }
    }
}
