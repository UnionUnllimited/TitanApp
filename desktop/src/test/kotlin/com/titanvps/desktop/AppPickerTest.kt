package com.titanvps.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** «Раздельное туннелирование»'s picker: installed programs from Windows' lists, and the page's rows. */
class AppPickerTest {
    private val local = "C:\\Users\\Test\\AppData\\Local"

    // ------------------------------------------------------------ Start menu shortcuts

    @Test
    fun shortcutsBecomeProgramsByTheirOwnNames() {
        val text = "\uFEFFSteam\tC:\\Program Files (x86)\\Steam\\steam.exe\r\n" +
            "Telegram\t$local\\Telegram Desktop\\Telegram.exe\n" +
            "Удалить Steam\tC:\\Program Files (x86)\\Steam\\uninstall.exe\n" +
            "Uninstall Tool\tC:\\Tools\\unins000.exe\n" +
            "broken line without a tab\n" +
            "\tC:\\Nameless\\app.exe\n" +
            "Relative\tapp.exe\n"
        val apps = InstalledApps.parseShortcuts(text)
        assertEquals(
            listOf(
                InstalledApps.App("Steam", "C:\\Program Files (x86)\\Steam\\steam.exe", "C:\\Program Files (x86)\\Steam\\"),
                InstalledApps.App("Telegram", "$local\\Telegram Desktop\\Telegram.exe", "$local\\Telegram Desktop\\"),
            ),
            apps,
        )
    }

    @Test
    fun theShortcutListIsWrittenToItsFileQuotedForPowerShell() {
        val script = InstalledApps.shortcutsScript("C:\\Users\\O'Brien\\AppData\\Local\\Temp\\titan-shortcuts1.txt")
        assertTrue("'C:\\Users\\O''Brien\\AppData\\Local\\Temp\\titan-shortcuts1.txt'" in script)
        // In UTF-8 into the file, not through the console's code page.
        assertTrue("[IO.File]::WriteAllLines(" in script)
        assertTrue("CreateShortcut(" in script)
    }

    // ------------------------------------------------------------ the registry's Uninstall keys

    @Test
    fun anUninstallKeyGivesItsNameProgramAndFolder() {
        val env = mapOf("LOCALAPPDATA" to local, "ProgramFiles" to "C:\\Program Files")::get
        assertEquals(
            InstalledApps.App("Discord", "$local\\Discord\\app.exe", "$local\\Discord\\"),
            InstalledApps.uninstallEntry(
                mapOf("DisplayName" to "Discord", "DisplayIcon" to "%LOCALAPPDATA%\\Discord\\app.exe,0", "InstallLocation" to "%LOCALAPPDATA%\\Discord"),
                env,
            ),
        )
        // A folder only (the icon is an .ico): still a row, for «Вся папка».
        assertEquals(
            InstalledApps.App("Игра", null, "D:\\Игры\\Игра\\"),
            InstalledApps.uninstallEntry(mapOf("DisplayName" to "Игра", "DisplayIcon" to "D:\\Игры\\Игра\\game.ico", "InstallLocation" to "\"D:\\Игры\\Игра\\\""), env),
        )
        // No InstallLocation: the program's own folder.
        assertEquals(
            InstalledApps.App("App", "C:\\Program Files\\App\\app.exe", "C:\\Program Files\\App\\"),
            InstalledApps.uninstallEntry(mapOf("DisplayName" to "App", "DisplayIcon" to "\"%ProgramFiles%\\App\\app.exe\""), env),
        )
        // Not programs to pick: no name, Windows' own parts, updates, an uninstaller only, nothing on disk.
        assertNull(InstalledApps.uninstallEntry(mapOf("DisplayIcon" to "C:\\A\\a.exe"), env))
        assertNull(InstalledApps.uninstallEntry(mapOf("DisplayName" to "Runtime", "SystemComponent" to "1", "DisplayIcon" to "C:\\A\\a.exe"), env))
        assertNull(InstalledApps.uninstallEntry(mapOf("DisplayName" to "Fix", "ParentKeyName" to "Office", "DisplayIcon" to "C:\\A\\a.exe"), env))
        assertNull(InstalledApps.uninstallEntry(mapOf("DisplayName" to "KB1", "ReleaseType" to "Security Update", "DisplayIcon" to "C:\\A\\a.exe"), env))
        assertNull(InstalledApps.uninstallEntry(mapOf("DisplayName" to "Tool", "DisplayIcon" to "C:\\Tool\\uninstall.exe"), env)?.exe)
        assertNull(InstalledApps.uninstallEntry(mapOf("DisplayName" to "Nothing"), env))
    }

