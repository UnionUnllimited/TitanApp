package com.titanvps.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** «Раздельное туннелирование»'s rules: what state.json's entries mean and how they're written for the cores. */
class SplitTest {

    // ------------------------------------------------------------ entries

    @Test
    fun anEntryIsANameAFileOrAFolder() {
        assertEquals(AppRule.Name("chrome.exe"), AppRules.parse("chrome.exe"))
        assertEquals(AppRule.Name("Titan VPS.exe"), AppRules.parse("  Titan VPS.exe "))
        assertEquals(AppRule.Exe("C:\\Games\\app.exe"), AppRules.parse("C:\\Games\\app.exe"))
        assertEquals(AppRule.Folder("C:\\Games\\Steam\\"), AppRules.parse("C:\\Games\\Steam\\"))
        // Forward slashes and doubled ones are the same path.
        assertEquals(AppRule.Folder("D:\\Игры\\"), AppRules.parse("D:/Игры//"))
        assertEquals(AppRule.Exe("\\\\server\\share\\app.exe"), AppRules.parse("\\\\server\\share\\app.exe"))
        // Nothing, or a path that says nothing about where it is.
        assertNull(AppRules.parse(""))
        assertNull(AppRules.parse("   "))
        assertNull(AppRules.parse("Games\\app.exe"))
        assertNull(AppRules.parse("C:app.exe"))
        assertNull(AppRules.parse("\\Games\\app.exe"))
    }

    @Test
    fun aPickedFileOrFolderBecomesItsEntry() {
        assertEquals(AppRule.Exe("C:\\Program Files\\App\\app.exe"), AppRules.exe("C:/Program Files/App/app.exe"))
        assertEquals(AppRule.Folder("C:\\Program Files (x86)\\Steam\\"), AppRules.folder("C:\\Program Files (x86)\\Steam"))
        assertEquals(AppRule.Folder("C:\\Program Files (x86)\\Steam\\"), AppRules.folder("C:\\Program Files (x86)\\Steam\\"))
        assertEquals(AppRule.Folder("C:\\"), AppRules.folder("C:\\"))
        assertNull(AppRules.exe("app.exe"))
        assertEquals("app.exe", AppRules.fileName("C:\\Games\\app.exe"))
    }

    @Test
    fun aRuleCoversProgramsLetterCaseAside() {
        val name = AppRules.parse("chrome.exe")!!
        assertTrue(AppRules.covers(name, "Chrome.exe", null))
        assertFalse(AppRules.covers(name, "chromium.exe", "C:\\chrome.exe\\chromium.exe"))
        val exe = AppRules.parse("C:\\Games\\App\\app.exe")!!
        assertTrue(AppRules.covers(exe, "app.exe", "c:\\games\\app\\APP.EXE"))
        assertTrue(AppRules.covers(exe, "app.exe", "C:/Games/App/app.exe"))
        assertFalse(AppRules.covers(exe, "app.exe", "C:\\Games\\Other\\app.exe"))
        assertFalse(AppRules.covers(exe, "app.exe", null))
        val folder = AppRules.parse("C:\\Games\\Steam\\")!!
        assertTrue(AppRules.covers(folder, "cs2.exe", "C:\\Games\\Steam\\steamapps\\common\\cs2.exe"))
        assertTrue(AppRules.covers(folder, "steam.exe", "c:\\games\\steam\\steam.exe"))
        // A folder with a name that starts the same is another folder.
        assertFalse(AppRules.covers(folder, "x.exe", "C:\\Games\\SteamTools\\x.exe"))
    }

    @Test
    fun ourOwnCoresTheDiskAndOurFolderAreRefused() {
        val app = listOf("C:\\Users\\Test\\AppData\\Local\\Programs\\Titan VPS", "C:\\Users\\Test\\AppData\\Local\\Programs\\Titan VPS\\app\\resources")
        assertNotNull(AppRules.refusal(AppRules.parse("xray.exe")!!, app))
        assertNotNull(AppRules.refusal(AppRules.parse("TITAN VPS.EXE")!!, app))
        assertNotNull(AppRules.refusal(AppRules.parse("D:\\Other\\sing-box.exe")!!, app))
        assertNotNull(AppRules.refusal(AppRules.parse("C:\\")!!, app))
        assertNotNull(AppRules.refusal(AppRules.parse("\\\\server\\share\\")!!, app))
        // Our folder, or one it is in.
        assertNotNull(AppRules.refusal(AppRules.parse("C:\\Users\\Test\\AppData\\Local\\Programs\\")!!, app))
        assertNotNull(AppRules.refusal(AppRules.parse("c:\\users\\test\\appdata\\local\\programs\\titan vps\\")!!, app))
        // Anything else can be picked.
        assertNull(AppRules.refusal(AppRules.parse("C:\\Users\\Test\\AppData\\Local\\Programs\\Titan VPS Tools\\")!!, app))
        assertNull(AppRules.refusal(AppRules.parse("C:\\Games\\Steam\\")!!, app))
        assertNull(AppRules.refusal(AppRules.parse("chrome.exe")!!, app))
        assertNull(AppRules.refusal(AppRules.parse("\\\\server\\share\\games\\")!!, app))
    }

