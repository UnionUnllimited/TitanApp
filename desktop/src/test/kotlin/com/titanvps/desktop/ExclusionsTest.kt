package com.titanvps.desktop

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The exclusion list with «Российские приложения без VPN», as Android keeps it, and what the cores get from it. */
class ExclusionsTest {
    private val local = "C:\\Users\\Test\\AppData\\Local"
    private val browser = RuPrograms.Found(
        "yandex-browser", "Яндекс Браузер", listOf("$local\\Yandex\\YandexBrowser\\Application\\"),
        "$local\\Yandex\\YandexBrowser\\Application\\browser.exe",
    )
    private val oneC = RuPrograms.Found("1c", "1С:Предприятие", listOf("C:\\Program Files (x86)\\1cv8\\", "C:\\Program Files\\1cv8\\"))
    private val found = listOf(browser, oneC)
    private val own = setOf("Telegram.exe", "D:\\Games\\Steam\\")

    @Test
    fun thePresetAddsTheRussianProgramsFoundButThoseSwitchedOff() {
        val all = own + browser.entries + oneC.entries
        assertEquals(all, Exclusions(own).effective(found))
        assertEquals(own + oneC.entries, Exclusions(own, ruOff = setOf("yandex-browser")).effective(found))
        assertEquals(own, Exclusions(own, ruBypass = false).effective(found))
        // Nothing found on this PC: the user's own only, as Android skips packages not installed.
        assertEquals(own, Exclusions(own).effective(emptyList()))
    }

    @Test
    fun aRussianProgramSwitchedOffIsRememberedAndDropsTheUsersOwnEntryForIt() {
        val e = Exclusions(own + "$local\\Yandex\\YandexBrowser\\Application\\browser.exe")
        assertTrue(e.isOn(browser))
        val off = e.withProgram(browser, on = false)
        assertEquals(setOf("yandex-browser"), off.ruOff)
        assertEquals(own, off.excluded)
        assertFalse(off.isOn(browser))
        assertTrue(off.isOn(oneC))
        val on = off.withProgram(browser, on = true)
        assertTrue(on.isOn(browser))
        assertEquals(emptySet<String>(), on.ruOff)
        assertEquals(own, on.excluded)
    }

    @Test
    fun withThePresetOffASwitchedOnProgramIsTheUsersOwn() {
        val e = Exclusions(own, ruBypass = false)
        assertFalse(e.isOn(oneC))
        val on = e.withProgram(oneC, on = true)
        assertTrue(on.isOn(oneC))
        assertEquals(own + oneC.entries, on.excluded)
        assertEquals(own + oneC.entries, on.effective(found))
        // A folder of more the user picked takes it too.
        assertTrue(Exclusions(setOf("D:\\Work\\"), ruBypass = false).isOn(RuPrograms.Found("saby", "Saby (СБИС)", listOf("D:\\Work\\Saby\\"))))
    }

    @Test
    fun switchingThePresetResetsWhatWasSwitchedInsideIt() {
        // As Android's setRuAppsBypass: none stays off, the user's own entries for them go, the rest stay.
        val e = Exclusions(own + oneC.entries + "browser.exe", ruBypass = true, ruOff = setOf("yandex-browser"))
        for (on in listOf(false, true)) {
            val next = e.withPreset(on, found)
            assertEquals(on, next.ruBypass)
            assertEquals(emptySet<String>(), next.ruOff)
            assertEquals(own, next.excluded)
        }
        assertEquals(own + browser.entries + oneC.entries, e.withPreset(true, found).effective(found))
        assertEquals(own, e.withPreset(false, found).effective(found))
    }

    @Test
    fun whatChangedAppliesAsThePageIsLeftHoweverButNotAsTheAppQuits() {
        var applied = 0
        val split = SplitApply { applied++ }
        // A look at the programs found others, the page closed: at once.
        split.changed()
        assertEquals(1, applied)
        // The page open: not yet, then as it is left, by «Назад» or by another tab alike.
        split.pageOpened()
        split.changed()
        assertEquals(1, applied)
        assertTrue(split.pageOpen)
        split.pageLeft()
        assertEquals(2, applied)
        assertFalse(split.pageOpen)
        split.pageLeft()
        assertEquals(2, applied)
        // Выйти with the page open, a look finishing on the way out: nothing reconnects.
        split.pageOpened()
        split.quit()
        split.pageLeft()
        split.changed()
        assertEquals(2, applied)
    }