    @Test
    fun anIconInWindowsIsNotTheProgram() {
        // An MSI keeps its icon as an .exe in Windows\Installer; others point at msiexec.exe. The
        // program is still there, in its install folder.
        for (icon in listOf("C:\\Windows\\Installer\\{PRODUCT}\\ToolIcon.exe", "%SystemRoot%\\System32\\msiexec.exe,0")) {
            val entry = InstalledApps.uninstallEntry(
                mapOf("DisplayName" to "Tool", "DisplayIcon" to icon, "InstallLocation" to "C:\\Program Files\\Tool\\"),
                mapOf("SystemRoot" to "C:\\Windows")::get,
            )
            assertEquals(InstalledApps.App("Tool", null, "C:\\Program Files\\Tool\\"), entry)
            assertEquals(listOf("Tool"), InstalledApps.merge(emptyList(), listOfNotNull(entry)).map { it.name })
        }
    }

    @Test
    fun aFolderOfManyProgramsIsNoProgramsFolder() {
        // An InstallLocation that is all of Program Files: «Вся папка» would send every program
        // there around the VPN. The program's own folder instead.
        assertEquals(
            InstalledApps.App("Tool", "C:\\Program Files (x86)\\Tool\\tool.exe", "C:\\Program Files (x86)\\Tool\\"),
            InstalledApps.uninstallEntry(mapOf("DisplayName" to "Tool", "DisplayIcon" to "C:\\Program Files (x86)\\Tool\\tool.exe", "InstallLocation" to "C:\\Program Files (x86)")),
        )
        // A program right on the desktop: no folder of its own.
        assertEquals(
            listOf(InstalledApps.App("Tool", "C:\\Users\\Test\\Desktop\\tool.exe", null)),
            InstalledApps.parseShortcuts("Tool\tC:\\Users\\Test\\Desktop\\tool.exe"),
        )
        // A setup.exe in Downloads: its switch takes that file, never Downloads.
        val rows = AppRows.build(listOf(InstalledApps.App("Setup", "C:\\Users\\Test\\Downloads\\setup.exe", null)), emptyList(), emptyList())
        assertNull(rows.single().folder)
        assertEquals(AppRule.Exe("C:\\Users\\Test\\Downloads\\setup.exe"), rows.single().pick)
    }

    @Test
    fun displayIconsAndVariables() {
        assertEquals("C:\\A\\a.exe", InstalledApps.iconExe("\"C:\\A\\a.exe\",0"))
        assertEquals("C:\\A\\a.exe", InstalledApps.iconExe("C:\\A\\a.exe,-101"))
        assertEquals("C:\\A b\\a.exe", InstalledApps.iconExe("  C:\\A b\\a.exe "))
        assertNull(InstalledApps.iconExe("C:\\A\\a.ico"))
        assertNull(InstalledApps.iconExe("C:\\A\\a.dll,3"))
        assertNull(InstalledApps.iconExe("a.exe"))
        assertEquals("C:\\X\\%NOPE%\\a.exe", InstalledApps.expand("%ROOT%\\%NOPE%\\a.exe") { if (it == "ROOT") "C:\\X" else null })
        assertEquals("C:\\\$1\\a.exe", InstalledApps.expand("%ROOT%\\a.exe") { "C:\\\$1" })
    }

