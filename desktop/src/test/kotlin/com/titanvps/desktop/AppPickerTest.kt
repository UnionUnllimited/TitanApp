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
        // A running setup.exe in Downloads: «Вся папка» is not offered for Downloads.
        val rows = AppRows.build(emptySet(), listOf(RunningApps.App("setup.exe", "C:\\Users\\Test\\Downloads\\setup.exe")), emptyList())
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

    private val running = listOf(
        RunningApps.App("browser.exe", "$local\\Yandex\\YandexBrowser\\Application\\browser.exe"),
        RunningApps.App("steamwebhelper.exe", "C:\\Program Files (x86)\\Steam\\bin\\cef\\steamwebhelper.exe"),
        RunningApps.App("Telegram.exe", "$local\\Telegram Desktop\\Telegram.exe"),
    )
    private val installed = listOf(
        InstalledApps.App("Discord", "$local\\Discord\\Update.exe", "$local\\Discord\\"),
        InstalledApps.App("Steam", "C:\\Program Files (x86)\\Steam\\steam.exe", "C:\\Program Files (x86)\\Steam\\"),
        InstalledApps.App("Telegram Desktop", "$local\\Telegram Desktop\\Telegram.exe", "$local\\Telegram Desktop\\"),
    )

    @Test
    fun pickedFirstThenWhatNoPickedRuleTakes() {
        val rows = AppRows.build(setOf("C:\\Program Files (x86)\\Steam\\", "Telegram.exe", "relative\\x.exe"), running, installed)
        val picked = rows.filter { it.section == AppRow.Section.PICKED }
        assertEquals(listOf("relative\\x.exe", "Steam", "Telegram Desktop"), picked.map { it.title })
        assertEquals("Вся папка: C:\\Program Files (x86)\\Steam\\", picked[1].detail)
        // Its icon: the installed program's own.
        assertEquals("C:\\Program Files (x86)\\Steam\\steam.exe", picked[1].icon)
        assertEquals("По имени файла: Telegram.exe", picked[2].detail)
        // Steam's folder takes its web helper; Telegram is picked by name: neither is listed again.
        assertEquals(listOf("browser.exe"), rows.filter { it.section == AppRow.Section.RUNNING }.map { it.name })
        assertEquals(listOf("Discord"), rows.filter { it.section == AppRow.Section.INSTALLED }.map { it.title })
    }

    @Test
    fun aGenericNameKnowsItsFolder() {
        val rows = AppRows.build(emptySet(), running, installed)
        val yandex = rows.single { it.name == "browser.exe" }
        assertTrue(yandex.generic)
        assertEquals("$local\\Yandex\\YandexBrowser\\Application\\", yandex.folder)
        val discord = rows.single { it.title == "Discord" }
        assertTrue(discord.generic)
        assertEquals("$local\\Discord\\", discord.folder)
        // A running program inside an installed one's folder gets that folder.
        assertEquals("C:\\Program Files (x86)\\Steam\\", rows.single { it.name == "steamwebhelper.exe" }.folder)
        assertFalse(rows.single { it.name == "steamwebhelper.exe" }.generic)
        // Installed and running: shown once, as running, by the installed name.
        assertEquals(1, rows.count { it.path == "$local\\Telegram Desktop\\Telegram.exe" })
        assertEquals("Telegram Desktop", rows.single { it.name == "Telegram.exe" }.title)
        assertEquals(AppRow.Section.RUNNING, rows.single { it.name == "Telegram.exe" }.section)
    }

    @Test
    fun aGenericProgramWithAnInstallFolderIsPickedAsThatFolder() {
        // Discord's shortcut starts Update.exe, which starts app-1.0.x\Discord.exe: that file alone
        // would leave Discord itself in the VPN with its switch on.
        val discord = AppRules.folder("$local\\Discord\\")
        val rows = AppRows.build(emptySet(), running, installed)
        assertEquals(discord, rows.single { it.title == "Discord" }.pick)
        val updating = AppRows.build(emptySet(), running + RunningApps.App("Update.exe", "$local\\Discord\\Update.exe"), installed)
        assertEquals(discord, updating.single { it.name == "Update.exe" }.pick)
        // No install folder known: that file (Yandex Browser is browser.exe itself).
        val yandex = "$local\\Yandex\\YandexBrowser\\Application\\browser.exe"
        assertEquals(AppRule.Exe(yandex), rows.single { it.name == "browser.exe" }.pick)
        // Other names: the name, as before; a folder-only row: its folder; a picked row: none (it unpicks).
        assertEquals(AppRule.Name("Telegram.exe"), rows.single { it.name == "Telegram.exe" }.pick)
        assertEquals(AppRule.Name("steam.exe"), rows.single { it.title == "Steam" }.pick)
        val game = InstalledApps.App("Игра", null, "D:\\Игры\\Игра\\")
        assertEquals(AppRules.folder("D:\\Игры\\Игра\\"), AppRows.build(emptySet(), emptyList(), listOf(game)).single().pick)
        assertNull(AppRows.build(setOf("Telegram.exe"), running, installed).single { it.section == AppRow.Section.PICKED }.pick)
    }

    @Test
    fun searchLooksAtTitlesNamesAndPaths() {
        assertEquals(listOf("Steam", "steamwebhelper.exe"), AppRows.build(emptySet(), running, installed, " STEAM ").map { it.title }.sorted())
        assertEquals(listOf("Telegram Desktop"), AppRows.build(emptySet(), running, installed, "telegram.exe").map { it.title })
        assertEquals(listOf("browser.exe"), AppRows.build(emptySet(), running, installed, "yandex").map { it.title })
        assertTrue(AppRows.build(emptySet(), running, installed, "nothing like it").isEmpty())
    }
}
