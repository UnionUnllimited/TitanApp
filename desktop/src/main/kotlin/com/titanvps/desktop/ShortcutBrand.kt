package com.titanvps.desktop

import java.io.File
import java.util.concurrent.TimeUnit

/** The two per-user shortcuts installed by titan.iss. Do not create shortcuts, change their
 * targets or replace custom icons. Portable copies and development runs leave them alone. */
internal object ShortcutBrand {
    @Synchronized
    fun refresh(brand: TitanBrand) {
        if (!isWindows) return
        val installed = File(System.getenv("LOCALAPPDATA") ?: return, "Programs/Titan VPS/Titan VPS.exe")
        val running = System.getProperty("jpackage.app-path") ?: ProcessHandle.current().info().command().orElse(null) ?: return
        if (!installed.isFile || installed != File(running)) return
        val icon = File(AppPaths.coreDir, "icon-new-year.ico")
        if (!icon.isFile) return
        val shell = File(System.getenv("SystemRoot") ?: return, "System32/WindowsPowerShell/v1.0/powershell.exe")
        val process = ProcessBuilder(
            shell.path, "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", updateLinks,
        ).apply {
            environment()["TITAN_SHORTCUT_TARGET"] = installed.absolutePath
            environment()["TITAN_SHORTCUT_ICON"] = icon.absolutePath
            environment()["TITAN_SHORTCUT_FESTIVE"] = (brand == TitanBrand.HOLIDAY).toString()
        }.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        if (!process.waitFor(8, TimeUnit.SECONDS)) process.destroyForcibly()
    }

    // Only the two known names, the exact installed exe and its stock icon or our own holiday icon.
    // The WScript shortcut API updates the Explorer icon cache on Save.
    internal val updateLinks = """
        ${'$'}ErrorActionPreference = 'Stop'
        ${'$'}target = ${'$'}env:TITAN_SHORTCUT_TARGET
        ${'$'}holiday = ${'$'}env:TITAN_SHORTCUT_ICON + ',0'
        ${'$'}normal = ${'$'}target + ',0'
        ${'$'}festive = ${'$'}env:TITAN_SHORTCUT_FESTIVE -eq 'true'
        ${'$'}shell = New-Object -ComObject WScript.Shell
        foreach (${'$'}folder in @('Programs','DesktopDirectory')) {
            ${'$'}dir = [Environment]::GetFolderPath(${'$'}folder)
            if (!${'$'}dir) { continue }
            ${'$'}path = Join-Path ${'$'}dir 'Titan VPS.lnk'
            if (!(Test-Path -LiteralPath ${'$'}path -PathType Leaf)) { continue }
            if ((Get-Item -LiteralPath ${'$'}path -Force).Attributes -band [IO.FileAttributes]::ReparsePoint) { continue }
            ${'$'}link = ${'$'}shell.CreateShortcut(${'$'}path)
            if (${'$'}link.TargetPath -ne ${'$'}target -or ${'$'}link.Arguments) { continue }
            ${'$'}current = ${'$'}link.IconLocation -replace ',\s*0${'$'}', ',0'
            if (${'$'}festive -and ${'$'}current -in @('', ',0', ${'$'}normal)) {
                ${'$'}link.IconLocation = ${'$'}holiday
            } elseif (!${'$'}festive -and ${'$'}current -eq ${'$'}holiday) {
                ${'$'}link.IconLocation = ${'$'}normal
            } else { continue }
            ${'$'}link.Save()
        }
    """.trimIndent()
}
