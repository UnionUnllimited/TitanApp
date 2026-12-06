package com.titanvps.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** «Российские приложения без VPN» on a PC: which Russian programs are found, and as what. */
class RuProgramsTest {
    private val local = "C:\\Users\\Test\\AppData\\Local"
    private val roaming = "C:\\Users\\Test\\AppData\\Roaming"
    private val env = mapOf(
        "LOCALAPPDATA" to local, "APPDATA" to roaming,
        "ProgramFiles" to "C:\\Program Files", "ProgramFiles(x86)" to "C:\\Program Files (x86)",
    )

    /** Files on a PC that isn't there: their folders exist, letter case aside. */
    private class Disk(
        files: Collection<String>,
        private val vars: Map<String, String>,
        private val values: Map<String, String> = emptyMap(),
    ) : RuPrograms.Disk {
        private val files = files.map { it.lowercase() }.toSet()
        private val dirs: Map<String, String> = files.flatMap { f ->
            val parts = f.split('\\')
            (1 until parts.size).map { n -> parts.take(n).joinToString("\\") + "\\" }
        }.associateBy { it.lowercase() }

        override fun env(name: String) = vars[name]
        override fun isFile(path: String) = path.lowercase() in files
        override fun isDir(path: String) = (path.trimEnd('\\') + "\\").lowercase() in dirs
        override fun subdirs(path: String): List<String> {
            val parent = (path.trimEnd('\\') + "\\").lowercase()
            return dirs.filter { (k, _) -> k.startsWith(parent) && k != parent && '\\' !in k.removePrefix(parent).trimEnd('\\') }.values.toList()
        }
        override fun registry(path: String) = values[path]
        override fun canonical(path: String) = dirs[(path.trimEnd('\\') + "\\").lowercase()] ?: path
    }

    private fun resolve(
        files: Collection<String> = emptyList(),
        registry: List<InstalledApps.App> = emptyList(),
        shortcuts: List<InstalledApps.App> = emptyList(),
        values: Map<String, String> = emptyMap(),
        complete: Boolean = true,
        previous: List<RuPrograms.Found> = emptyList(),
    ) = RuPrograms.resolve(InstalledApps.Scan(shortcuts, registry, complete), Disk(files, env, values), previous = previous)

    private fun app(name: String, folder: String?, exe: String? = null, publisher: String? = null, key: String? = null) =
        InstalledApps.App(name, exe, folder, publisher, key)

    // ------------------------------------------------------------ names

    @Test
    fun namesAreComparedWithoutCaseSpacesYoAndVersion() {
        assertEquals("1с:предприятие 8 (x86-64)", RuPrograms.normalizeName("1С:Предприятие 8 (x86-64) (8.3.26.1540)"))
        assertEquals("vk", RuPrograms.normalizeName("  VK   6.0.35 "))
        assertEquals("yandex disk", RuPrograms.normalizeName("Yandex\u00A0Disk v4.2"))
        assertEquals("елка", RuPrograms.normalizeName("Ёлка"))
        // A number without a dot is no version: «Max 9» stays «max 9», not MAX.
        assertEquals("max 9", RuPrograms.normalizeName("Max 9"))
    }

    // ------------------------------------------------------------ Yandex

    @Test
    fun yandexBrowserIsItsApplicationFolderNeverAllOfYandex() {
        val browser = "$local\\Yandex\\YandexBrowser\\Application\\browser.exe"
        val found = resolve(files = listOf(browser, "$local\\Yandex\\Punto Switcher\\punto.exe")).single()
        assertEquals("yandex-browser", found.id)
        assertEquals("Яндекс Браузер", found.label)
        assertEquals(listOf("$local\\Yandex\\YandexBrowser\\Application\\"), found.entries)
        assertEquals(browser, found.exe)
        // Its Uninstall entry, wherever it is: the Application folder in its path is the proof.
        val corporate = app("Яндекс Браузер для организаций", "D:\\Apps\\Yandex\\YandexBrowser\\Application\\", publisher = "ООО «ЯНДЕКС»")
        assertEquals(listOf("D:\\Apps\\Yandex\\YandexBrowser\\Application\\"), resolve(registry = listOf(corporate)).single().entries)
        val byKey = app("Browser", null, "D:\\Y\\YandexBrowser\\Application\\browser.exe", key = "YandexBrowser")
        assertEquals(listOf("D:\\Y\\YandexBrowser\\Application\\"), resolve(registry = listOf(byKey)).single().entries)
        // "Yandex" without the browser's folder: Punto, or the whole vendor folder. Not the browser.
        assertTrue(resolve(registry = listOf(app("Yandex", "C:\\Program Files\\Yandex\\Punto\\"), app("Yandex", "$local\\Yandex\\"))).isEmpty())
    }

