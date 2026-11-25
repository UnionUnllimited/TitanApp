package com.titanvps.desktop

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The country Проверить соединение shows ([ExitCountry]): the flag of the server in use, for
 * АВТО the flag its servers share or the one at the exit's address; never Cloudflare's loc=.
 */
class ExitCountryTest {

    /** A node: the same VLESS REALITY outbound in every config it is in, whatever its tag. */
    private fun node(tag: String, address: String, port: Int = 443) = JSONObject()
        .put("tag", tag).put("protocol", "vless")
        .put("settings", JSONObject().put("vnext", JSONArray().put(JSONObject().put("address", address).put("port", port)
            .put("users", JSONArray().put(JSONObject().put("id", "user").put("encryption", "none"))))))
        .put("streamSettings", JSONObject().put("network", "tcp").put("security", "reality")
            .put("realitySettings", JSONObject().put("serverName", "www.example.com")))

    private fun row(remarks: String, vararg outbounds: JSONObject) = JSONObject().put("remarks", remarks)
        .put("outbounds", JSONArray().apply { outbounds.forEach { put(it) }; put(JSONObject().put("tag", "direct").put("protocol", "freedom")) })

    /** As АВТО: the catch-all rule goes to a balancer over the outbounds tagged "bal…". */
    private fun balancer(remarks: String, vararg outbounds: JSONObject) = row(remarks, *outbounds).put(
        "routing", JSONObject()
            .put("balancers", JSONArray().put(JSONObject().put("tag", "BAL").put("selector", JSONArray().put("bal"))))
            .put("rules", JSONArray()
                .put(JSONObject().put("type", "field").put("domain", JSONArray().put("regexp:\\.ru$")).put("outboundTag", "direct"))
                .put(JSONObject().put("type", "field").put("network", "tcp,udp").put("balancerTag", "BAL"))),
    )

    /** The servers as the app has them after parsing the subscription. */
    private fun subscription(vararg rows: JSONObject): List<Server> =
        XrayConfigs.serversFromXrayJson(JSONArray().apply { rows.forEach { put(it) } }.toString())

    private fun List<Server>.named(name: String) = first { it.name == name }

    private val noLookup: (List<String>) -> Map<String, List<String>> = { throw AssertionError("nothing to look up, asked for $it") }

    @Test
    fun aServerWithAFlagIsThatCountry() {
        val servers = subscription(
            row("🇳🇱 Нидерланды", node("proxy", "192.0.2.10")),
            row("🇩🇪 Германия", node("proxy", "198.51.100.20")),
            balancer("🇪🇺 Европа", node("bal", "192.0.2.10"), node("bal-2", "198.51.100.20")),
        )
        // Whatever address the sites see, or none (Cloudflare didn't answer).
        assertEquals("nl", ExitCountry.of(servers.named("🇳🇱 Нидерланды"), servers, "203.0.113.99", noLookup))
        assertEquals("de", ExitCountry.of(servers.named("🇩🇪 Германия"), servers, null, noLookup))
    }

    @Test
    fun aBalancerWithAFlagIsTheServerItGoesOutThrough() {
        val servers = subscription(
            row("🇳🇱 Нидерланды", node("proxy", "192.0.2.10")),
            row("🇩🇪 Германия", node("proxy", "198.51.100.20")),
            balancer("🇪🇺 Европа", node("bal", "192.0.2.10"), node("bal-2", "198.51.100.20")),
            // One of its nodes is the Netherlands' by that one's own row.
            balancer("🇩🇪 Германия и резерв", node("bal", "198.51.100.21"), node("bal-2", "192.0.2.10")),
            // Over nodes no row of their own has: its own flag names them before another balancer's.
            balancer("🇩🇪 Германия 2", node("bal", "198.51.100.22"), node("bal-2", "198.51.100.23")),
            balancer("🇪🇺 Европа 2", node("bal", "198.51.100.22"), node("bal-2", "198.51.100.23")),
        )
        val europe = servers.named("🇪🇺 Европа")
        assertEquals("de", ExitCountry.of(europe, servers, "198.51.100.20", noLookup))
        assertEquals("nl", ExitCountry.of(europe, servers, "192.0.2.10", noLookup))
        assertNull(ExitCountry.of(europe, servers, "203.0.113.99", noLookup))
        val reserve = servers.named("🇩🇪 Германия и резерв")
        assertEquals("nl", ExitCountry.of(reserve, servers, "192.0.2.10", noLookup))
        assertEquals("de", ExitCountry.of(reserve, servers, "198.51.100.21", noLookup))
        assertNull(ExitCountry.of(reserve, servers, null, noLookup))
        assertEquals("de", ExitCountry.of(servers.named("🇩🇪 Германия 2"), servers, null, noLookup))
        assertEquals("eu", ExitCountry.of(servers.named("🇪🇺 Европа 2"), servers, null, noLookup))
    }