    @Test
    fun shortcutsAndTheRegistryGiveOneRowPerProgram() {
        val shortcuts = listOf(
            InstalledApps.App("Steam", "C:\\Program Files (x86)\\Steam\\steam.exe", "C:\\Program Files (x86)\\Steam\\"),
            // Discord's shortcut starts its updater in the install folder.
            InstalledApps.App("Discord", "$local\\Discord\\Update.exe", "$local\\Discord\\"),
            InstalledApps.App("Блокнот++", "C:\\Program Files\\Notepad++\\bin\\notepad++.exe", "C:\\Program Files\\Notepad++\\bin\\"),
            InstalledApps.App("Paint", "C:\\Windows\\System32\\mspaint.exe", "C:\\Windows\\System32\\"),
            InstalledApps.App("Titan VPS", "$local\\Programs\\Titan VPS\\Titan VPS.exe", "$local\\Programs\\Titan VPS\\"),
        )
        val registry = listOf(
            InstalledApps.App("Steam", "C:\\Program Files (x86)\\Steam\\steam.exe", "C:\\Program Files (x86)\\Steam\\"),
            InstalledApps.App("Discord", "$local\\Discord\\app.ico.exe", "$local\\Discord\\"),
            InstalledApps.App("Notepad++ (64-bit x64)", null, "C:\\Program Files\\Notepad++\\"),
            InstalledApps.App("Game", null, "D:\\Games\\Game\\"),
            InstalledApps.App("Broken", null, "C:\\"),
        )
        val merged = InstalledApps.merge(shortcuts, registry)
        assertEquals(listOf("Discord", "Game", "Steam", "Блокнот++"), merged.map { it.name })
        // The registry's install folder over the shortcut target's own (a subfolder of it).
        assertEquals("C:\\Program Files\\Notepad++\\", merged.single { it.name == "Блокнот++" }.folder)
        assertEquals("$local\\Discord\\Update.exe", merged.single { it.name == "Discord" }.exe)
    }

    // ------------------------------------------------------------ what a switch picks

    @Test
    fun aSwitchPicksTheNameOrForAGenericNameTheFile() {
        assertEquals(AppRule.Name("chrome.exe"), AppRules.forProgram("chrome.exe", "C:\\Chrome\\chrome.exe"))
        assertEquals(AppRule.Name("chrome.exe"), AppRules.forProgram("chrome.exe", null))
        val yandex = "$local\\Yandex\\YandexBrowser\\Application\\browser.exe"
        assertEquals(AppRule.Exe(yandex), AppRules.forProgram("browser.exe", yandex))
        // Path not known: the name after all (the page says other programs have it).
        assertEquals(AppRule.Name("browser.exe"), AppRules.forProgram("browser.exe", null))
    }

    // ------------------------------------------------------------ the page's rows

    private val browser = RuPrograms.Found(
        "yandex-browser", "Яндекс Браузер", listOf("$local\\Yandex\\YandexBrowser\\Application\\"), null,
    )
    private val installed = listOf(
        InstalledApps.App("Discord", "$local\\Discord\\Update.exe", "$local\\Discord\\"),
        InstalledApps.App("Steam", "C:\\Program Files (x86)\\Steam\\steam.exe", "C:\\Program Files (x86)\\Steam\\"),
        InstalledApps.App("Telegram Desktop", "$local\\Telegram Desktop\\Telegram.exe", "$local\\Telegram Desktop\\"),
        InstalledApps.App("Yandex", "$local\\Yandex\\YandexBrowser\\Application\\browser.exe", "$local\\Yandex\\YandexBrowser\\Application\\"),
        InstalledApps.App("Игра", null, "D:\\Игры\\Игра\\"),
    )

    @Test
    fun aRussianProgramIsOneRowWithTheInstalledProgramsInItsFolder() {
        val rows = AppRows.build(installed, listOf(browser), emptyList())
        assertEquals(listOf("Яндекс Браузер", "Discord", "Steam", "Telegram Desktop", "Игра"), rows.map { it.title })
        val ru = rows.first()
        assertEquals(browser, ru.ru)
        // Its icon: the installed program's own file.
        assertEquals("$local\\Yandex\\YandexBrowser\\Application\\browser.exe", ru.icon)
        assertEquals(listOf(AppRule.Folder("$local\\Yandex\\YandexBrowser\\Application\\")), ru.picks)
        assertTrue(rows.drop(1).all { it.ru == null })
    }

    @Test
    fun theUsersOwnEntriesNoRowTakesAreRowsOfTheirOwn() {
        val entries = listOf(
            "C:\\Program Files (x86)\\Steam\\", "Telegram.exe", "game.exe", "D:\\Portable\\Tool\\", "D:\\Portable\\x.exe", "relative\\x.exe",
            "$local\\Yandex\\YandexBrowser\\Application\\browser.exe",
        )
        val rows = AppRows.build(installed, listOf(browser), entries)
        val own = rows.filter { it.entry != null }
        assertEquals(listOf("game.exe", "Tool", "x.exe", "relative\\x.exe"), own.map { it.title })
        assertEquals(listOf("По имени файла", "Вся папка: D:\\Portable\\Tool\\", "D:\\Portable\\x.exe", "Не программа и не папка — снимите отметку"), own.map { it.detail })
        // Steam's folder, Telegram by name and a file of the browser: their programs' rows, switched on.
        assertTrue(rows.single { it.title == "Steam" }.isPicked(entries))
        assertTrue(rows.single { it.title == "Telegram Desktop" }.isPicked(entries))
        assertTrue(rows.single { it.title == "Яндекс Браузер" }.owns("$local\\Yandex\\YandexBrowser\\Application\\browser.exe"))
        assertFalse(rows.single { it.title == "Discord" }.isPicked(entries))
    }

