package com.titanvps.desktop

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Writes the configs «Раздельное туннелирование» gives into build/split-samples, for CI to
 * check with the bundled cores themselves (windows.yml: sing-box.exe check, xray.exe -test):
 * tun-*.json for sing-box, xray-*.json for xray.
 */
class SplitSamplesTest {
    private val dir = File("build/split-samples").absoluteFile
    private val logDir = File(dir, "logs").absolutePath.replace('\\', '/')
    private val apps = listOf(
        "game.exe", "Telegram.exe",
        "C:\\Program Files (x86)\\Steam\\",
        "C:\\Users\\Test\\AppData\\Local\\Discord\\",
        "D:\\Игры\\My.Game [beta]+\\game.exe",
    )
    /** «Российские приложения без VPN» on, with Russian programs found in their usual folders. */
    private val preset = Exclusions(apps.toSet()).effective(
        listOf(
            RuPrograms.Found("yandex-browser", "Яндекс Браузер", listOf("C:\\Users\\Test\\AppData\\Local\\Yandex\\YandexBrowser\\Application\\")),
            RuPrograms.Found("1c", "1С:Предприятие", listOf("C:\\Program Files (x86)\\1cv8\\", "C:\\Program Files\\1cv8\\")),
            RuPrograms.Found("vk", "VK", listOf("C:\\Program Files\\VK\\")),
        ),
    )

    /** A panel's row as the subscription sends it: our parsing makes the Server, as in the app. */
    private val server: Server = XrayConfigs.serversFromXrayJson(
        JSONObject()
            .put("remarks", "🇩🇪 Германия")
            .put("inbounds", JSONArray().put(JSONObject().put("tag", "socks").put("protocol", "socks").put("port", 10808)))
            .put("outbounds", JSONArray()
                .put(JSONObject().put("tag", "proxy").put("protocol", "socks")
                    .put("settings", JSONObject().put("servers", JSONArray().put(JSONObject().put("address", "192.0.2.30").put("port", 1080)))))
                .put(JSONObject().put("tag", "direct").put("protocol", "freedom"))
                .put(JSONObject().put("tag", "block").put("protocol", "blackhole")))
            .put("routing", JSONObject().put("domainStrategy", "IPIfNonMatch").put("rules", JSONArray()
                .put(JSONObject().put("type", "field").put("inboundTag", JSONArray().put("socks")).put("ip", JSONArray().put("geoip:private")).put("outboundTag", "direct"))
                .put(JSONObject().put("type", "field").put("domain", JSONArray().put("domain:example.org")).put("outboundTag", "direct"))))
            .toString(),
    ).single()

    private fun xray(bypass: List<String>) = XrayConfigs.buildProxyConfig(
        server.xrayJson, 10801, 10802, logDir, server.proxyTag, 10803, sniffingEnable = null, accessLog = false, bypassApps = bypass,
    )

    @Test
    fun writeSamples() {
        dir.mkdirs()
        File(dir, "logs").mkdirs()
        val samples = mapOf(
            "tun-exclude.json" to TunConfig.build(10801, AppSplit.of(true, "exclude", apps, emptyList()).apps, false, logDir),
            "tun-only.json" to TunConfig.build(10801, AppSplit.of(true, "only", emptyList(), apps).apps, true, logDir),
            "tun-none.json" to TunConfig.build(10801, emptyList(), false, logDir),
            "xray-proxy-exclude.json" to xray(AppSplit.of(false, "exclude", apps, emptyList()).xrayBypass(tun = false)),
            "xray-tun.json" to xray(AppSplit.of(true, "exclude", apps, emptyList()).xrayBypass(tun = true)),
            "tun-preset.json" to TunConfig.build(10801, AppSplit.of(true, "exclude", preset, emptyList()).apps, false, logDir),
            "xray-proxy-preset.json" to xray(AppSplit.of(false, "exclude", preset, emptyList()).xrayBypass(tun = false)),
        )
        for ((name, text) in samples) {
            JSONObject(text) // JSON at least; the cores check the rest
            File(dir, name).writeText(text)
        }
        assertTrue(File(dir, "xray-proxy-exclude.json").readText().contains("\"process\""))
        assertTrue(File(dir, "xray-proxy-preset.json").readText().contains("C:/Program Files/1cv8/"))
    }
}