    @Test
    fun aServerWithoutAFlagHasNone() {
        val servers = subscription(
            row("🇳🇱 Нидерланды", node("proxy", "192.0.2.10")),
            row("Резервный", node("proxy", "192.0.2.10")),
        )
        // Not even as the same node as a row with a flag, the exit at its address.
        assertNull(ExitCountry.of(servers.named("Резервный"), servers, "192.0.2.10", noLookup))
    }

    @Test
    fun autoOverServersOfOneCountryIsThatCountry() {
        val servers = subscription(
            row("🇳🇱 Амстердам", node("proxy", "192.0.2.10")),
            row("🇳🇱 Роттердам", node("proxy", "192.0.2.11")),
            row("🇩🇪 Германия", node("proxy", "198.51.100.20")),
            balancer("⚡ АВТО", node("bal", "192.0.2.10"), node("bal-2", "192.0.2.11")),
        )
        val auto = servers.named("⚡ АВТО")
        // Nothing looked up, and the exit's address doesn't matter.
        assertEquals("nl", ExitCountry.of(auto, servers, "203.0.113.99", noLookup))
        assertEquals("nl", ExitCountry.of(auto, servers, null, noLookup))
    }

    @Test
    fun mixedAutoIsTheServerAtTheExitsAddress() {
        val servers = subscription(
            row("🇳🇱 Нидерланды", node("proxy", "192.0.2.10")),
            row("🇩🇪 Германия", node("proxy", "198.51.100.20")),
            balancer("⚡ АВТО", node("bal", "192.0.2.10"), node("bal-2", "198.51.100.20")),
            // The panel's row with a flag of its own: renamed «Безлимитные · все серверы», no flag.
            balancer("🇦🇱 👇БЕЗЛИМИТНЫЕ👇", node("bal-1", "198.51.100.20"), node("bal-2", "192.0.2.10")),
        )
        val auto = servers.named("⚡ АВТО")
        assertEquals("de", ExitCountry.of(auto, servers, "198.51.100.20", noLookup))
        assertEquals("nl", ExitCountry.of(auto, servers, "192.0.2.10", noLookup))
        val unlimited = servers.first { it.id == ServerGroups.UNLIMITED_ID }
        assertEquals("de", ExitCountry.of(unlimited, servers, "198.51.100.20", noLookup))
    }

    @Test
    fun aBalancersHostsAreLookedUpOnThisPcOnceAndOnlyThey() {
        val servers = subscription(
            row("🇳🇱 Нидерланды", node("proxy", "nl.example.com")),
            row("🇩🇪 Германия", node("proxy", "de.example.org")),
            row("🇫🇮 Финляндия", node("proxy", "fi.example.com")),
            balancer("⚡ АВТО", node("bal", "nl.example.com"), node("bal-2", "de.example.org"), node("bal-3", "192.0.2.30")),
        )
        val auto = servers.named("⚡ АВТО")
        val asked = mutableListOf<List<String>>()
        val lookup = { hosts: List<String> ->
            asked += hosts
            // fi.example.com isn't АВТО's: never asked for.
            mapOf("nl.example.com" to listOf("192.0.2.10"), "de.example.org" to listOf("2001:db8::5", "203.0.113.7"))
        }
        assertEquals("de", ExitCountry.of(auto, servers, "203.0.113.7", lookup))
        // Once, its hosts only (not the literal address, not other rows' hosts).
        assertEquals(listOf(listOf("nl.example.com", "de.example.org")), asked)
        // An IPv6 exit in another spelling.
        assertEquals("de", ExitCountry.of(auto, servers, "2001:0db8:0:0::5", lookup))
        // A host not resolved in time: no answer for it, nothing else is assumed.
        assertNull(ExitCountry.of(auto, servers, "203.0.113.7") { mapOf("nl.example.com" to listOf("192.0.2.10")) })
    }

