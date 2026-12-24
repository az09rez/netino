package com.netino.desktop

import com.netino.vpn.core.XrayCore

/**
 * Kill switch for the full tunnel: Windows Firewall blocks every connection out except Xray's own, Netino's,
 * those from the tunnel's address (what programs send into the tunnel) and the local network. If the tunnel
 * drops, nothing leaves outside it until Netino reconnects or the user disconnects. The firewall's previous
 * default is saved and put back on disconnect, and at the next start if Netino was killed meanwhile.
 *
 * The block must never outlive Netino (a crash, an uninstall while connected, a power cut): before it goes on, a
 * Windows scheduled task is set up that puts the firewall back at the next boot, and within five minutes once this
 * Netino is no longer running. It carries everything it needs, so it works with Netino already deleted. If the task
 * can't be made, the kill switch doesn't go on.
 */
object KillSwitch {
    private const val GROUP = "Netino Kill Switch"
    const val TASK = "Netino Kill Switch Recovery"
    /** The tunnel's own addresses (its "gateway" in the TUN settings): stable across reconnects, unlike the adapter. */
    const val TUN_V4 = "172.19.0.1"
    const val TUN_V6 = "fdfe:dcba:9876::1"

    val active get() = Store.read("killswitch") != null

    /** Profile → default outbound action, from the saved lines ("Public=Allow=True"). */
    internal fun restoreCommands(saved: String): List<String> = saved.lines().mapNotNull { line ->
        val p = line.trim().split('=')
        // Only names and values Windows has: this text also ends up in the task's command
        if (p.size < 2 || p[0] !in PROFILES || p[1] !in ACTIONS) null
        // "Block" was already there before Netino: the user's own policy, put back as it was
        else "Set-NetFirewallProfile -Name '${p[0]}' -DefaultOutboundAction ${p[1]}"
    }.ifEmpty { listOf("Set-NetFirewallProfile -All -DefaultOutboundAction NotConfigured") } +
        "Get-NetFirewallRule -Group '$GROUP' -ErrorAction SilentlyContinue | Remove-NetFirewallRule"

    private val PROFILES = setOf("Domain", "Private", "Public")
    private val ACTIONS = setOf("Allow", "Block", "NotConfigured")

    /** What the task runs: nothing while process [pid] is still [exe]; else the firewall as it was, and the task gone. */
    internal fun recoveryScript(saved: String, pid: Long, exe: String): String = (
        // Any error stops it before the task removes itself: it tries again five minutes later
        listOf("\$ErrorActionPreference = 'Stop'", "\$p = Get-Process -Id $pid -ErrorAction SilentlyContinue", "if (\$p -and \$p.ProcessName -eq '${exe.replace("'", "''").replace("\"", "")}') { exit }") +
            restoreCommands(saved) + "Unregister-ScheduledTask -TaskName '$TASK' -Confirm:\$false").joinToString("; ")

    private fun registerRecovery(saved: String, pid: Long, exe: String) {
        val arg = "-NoProfile -NonInteractive -ExecutionPolicy Bypass -Command \"${recoveryScript(saved, pid, exe)}\""
        Win.powershell("""
            ${'$'}a = New-ScheduledTaskAction -Execute 'powershell.exe' -Argument ${Win.psQuote(arg)}
            ${'$'}t = @((New-ScheduledTaskTrigger -AtStartup), (New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(5) -RepetitionInterval (New-TimeSpan -Minutes 5)))
            ${'$'}s = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable -MultipleInstances IgnoreNew -ExecutionTimeLimit (New-TimeSpan -Minutes 4)
            ${'$'}u = New-ScheduledTaskPrincipal -UserId 'S-1-5-18' -LogonType ServiceAccount -RunLevel Highest
            Register-ScheduledTask -TaskName '$TASK' -Action ${'$'}a -Trigger ${'$'}t -Settings ${'$'}s -Principal ${'$'}u -Force | Out-Null
        """.trimIndent())
    }

