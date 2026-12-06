package com.titanvps.desktop

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Installed programs for «Раздельное туннелирование»: the Start menu's shortcuts (their
 * targets, by the shortcuts' names) and the registry's Uninstall keys (DisplayName,
 * DisplayIcon, InstallLocation, Publisher), as Windows' own lists name them. Read off the UI
 * thread; every part that fails or takes too long is just left out.
 */
object InstalledApps {
    /**
     * [name] as Windows shows it; [exe] the program (null: only its folder is known); [folder]
     * its folder with a backslash at the end (InstallLocation, else the program's own), for
     * «Вся папка». From the registry also its [publisher] and the Uninstall [key]'s name
     * (RuPrograms tells programs called alike apart by them).
     */
    data class App(val name: String, val exe: String?, val folder: String?, val publisher: String? = null, val key: String? = null)

    /**
     * Windows' two lists as read: apart for [RuPrograms] (each list matched by its own rules),
     * merged ([apps]) for the page. [complete]: the shortcuts were read (PowerShell answered in
     * time).
     */
    class Scan(val shortcuts: List<App>, val registry: List<App>, val complete: Boolean = true) {
        val apps: List<App> by lazy { merge(shortcuts, registry) }
    }

    /** The shortcut targets: one PowerShell for the lot, at most this long. */
    private const val SHORTCUTS_TIMEOUT_SEC = 20L

    /**
     * Each .lnk of the Start menu (all users' and this user's) whose target is an .exe:
     * «name<TAB>target» per line, written to [out] in UTF-8 (not through the console, whose
     * code page would garble Cyrillic names).
     */
    internal fun shortcutsScript(out: String): String = """
        ${'$'}ErrorActionPreference = 'SilentlyContinue'
        ${'$'}lines = New-Object System.Collections.Generic.List[string]
        ${'$'}sh = New-Object -ComObject WScript.Shell
        foreach (${'$'}d in @([Environment]::GetFolderPath('CommonPrograms'), [Environment]::GetFolderPath('Programs'))) {
          if (-not ${'$'}d) { continue }
          Get-ChildItem -LiteralPath ${'$'}d -Recurse -Filter *.lnk | ForEach-Object {
            ${'$'}t = ${'$'}sh.CreateShortcut(${'$'}_.FullName).TargetPath
            if (${'$'}t -and ${'$'}t.EndsWith('.exe', [StringComparison]::OrdinalIgnoreCase)) { ${'$'}lines.Add(${'$'}_.BaseName + "`t" + ${'$'}t) }
          }
        }
        [IO.File]::WriteAllLines(${psQuoted(out)}, ${'$'}lines, (New-Object Text.UTF8Encoding ${'$'}false))
    """.trimIndent()

    /** Windows' own folder: no program to pick there. */
    private val WINDOWS = Regex("""^[A-Za-z]:\\Windows\\""", RegexOption.IGNORE_CASE)

    private val UNINSTALL = listOf(
        WinReg.HKEY_LOCAL_MACHINE to "SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
        WinReg.HKEY_LOCAL_MACHINE to "SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
        WinReg.HKEY_CURRENT_USER to "Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
    )

    /** Windows' lists of programs, read now (a few seconds; at most [SHORTCUTS_TIMEOUT_SEC] for the shortcuts). */
    fun scan(): Scan {
        if (!isWindows) return Scan(emptyList(), emptyList())
        val text = runCatching { readShortcuts() }.getOrNull()
        val shortcuts = text?.let { runCatching { parseShortcuts(it) }.getOrNull() }.orEmpty().mapNotNull(::onDisk)
        val registry = runCatching { readUninstall() }.getOrDefault(emptyList()).mapNotNull(::onDisk)
        return Scan(shortcuts, registry, complete = text != null)
    }

    /** Every installed program found, by name. */
    fun list(): List<App> = scan().apps

    /**
     * [app] with its paths as they are on disk, letter case included (a shortcut or the registry
     * may spell them otherwise; sing-box's names and xray's paths are compared case-sensitively);
     * a path that isn't there any more is dropped, and with neither left the program too.
     */
    private fun onDisk(app: App): App? {
        val exe = app.exe?.let(::File)?.takeIf { it.isFile }?.let { AppRules.exe(AppRules.canonical(it))?.entry }
        val folder = app.folder?.let(::File)?.takeIf { it.isDirectory }?.let { AppRules.programFolder(AppRules.canonical(it))?.entry }
        if (exe == null && folder == null) return null
        return app.copy(exe = exe, folder = folder)
    }

