package com.netino.desktop

import com.netino.vpn.core.DataCap
import com.netino.vpn.data.AppSettings
import com.netino.vpn.data.NetKey
import com.netino.vpn.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime

/**
 * Turning on and off by itself, as on the phone:
 *  - programs: connects while one of the chosen programs runs, disconnects 2 minutes after the last one closed, if
 *    it was this that connected
 *  - networks: a computer has no "mobile data", so the user marks trusted networks (home, work): off there, on elsewhere
 *  - quiet hours: off between two times, and back on afterwards if it was on before
 */
object Automation {

    /** Whether [minute] (after midnight) falls in the quiet hours, which may run past midnight. */
    fun inQuiet(from: Int, to: Int, minute: Int) = if (from <= to) minute in from until to else minute >= from || minute < to

    enum class Act { CONNECT, DISCONNECT }

    /** What the world looks like at one check. [programs]: exe names running now, lower case. */
    data class Now(
        val time: Long, val minute: Int, val net: String, val programs: Set<String>, val vpnOn: Boolean, val mayStart: Boolean,
        /** Something of the user's is running (a search, a test): not connected yet, but nothing to undo either. */
        val busy: Boolean = false,
    )

    data class Rules(
        val quiet: Boolean = false, val quietFrom: Int = 0, val quietTo: Int = 0,
        val onUntrusted: Boolean = false, val offTrusted: Boolean = false, val trusted: Set<String> = emptySet(),
        val apps: Set<String> = emptySet(),
    ) {
        val any get() = quiet || onUntrusted || offTrusted || apps.isNotEmpty()
    }

    /** Remembers what it did, so the user's own choices stick: rules act on a change, never against a manual one. */
    class Decider(private var lastNet: String = "") {
        private var quiet = false
        private var onBeforeQuiet = false
        private var startedByUs = false
        private var appsOpen = false
        private var leftAt = 0L

        fun step(r: Rules, n: Now): Act? {
            // ---- quiet hours ----
            val nowQuiet = r.quiet && inQuiet(r.quietFrom, r.quietTo, n.minute)
            if (nowQuiet && !quiet) {
                quiet = true
                onBeforeQuiet = n.vpnOn
                lastNet = n.net
                if (n.vpnOn) { startedByUs = false; return Act.DISCONNECT }
            } else if (!nowQuiet && quiet) {
                quiet = false
                val back = onBeforeQuiet && !n.vpnOn && n.mayStart
                onBeforeQuiet = false
                if (back) return Act.CONNECT
            }
            // ---- networks: on the change only ----
            val changed = n.net != lastNet && n.net != NO_NET
            if (changed) {
                lastNet = n.net
                val trusted = n.net in r.trusted
                if (trusted && r.offTrusted && n.vpnOn) { startedByUs = false; return Act.DISCONNECT }
                if (!trusted && r.onUntrusted && !quiet && !n.vpnOn && n.mayStart) return Act.CONNECT
            }
            // ---- programs: when one opens (a manual disconnect while it runs sticks) ----
            val open = r.apps.any { it.lowercase() in n.programs }
            val opened = open && !appsOpen
            // Couldn't act on it yet (a search is running): try again at the next check
            if (!quiet && !(opened && !n.vpnOn && !n.mayStart)) appsOpen = open
            if (!n.vpnOn && !n.busy) { startedByUs = false; leftAt = 0 }
            if (quiet) return null
            if (opened && !n.vpnOn && n.mayStart) { startedByUs = true; return Act.CONNECT }
            if (open || !startedByUs) leftAt = 0
            else {
                if (leftAt == 0L) leftAt = n.time
                if (n.time - leftAt >= LEAVE_MS) { startedByUs = false; leftAt = 0; return Act.DISCONNECT }
            }
            return null
        }
    }

    private const val LEAVE_MS = 120_000L
    private const val NO_NET = "other"

    fun rules(s: AppSettings = Repository.settings.value) = Rules(
        quiet = s.quietEnabled, quietFrom = s.quietFrom, quietTo = s.quietTo,
        onUntrusted = Prefs.autoOnUntrusted, offTrusted = Prefs.autoOffTrusted, trusted = Prefs.trustedNets.toSet(), apps = Prefs.autoApps.toSet(),
    )

    fun start() = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        val decider = Decider()
        while (isActive) {
            delay(5_000)
            val r = rules()
            val busy = Controller.machine.running != null
            val time = LocalTime.now()
            val today = LocalDate.now().toString()
            val now = Now(
                System.currentTimeMillis(), time.hour * 60 + time.minute, NetKey.current,
                if (r.apps.isEmpty()) emptySet() else running(), Controller.isActive || Controller.reconnect.value != null,
                // A data cap that disconnects also keeps the VPN from coming back on by itself; a search is the user's
                mayStart = !DataCap.blocksAuto(Repository.settings.value, Repository.usage.value, today) && !busy,
                busy = busy,
            )
            when (decider.step(r, now)) {
                Act.CONNECT -> { Controller.log(L.t("اتصال خودکار (قانون روشن و خاموش)", "Connected by an automatic rule")); Controller.connectFastestOrSelected() }
                Act.DISCONNECT -> { Controller.log(L.t("قطع خودکار (قانون روشن و خاموش)", "Disconnected by an automatic rule")); Controller.disconnect() }
                null -> {}
            }
        }
    }

    private fun running(): Set<String> = runCatching {
        ProcessHandle.allProcesses().map { it.info().command().orElse("") }.toList()
            .mapNotNullTo(mutableSetOf()) { c -> c.substringAfterLast('\\').substringAfterLast('/').lowercase().ifEmpty { null } }
    }.getOrDefault(emptySet())
}
