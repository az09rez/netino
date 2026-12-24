package com.netino.desktop

import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.util.concurrent.TimeUnit

/**
 * "Start with Windows" / "Start with Linux", hidden in the tray. Linux: an XDG autostart entry
 * (~/.config/autostart/netino.desktop), which GNOME, KDE, Xfce, Cinnamon and MATE all read.
 * Windows: as administrator it is a logon task with the highest rights, so Windows doesn't ask at every
 * sign-in; without those rights, the current user's Run key.
 */
object Autostart {
    private const val KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    private const val NAME = "Netino"

    val available get() = (Win.isWindows || Platform.isLinux) && Win.launcher != null

    private val xdgEntry get() = java.io.File(
        System.getenv("XDG_CONFIG_HOME")?.takeIf { it.startsWith("/") } ?: (System.getProperty("user.home") + "/.config"), "autostart/netino.desktop")

    private fun schtasks(vararg args: String): Boolean = runCatching {
        val p = ProcessBuilder(listOf("schtasks.exe") + args).redirectErrorStream(true).start()
        p.inputStream.readAllBytes()
        p.waitFor(15, TimeUnit.SECONDS) && p.exitValue() == 0
    }.getOrDefault(false)

    private const val MADE = "autostart_task"
    private fun stamp() = "1 ${Win.launcher}"

    private fun createTask(exe: String): Boolean {
        val file = java.io.File.createTempFile("netino", ".xml")
        return try {
            file.writeText("\uFEFF" + taskXml(exe, listOfNotNull(System.getenv("USERDOMAIN"), System.getenv("USERNAME")).joinToString("\\")), Charsets.UTF_16LE)
            schtasks("/create", "/tn", NAME, "/xml", file.absolutePath, "/f")
        } finally { file.delete() }
    }

    /**
     * The logon task. As XML, because the command line's defaults are wrong for a VPN: such a task doesn't start on
     * battery power, is stopped after three days and starts for every user of the computer.
     */
    internal fun taskXml(exe: String, user: String): String {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        return """
            <?xml version="1.0" encoding="UTF-16"?>
            <Task version="1.2" xmlns="http://schemas.microsoft.com/windows/2004/02/mit/task">
              <Triggers><LogonTrigger><Enabled>true</Enabled><UserId>${esc(user)}</UserId></LogonTrigger></Triggers>
              <Principals><Principal id="Author"><UserId>${esc(user)}</UserId><LogonType>InteractiveToken</LogonType><RunLevel>HighestAvailable</RunLevel></Principal></Principals>
              <Settings>
                <MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy>
                <DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries>
                <StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>
                <ExecutionTimeLimit>PT0S</ExecutionTimeLimit>
                <Priority>5</Priority>
              </Settings>
              <Actions Context="Author"><Exec><Command>${esc(exe)}</Command><Arguments>--tray</Arguments></Exec></Actions>
            </Task>
        """.trimIndent()
    }

    /**
     * Keeps "Start with Windows" on for those who had it on: an older version's Run key or task becomes today's task.
     * Also after the portable folder was moved.
     */
    fun refresh() {
        if (Win.isAdmin && enabled && (runKey || Store.read(MADE) != stamp())) enabled = true
    }

    /** The key itself is missing on an account where nothing was ever set to start by itself. */
    internal fun runKeyOn(cmd: String) {
        Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, KEY)
        Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, KEY, NAME, cmd)
    }

    private val runKey get() = runCatching { Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, KEY, NAME) }.getOrDefault(false)

    var enabled: Boolean
        get() = available && if (Platform.isLinux) xdgEntry.exists() else (runKey || schtasks("/query", "/tn", NAME))
        set(on) {
            if (!available) return
            if (Platform.isLinux) {
                if (!on) { xdgEntry.delete(); return }
                xdgEntry.parentFile.mkdirs()
                xdgEntry.writeText("""
                    [Desktop Entry]
                    Type=Application
                    Name=Netino
                    Comment=Netino VPN
                    Exec="${Win.launcher}" --tray
                    Icon=${Platform.installRoot?.let { java.io.File(it, "lib/Netino.png") }?.takeIf { it.exists() }?.absolutePath ?: "netino"}
                    Terminal=false
                    X-GNOME-Autostart-enabled=true
                """.trimIndent() + "\n")
                return
            }
            runCatching { Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, KEY, NAME) }
            if (Win.isAdmin) schtasks("/delete", "/tn", NAME, "/f")
            if (!on) return
            val cmd = "\"${Win.launcher}\" --tray"
            if (Win.isAdmin && createTask(Win.launcher!!)) { Store.write(MADE, stamp()); return }
            runKeyOn(cmd)
        }
}
