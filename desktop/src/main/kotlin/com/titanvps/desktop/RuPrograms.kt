package com.titanvps.desktop

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * «Российские приложения без VPN» on a PC, Android's RuApps: Russian programs that refuse to
 * work with a VPN, ask to turn it off, or need no VPN at all. Each one found on this PC becomes
 * the rule for its own folder: never a folder of many programs or a vendor's folder of several
 * (all of Yandex, all of Crypto Pro), never a name other programs have too (browser.exe,
 * max.exe, vk.exe). Found the way Windows shows them: the program's usual folders, its
 * Uninstall entry (by name, and by publisher where other programs are called alike), its
 * Start menu shortcut as the last resort. Banks, marketplaces and the Госуслуги site have no
 * program on a PC (a browser opens them): nothing to find for them.
 */
object RuPrograms {
    /**
     * A folder the program installs to, %VARIABLES% as Windows has them. It is the program's
     * when one of [proof] (all of them with [all]) is in it or up to [depth] folders down;
     * without [proof] its being there is enough (a folder no other program has).
     */
    class Probe(val folder: String, val proof: List<String> = emptyList(), val depth: Int = 0, val all: Boolean = false)

    /**
     * One program of the preset. [id]: what «выключено» remembers ([AppState.ruAppsOff]),
     * never a path. Its Uninstall entry: [name] on the DisplayName as [normalizeName] makes it,
     * or [key] on the key's name; and [publisher] on the Publisher when set (other programs
     * are called that too). [anchor]: the program's own folder inside a path Windows gives (the
     * part up to it), required unless [anchorOptional]. [shortcut]: a Start menu shortcut's
     * name, its target one of [exes]. [registry]: values that hold its folder,
     * «HKCU\Software\…\Value».
     */
    class Program(
        val id: String,
        val label: String,
        val probes: List<Probe> = emptyList(),
        val registry: List<String> = emptyList(),
        val name: Regex? = null,
        val key: Regex? = null,
        val publisher: Regex? = null,
        val anchor: Regex? = null,
        val anchorOptional: Boolean = false,
        val shortcut: Regex? = null,
        val exes: List<String> = emptyList(),
    )

    /**
     * A program of the preset found on this PC: its folders ([entries], [AppRule.Folder]s) and
     * the file its icon comes from, when known.
     */
    data class Found(val id: String, val label: String, val entries: List<String>, val exe: String? = null) {
        /**
         * [entry] (one of the user's own) picks this program or a part of it: one of its
         * folders, a folder or file in one, its exe by name. Switching it off drops such an
         * entry, the preset's switch too (as Android drops its packages from the list).
         */
        fun owns(entry: String): Boolean = when (val rule = AppRules.parse(entry)) {
            null -> false
            is AppRule.Name -> exe?.let { AppRules.fileName(it).equals(rule.entry, ignoreCase = true) } == true
            is AppRule.Exe, is AppRule.Folder -> entries.any { rule.entry.startsWith(it, ignoreCase = true) }
        }

        /** [entry] is a folder of more that this program is in: it takes the program too. */
        fun isIn(entry: String): Boolean =
            (AppRules.parse(entry) as? AppRule.Folder)?.let { f -> entries.any { it.startsWith(f.entry, ignoreCase = true) } } == true
    }

    private const val PF = "%ProgramFiles%"
    private const val PF86 = "%ProgramFiles(x86)%"
    private const val LAD = "%LOCALAPPDATA%"
    private const val AD = "%APPDATA%"
    private const val LADP = "%LOCALAPPDATA%\\Programs"