    @Test
    fun yandexMusicDiskTelemostAndMessenger() {
        val found = resolve(
            files = listOf(
                "$local\\Programs\\YandexMusic\\Яндекс Музыка.exe",
                "$roaming\\Yandex\\YandexDisk2\\3.2.45\\YandexDisk2.exe",
                "C:\\Program Files\\Yandex\\YandexTelemost\\YandexTelemost.exe",
                "$local\\Programs\\chats\\Uninstall Yandex Messenger.exe",
            ),
        )
        assertEquals(listOf("yandex-music", "yandex-disk", "yandex-telemost", "yandex-messenger"), found.map { it.id })
        assertEquals(
            listOf(
                "$local\\Programs\\YandexMusic\\", "$roaming\\Yandex\\YandexDisk2\\",
                "C:\\Program Files\\Yandex\\YandexTelemost\\", "$local\\Programs\\chats\\",
            ),
            found.map { it.entries.single() },
        )
        // A «chats» folder of another program is not the messenger.
        assertTrue(resolve(files = listOf("$local\\Programs\\chats\\chats.exe")).isEmpty())
        // Telemost where its own registry key says (a per-user MSI).
        val telemost = resolve(
            files = listOf("$local\\Yandex\\YandexTelemost2\\YandexTelemost.exe"),
            values = mapOf("HKCU\\Software\\Yandex\\Yandex.Telemost.2.Installer\\InstallDir" to "\"%LOCALAPPDATA%\\Yandex\\YandexTelemost2\""),
        ).single()
        assertEquals(listOf("$local\\Yandex\\YandexTelemost2\\"), telemost.entries)
        // Disk's Uninstall entry: the YandexDisk folder in it, not Yandex's.
        assertEquals(
            listOf("$local\\Yandex\\YandexDisk2\\"),
            resolve(registry = listOf(app("Яндекс.Диск 3.2.45", "$local\\Yandex\\YandexDisk2\\3.2.45\\"))).single().entries,
        )
        assertTrue(resolve(registry = listOf(app("Yandex Disk", "$local\\Yandex\\"))).isEmpty())
    }

    // ------------------------------------------------------------ MAX and VK: names other programs have

    @Test
    fun maxIsMaxOnlyByItsPublisherOrBothOfItsFiles() {
        val others = listOf(
            app("Autodesk 3ds Max 2025", "C:\\Program Files\\Autodesk\\3ds Max 2025\\", publisher = "Autodesk"),
            app("Max 9", "C:\\Program Files\\Cycling '74\\Max 9\\", publisher = "Cycling '74"),
            app("Max", "C:\\Program Files\\Cycling '74\\Max 8\\", publisher = "Cycling '74"),
            app("MAX", "C:\\Program Files\\MAX Tool\\"),
            app("MAXQDA 2024", "C:\\Program Files\\MAXQDA24\\", publisher = "VERBI GmbH"),
            app("Waves MaxxAudio", "C:\\Program Files\\Waves\\MaxxAudio\\", publisher = "Waves Audio"),
        )
        val shortcuts = listOf(
            app("Max", "C:\\Program Files\\Cycling '74\\Max 9\\", "C:\\Program Files\\Cycling '74\\Max 9\\Max.exe"),
            app("3ds Max 2025", "C:\\Program Files\\Autodesk\\3ds Max 2025\\", "C:\\Program Files\\Autodesk\\3ds Max 2025\\3dsmax.exe"),
        )
        // MAX.exe alone in a MAX folder: not proof.
        assertTrue(resolve(files = listOf("C:\\Program Files\\MAX\\MAX.exe"), registry = others, shortcuts = shortcuts).isEmpty())
        val probe = resolve(files = listOf("C:\\Program Files\\MAX\\MAX.exe", "C:\\Program Files\\MAX\\MAX-service.exe"), registry = others).single()
        assertEquals("max", probe.id)
        assertEquals(listOf("C:\\Program Files\\MAX\\"), probe.entries)
        val byPublisher = resolve(registry = others + app("MAX", "D:\\MAX\\", publisher = "Communication Platform LLC")).single()
        assertEquals(listOf("D:\\MAX\\"), byPublisher.entries)
    }

    @Test
    fun vkIsVkByItsPublisher() {
        val found = resolve(
            registry = listOf(
                app("VK 6.0.35", "C:\\Program Files\\VK\\", publisher = "V Kontakte LLC"),
                app("VK Teams", "$local\\Programs\\VK Teams\\", publisher = "Mail.ru LLC"),
                app("VK Play", "C:\\Games\\VK Play\\", publisher = "VK"),
                app("VK", "C:\\Tools\\VK Saver\\", publisher = "Some Downloader"),
            ),
        )
        assertEquals(listOf("vk" to listOf("C:\\Program Files\\VK\\")), found.map { it.id to it.entries })
        assertEquals(listOf("vk"), resolve(files = listOf("C:\\Program Files\\VK\\vk.exe")).map { it.id })
    }