    @Test
    fun aFolderOfManyProgramsIsRefused() {
        // Titan VPS elsewhere (a portable copy): these are refused for what they are.
        val app = listOf("D:\\Portable\\Titan VPS")
        for (f in listOf(
            "C:\\Program Files\\", "c:\\program files (x86)\\", "C:\\Program Files\\Common Files\\", "C:\\ProgramData\\",
            "C:\\Windows\\", "C:\\Users\\", "C:\\Users\\Test\\", "C:\\Users\\Test\\AppData\\", "C:\\Users\\Test\\AppData\\Local\\",
            "C:\\Users\\Test\\AppData\\Roaming\\", "C:\\Users\\Test\\AppData\\LocalLow\\", "C:\\Users\\Test\\AppData\\Local\\Programs\\",
            "C:\\Users\\Test\\Desktop\\", "C:\\Users\\Test\\Documents\\", "D:\\Users\\Test\\Downloads\\",
        )) {
            assertTrue(f, AppRules.isShared(f))
            assertNotNull(f, AppRules.refusal(AppRules.parse(f)!!, app))
        }
        // A program's own folder in them can be picked.
        for (f in listOf(
            "C:\\Program Files\\Google\\Chrome\\", "C:\\Program Files (x86)\\Steam\\", "C:\\Users\\Test\\AppData\\Local\\Discord\\",
            "C:\\Users\\Test\\Downloads\\Tool\\", "C:\\Users\\Test\\AppData\\Local\\Programs\\Notion\\", "D:\\Games\\",
        )) {
            assertFalse(f, AppRules.isShared(f))
            assertNull(f, AppRules.refusal(AppRules.parse(f)!!, app))
        }
        // The folder a program is in, as its own: not one of these.
        assertEquals(AppRule.Folder("C:\\Games\\Tool\\"), AppRules.programFolder("C:\\Games\\Tool"))
        assertNull(AppRules.programFolder("C:\\Program Files"))
        assertNull(AppRules.programFolder("C:\\Users\\Test\\Downloads\\"))
        assertNull(AppRules.programFolder("C:\\"))
    }

    @Test
    fun genericNamesAreKnown() {
        for (n in listOf("browser.exe", "Launcher.exe", "UPDATE.EXE", "setup.exe")) assertTrue(n, AppRules.isGeneric(n))
        assertFalse(AppRules.isGeneric("chrome.exe"))
        assertFalse(AppRules.isGeneric("steam.exe"))
    }

    // ------------------------------------------------------------ RE2 (sing-box) and xray forms

    @Test
    fun re2QuotesExactlyWhatGoQuotes() {
        assertEquals("""\\\.\+\*\?\(\)\|\[\]\{\}\^\$""", Re2.quote("""\.+*?()|[]{}^$"""))
        // Letters, digits, spaces, dashes, Cyrillic and the rest stay as they are (\d would be a class).
        assertEquals("d-1 Игры_#&!,=@%~'`", Re2.quote("d-1 Игры_#&!,=@%~'`"))
        assertEquals("""C:\\Program Files \(x86\)\\Steam\\""", Re2.quote("C:\\Program Files (x86)\\Steam\\"))
    }

    @Test
    fun aQuotedPathMatchesItselfOnly() {
        val path = "C:\\Program Files (x86)\\My.App [beta]+\\$1\\app.exe"
        val regex = Regex(AppRules.pathRegex(AppRule.Exe(path))!!)
        assertTrue(regex.matches(path))
        assertTrue(regex.matches(path.uppercase()))
        assertFalse(regex.matches(path.replace("My.App", "MyXApp")))
        assertFalse(regex.matches("$path.bak"))
        assertFalse(regex.matches("D:$path"))
    }