    private fun rx(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    private val TELEMOST = listOf("YandexTelemost.exe", "Yandex.Telemost.exe", "Telemost.exe")
    private val ONE_C_EXES = listOf("1cestart.exe", "1cv8.exe", "1cv8c.exe", "1cv8s.exe")
    /** 1С's own folders: x64 and x86, the thin client, 8.2, per user. */
    private val ONE_C = listOf("1cv8", "1cv82", "1cv8t", "1cv8_x64", "1cv8_x86", "1cv8t_x64", "1cv8t_x86")

    /** In the order of the page's caption: Yandex, VK, MAX, then the business programs and plugins. */
    val PROGRAMS: List<Program> = listOf(
        Program(
            "yandex-browser", "Яндекс Браузер",
            probes = listOf(LAD, PF86, PF).map { Probe("$it\\Yandex\\YandexBrowser\\Application", listOf("browser.exe")) },
            name = rx("^(yandex|yandex browser|яндекс[ .]?браузер)( для организаций)?$"),
            key = rx("^yandexbrowser$"),
            // "Yandex" alone is no proof: the browser's own folder must be in the path.
            anchor = rx("""\\YandexBrowser\\Application\\"""),
            shortcut = rx("^(yandex|yandex browser|яндекс[ .]?браузер)( для организаций)?$"),
            exes = listOf("browser.exe"),
        ),
        Program(
            "yandex-music", "Яндекс Музыка",
            probes = listOf(Probe("$LADP\\YandexMusic", listOf("Яндекс Музыка.exe"))),
            name = rx("^яндекс[ .]?музыка$"),
            shortcut = rx("^яндекс[ .]?музыка$"),
            exes = listOf("Яндекс Музыка.exe"),
        ),
        Program(
            "yandex-disk", "Яндекс Диск",
            probes = listOf(AD, LAD, PF86, PF).map { Probe("$it\\Yandex\\YandexDisk2", listOf("YandexDisk2.exe"), depth = 2) } +
                listOf(PF, PF86).map { Probe("$it\\Yandex\\YandexDisk4", listOf("YandexDisk4.exe"), depth = 2) },
            name = rx("^(яндекс[ .]?диск|yandex[ .]?disk)$"),
            anchor = rx("""\\YandexDisk[^\\]*\\"""),
            shortcut = rx("^(яндекс[ .]?диск|yandex[ .]?disk)$"),
            exes = listOf("YandexDisk2.exe", "YandexDisk4.exe"),
        ),
        Program(
            "yandex-telemost", "Яндекс Телемост",
            probes = listOf(Probe("$PF\\Yandex\\YandexTelemost", TELEMOST, depth = 1)),
            registry = listOf("HKCU", "HKLM").map { "$it\\Software\\Yandex\\Yandex.Telemost.2.Installer\\InstallDir" },
            name = rx("^(yandex telemost|яндекс[ .]?телемост)$"),
            shortcut = rx("^(yandex telemost|яндекс[ .]?телемост)$"),
            exes = TELEMOST,
        ),
        Program(
            "yandex-messenger", "Яндекс Мессенджер",
            probes = listOf(
                Probe("$LADP\\Yandex Messenger"), Probe("$PF\\Yandex Messenger"),
                // A folder name many programs could have: only with the messenger's uninstaller in it.
                Probe("$LADP\\chats", listOf("Uninstall Yandex Messenger.exe")),
            ),
            name = rx("^(yandex messenger|яндекс[ .]?мессенджер)$"),
            shortcut = rx("^(yandex messenger|яндекс[ .]?мессенджер)$"),
            exes = listOf("Yandex Messenger.exe"),
        ),
        Program(
            "vk", "VK",
            probes = listOf(Probe("$PF\\VK", listOf("vk.exe")), Probe("$PF\\VK Messenger", listOf("VK Мессенджер.exe"))),
            name = rx("^(vk|vk messenger|vk мессенджер)$"),
            // "VK Teams", "VK Play" and downloaders are other programs: the publisher too.
            publisher = rx("v ?kontakte|в ?контакте|вконтакте"),
        ),
        Program(
            "max", "MAX",
            // Cycling '74 Max, 3ds Max, MAXQDA… are called Max too: both of its own files, or its publisher.
            probes = listOf(Probe("$PF\\MAX", listOf("MAX.exe", "MAX-service.exe"), all = true)),
            name = rx("^max$"),
            publisher = rx("communication platform|коммуникационная платформа"),
        ),
        Program(
            "1c", "1С:Предприятие",
            probes = listOf(PF, PF86, LADP).flatMap { root -> ONE_C.map { Probe("$root\\$it", ONE_C_EXES, depth = 2) } },
            name = rx("^1[cс]:(предприятие|enterprise) 8\\b"),
            // Its versions side by side: the folder of them all (…\1cv8\), not one version's.
            anchor = rx("""\\1cv8[^\\]*\\"""),
            anchorOptional = true,
            // A file name can't have «:»: the Start menu's is «1С Предприятие».
            shortcut = rx("^1[cс][:：]? ?(предприятие|enterprise)"),
            exes = ONE_C_EXES,
        ),
        Program(
            "saby", "Saby (СБИС)",
            probes = listOf(PF86, PF).flatMap { listOf(Probe("$it\\Tensor\\Saby"), Probe("$it\\Tensor Company Ltd\\SBIS3Plugin")) } +
                Probe("$AD\\SbisLauncher"),
            name = rx("^(saby|saby center|nmh transport|сбис3? ?плагин)$"),
            publisher = rx("tensor|тензор"),
        ),
        Program(
            "kontur-plugin", "Контур.Плагин",
            name = rx("""^(контур\.плагин|диаг\.плагин)( \(администратор\))?$"""),
            key = rx("^(skbkontur|diagplugin)"),
        ),
        Program(
            "cryptopro-plugin", "КриптоПро ЭЦП Browser plug-in",
            probes = listOf(PF86, PF).map { Probe("$it\\Crypto Pro\\CAdES Browser Plug-in", listOf("nmcades.exe"), depth = 1) },
            name = rx("^(криптопро эцп browser plug-in|cryptopro cades browser plug-in)$"),
            // Crypto Pro's folder also holds CSP and its own VPN client: the plug-in's only.
            anchor = rx("""\\CAdES Browser Plug-in\\"""),
        ),
        Program(
            "gosplugin", "Плагин Госуслуг",
            probes = listOf(PF, PF86).map { Probe("$it\\Rostelecom\\IFCPlugin") },
            name = rx("^(ifcplugin|плагин пользователя систем электронного правительства|госплагин)$"),
            publisher = rx("ростелеком|rostelecom"),
        ),
    )

    private val BY_ID = PROGRAMS.associateBy { it.id }

    /** Vendors' folders of several programs: never one program's own. */
    private val VENDOR_ROOTS = setOf("yandex", "crypto pro", "cryptopro", "rostelecom", "tensor", "tensor company ltd", "skb kontur", "skbkontur")

    private val WINDOWS = Regex("""^[A-Za-z]:\\Windows\\""", RegexOption.IGNORE_CASE)

    /** A version at the end of a name: « 1.2.3», « (8.3.26.1540)», « v1.2». */
    private val VERSION = Regex("""\s+(?:\(\s*v?\d+(?:\.\d+)+\s*\)|v?\d+(?:\.\d+)+)$""")

    /**
     * A DisplayName (or Publisher, key, shortcut name) to match: spaces trimmed and single,
     * lower case, ё as е, no version at the end.
     */
    fun normalizeName(text: String): String =
        text.replace(' ', ' ').trim().replace(Regex("""\s+"""), " ").lowercase().replace('ё', 'е').replace(VERSION, "")

    /** What resolving looks at on this PC; tests give their own. */
    interface Disk {
        fun env(name: String): String?
        fun isFile(path: String): Boolean
        fun isDir(path: String): Boolean
        /** The folders right inside [path], as full paths. */
        fun subdirs(path: String): List<String>
        /** A registry value, «HKCU\Software\…\Value»; null when there is none. */
        fun registry(path: String): String?
        /** [path] as it is on disk, letter case included. */
        fun canonical(path: String): String
    }

    object WindowsDisk : Disk {
        override fun env(name: String): String? = System.getenv(name)
        override fun isFile(path: String): Boolean = File(path).isFile
        override fun isDir(path: String): Boolean = File(path).isDirectory
        override fun subdirs(path: String): List<String> = File(path).listFiles()?.filter { it.isDirectory }?.map { it.path }.orEmpty()
        override fun canonical(path: String): String = AppRules.canonical(File(path))
        override fun registry(path: String): String? {
            if (!isWindows) return null
            val parts = path.split('\\')
            val root = when (parts.first().uppercase()) {
                "HKCU" -> WinReg.HKEY_CURRENT_USER
                "HKLM" -> WinReg.HKEY_LOCAL_MACHINE
                else -> return null
            }
            val key = parts.subList(1, parts.size - 1).joinToString("\\")
            return runCatching {
                if (Advapi32Util.registryValueExists(root, key, parts.last())) Advapi32Util.registryGetStringValue(root, key, parts.last()) else null
            }.getOrNull()
        }
    }

    /**
     * The preset's programs on this PC, in [PROGRAMS]' order, by Windows' lists ([scan]) and
     * the disk; [ownDirs]: Titan VPS's own folders, never in a rule. [previous]: the last
     * result, whose programs stay while their folders are there if the shortcuts couldn't be
     * read this time ([InstalledApps.Scan.complete]).
     */
    fun resolve(scan: InstalledApps.Scan, disk: Disk = WindowsDisk, ownDirs: List<String> = emptyList(), previous: List<Found> = emptyList()): List<Found> =
        PROGRAMS.mapNotNull { p ->
            find(p, scan, disk, ownDirs)
                ?: previous.firstOrNull { it.id == p.id }?.takeIf { prev -> !scan.complete && prev.entries.all(disk::isDir) }
        }

    private class Hit(val folder: String, val exe: String?)

    private fun find(p: Program, scan: InstalledApps.Scan, disk: Disk, ownDirs: List<String>): Found? {
        val hits = mutableListOf<Hit>()
        // Its usual folders, with its files in them.
        for (probe in p.probes) {
            val dir = expand(probe.folder, disk) ?: continue
            if (!disk.isDir(dir)) continue
            val exe = proof(probe, dir, disk) ?: continue
            hits += Hit(dir, exe.ifEmpty { null })
        }
        // Where its own registry key says it is.
        for (value in p.registry) {
            val dir = disk.registry(value)?.trim()?.trim('"')?.takeIf { it.isNotEmpty() }?.let { expand(it, disk) } ?: continue
            if (disk.isDir(dir)) hits += Hit(dir, null)
        }
        // Its Uninstall entries.
        for (app in scan.registry) {
            if (!matchesUninstall(p, app)) continue
            ownFolder(p, app.folder, app.exe)?.let { hits += Hit(it, app.exe?.takeIf { e -> e.startsWith(it, ignoreCase = true) }) }
        }
        // The last resort: a Start menu shortcut to one of its files.
        if (hits.isEmpty()) for (s in scan.shortcuts) {
            val exe = s.exe ?: continue
            if (p.shortcut?.containsMatchIn(normalizeName(s.name)) != true) continue
            if (p.exes.none { AppRules.fileName(exe).equals(it, ignoreCase = true) }) continue
            ownFolder(p, null, exe)?.let { hits += Hit(it, exe) }
        }
        val accepted = hits.mapNotNull { h -> accept(h.folder, disk, ownDirs)?.let { it to h.exe } }
        // One folder inside another counts once, as the outer one.
        val folders = accepted.map { it.first }.distinctBy { it.lowercase() }.sortedBy { it.length }
            .fold(emptyList<String>()) { kept, f -> if (kept.any { f.startsWith(it, ignoreCase = true) }) kept else kept + f }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
        if (folders.isEmpty()) return null
        val exe = accepted.firstNotNullOfOrNull { it.second }
            ?: scan.apps.firstNotNullOfOrNull { a -> a.exe?.takeIf { e -> folders.any { e.startsWith(it, ignoreCase = true) } } }
        return Found(p.id, p.label, folders, exe)
    }

    private fun matchesUninstall(p: Program, app: InstalledApps.App): Boolean {
        val byName = p.name?.containsMatchIn(normalizeName(app.name)) == true
        val byKey = p.key != null && app.key?.let { p.key.containsMatchIn(normalizeName(it)) } == true
        if (!byName && !byKey) return false
        return p.publisher == null || app.publisher?.let { p.publisher.containsMatchIn(normalizeName(it)) } == true
    }

    /**
     * The program's own folder from a [folder] or [exe] Windows gave: up to its [Program.anchor]
     * when it has one, else the folder (the exe's).
     */
    private fun ownFolder(p: Program, folder: String?, exe: String?): String? {
        val plain = folder ?: exe?.let { AppRules.normalize(it).substringBeforeLast('\\') + "\\" }
        val anchor = p.anchor ?: return plain
        for (path in listOfNotNull(folder, exe)) anchor.find(path)?.let { return path.substring(0, it.range.last + 1) }
        return if (p.anchorOptional) plain else null
    }

    /**
     * The file that makes [dir] the program's ("" when being there is enough); null when it
     * isn't there.
     */
    private fun proof(probe: Probe, dir: String, disk: Disk): String? {
        if (probe.proof.isEmpty()) return ""
        val files = probe.proof.map { findFile(dir, it, probe.depth, disk) }
        return if (probe.all) files.takeIf { f -> f.all { it != null } }?.first() else files.firstNotNullOfOrNull { it }
    }

    private fun findFile(dir: String, name: String, depth: Int, disk: Disk): String? {
        val here = AppRules.normalize(dir).trimEnd('\\') + "\\" + name
        if (disk.isFile(here)) return here
        if (depth <= 0) return null
        return disk.subdirs(dir).firstNotNullOfOrNull { findFile(it, name, depth - 1, disk) }
    }

    /** [path]'s %VARIABLES% put in; null when one isn't known (no x86 folder on 32-bit Windows). */
    private fun expand(path: String, disk: Disk): String? =
        InstalledApps.expand(path, disk::env).takeUnless { '%' in it }?.let { AppRules.normalize(it).trimEnd('\\') + "\\" }

    /** [folder] as the rule for a program's own folder; null for one it can't be (shared, a vendor's, ours, Windows'). */
    private fun accept(folder: String, disk: Disk, ownDirs: List<String>): String? {
        val rule = AppRules.folder(disk.canonical(folder)) ?: return null
        if (AppRules.refusal(rule, ownDirs) != null || WINDOWS.containsMatchIn(rule.entry)) return null
        if (AppRules.fileName(rule.entry).lowercase() in VENDOR_ROOTS) return null
        return rule.entry
    }

    /** [found] for state.json: the ids and folders (the labels are ours). */
    fun toJson(found: List<Found>): JSONArray = JSONArray().apply {
        found.forEach { f ->
            put(JSONObject().put("id", f.id).put("folders", JSONArray(f.entries)).apply { f.exe?.let { put("exe", it) } })
        }
    }

    /** state.json's list back; a program this version doesn't have, or a folder no more a rule, is left out. */
    fun fromJson(array: JSONArray?): List<Found> = (0 until (array?.length() ?: 0)).mapNotNull { i ->
        val o = array?.optJSONObject(i) ?: return@mapNotNull null
        val p = BY_ID[o.optString("id")] ?: return@mapNotNull null
        val folders = o.optJSONArray("folders")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            .mapNotNull { (AppRules.parse(it) as? AppRule.Folder)?.entry?.takeUnless(AppRules::isShared) }
        if (folders.isEmpty()) null else Found(p.id, p.label, folders, o.optString("exe").ifEmpty { null })
    }
}