    // ------------------------------------------------------------ business programs and plugins

    @Test
    fun oneCIsItsWholeFolderOfVersionsWithEitherC() {
        val found = resolve(
            registry = listOf(
                app("1С:Предприятие 8 (x86-64) (8.3.26.1540)", "C:\\Program Files\\1cv8\\8.3.26.1540\\", publisher = "1С-Софт"),
                app("1C:Предприятие 8 (8.3.10.2580)", "C:\\Program Files (x86)\\1cv8\\8.3.10.2580\\"),
                app("1C:Enterprise 8 Thin client (8.3.24.1)", "$local\\Programs\\1cv8t_x64\\8.3.24.1\\"),
                app("1C:EDT", "C:\\Program Files\\1C\\1CE\\"),
            ),
        ).single()
        assertEquals("1c", found.id)
        assertEquals(
            listOf("C:\\Program Files (x86)\\1cv8\\", "C:\\Program Files\\1cv8\\", "$local\\Programs\\1cv8t_x64\\"),
            found.entries,
        )
        // Its usual folder, by its launcher one folder down.
        val probe = resolve(files = listOf("C:\\Program Files\\1cv8\\common\\1cestart.exe", "C:\\Program Files\\1cv8\\8.3.26.1540\\bin\\1cv8.exe")).single()
        assertEquals(listOf("C:\\Program Files\\1cv8\\"), probe.entries)
        assertEquals("C:\\Program Files\\1cv8\\common\\1cestart.exe", probe.exe)
    }

    @Test
    fun oneCByItsShortcutWhoseNameHasNoColon() {
        // A file name can't have «:»: the Start menu says «1С Предприятие», whatever the program calls itself.
        val launcher = "D:\\Apps\\1cv8\\common\\1cestart.exe"
        for (name in listOf("1С Предприятие", "1С Предприятие (x86-64)", "1C Enterprise", "1С Предприятие 8.3")) {
            val found = resolve(shortcuts = listOf(app(name, "D:\\Apps\\1cv8\\common\\", launcher))).single()
            assertEquals(name, listOf("D:\\Apps\\1cv8\\"), found.entries)
        }
        // Another file under that name: no.
        assertTrue(resolve(shortcuts = listOf(app("1С Предприятие", "D:\\Apps\\Other\\", "D:\\Apps\\Other\\start.exe"))).isEmpty())
    }

    @Test
    fun pluginsAreTheirOwnFoldersNeverTheVendors() {
        // Crypto Pro's folder also holds CSP and its VPN client: the plug-in's folder only.
        val crypto = "C:\\Program Files (x86)\\Crypto Pro\\CAdES Browser Plug-in\\"
        assertEquals(listOf(crypto), resolve(files = listOf("${crypto}nmcades.exe")).single().entries)
        assertTrue(resolve(registry = listOf(app("КриптоПро ЭЦП Browser plug-in", "C:\\Program Files (x86)\\Crypto Pro\\"))).isEmpty())
        assertTrue(resolve(registry = listOf(app("КриптоПро CSP", "C:\\Program Files\\Crypto Pro\\CSP\\"))).isEmpty())
        assertEquals(listOf(crypto), resolve(registry = listOf(app("КриптоПро ЭЦП Browser plug-in 2.0.15400", crypto))).single().entries)
        // Saby needs Tensor as its publisher; the whole Tensor folder never.
        val saby = app("Saby", "C:\\Program Files (x86)\\Tensor\\Saby\\", publisher = "Tensor")
        assertEquals(listOf("saby"), resolve(registry = listOf(saby)).map { it.id })
        assertTrue(resolve(registry = listOf(saby.copy(publisher = "Other Saby Ltd"))).isEmpty())
        assertTrue(resolve(registry = listOf(app("NMH Transport", "C:\\Program Files (x86)\\Tensor\\", publisher = "Tensor"))).isEmpty())
        // Контур.Плагин by its name or its Uninstall key.
        assertEquals(
            listOf("kontur-plugin"),
            resolve(registry = listOf(app("Kontur", "C:\\Program Files (x86)\\Kontur.Plugin\\", key = "SkbKontur Plugin Admin"))).map { it.id },
        )
        // Госуслуги's plugin by Rostelecom only, in its own folder.
        assertEquals(
            listOf("C:\\Program Files\\Rostelecom\\IFCPlugin\\"),
            resolve(registry = listOf(app("IFCPlugin", "C:\\Program Files\\Rostelecom\\IFCPlugin\\", publisher = "ПАО «Ростелеком»"))).single().entries,
        )
        assertTrue(resolve(registry = listOf(app("IFCPlugin", "C:\\Program Files\\IFC\\", publisher = "Someone"))).isEmpty())
    }

