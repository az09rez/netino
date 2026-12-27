package com.netino.desktop

import com.netino.vpn.core.XrayCore
import com.sun.jna.Pointer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Kill switch for the full tunnel: while it is on, nothing leaves the computer except what goes through the tunnel,
 * Netino's and Xray's own connections and the local network. If the tunnel drops, nothing leaves outside it until
 * Netino reconnects or the user releases it.
 *
 * The block is a set of Windows Filtering Platform filters ([Wfp]). Until 3.2.0 it was Windows Firewall's default
 * for outgoing connections set to "block", which let through every program that had an "allow" rule of its own
 * (Store apps, many installed programs) and did nothing at all where another antivirus had turned Windows Firewall
 * off. The filters are tied to Netino's process: they go away with it, so the block can't outlive Netino.
 */
object KillSwitch {
    /** The tunnel's own addresses (its "gateway" in the TUN settings): stable across reconnects, unlike the adapter. */
    const val TUN_V4 = "172.19.0.1"
    const val TUN_V6 = "fdfe:dcba:9876::1"

    @Volatile private var engine: Pointer? = null
    private val _on = MutableStateFlow(false)
    /** Whether the block is on now (the home screen's red banner follows it). */
    val on: StateFlow<Boolean> = _on.asStateFlow()
    val active get() = _on.value

    /** Needs administrator rights (the full tunnel has them). */
    @Synchronized fun enable() {
        if (!Win.isWindows || engine != null) return
        val apps = listOfNotNull(XrayCore.exePath, Win.selfExe).filter { java.io.File(it).isFile }.distinct()
        val svchost = System.getenv("SystemRoot").orEmpty().ifEmpty { "C:\\Windows" } + "\\System32\\svchost.exe"
        engine = Wfp.open(Wfp.rules(apps, TUN_V4, TUN_V6, svchost))
        _on.value = true
    }

    /** Lifts the block (and, once, what an older version may have left in Windows Firewall). */
    @Synchronized fun disable() {
        if (!Win.isWindows) return
        engine?.let { e ->
            engine = null
            Wfp.close(e)
        }
        _on.value = false
        Legacy.restore()
    }

    /** At start: whether an older version left Windows Firewall blocking everything (a crash while it was on). */
    fun leftOver(): Boolean = Legacy.leftOver()

    /**
     * Netino 3.2.0 and older: the firewall's previous default was saved under "killswitch" and a scheduled task put
     * it back if Netino was gone. Kept only to undo that once after an update.
     */
    internal object Legacy {
        private const val GROUP = "Netino Kill Switch"
        const val TASK = "Netino Kill Switch Recovery"
        private val PROFILES = setOf("Domain", "Private", "Public")
        private val ACTIONS = setOf("Allow", "Block", "NotConfigured")

        /** Profile → default outbound action, from the saved lines ("Public=Allow=True"). */
        fun restoreCommands(saved: String): List<String> = saved.lines().mapNotNull { line ->
            val p = line.trim().split('=')
            if (p.size < 2 || p[0] !in PROFILES || p[1] !in ACTIONS) null
            // "Block" was already there before Netino: the user's own policy, put back as it was
            else "Set-NetFirewallProfile -Name '${p[0]}' -DefaultOutboundAction ${p[1]}"
        }.ifEmpty { listOf("Set-NetFirewallProfile -All -DefaultOutboundAction NotConfigured") } +
            "Get-NetFirewallRule -Group '$GROUP' -ErrorAction SilentlyContinue | Remove-NetFirewallRule"

        fun restore() {
            val saved = Store.read("killswitch") ?: return
            Win.powershell(restoreCommands(saved).joinToString("\n"))
            Store.delete("killswitch")
            runCatching { Win.powershell("Unregister-ScheduledTask -TaskName '$TASK' -Confirm:\$false -ErrorAction SilentlyContinue") }
        }

        /** The recovery task may have lifted it already (it can't tell Netino); then only the note is cleared. */
        fun leftOver(): Boolean {
            if (!Win.isWindows || Store.read("killswitch") == null) return false
            val rules = runCatching { Win.powershell("@(Get-NetFirewallRule -Group '$GROUP' -ErrorAction SilentlyContinue).Count").trim().lines().last().trim().toInt() }.getOrNull()
            if (rules == 0) { Store.delete("killswitch"); return false }
            return true
        }
    }
}
