package com.netino.desktop

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.File

/**
 * Windows must not keep pointing at Netino's proxy when Netino is gone (a crash, an uninstall while connected, a
 * power cut): browsers would have no internet until it is started again. While the proxy is on, a small hidden
 * PowerShell waits for this Netino to end and then turns the setting off; after a power cut the same script runs
 * once at the next sign-in. It needs no administrator rights. The user's earlier setting is put back by Netino's next
 * start (see [SystemProxy.disable]).
 */
internal object ProxyGuard {
    private const val RUN_ONCE = "Software\\Microsoft\\Windows\\CurrentVersion\\RunOnce"
    private const val NAME = "NetinoProxyGuard"
    /** Written by the script when it had to act. */
    const val FIRED = "proxy_guard_fired"

    private val file get() = File(Store.dir, "proxy-guard.ps1")
    private var watcher: Process? = null

    /** [ours]: "127.0.0.1:port". ASCII only: Windows PowerShell reads a file without a BOM in the system's code page. */
    internal fun script(ours: String) = $$"""
        param([int]$Watch = 0, [string]$App = 'Netino')
        if ($Watch -gt 0) { Wait-Process -Id $Watch -ErrorAction SilentlyContinue; Start-Sleep -Seconds 3 }
        # Started again meanwhile: that one looks after the setting
        if (Get-Process -Name $App -ErrorAction SilentlyContinue) { exit }
        $k = 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings'
        $p = Get-ItemProperty -Path $k
        if ($p.ProxyEnable -ne 1 -or $p.ProxyServer -ne '$$ours') { exit }
        Set-ItemProperty -Path $k -Name ProxyEnable -Value 0
        Set-Content -Path (Join-Path $PSScriptRoot '$$FIRED.txt') -Value '1'
        $w = Add-Type -Name W -Namespace Netino -PassThru -MemberDefinition '[DllImport("wininet.dll")] public static extern bool InternetSetOption(IntPtr h, int o, IntPtr b, int l);'
        [void]$w::InternetSetOption([IntPtr]::Zero, 39, [IntPtr]::Zero, 0)
        [void]$w::InternetSetOption([IntPtr]::Zero, 37, [IntPtr]::Zero, 0)
    """.trimIndent().replace("\n", "\r\n") + "\r\n"

    private fun command(vararg args: String) =
        listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-ExecutionPolicy", "Bypass", "-File", file.path) + args

    /** Runs the script beside Netino; it waits until process [pid] has ended. */
    internal fun watch(pid: Long, app: String): Process = ProcessBuilder(command("-Watch", "$pid", "-App", app))
        .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()

    @Synchronized
    fun on(ours: String) {
        val app = Win.selfExe?.let { File(it).nameWithoutExtension } ?: "Netino"
        file.writeText(script(ours))
        Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, RUN_ONCE, NAME,
            command().joinToString(" ") { if (it == file.path) "\"$it\"" else it })
        if (watcher?.isAlive != true) watcher = watch(ProcessHandle.current().pid(), app)
    }

    @Synchronized
    fun off() {
        watcher?.destroy(); watcher = null
        runCatching {
            if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN_ONCE, NAME)) Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, RUN_ONCE, NAME)
        }
        Store.delete(FIRED)
    }
}
