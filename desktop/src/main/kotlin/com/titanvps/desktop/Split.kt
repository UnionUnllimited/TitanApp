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
