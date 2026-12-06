package com.titanvps.desktop

/**
 * A program picked in «Раздельное туннелирование», as state.json keeps it (excludedApps,
 * vpnApps):
 * - an exe name, «chrome.exe»: every program of that name (as before);
 * - one exe file, «C:\Program Files\App\app.exe»;
 * - a whole folder, a backslash at the end, «C:\Games\Steam\»: every program in it and in its
 *   subfolders (a launcher and the games it starts, versioned folders such as Discord's
 *   app-1.0.9xxx).
 * An older version takes a path for a name no program has: there it matches nothing.
 */
sealed interface AppRule {
    /** As saved: the name, or the path with backslashes (a folder's ends in one). */
    val entry: String

    data class Name(override val entry: String) : AppRule
    data class Exe(override val entry: String) : AppRule
    data class Folder(override val entry: String) : AppRule
}

object AppRules {
    /**
     * Names other programs have too (Yandex Browser is browser.exe; launcher.exe, update.exe and
     * setup.exe are everywhere): picked by name, every program so named comes along.
     */
    private val GENERIC = setOf(
        "browser.exe", "launcher.exe", "update.exe", "updater.exe", "setup.exe", "installer.exe",
        "app.exe", "client.exe", "game.exe", "main.exe", "start.exe",
    )

    private val DRIVE = Regex("""^[A-Za-z]:\\""")
    private val UNC = Regex("""^\\\\[^\\]+\\[^\\]+""")

    /**
     * A disk, and folders that hold many programs or a profile's files rather than one program
     * (Program Files, AppData, Downloads…): picked whole, every program in them would bypass
     * the VPN.
     */
    private val SHARED = listOf(
        """[A-Za-z]:\\""",
        """\\\\[^\\]+\\[^\\]+\\""",
        """[A-Za-z]:\\Program Files(?: \(x86\))?\\(?:Common Files\\)?""",
        """[A-Za-z]:\\(?:ProgramData|Windows|Users)\\""",
        """[A-Za-z]:\\Users\\[^\\]+\\(?:AppData\\(?:(?:Local|Roaming|LocalLow)\\)?|AppData\\Local\\Programs\\|Desktop\\|Documents\\|Downloads\\)?""",
    ).map { Regex("^$it$", RegexOption.IGNORE_CASE) }

    /** [entry] as a rule; null when it is none (blank, a relative path). */
    fun parse(entry: String): AppRule? {
        val e = entry.trim()
        if (e.isEmpty()) return null
        if ('\\' !in e && '/' !in e && ':' !in e) return AppRule.Name(e)
        val path = normalize(e)
        if (!DRIVE.containsMatchIn(path) && !UNC.containsMatchIn(path)) return null
        return if (path.endsWith("\\")) AppRule.Folder(path) else AppRule.Exe(path)
    }

    /** The rule for the exe file at [path]; null if it isn't an absolute path. */
    fun exe(path: String): AppRule.Exe? = parse(normalize(path).trimEnd('\\')) as? AppRule.Exe

    /** The rule for the folder at [path] (with or without the backslash at the end). */
    fun folder(path: String): AppRule.Folder? = parse(normalize(path).trimEnd('\\') + "\\") as? AppRule.Folder

    /** A disk, or a folder of many programs ([SHARED]): not one program's own folder. */
    fun isShared(folder: String): Boolean = (normalize(folder).trimEnd('\\') + "\\").let { f -> SHARED.any { it.matches(f) } }

    /** The folder at [path] as a program's own («Вся папка»); none for a disk or a folder of many programs. */
    fun programFolder(path: String): AppRule.Folder? = folder(path)?.takeUnless { isShared(it.entry) }