    @Test
    fun serversOfDifferentCountriesAtTheExitsAddressAreNone() {
        val servers = subscription(
            row("🇳🇱 Нидерланды", node("proxy", "nl.example.com")),
            row("🇩🇪 Германия", node("proxy", "de.example.org")),
            row("🇳🇱 Нидерланды 2", node("proxy", "192.0.2.10", 8443)),
            balancer("⚡ АВТО", node("bal", "nl.example.com"), node("bal-2", "de.example.org"), node("bal-3", "192.0.2.10", 8443)),
        )
        val auto = servers.named("⚡ АВТО")
        // Both hosts on one address (a front, one machine) named as different countries: which one is unknown.
        val both = mapOf("nl.example.com" to listOf("203.0.113.7"), "de.example.org" to listOf("203.0.113.7"))
        assertNull(ExitCountry.of(auto, servers, "203.0.113.7") { both })
        // Two servers of one machine with the same flag: that country.
        val nlTwice = mapOf("nl.example.com" to listOf("192.0.2.10"), "de.example.org" to listOf("198.51.100.20"))
        assertEquals("nl", ExitCountry.of(auto, servers, "192.0.2.10") { nlTwice })
    }

    @Test
    fun noServerAtTheExitsAddressIsNone() {
        val servers = subscription(
            row("🇳🇱 Нидерланды", node("proxy", "192.0.2.10")),
            row("🇩🇪 Германия", node("proxy", "de.example.org")),
            balancer("⚡ АВТО", node("bal", "192.0.2.10"), node("bal-2", "de.example.org"), node("bal-3", "192.0.2.30")),
        )
        val auto = servers.named("⚡ АВТО")
        val lookup = { _: List<String> -> mapOf("de.example.org" to listOf("198.51.100.20")) }
        // An exit address none of its servers has (it leaves another way than it enters).
        assertNull(ExitCountry.of(auto, servers, "203.0.113.99", lookup))
        // A server it has but no row with a flag names.
        assertNull(ExitCountry.of(auto, servers, "192.0.2.30", lookup))
        // Cloudflare didn't answer.
        assertNull(ExitCountry.of(auto, servers, null, noLookup))
    }

    @Test
    fun cloudflaresCountryIsNeverUsed() {
        // A leased block's address that address databases put in Belarus.
        val trace = "fl=12f\nip=203.0.113.50\nts=1700000000.0\nvisit_scheme=https\nloc=BY\ntls=TLSv1.3\n"
        val ip = ConnectionCheck.exitIp(trace)
        assertEquals("203.0.113.50", ip)
        val servers = subscription(
            row("🇳🇱 Нидерланды", node("proxy", "192.0.2.10")),
            row("🇩🇪 Германия", node("proxy", "198.51.100.20")),
            row("Резервный", node("proxy", "203.0.113.50")),
            balancer("⚡ АВТО", node("bal", "192.0.2.10"), node("bal-2", "198.51.100.20")),
        )
        // The server's own country, or none: never BY.
        assertEquals("nl", ExitCountry.of(servers.named("🇳🇱 Нидерланды"), servers, ip, noLookup))
        assertNull(ExitCountry.of(servers.named("Резервный"), servers, ip, noLookup))
        assertNull(ExitCountry.of(servers.named("⚡ АВТО"), servers, ip, noLookup))
    }

    @Test
    fun aBalancersServerIsKnownByItsRowWhateverItsTagOrChain() {
        val fragment = JSONObject().put("tag", "frag").put("protocol", "freedom")
            .put("settings", JSONObject().put("fragment", JSONObject().put("packets", "tlshello")))
        val relayed = node("proxy", "192.0.2.40").put("streamSettings", node("x", "192.0.2.40").getJSONObject("streamSettings")
            .put("sockopt", JSONObject().put("dialerProxy", "relay")))
        val servers = subscription(
            // TCP Fast Open is turned on for this row only (its name), not in АВТО's copy.
            row("🇫🇮 Финляндия TFO", node("proxy", "192.0.2.40")),
            // The same node through a relay, named as the relay's country: an Обход, not looked at for АВТО.
            row("🇷🇺 Обход 1", relayed, node("relay", "198.51.100.60")),
            // A balancer row with a flag over nodes no row of their own has.
            balancer("🇩🇪 Германия", node("bal-de1", "198.51.100.21"), node("bal-de2", "198.51.100.22")),
            balancer(
                "⚡ АВТО",
                node("bal-1", "192.0.2.40").put("streamSettings", node("x", "192.0.2.40").getJSONObject("streamSettings")
                    .put("sockopt", JSONObject().put("dialerProxy", "frag"))),
                node("bal-2", "198.51.100.22"),
                fragment,
            ),
            balancer("⚡ АВТО Финляндия", node("bal", "192.0.2.40")),
        )
        assertEquals("fi", ExitCountry.of(servers.named("⚡ АВТО Финляндия"), servers, null, noLookup))
        val auto = servers.named("⚡ АВТО")
        assertEquals("fi", ExitCountry.of(auto, servers, "192.0.2.40", noLookup))
        assertEquals("de", ExitCountry.of(auto, servers, "198.51.100.22", noLookup))
    }