    /** Needs administrator rights (the full tunnel has them). [pid]: whose end lifts the block (a parameter for the self-test). */
    fun enable(pid: Long = ProcessHandle.current().pid()) {
        if (!Win.isWindows || active) return
        val q = Win::psQuote
        val out = Win.powershell("""
            ${'$'}g = ${q(GROUP)}
            ${'$'}old = @(Get-NetFirewallRule -Group ${'$'}g -ErrorAction SilentlyContinue)
            if (${'$'}old.Count -gt 0) { "LEFTOVER"; ${'$'}old | Remove-NetFirewallRule }
            New-NetFirewallRule -Group ${'$'}g -DisplayName 'Netino: Xray' -Direction Outbound -Action Allow -Program ${q(XrayCore.exePath)} | Out-Null
            ${Win.selfExe?.let { "New-NetFirewallRule -Group \$g -DisplayName 'Netino' -Direction Outbound -Action Allow -Program ${q(it)} | Out-Null" }.orEmpty()}
            New-NetFirewallRule -Group ${'$'}g -DisplayName 'Netino: tunnel' -Direction Outbound -Action Allow -LocalAddress $TUN_V4,$TUN_V6 | Out-Null
            New-NetFirewallRule -Group ${'$'}g -DisplayName 'Netino: local network' -Direction Outbound -Action Allow -RemoteAddress LocalSubnet,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,169.254.0.0/16,fe80::/10,ff00::/8,224.0.0.0/4 | Out-Null
            New-NetFirewallRule -Group ${'$'}g -DisplayName 'Netino: DHCP' -Direction Outbound -Action Allow -Protocol UDP -LocalPort 68,546 | Out-Null
            Get-NetFirewallProfile | ForEach-Object { "SAVED " + ${'$'}_.Name + "=" + ${'$'}_.DefaultOutboundAction + "=" + ${'$'}_.Enabled }
        """.trimIndent())
        // Our rules were still there though nothing says so (Netino's folder was deleted): a "Block" found now is ours,
        // not the user's, and must not be saved as what to go back to
        val leftover = out.lines().any { it.trim() == "LEFTOVER" }
        val saved = out.lines().filter { it.startsWith("SAVED ") }.map { it.removePrefix("SAVED ").trim() }
            .map { if (leftover) it.replace("=Block=", "=NotConfigured=") else it }
        // The way back first, then the block: a crash between the two still restores
        registerRecovery(saved.joinToString("\n"), pid, Win.selfExe?.let { java.io.File(it).nameWithoutExtension } ?: "Netino")
        Store.write("killswitch", saved.joinToString("\n"))
        Win.powershell("Set-NetFirewallProfile -All -DefaultOutboundAction Block")
        if (saved.any { it.endsWith("=False") }) Controller.log(L.t("فایروال ویندوز روی بعضی شبکه‌ها خاموش است؛ قطع امن آنجا کار نمی‌کند",
            "Windows Firewall is off for some networks; the kill switch can't work there"))
    }

    /** Puts the firewall back as it was. */
    fun disable() {
        if (!Win.isWindows) return
        val saved = Store.read("killswitch") ?: return
        Win.powershell(restoreCommands(saved).joinToString("\n"))
        Store.delete("killswitch")
        // Only after the firewall is back: until then the task is the safety net
        runCatching { Win.powershell("Unregister-ScheduledTask -TaskName '$TASK' -Confirm:\$false -ErrorAction SilentlyContinue") }
    }

    /**
     * At start, after a crash: whether the block is really still there. The recovery task may have lifted it already
     * (it can't tell Netino); then only the note about it is cleared.
     */
    fun leftOver(): Boolean {
        if (!active) return false
        val rules = runCatching { Win.powershell("@(Get-NetFirewallRule -Group '$GROUP' -ErrorAction SilentlyContinue).Count").trim().lines().last().trim().toInt() }.getOrNull()
        if (rules == 0) { Store.delete("killswitch"); return false }
        return true
    }
}