    /**
     * [file]'s path as Windows has it on disk, letter case included (xray compares paths
     * case-sensitively), short 8.3 names and «..» resolved; as it is if Windows can't say.
     */
    fun canonical(file: java.io.File): String = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)

    /** Backslashes only, one between names (two at the start of a network path). */
    fun normalize(path: String): String {
        val p = path.trim().replace('/', '\\')
        val body = p.trimStart('\\').replace(Regex("""\\{2,}"""), "\\\\")
        return when {
            p.startsWith("\\\\") -> "\\\\$body"
            p.startsWith("\\") -> "\\$body"
            else -> body
        }
    }

    /** The file name at the end of [path]. */
    fun fileName(path: String): String = normalize(path).trimEnd('\\').substringAfterLast('\\')

    /**
     * [rule] takes the program [name] at [path] (null: not known), letter case aside, as Windows
     * has it.
     */
    fun covers(rule: AppRule, name: String, path: String?): Boolean = when (rule) {
        is AppRule.Name -> rule.entry.equals(name, ignoreCase = true)
        is AppRule.Exe -> path != null && rule.entry.equals(normalize(path), ignoreCase = true)
        is AppRule.Folder -> path != null && normalize(path).startsWith(rule.entry, ignoreCase = true)
    }

    /** One of our own cores or the app: always direct (a loop otherwise), never in a list. */
    fun isOurs(rule: AppRule): Boolean = when (rule) {
        is AppRule.Name -> TunConfig.ALWAYS_DIRECT.any { it.equals(rule.entry, true) }
        is AppRule.Exe -> TunConfig.ALWAYS_DIRECT.any { it.equals(fileName(rule.entry), true) }
        is AppRule.Folder -> false
    }

    /** A name other programs have too: better picked as its folder. */
    fun isGeneric(name: String): Boolean = name.lowercase() in GENERIC

    /**
     * What a program's switch picks: its name, as before (every copy and version of it), or
     * when other programs have that name too ([isGeneric]) and its file is known, that file.
     */
    fun forProgram(name: String, path: String?): AppRule =
        path?.takeIf { isGeneric(name) }?.let(::exe) ?: AppRule.Name(name)

    /**
     * Why [rule] can't be picked; null when it can. [appDirs]: Titan VPS's own folders (the
     * app's, the cores').
     */
    fun refusal(rule: AppRule, appDirs: List<String>): String? {
        if (isOurs(rule)) return "Это часть Titan VPS — её выбирать не нужно"
        if (rule !is AppRule.Folder) return null
        val e = rule.entry
        if (Regex("""^[A-Za-z]:\\$""").matches(e) || Regex("""^\\\\[^\\]+\\[^\\]+\\$""").matches(e)) {
            return "Выберите папку программы, а не весь диск"
        }
        if (appDirs.any { (normalize(it).trimEnd('\\') + "\\").startsWith(e, ignoreCase = true) }) {
            return "В этой папке и сам Titan VPS — выберите папку самой программы"
        }
        if (isShared(e)) return "В этой папке много программ — выберите папку самой программы"
        return null
    }

    /**
     * [rule] as a sing-box process_path_regex (Go RE2), letter case aside as on Windows: the
     * exact file, or everything under the folder; null for a name (process_name).
     */
    fun pathRegex(rule: AppRule): String? = when (rule) {
        is AppRule.Name -> null
        is AppRule.Exe -> "(?i)^" + Re2.quote(rule.entry) + "$"
        is AppRule.Folder -> "(?i)^" + Re2.quote(rule.entry)
    }

    /**
     * [rule] as xray's routing `process` value (Xray-core app/router/condition.go): a name
     * without .exe (xray drops it the same way), an absolute path with forward slashes, a folder
     * ending in one. Compared case-sensitively with the path Windows reports, hence [canonical].
     */
    fun xrayProcess(rule: AppRule): String = when (rule) {
        is AppRule.Name -> rule.entry.removeSuffix(".exe")
        is AppRule.Exe, is AppRule.Folder -> rule.entry.replace('\\', '/')
    }
}

/** Go RE2 (sing-box) quoting: what Go's regexp.QuoteMeta escapes, nothing else. */
object Re2 {
    private const val SPECIAL = """\.+*?()|[]{}^$"""

    /** [text] as a regex that matches exactly it. */
    fun quote(text: String): String = buildString {
        for (ch in text) {
            if (ch in SPECIAL) append('\\')
            append(ch)
        }
    }
}

/**
 * What a connection's configs take from «Раздельное туннелирование»; a connect remembers it,
 * so leaving the page reconnects only when it changed. [apps]: the entries, in order, our own
 * and the unreadable ones left out; [only]: they are the only programs through the VPN.
 */