    // ------------------------------------------------------------ what can never be a rule

    @Test
    fun sharedFoldersAreNeverTheProgramsFolder() {
        for (folder in listOf("$local\\Programs\\", "C:\\Program Files\\", "C:\\", "$local\\", "C:\\Windows\\System32\\")) {
            assertTrue(folder, resolve(registry = listOf(app("Яндекс Музыка", folder))).isEmpty())
        }
        // Titan VPS's own folder neither.
        val titan = "$local\\Programs\\Titan VPS\\"
        assertTrue(
            RuPrograms.resolve(
                InstalledApps.Scan(emptyList(), listOf(app("Яндекс Музыка", titan))), Disk(emptyList(), env), ownDirs = listOf(titan),
            ).isEmpty(),
        )
    }

    @Test
    fun aShortcutIsTheLastResortAndOnlyToTheProgramsOwnFile() {
        val music = app("Яндекс Музыка", "D:\\Music\\YM\\", "D:\\Music\\YM\\Яндекс Музыка.exe")
        assertEquals(listOf("D:\\Music\\YM\\"), resolve(shortcuts = listOf(music)).single().entries)
        // Another file under that name, or the browser's name to a browser elsewhere: no.
        assertTrue(resolve(shortcuts = listOf(music.copy(exe = "D:\\Music\\YM\\player.exe"))).isEmpty())
        assertTrue(resolve(shortcuts = listOf(app("Yandex", "D:\\Other\\", "D:\\Other\\browser.exe"))).isEmpty())
        // Not needed once found otherwise.
        val probe = "$local\\Programs\\YandexMusic\\Яндекс Музыка.exe"
        assertEquals(listOf("$local\\Programs\\YandexMusic\\"), resolve(files = listOf(probe), shortcuts = listOf(music)).single().entries)
    }

    @Test
    fun withoutTheShortcutsTheLastFoundStayWhileTheirFoldersAreThere() {
        val previous = listOf(
            RuPrograms.Found("yandex-music", "Яндекс Музыка", listOf("D:\\Music\\YM\\")),
            RuPrograms.Found("vk", "VK", listOf("D:\\Gone\\VK\\")),
        )
        val files = listOf("D:\\Music\\YM\\Яндекс Музыка.exe")
        assertEquals(listOf("yandex-music"), resolve(files = files, complete = false, previous = previous).map { it.id })
        // Read in full: what is found now, only.
        assertTrue(resolve(files = files, complete = true, previous = previous).isEmpty())
    }

    // ------------------------------------------------------------ the user's own entries

    @Test
    fun anEntryOwnsTheProgramWhenItIsThatProgramOrAPartOfIt() {
        val found = RuPrograms.Found("yandex-browser", "Яндекс Браузер", listOf("$local\\Yandex\\YandexBrowser\\Application\\"), "$local\\Yandex\\YandexBrowser\\Application\\browser.exe")
        assertTrue(found.owns("$local\\Yandex\\YandexBrowser\\Application\\"))
        assertTrue(found.owns("$local\\yandex\\yandexbrowser\\application\\browser.exe"))
        assertTrue(found.owns("browser.exe"))
        assertFalse(found.owns("$local\\Yandex\\"))
        assertFalse(found.owns("chrome.exe"))
        // A folder of more takes it, but isn't its own.
        assertTrue(found.isIn("$local\\Yandex\\"))
        assertFalse(found.isIn("$local\\Yandex\\YandexBrowser\\Application\\browser.exe"))
    }

    @Test
    fun stateJsonKeepsTheIdsAndFoldersOnly() {
        val found = listOf(
            RuPrograms.Found("1c", "1С:Предприятие", listOf("C:\\Program Files\\1cv8\\"), "C:\\Program Files\\1cv8\\common\\1cestart.exe"),
            RuPrograms.Found("vk", "VK", listOf("C:\\Program Files\\VK\\")),
        )
        assertEquals(found, RuPrograms.fromJson(RuPrograms.toJson(found)))
        // A program a newer version dropped, a folder that is no rule (any more): left out.
        val json = RuPrograms.toJson(found + RuPrograms.Found("gone", "?", listOf("C:\\Gone\\")) + RuPrograms.Found("max", "MAX", listOf("C:\\Program Files\\")))
        assertEquals(found, RuPrograms.fromJson(json))
        assertNull(RuPrograms.fromJson(null).firstOrNull())
    }
}