    @Test
    fun aRowOfOneServerNamesItBeforeABalancerRow() {
        val servers = subscription(
            row("🇳🇱 Нидерланды", node("proxy", "192.0.2.10")),
            row("🇩🇪 Германия", node("proxy", "198.51.100.20")),
            balancer("🇪🇺 Европа", node("bal", "192.0.2.10"), node("bal-2", "198.51.100.20")),
            balancer("⚡ АВТО", node("bal", "192.0.2.10"), node("bal-2", "198.51.100.20")),
        )
        assertEquals("nl", ExitCountry.of(servers.named("⚡ АВТО"), servers, "192.0.2.10", noLookup))
    }

    @Test
    fun aBalancerRowsSpareIsNotNamedByItsFlag() {
        // «🇩🇪 Германия» falls back to a spare when every German node looks dead; no row names the spare.
        val germany = balancer("🇩🇪 Германия", node("bal-de1", "198.51.100.21"), node("spare", "203.0.113.5"))
        germany.getJSONObject("routing").getJSONArray("balancers").getJSONObject(0).put("fallbackTag", "spare")
        val servers = subscription(
            germany,
            balancer("⚡ АВТО", node("bal-1", "198.51.100.21"), node("bal-2", "203.0.113.5")),
        )
        val auto = servers.named("⚡ АВТО")
        // Not all of one country for that, and the spare's country is unknown.
        assertNull(ExitCountry.of(auto, servers, null, noLookup))
        assertNull(ExitCountry.of(auto, servers, "203.0.113.5", noLookup))
        assertEquals("de", ExitCountry.of(auto, servers, "198.51.100.21", noLookup))
    }

    @Test
    fun aBalancersFallbackCanBePickedToo() {
        val config = balancer("⚡ АВТО", node("bal", "192.0.2.10"), node("spare", "198.51.100.20"))
        config.getJSONObject("routing").getJSONArray("balancers").getJSONObject(0).put("fallbackTag", "spare")
        val servers = subscription(
            row("🇳🇱 Нидерланды", node("proxy", "192.0.2.10")),
            row("🇩🇪 Германия", node("proxy", "198.51.100.20")),
            config,
        )
        val auto = servers.named("⚡ АВТО")
        // Not all of one country: Germany when every member looks dead.
        assertNull(ExitCountry.of(auto, servers, null, noLookup))
        assertEquals("de", ExitCountry.of(auto, servers, "198.51.100.20", noLookup))
        // The ping still measures its members only.
        assertEquals(listOf("bal"), XrayConfigs.pingTags(auto.xrayJson, auto.proxyTag))
    }

    @Test
    fun hostsNotLookedUpInTimeAreLeftOutAndTheCheckGoesOn() {
        val start = System.nanoTime()
        val found = ConnectionCheck.lookup(listOf("nl.example.com", "de.example.org", "fi.example.com"), ms = 300) { h ->
            when (h) {
                "nl.example.com" -> listOf("192.0.2.10")
                // A resolver that doesn't answer (DNS down or slow on this PC).
                "de.example.org" -> { Thread.sleep(20_000); listOf("198.51.100.20") }
                else -> throw java.net.UnknownHostException(h)
            }
        }
        val took = (System.nanoTime() - start) / 1_000_000
        assertEquals(mapOf("nl.example.com" to listOf("192.0.2.10")), found)
        assertTrue("took $took ms", took < 3_000)
        // More hosts than it looks up at once: each still within the time in all.
        val many = (1..40).map { "n$it.example.com" }
        val t0 = System.nanoTime()
        val slow = ConnectionCheck.lookup(many, ms = 300) { Thread.sleep(20_000); listOf("192.0.2.1") }
        assertTrue(slow.isEmpty())
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 3_000)
    }
}