    @Test
    fun aRowOwnsItsOwnEntriesAndKnowsAFolderOfMoreTakesIt() {
        val rows = AppRows.build(installed, emptyList(), emptyList())
        val steam = rows.single { it.title == "Steam" }
        assertTrue(steam.owns("C:\\Program Files (x86)\\Steam\\"))
        assertTrue(steam.owns("steam.exe"))
        assertTrue(steam.owns("c:\\program files (x86)\\steam\\steam.exe"))
        assertFalse(steam.owns("C:\\Program Files (x86)\\"))
        // A folder of more (all of the games' folder) takes it: on, but not its own to drop.
        val games = AppRow("entry:d:\\games\\", "Games", entry = "D:\\Games\\")
        assertTrue(rows.single { it.title == "Игра" }.isIn("D:\\Игры\\"))
        assertFalse(games.isIn("D:\\Games\\"))
        // Its own folder is its own, not a folder of more.
        assertFalse(steam.isIn("C:\\Program Files (x86)\\Steam\\"))
        assertTrue(steam.isIn("C:\\Program Files (x86)\\"))
    }

    @Test
    fun aGenericProgramWithAnInstallFolderIsPickedAsThatFolder() {
        // Discord's shortcut starts Update.exe, which starts app-1.0.x\Discord.exe: that file alone
        // would leave Discord itself in the VPN with its switch on.
        val rows = AppRows.build(installed, emptyList(), emptyList())
        assertEquals(AppRules.folder("$local\\Discord\\"), rows.single { it.title == "Discord" }.pick)
        assertEquals(AppRules.folder("$local\\Discord\\"), AppRows.pickFor("Update.exe", "$local\\Discord\\Update.exe", "$local\\Discord\\"))
        // No install folder known: that file (Yandex Browser is browser.exe itself).
        val yandex = "$local\\Yandex\\YandexBrowser\\Application\\browser.exe"
        assertEquals(AppRule.Exe(yandex), AppRows.pickFor("browser.exe", yandex, null))
        // Other names: the name, as before; a folder-only row: its folder.
        assertEquals(AppRule.Name("Telegram.exe"), rows.single { it.title == "Telegram Desktop" }.pick)
        assertEquals(AppRule.Name("steam.exe"), rows.single { it.title == "Steam" }.pick)
        assertEquals(AppRules.folder("D:\\Игры\\Игра\\"), rows.single { it.title == "Игра" }.pick)
    }

    @Test
    fun theOrderIsFixedOnceTheSwitchedOnFirstThenByName() {
        val picked = setOf("Telegram.exe")
        val rows = AppRows.build(installed, listOf(browser), picked)
        fun on(r: AppRow) = r.ru != null || r.isPicked(picked)
        val order = AppRows.order(rows, ::on)
        assertEquals(listOf("Telegram Desktop", "Яндекс Браузер", "Discord", "Steam", "Игра"), AppRows.arrange(rows, order).map { it.title })
        // Switched off later, and a new entry added: the rows stay where they were, the new one comes last.
        val later = AppRows.build(installed, listOf(browser), setOf("Telegram.exe", "D:\\New\\"))
        assertEquals(listOf("Telegram Desktop", "Яндекс Браузер", "Discord", "Steam", "Игра", "New"), AppRows.arrange(later, order).map { it.title })
    }

    @Test
    fun searchLooksAtNamesAndFileNames() {
        val rows = AppRows.build(installed, listOf(browser), emptyList())
        val order = AppRows.order(rows) { false }
        assertEquals(listOf("Steam"), AppRows.arrange(rows, order, " STEAM ").map { it.title })
        assertEquals(listOf("Telegram Desktop"), AppRows.arrange(rows, order, "telegram.exe").map { it.title })
        assertEquals(listOf("Яндекс Браузер"), AppRows.arrange(rows, order, "браузер").map { it.title })
        assertTrue(AppRows.arrange(rows, order, "nothing like it").isEmpty())
    }
}