data class AppSplit(val apps: List<String>, val only: Boolean) {
    /**
     * The programs xray sends direct by itself: system proxy only. In TUN sing-box splits, and
     * xray sees sing-box.exe as every connection's program.
     */
    fun xrayBypass(tun: Boolean): List<String> = if (tun || only) emptyList() else apps

    companion object {
        val NONE = AppSplit(emptyList(), false)

        /**
         * TUN: the list of [appsMode]. System proxy: the exclusion list, whatever [appsMode] says:
         * xray sees only the programs that use the proxy, so «Только выбранные» (everything else
         * direct) is left to «Весь компьютер».
         */
        fun of(tun: Boolean, appsMode: String, excluded: Collection<String>, vpn: Collection<String>): AppSplit {
            val only = tun && appsMode == "only"
            val apps = (if (only) vpn else excluded)
                .mapNotNull(AppRules::parse).filterNot(AppRules::isOurs)
                .map { it.entry }.distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
            return AppSplit(apps, only)
        }
    }
}

/**
 * The exclusion list as Android keeps it: the user's own [excluded] entries, the preset
 * «Российские приложения без VPN» ([ruBypass], on by default) and the Russian programs
 * switched off inside it ([ruOff], by [RuPrograms.Found.id]).
 */
data class Exclusions(val excluded: Set<String>, val ruBypass: Boolean = true, val ruOff: Set<String> = emptySet()) {
    /**
     * What bypasses the VPN: the user's own entries and, with the preset on, the Russian
     * programs [found] here but those switched off.
     */
    fun effective(found: List<RuPrograms.Found>): Set<String> =
        excluded + if (ruBypass) found.filter { it.id !in ruOff }.flatMap { it.entries } else emptyList()

    /** [program]'s switch: on by the preset (unless switched off), or by an entry of the user's own or a folder it is in. */
    fun isOn(program: RuPrograms.Found): Boolean =
        (ruBypass && program.id !in ruOff) || excluded.any { program.owns(it) || program.isIn(it) }

    /**
     * The preset on or off, as Android's setRuAppsBypass: every Russian program goes by it
     * again, none stays switched off and the user's own entries for them go.
     */
    fun withPreset(on: Boolean, found: List<RuPrograms.Found>): Exclusions =
        Exclusions(excluded.filterNot { e -> found.any { it.owns(e) } }.toSet(), on, emptySet())

    /**
     * [program]'s switch in the list, as Android's setExcluded: off is remembered inside the
     * preset and drops the user's own entries for it; on with the preset off makes its folders
     * the user's own.
     */
    fun withProgram(program: RuPrograms.Found, on: Boolean): Exclusions {
        val rest = excluded.filterNot(program::owns).toSet()
        return if (on) Exclusions(if (ruBypass) rest else rest + program.entries, ruBypass, ruOff - program.id)
        else Exclusions(rest, ruBypass, ruOff + program.id)
    }
}

/**
 * A row of the page: a picked entry ([entry]), or a program no picked rule takes yet. [name]:
 * the exe's name ("" for a folder), [path] the exe's path when known, [folder] the folder
 * «Вся папка» picks, [icon] the file or folder whose icon the row shows, [pick] what its switch
 * picks (null for a picked row: its switch unpicks [entry]).
 */
data class AppRow(
    val section: Section,
    val title: String,
    val detail: String?,
    val name: String,
    val path: String?,
    val folder: String?,
    val icon: String?,
    val entry: String? = null,
    val pick: AppRule? = null,
) {
    enum class Section { PICKED, RUNNING, INSTALLED }

    /** Picked by a name other programs have too: «лучше выбрать папку». */
    val generic: Boolean get() = name.isNotEmpty() && AppRules.isGeneric(name)
}