    @Test
    fun pathRegexesAreAnchoredAndCaseInsensitive() {
        assertEquals("""(?i)^C:\\Games\\Steam\\""", AppRules.pathRegex(AppRule.Folder("C:\\Games\\Steam\\")))
        assertEquals("""(?i)^C:\\Games\\app\.exe$""", AppRules.pathRegex(AppRule.Exe("C:\\Games\\app.exe")))
        assertNull(AppRules.pathRegex(AppRule.Name("app.exe")))
        val folder = Regex(AppRules.pathRegex(AppRule.Folder("C:\\Games\\Steam\\"))!!)
        assertTrue(folder.containsMatchIn("c:\\games\\steam\\steamapps\\common\\Game\\game.exe"))
        assertFalse(folder.containsMatchIn("C:\\Games\\SteamTools\\x.exe"))
        assertFalse(folder.containsMatchIn("D:\\Backup\\C:\\Games\\Steam\\x.exe"))
    }

    @Test
    fun xrayGetsNamesWithoutExeAndPathsWithForwardSlashes() {
        assertEquals("Telegram", AppRules.xrayProcess(AppRule.Name("Telegram.exe")))
        // xray drops a lower-case .exe only, from the process's name as well: the same here.
        assertEquals("GAME.EXE", AppRules.xrayProcess(AppRule.Name("GAME.EXE")))
        assertEquals("C:/Program Files/App/app.exe", AppRules.xrayProcess(AppRule.Exe("C:\\Program Files\\App\\app.exe")))
        assertEquals("C:/Games/Steam/", AppRules.xrayProcess(AppRule.Folder("C:\\Games\\Steam\\")))
        assertEquals("//server/share/app/", AppRules.xrayProcess(AppRule.Folder("\\\\server\\share\\app\\")))
    }

    // ------------------------------------------------------------ what a connection gets

    @Test
    fun theSystemProxyTakesTheExclusionListOnly() {
        val excluded = setOf("game.exe", "C:\\Games\\Steam\\")
        val vpn = setOf("chrome.exe")
        assertEquals(AppSplit(listOf("C:\\Games\\Steam\\", "game.exe"), false), AppSplit.of(false, "exclude", excluded, vpn))
        // «Только выбранные» is TUN's: the system proxy goes on with the exclusions.
        assertEquals(AppSplit(listOf("C:\\Games\\Steam\\", "game.exe"), false), AppSplit.of(false, "only", excluded, vpn))
        assertEquals(AppSplit(listOf("chrome.exe"), true), AppSplit.of(true, "only", excluded, vpn))
        assertEquals(AppSplit(listOf("C:\\Games\\Steam\\", "game.exe"), false), AppSplit.of(true, "exclude", excluded, vpn))
    }

    @Test
    fun aSplitLeavesOutOursTheUnreadableAndRepeats() {
        val split = AppSplit.of(true, "exclude", listOf("Game.exe", "game.exe", "xray.exe", "relative\\x.exe", "", "C:/Games/Steam/"), emptyList())
        assertEquals(AppSplit(listOf("C:\\Games\\Steam\\", "Game.exe"), false), split)
        // The same lists in another order: the same split, so leaving the page doesn't reconnect.
        assertEquals(
            AppSplit.of(true, "exclude", listOf("b.exe", "a.exe"), emptyList()),
            AppSplit.of(true, "exclude", linkedSetOf("a.exe", "b.exe"), emptyList()),
        )
    }

    // ------------------------------------------------------------ state.json

    @Test
    fun pathsSurviveStateJson() {
        val state = Repository.State(
            subscription = null, selectedId = null, theme = "system", mode = "tun",
            excludedApps = setOf("game.exe", "C:\\Program Files (x86)\\Steam\\", "D:\\Игры\\Лаунчер\\launcher.exe"),
            appsMode = "only", vpnApps = setOf("C:\\Users\\Test\\AppData\\Local\\Telegram Desktop\\Telegram.exe", "chrome.exe"),
        )
        val back = StateJson.decode(StateJson.encode(state))!!
        assertEquals(state.excludedApps, back.excludedApps)
        assertEquals(state.vpnApps, back.vpnApps)
        assertEquals("only", back.appsMode)
        // An older file: names only, as before.
        val old = StateJson.decode("""{"theme":"system","mode":"tun","excludedApps":["game.exe"],"vpnApps":[]}""")!!
        assertEquals(setOf("game.exe"), old.excludedApps)
        assertEquals("exclude", old.appsMode)
    }
}
