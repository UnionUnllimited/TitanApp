package com.titanvps.desktop

import java.net.InetAddress
import org.json.JSONArray
import org.json.JSONObject

/**
 * The country Проверить соединение shows: the server's own, as the panel names it (the flag
 * its name starts with), never what an address database says about the exit (Cloudflare's
 * loc=): leased address blocks are placed where they were registered, Belarus or Ukraine for
 * a machine elsewhere. Plain JVM (no Compose, no network: [of] is handed its lookups), so
 * the rules are tested.
 */
internal object ExitCountry {
    /**
     * [server]'s country code ("nl"), or null: none shown, only the time.
     * - One server: its flag; none in its name: null.
     * - A balancer (АВТО, «Безлимитные · все серверы», a row with a flag over several): the flag
     *   of every server it can pick, if they all have one and the same; else that of the one
     *   whose own address is [exitIp] (Cloudflare's ip=), as written or as [lookup] resolves the
     *   balancer's own hosts on this PC (asked once, only then); several there with different
     *   flags, or none: null.
     * A balancer's server is known by the rows of the same tab (Страны / Обходы) with a flag
     * whose way out is that server ([key]): a row of that one server first, else the balancer's
     * own flag, else another balancer row with a flag over it («🇩🇪 Германия» over its nodes);
     * rows that disagree name none.
     * [servers]: the subscription's; [lookup]: hosts → their addresses (one not resolved in
     * time is missing).
     */
    fun of(server: Server, servers: List<Server>, exitIp: String?, lookup: (List<String>) -> Map<String, List<String>>): String? {
        val members = XrayConfigs.balancerMembers(server.xrayJson, fallback = true) ?: return flagOf(server)
        val exits = exits(server.xrayJson, members)
        val flags = flags(server, servers)
        // Every server it can pick is in one country.
        exits.map { flags[it.key] }.distinct().singleOrNull()?.let { return it }
        val ip = exitIp?.let(::literal) ?: return null
        val names = exits.mapNotNull { it.host }.filter { literal(it) == null }.distinct()
        val resolved = if (names.isEmpty()) emptyMap() else lookup(names)
        val there = exits.filter { e ->
            val host = e.host ?: return@filter false
            ip in (literal(host)?.let { listOf(it) } ?: resolved[host].orEmpty().mapNotNull(::literal))
        }
        // Several servers on that address: a country only if they all have its flag.
        return there.map { flags[it.key] }.distinct().singleOrNull()
    }

    private fun flagOf(server: Server): String? = ServerGroups.countryCode(ServerGroups.splitFlag(server.name).first)

    /** The flag of each server ([key]) the rows of [server]'s tab with one go out through. */
    private fun flags(server: Server, servers: List<Server>): Map<String, String?> {
        val group = ServerGroups.groupOf(server)
        val own = HashMap<String, MutableSet<String>>()
        val mine = HashMap<String, MutableSet<String>>()
        val over = HashMap<String, MutableSet<String>>()
        for (row in servers) {
            if (ServerGroups.isHidden(row) || ServerGroups.groupOf(row) != group) continue
            val flag = flagOf(row) ?: continue
            // A balancer row's flag names its members, not the spare it falls back to (any country).
            val members = XrayConfigs.balancerMembers(row.xrayJson)
            val into = if (members == null) own else if (row.id == server.id) mine else over
            for (e in exits(row.xrayJson, members ?: listOf(row.proxyTag))) into.getOrPut(e.key) { HashSet() } += flag
        }
        return (own.keys + mine.keys + over.keys).associateWith { (own[it] ?: mine[it] ?: over.getValue(it)).singleOrNull() }
    }

    /** One way out: which server ([key]) and that server's host. */
    private class Exit(val key: String, val host: String?)

    /** The outbounds [tags] of the config [json]. */
    private fun exits(json: String, tags: List<String>): List<Exit> {
        val outbounds = runCatching { JSONObject(json).optJSONArray("outbounds") }.getOrNull() ?: return emptyList()
        val byTag = (0 until outbounds.length()).mapNotNull { outbounds.optJSONObject(it) }.associateBy { it.optString("tag") }
        return tags.mapNotNull { byTag[it] }.map { Exit(key(it), host(it)) }
    }

    /**
     * Which server an outbound goes out through, whatever config it is in: the outbound without
     * its tag and what only says how this PC gets there (sockopt: a chain's first hop, a
     * fragment, TCP Fast Open; proxySettings, mux), its keys in order.
     */
    private fun key(outbound: JSONObject): String {
        val copy = JSONObject(outbound.toString())
        for (k in listOf("tag", "proxySettings", "mux")) copy.remove(k)
        copy.optJSONObject("streamSettings")?.remove("sockopt")
        return canonical(copy)
    }

    private fun canonical(v: Any?): String = when (v) {
        is JSONObject -> v.keySet().sorted().joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canonical(v.opt(it)) }
        is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canonical(v.opt(it)) }
        is String -> JSONObject.quote(v)
        else -> v.toString()
    }

    /** The host of an outbound's own server: vnext / servers, WireGuard's peer, the settings themselves. */
    private fun host(outbound: JSONObject): String? {
        val s = outbound.optJSONObject("settings") ?: return null
        val first = s.optJSONArray("vnext")?.optJSONObject(0) ?: s.optJSONArray("servers")?.optJSONObject(0)
        val address = (first?.opt("address") as? String)?.takeIf { it.isNotBlank() }
            ?: s.optJSONArray("peers")?.optJSONObject(0)?.optString("endpoint")?.takeIf { ':' in it }?.substringBeforeLast(':')
            ?: (s.opt("address") as? String)
        return address?.trim()?.removePrefix("[")?.removeSuffix("]")?.lowercase()?.takeIf { it.isNotEmpty() }
    }

    /** [host] in one spelling if it is an address (IPv6 in full), null for a name: nothing is looked up. */
    private fun literal(host: String): String? {
        val h = host.trim().removePrefix("[").removeSuffix("]").lowercase()
        if (IPV4.matches(h)) return h
        // Hex digits and colons only (dots for an IPv4 tail), not starting with a dot: InetAddress
        // reads it as an address and never looks it up.
        if (':' in h && h.first() != '.' && h.all { it.isDigit() || it in 'a'..'f' || it == ':' || it == '.' }) {
            return runCatching { InetAddress.getByName(h).hostAddress }.getOrNull()
        }
        return null
    }

    private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")
}