    @Test
    fun technicalModeSaysThePresetInOneLineWithoutPaths() {
        assertEquals("включено · найдено 2 (yandex-browser, 1c) · мимо VPN 1", TechMode.ruProgramsLine(Exclusions(own, ruOff = setOf("1c")), found, only = false))
        assertEquals("выключено · найдено 0 · мимо VPN 0", TechMode.ruProgramsLine(Exclusions(own, ruBypass = false), emptyList(), only = false))
        assertEquals(
            "включено · найдено 2 (yandex-browser, 1c) · не действует: «Только выбранные»",
            TechMode.ruProgramsLine(Exclusions(own), found, only = true),
        )
    }

    // ------------------------------------------------------------ state.json

    @Test
    fun anOlderStateJsonHasThePresetOnAndNothingOff() {
        val old = StateJson.decode("""{"theme":"system","mode":"tun","excludedApps":["game.exe"],"vpnApps":[]}""")!!
        assertTrue(old.ruAppsBypass)
        assertEquals(emptySet<String>(), old.ruAppsOff)
        assertEquals(emptyList<RuPrograms.Found>(), old.ruFound)
        assertEquals(setOf("game.exe"), old.excludedApps)
    }

    @Test
    fun thePresetSurvivesStateJson() {
        val state = Repository.State(null, null, "system", excludedApps = own, ruAppsBypass = false, ruAppsOff = setOf("1c"), ruFound = found)
        val back = StateJson.decode(StateJson.encode(state))!!
        assertEquals(false, back.ruAppsBypass)
        assertEquals(setOf("1c"), back.ruAppsOff)
        assertEquals(found, back.ruFound)
        assertEquals(own, back.excludedApps)
    }

    // ------------------------------------------------------------ what the cores get

    private fun JSONArray.strings() = (0 until length()).map { getString(it) }

    @Test
    fun withThePresetOnTheCoresGetTheRussianProgramsFolders() {
        val tunSplit = AppSplit.of(true, "exclude", Exclusions(own).effective(found), emptyList())
        val tun = JSONObject(TunConfig.build(20001, tunSplit.apps, tunSplit.only, "C:/logs"))
        val rules = tun.getJSONObject("route").getJSONArray("rules")
        val paths = (0 until rules.length()).map { rules.getJSONObject(it) }.single { it.has("process_path_regex") }
        assertEquals("direct", paths.getString("outbound"))
        val regexes = paths.getJSONArray("process_path_regex").strings()
        for (folder in listOf(
            """(?i)^C:\\Users\\Test\\AppData\\Local\\Yandex\\YandexBrowser\\Application\\""",
            """(?i)^C:\\Program Files \(x86\)\\1cv8\\""",
            """(?i)^C:\\Program Files\\1cv8\\""",
        )) assertTrue(folder, folder in regexes)

        val server = XrayConfigs.serversFromXrayJson(
            JSONObject()
                .put("remarks", "Test")
                .put("outbounds", JSONArray()
                    .put(JSONObject().put("tag", "proxy").put("protocol", "socks")
                        .put("settings", JSONObject().put("servers", JSONArray().put(JSONObject().put("address", "192.0.2.30").put("port", 1080)))))
                    .put(JSONObject().put("tag", "direct").put("protocol", "freedom")))
                .toString(),
        ).single()
        val proxySplit = AppSplit.of(false, "exclude", Exclusions(own).effective(found), emptyList())
        val xray = XrayConfigs.buildProxyConfig(
            server.xrayJson, 10801, 10802, "C:/logs", server.proxyTag, 10803, bypassApps = proxySplit.xrayBypass(tun = false),
        )
        val xrayRules = JSONObject(xray).getJSONObject("routing").getJSONArray("rules")
        val process = (0 until xrayRules.length()).map { xrayRules.getJSONObject(it) }.single { it.has("process") }
        assertEquals(XrayConfigs.DIRECT_TAG, process.getString("outboundTag"))
        val values = process.getJSONArray("process").strings()
        for (folder in listOf("C:/Users/Test/AppData/Local/Yandex/YandexBrowser/Application/", "C:/Program Files (x86)/1cv8/", "C:/Program Files/1cv8/")) {
            assertTrue(folder, folder in values)
        }

        // Off: neither has them.
        val offSplit = AppSplit.of(true, "exclude", Exclusions(own, ruBypass = false).effective(found), emptyList())
        assertFalse(TunConfig.build(20001, offSplit.apps, offSplit.only, "C:/logs").contains("1cv8"))
        // «Только выбранные» (TUN): only the picked programs through the VPN, the preset doesn't apply.
        val only = AppSplit.of(true, "only", Exclusions(own).effective(found), setOf("Telegram.exe"))
        assertEquals(listOf("Telegram.exe"), only.apps)
    }
}