    /** The script's text; null when PowerShell didn't answer in time. */
    private fun readShortcuts(): String? {
        val out = File.createTempFile("titan-shortcuts", ".txt")
        try {
            // Encoded: no quoting of the script on the command line.
            val encoded = java.util.Base64.getEncoder().encodeToString(shortcutsScript(out.absolutePath).toByteArray(Charsets.UTF_16LE))
            val p = ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-EncodedCommand", encoded)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
            if (!p.waitFor(SHORTCUTS_TIMEOUT_SEC, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                return null
            }
            return out.readText(Charsets.UTF_8)
        } finally {
            out.delete()
        }
    }

    private fun readUninstall(): List<App> = UNINSTALL.flatMap { (root, path) ->
        val keys = runCatching { Advapi32Util.registryGetKeys(root, path) }.getOrNull() ?: return@flatMap emptyList()
        keys.mapNotNull { k ->
            val values = runCatching { Advapi32Util.registryGetValues(root, "$path\\$k") }.getOrNull() ?: return@mapNotNull null
            uninstallEntry(values.mapValues { it.value?.toString() }, key = k)
        }
    }

    /** The script's lines as programs: the shortcut's name, its target, its target's folder. */
    internal fun parseShortcuts(text: String): List<App> = text.lineSequence()
        .map { it.trim('\uFEFF', '\r', ' ') }
        .mapNotNull { line ->
            val name = line.substringBefore('\t', "").trim()
            val exe = AppRules.exe(line.substringAfter('\t', "").trim())?.entry ?: return@mapNotNull null
            if (name.isEmpty() || isUninstaller(name, exe)) return@mapNotNull null
            App(name, exe, AppRules.programFolder(exe.substringBeforeLast('\\'))?.entry)
        }
        .toList()

    /**
     * One Uninstall key's values as a program; null for none: no name, a Windows component or
     * an update of another entry, nothing on disk to pick. An icon in Windows' folder is not the
     * program (an MSI keeps its icon as an .exe in Windows\Installer; others show msiexec.exe):
     * its install folder still is. An InstallLocation of many programs (all of Program Files)
     * is not its folder: the program's own is. [key]: the Uninstall key's name.
     */
    internal fun uninstallEntry(values: Map<String, String?>, env: (String) -> String? = System::getenv, key: String? = null): App? {
        val name = values["DisplayName"]?.trim().orEmpty()
        if (name.isEmpty() || values["SystemComponent"] == "1" || !values["ParentKeyName"].isNullOrBlank()) return null
        if (values["ReleaseType"]?.let { "update" in it.lowercase() || "hotfix" in it.lowercase() } == true) return null
        val exe = values["DisplayIcon"]?.let { iconExe(expand(it, env)) }?.takeUnless { isUninstaller(name, it) || WINDOWS.containsMatchIn(it) }
        val folder = values["InstallLocation"]?.let { AppRules.programFolder(expand(it, env).trim().trim('"'))?.entry }
            ?: exe?.let { AppRules.programFolder(it.substringBeforeLast('\\'))?.entry }
        if (exe == null && folder == null) return null
        return App(name, exe, folder, values["Publisher"]?.trim()?.ifEmpty { null }, key)
    }

    /** DisplayIcon «"C:\…\app.exe",0» → C:\…\app.exe; null when it isn't an .exe (an .ico, a DLL). */
    internal fun iconExe(icon: String): String? {
        val path = icon.trim().let { s ->
            if (s.startsWith('"')) s.drop(1).substringBefore('"') else s.replace(Regex(""",\s*-?\d+$"""), "")
        }.trim()
        if (!path.endsWith(".exe", ignoreCase = true)) return null
        return AppRules.exe(path)?.entry
    }

    /** %VARIABLES% in [text] put in, as REG_EXPAND_SZ values keep them; unknown ones stay. */
    internal fun expand(text: String, env: (String) -> String?): String =
        Regex("%([^%]+)%").replace(text) { m -> env(m.groupValues[1]) ?: m.value }

    private fun isUninstaller(name: String, exe: String): Boolean {
        val file = AppRules.fileName(exe).lowercase()
        val n = name.lowercase()
        return file.startsWith("unins") || file.startsWith("uninstall") || "uninstall" in n || "удалить" in n || "удаление" in n
    }

    /**
     * The shortcuts with the registry's folders, then the registry's programs no shortcut has:
     * one row per program (or folder), none of Windows' own, our cores or Titan VPS, by name.
     */
    internal fun merge(shortcuts: List<App>, registry: List<App>): List<App> {
        fun under(path: String?, folder: String?) = path != null && folder != null && path.startsWith(folder, ignoreCase = true)
        val rows = LinkedHashMap<String, App>()
        for (s in shortcuts) {
            // The install folder of the program, if the registry knows it (the shortcut's target
            // can be in a subfolder of it, or be its launcher).
            val folder = registry.mapNotNull { it.folder }.filter { under(s.exe, it) && !isRoot(it) }.maxByOrNull { it.length } ?: s.folder
            rows.putIfAbsent((s.exe ?: folder).orEmpty().lowercase(), s.copy(folder = folder))
        }
        for (r in registry) {
            val covered = rows.values.any { s ->
                (r.exe != null && s.exe.equals(r.exe, ignoreCase = true)) || (r.folder != null && under(s.exe, r.folder))
            }
            if (!covered) rows.putIfAbsent((r.exe ?: r.folder).orEmpty().lowercase(), r)
        }
        return rows.values
            .filter { a -> a.exe?.let { WINDOWS.containsMatchIn(it) } != true && a.folder?.let { WINDOWS.containsMatchIn(it) || isRoot(it) } != true }
            .filterNot { a -> a.exe?.let { AppRules.isOurs(AppRule.Exe(it)) } == true || a.name.equals("Titan VPS", ignoreCase = true) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    private fun isRoot(folder: String) = Regex("""^[A-Za-z]:\\$""").matches(folder)
}
