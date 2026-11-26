package com.titanvps.desktop

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TUN («Весь компьютер»): the sing-box config «Раздельное туннелирование» gives. */
class TunConfigTest {
    private val ours = listOf("xray.exe", "sing-box.exe", "naive.exe", "mieru.exe", "Titan VPS.exe")
    private val apps = listOf("game.exe", "C:\\Program Files (x86)\\Steam\\", "D:\\Torrent\\qbittorrent.exe", "Discord.exe")

    private fun build(apps: Collection<String>, only: Boolean) = JSONObject(TunConfig.build(20001, apps, only, "C:/logs"))

    private fun JSONObject.routeRules() = getJSONObject("route").getJSONArray("rules").objects()
    private fun JSONObject.dnsRules() = getJSONObject("dns").getJSONArray("rules").objects()
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun JSONArray.strings() = (0 until length()).map { getString(it) }

    @Test
    fun ourCoresComeFirstInRoutesAndDnsWhateverIsPicked() {
        for (only in listOf(false, true)) for (picked in listOf(emptyList(), apps)) {
            val cfg = build(picked, only)
            val route = cfg.routeRules()
            assertEquals("sniff", route[0].getString("action"))
            assertEquals("hijack-dns", route[1].getString("action"))
            // The first rule that sends anything somewhere: our cores, alone, direct.
            val first = route.first { it.has("outbound") }
            assertEquals(ours, first.getJSONArray("process_name").strings())
            assertEquals("direct", first.getString("outbound"))
            assertEquals(setOf("process_name", "outbound"), first.keySet())
            // Then the LAN.
            assertTrue(route[3].getBoolean("ip_is_private"))
            val dns = cfg.dnsRules()
            assertEquals(ours, dns[0].getJSONArray("process_name").strings())
            assertEquals("local", dns[0].getString("server"))
        }
    }

    @Test
    fun excludedProgramsGoDirectAfterTheLanNamesAndPathsApart() {
        val cfg = build(apps, only = false)
        val route = cfg.routeRules()
        assertEquals(6, route.size)
        val names = route[4]
        assertEquals(listOf("game.exe", "Discord.exe"), names.getJSONArray("process_name").strings())
        assertEquals("direct", names.getString("outbound"))
        assertFalse(names.has("process_path_regex"))
        val paths = route[5]
        assertEquals(
            listOf("""(?i)^C:\\Program Files \(x86\)\\Steam\\""", """(?i)^D:\\Torrent\\qbittorrent\.exe$"""),
            paths.getJSONArray("process_path_regex").strings(),
        )
        assertEquals("direct", paths.getString("outbound"))
        assertFalse(paths.has("process_name"))
        assertEquals("proxy", cfg.getJSONObject("route").getString("final"))
        // Their own lookups (the few programs that don't ask Windows) skip the VPN too.
        val dns = cfg.dnsRules()
        assertEquals(3, dns.size)
        assertEquals(names.getJSONArray("process_name").strings(), dns[1].getJSONArray("process_name").strings())
        assertEquals(paths.getJSONArray("process_path_regex").strings(), dns[2].getJSONArray("process_path_regex").strings())
        assertTrue(dns.drop(1).all { it.getString("server") == "local" })
        assertEquals("remote", cfg.getJSONObject("dns").getString("final"))
    }

    @Test
    fun onlyThePickedProgramsGoThroughTheVpn() {
        val cfg = build(apps, only = true)
        val route = cfg.routeRules()
        assertEquals(6, route.size)
        assertEquals(listOf("game.exe", "Discord.exe"), route[4].getJSONArray("process_name").strings())
        assertEquals("proxy", route[4].getString("outbound"))
        assertEquals(2, route[5].getJSONArray("process_path_regex").length())
        assertEquals("proxy", route[5].getString("outbound"))
        assertEquals("direct", cfg.getJSONObject("route").getString("final"))
        // Every program's lookups through the VPN, as before (Windows' DNS service asks for all).
        assertEquals(1, cfg.dnsRules().size)
    }

    @Test
    fun nothingPickedGivesNoProgramRules() {
        for (only in listOf(false, true)) {
            val cfg = build(emptyList(), only)
            assertEquals(4, cfg.routeRules().size)
            assertEquals(1, cfg.dnsRules().size)
            assertEquals(if (only) "direct" else "proxy", cfg.getJSONObject("route").getString("final"))
        }
        // Names only, or paths only: just that rule.
        val names = build(listOf("game.exe"), only = false).routeRules()
        assertEquals(5, names.size)
        assertTrue(names[4].has("process_name"))
        val paths = build(listOf("C:\\Games\\"), only = false).routeRules()
        assertEquals(5, paths.size)
        assertEquals(listOf("""(?i)^C:\\Games\\"""), paths[4].getJSONArray("process_path_regex").strings())
    }

    @Test
    fun ourOwnAndUnreadableEntriesAreLeftOut() {
        // Our cores never go into the tunnel, not even when picked for «Только выбранные».
        val route = build(listOf("xray.exe", "D:\\Old\\sing-box.exe", "relative\\x.exe", "GAME.exe", "game.exe"), only = true).routeRules()
        assertEquals(5, route.size)
        assertEquals(listOf("GAME.exe"), route[4].getJSONArray("process_name").strings())
        assertEquals("proxy", route[4].getString("outbound"))
    }
}