object AppRows {
    /**
     * «Выбранные» (every picked entry, by title), then «Запущенные» and «Установленные» that no
     * picked rule takes; installed ones that are running are shown once, as running. [query]:
     * a part of the title, name or path, letter case aside.
     */
    fun build(
        picked: Collection<String>, running: List<RunningApps.App>, installed: List<InstalledApps.App>, query: String = "",
    ): List<AppRow> {
        val rules = picked.map { it to AppRules.parse(it) }
        fun taken(name: String, path: String?) = rules.any { (_, r) -> r != null && AppRules.covers(r, name, path) }
        fun installedAt(path: String?) = path?.let { p -> installed.firstOrNull { it.exe.equals(p, ignoreCase = true) } }
        /** The install folder (Windows' lists) the program at [path] is in. */
        fun installFolderOf(path: String?): String? = path?.let { p ->
            installed.mapNotNull { it.folder }.filter { p.startsWith(it, ignoreCase = true) }.maxByOrNull { it.length }
        }
        /** The install folder the program at [path] is in, else its own. */
        fun folderOf(path: String?): String? = installFolderOf(path)
            ?: path?.let { p -> AppRules.programFolder(AppRules.normalize(p).substringBeforeLast('\\'))?.entry }
        /**
         * The switch of the program [name] at [path]: [AppRules.forProgram], but a name other
         * programs have too in a known install folder picks that folder. Such a file is often
         * the launcher of the program itself, another file there (Discord's Update.exe starts
         * app-1.0.x\Discord.exe, a game's launcher.exe its game): alone it would leave the
         * program in the VPN with its switch on.
         */
        fun pickFor(name: String, path: String?, installFolder: String?): AppRule =
            installFolder?.takeIf { AppRules.isGeneric(name) }?.let(AppRules::folder) ?: AppRules.forProgram(name, path)

        val pickedRows = rules.map { (entry, rule) ->
            when (rule) {
                is AppRule.Name -> {
                    val path = running.firstOrNull { it.exe.equals(rule.entry, true) }?.path
                        ?: installed.firstOrNull { a -> a.exe?.let { AppRules.fileName(it).equals(rule.entry, true) } == true }?.exe
                    AppRow(AppRow.Section.PICKED, installedAt(path)?.name ?: rule.entry, "По имени файла: ${rule.entry}",
                        rule.entry, path, folderOf(path), path, entry)
                }
                is AppRule.Exe -> AppRow(AppRow.Section.PICKED, installedAt(rule.entry)?.name ?: AppRules.fileName(rule.entry), rule.entry,
                    AppRules.fileName(rule.entry), rule.entry, folderOf(rule.entry), rule.entry, entry)
                is AppRule.Folder -> {
                    val app = installed.firstOrNull { it.folder.equals(rule.entry, ignoreCase = true) }
                    AppRow(AppRow.Section.PICKED, app?.name ?: AppRules.fileName(rule.entry).ifEmpty { rule.entry }, "Вся папка: ${rule.entry}",
                        "", null, null, app?.exe ?: rule.entry, entry)
                }
                null -> AppRow(AppRow.Section.PICKED, entry, "Не программа и не папка — снимите отметку", "", null, null, null, entry)
            }
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })

        val runningRows = running.filterNot { taken(it.exe, it.path) }.map { a ->
            AppRow(AppRow.Section.RUNNING, installedAt(a.path)?.name ?: a.exe, a.path, a.exe, a.path, folderOf(a.path), a.path,
                pick = pickFor(a.exe, a.path, installFolderOf(a.path)))
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })

        val installedRows = installed.filterNot { a ->
            val exe = a.exe
            if (exe != null) taken(AppRules.fileName(exe), exe) || running.any { it.path.equals(exe, ignoreCase = true) }
            else rules.any { (_, r) -> r is AppRule.Folder && a.folder?.startsWith(r.entry, ignoreCase = true) == true }
        }.map { a ->
            val pick = a.exe?.let { pickFor(AppRules.fileName(it), it, a.folder) } ?: a.folder?.let(AppRules::folder)
            AppRow(AppRow.Section.INSTALLED, a.name, a.exe ?: a.folder, a.exe?.let(AppRules::fileName).orEmpty(), a.exe, a.folder, a.exe ?: a.folder,
                pick = pick)
        }

        val q = query.trim().lowercase()
        return (pickedRows + runningRows + installedRows).filter { r ->
            q.isEmpty() || listOfNotNull(r.title, r.detail, r.name).any { q in it.lowercase() }
        }
    }
}
