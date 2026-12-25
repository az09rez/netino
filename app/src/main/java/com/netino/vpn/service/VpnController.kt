package com.netino.vpn.service

import android.content.Context
import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import androidx.annotation.StringRes
import com.netino.vpn.R
import com.netino.vpn.core.DataCap
import com.netino.vpn.core.ExitInfo
import com.netino.vpn.core.ExitProbe
import com.netino.vpn.core.Failover
import com.netino.vpn.core.HealthWindow
import com.netino.vpn.core.HevTunnel
import com.netino.vpn.core.LocalRoutes
import com.netino.vpn.core.Machine
import com.netino.vpn.core.Pinger
import com.netino.vpn.core.ReconnectPolicy
import com.netino.vpn.core.Score
import com.netino.vpn.data.TunEngine
import com.netino.vpn.core.XrayCore
import com.netino.vpn.data.NetKey
import com.netino.vpn.data.Repository
import com.netino.vpn.data.Server
import com.netino.vpn.core.BatchTester
import com.netino.vpn.core.CdnDetector
import com.netino.vpn.core.Warp
import com.netino.vpn.core.NetReport
import com.netino.vpn.core.WireGuardCore
import com.netino.vpn.data.PingKind
import com.netino.vpn.core.SpeedProbe
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import com.netino.vpn.core.TlsPin
import com.netino.vpn.core.NationalNet
import com.netino.vpn.core.NetinoApi
import com.netino.vpn.core.XrayConfigBuilder
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

sealed interface VpnState {
    data object Disconnected : VpnState
    data class Connecting(val server: Server) : VpnState
    /** [pool] > 1: auto mode, the balancer picks among that many servers ([server] = best at connect time). */
    data class Connected(val server: Server, val since: Long, val pool: Int = 1) : VpnState
    data class Error(val message: String) : VpnState
}

data class Traffic(
    val downBps: Long = 0, val upBps: Long = 0,
    val sessionRx: Long = 0, val sessionTx: Long = 0,
    val history: List<Pair<Long, Long>> = emptyList(),   // last 60 s of (down, up) speeds
)

data class LogEvent(val time: Long, val text: String)

/**
 * Progress of a "fastest server" search: stage 1 = real delay of all candidates ([done] of [total]),
 * stage 2 = download speed of candidate [done] of [total] ([name]), stage 3 = connecting with [total] servers.
 */
data class SearchProgress(val stage: Int, val done: Int, val total: Int, val name: String? = null)

/**
 * Orchestrates both engines, one-tap switching, live traffic, health monitoring and auto-failover. Which state the
 * connection is in, and whether work in flight is still wanted, is decided by the [Machine] shared with Windows.
 * The VPN permission (VpnService.prepare) must already be granted by the UI.
 */
object VpnController {

    // An exception in a background job is logged instead of crashing the whole app
    private val errors = CoroutineExceptionHandler { _, e -> logText("Error: ${e.javaClass.simpleName}: ${e.message}") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + errors)
    private lateinit var app: Context

    private val _state = MutableStateFlow<VpnState>(VpnState.Disconnected)
    val state: StateFlow<VpnState> = _state.asStateFlow()

    private val _traffic = MutableStateFlow(Traffic())
    val traffic: StateFlow<Traffic> = _traffic.asStateFlow()

    private val _log = MutableStateFlow<List<LogEvent>>(emptyList())
    val log: StateFlow<List<LogEvent>> = _log.asStateFlow()

    private val _search = MutableStateFlow<SearchProgress?>(null)
    val search: StateFlow<SearchProgress?> = _search.asStateFlow()

    private var monitorJob: Job? = null
    /** Phases, attempts, the one cancellable activity and the exclusive section (see [Machine]). */
    val machine = Machine(scope)
    private val searching get() = machine.running != null
    /** Looking for a server to connect to (background tests wait for it). */
    val isSearching get() = searching
    private val reconnectPolicy = ReconnectPolicy()

    /** An automatic reconnect after a drop: try [attempt] of [max], at [at] (wall clock). */
    data class Reconnect(val attempt: Int, val max: Int, val at: Long)
    private val _reconnect = MutableStateFlow<Reconnect?>(null)
    val reconnect: StateFlow<Reconnect?> = _reconnect.asStateFlow()

    /** When the last automatic re-test ran, and how many in a row found nothing better (each doubles the wait). */
    @Volatile private var lastAutoSwitch = 0L
    @Volatile private var autoSwitchMisses = 0
    private const val AUTO_SWITCH_GAP_MS = 5 * 60_000L
    private const val AUTO_SWITCH_CANDIDATES = 40
    /** Quick connect's first try: this many of the best-known servers and a few untested ones, connecting once this many answered. */
    private const val QUICK_TRY = 12
    private const val QUICK_NEW = 4
    private const val QUICK_ENOUGH = 3
    /** A failed check is repeated after this long instead of waiting for the next regular one (screen on). */
    private const val RECHECK_MS = 5_000L
    /** Measuring the alternatives ahead of time: how often (screen on; twice that with the battery saver) and how many. */
    private const val BACKUP_EVERY_MS = 5 * 60_000L
    private const val BACKUP_FRESH_MS = 2 * 60_000L
    private const val BACKUP_PROBES = 6

    /** Servers of the current connection, for reconnecting after a drop or a network change. */
    @Volatile private var lastPool: List<Server> = emptyList()

    fun init(context: Context) {
        app = context.applicationContext
        ScreenState.start(app)
        XrayCore.onStatus = { msg -> logText("Xray: $msg") }
        // A WARP account no server uses any more is unregistered (frees a WARP+ device slot too)
        Repository.onServersRemoved = { removed, left ->
            // An account the running tunnel uses stays registered: unregistering it would cut the connection
            val used = (left + removed.filter(BatchTester::inUse)).flatMapTo(mutableSetOf()) { it.warpRegs }
            val gone = removed.flatMap { it.warpRegs }.distinct().filter { it !in used }
            if (gone.isNotEmpty()) scope.launch { Warp.unregister(gone, Repository.settings.value) }
        }
        // Netino's service: its address, and yesterday's anonymous results of the free list (if the user agreed)
        scope.launch { delay(20_000); NetinoApi.discover(); reportResults() }
        // Home-screen widget follows the connection state
        scope.launch { _state.collect { runCatching { NetinoWidget.update(app) } } }
    }

    private fun log(@StringRes res: Int, vararg args: Any) = logText(app.getString(res, *args))

    /** Raw line for the live report (diagnostics: core errors, failed tests). */
    fun logText(text: String) =
        _log.update { (it + LogEvent(System.currentTimeMillis(), text)).takeLast(300) }

    /** Records a failed real-delay test so the reason is visible in the live report. */
    fun reportTestError(r: Pinger.Result) {
        if (r.ms <= 0 && r.error != null) logText("✗ ${r.server.name}: ${r.error}")
    }

    val isActive get() = _state.value is VpnState.Connected || _state.value is VpnState.Connecting

    /** The main button: anything running (a search, a reconnect countdown) is stopped by it, like the connection. */
    fun toggle() = if (isActive || searching) disconnect() else connect()

    /** Activities a second press must not restart; the others (a connect, a countdown, a switch) give way. */
    private val HOLDING = setOf("fastest", "warp", "national", "emergency", "finder")
    private fun busy() = machine.running?.kind in HOLDING

    /** Connect to [server] (or the selected one). If already connected, this is a seamless switch. */
    fun connect(server: Server? = Repository.selectedServer()) {
        cancelSearch()
        machine.begin("connect") { connectPool(listOfNotNull(server)) }
    }

    /**
     * Every change of the connection that isn't an attempt goes through here: the state on screen moves only if the
     * machine accepts it, so a late result can't bring back a state the user already left.
     */
    private fun move(to: VpnState, reason: String = ""): Boolean {
        val phase = when (to) {
            is VpnState.Connecting -> Machine.Phase.CONNECTING
            is VpnState.Connected -> Machine.Phase.CONNECTED
            else -> Machine.Phase.DISCONNECTED
        }
        if (machine.phase.value == phase) { _state.value = to; return true }
        return machine.to(phase, reason) { _state.value = to }
    }

    /** Takes the tunnel down and waits for it, after whatever else is touching the service. */
    private suspend fun teardown() {
        monitorJob?.cancel()
        withContext(NonCancellable) { machine.exclusive { XrayVpnService.stopAndWait() } }
        _traffic.value = Traffic()
        clearLive()
    }

    private fun clearLive() { exitJob?.cancel(); _exit.value = null; _exitBusy.value = false; _health.value = null }

    /**
     * Starts the tunnel with one server (plain) or several (auto mode: Xray's balancer keeps
     * traffic on the best of them and moves away from a dying one without reconnecting).
     * Every protocol, WireGuard included, runs in the same Xray engine. Returns true once connected.
     *
     * One attempt: waits for a disconnect still cleaning up, claims an epoch, brings the service up inside the
     * exclusive section, and says "connected" only if it is still the current attempt. A failure or a cancel cleans
     * up, unless a newer attempt already took over.
     */
    private suspend fun connectPool(requested: List<Server>): Boolean {
        val pool = onePerKey(requested)
        val first = pool.firstOrNull() ?: run { if (machine.phase.value == Machine.Phase.DISCONNECTED) move(VpnState.Error("no_server")); return false }
        machine.phase.first { it != Machine.Phase.DISCONNECTING }
        val epoch = machine.attempt("connect") { _state.value = VpnState.Connecting(first) } ?: return false
        Repository.select(first.id)
        suspend fun failed(message: String): Boolean {
            if (machine.isCurrent(epoch)) { teardown(); if (machine.isCurrent(epoch)) move(VpnState.Error(message), "failed") }
            return false
        }
        return try {
            // Certificates of allowInsecure configs (pinned in the config): all at once and capped. Read one after
            // another inside the service, a few blocked servers took longer than the start timeout (MCI).
            withTimeoutOrNull(8_000) { coroutineScope { pool.map { async(Dispatchers.IO) { TlsPin.forServer(it) } }.awaitAll() } }
            machine.exclusive { if (machine.isCurrent(epoch)) XrayVpnService.startAndWait(app, pool) }
            // Superseded while starting (a disconnect, another attempt): that one owns the clean-up
            if (!machine.isCurrent(epoch) ||
                !machine.to(Machine.Phase.CONNECTED, "up") { _state.value = VpnState.Connected(first, System.currentTimeMillis(), pool.size) }) return false
            lastPool = pool
            if (pool.size > 1) log(R.string.log_connected_auto, pool.size, first.name) else log(R.string.log_connected, first.name)
            NetReport.add("Connected: ${first.name}" + if (pool.size > 1) " (auto, ${pool.size} servers)" else "")
            // For the home screen's "last successful connection" (server id and when)
            runCatching { Repository.writeExtra(LAST_OK, "${first.id}|${System.currentTimeMillis()}") }
            runCatching { Repository.writeExtra(LAST_POOL, pool.joinToString(",") { it.id }) }
            startMonitors()
            measureExit()
            true
        } catch (e: TimeoutCancellationException) {
            // The service didn't come up in time: a failure like any other, not a silent cancellation
            // (that left the screen on "Connecting…" for good, with nothing in the report)
            log(R.string.log_error, "VPN start timed out")
            NetReport.add("Connect failed (${first.name}): the VPN service didn't start within 25 s")
            failed("timeout")
        } catch (e: CancellationException) {
            // Stopped by the user (or replaced by a newer connect, which then owns the state): never leave "Connecting…"
            if (machine.isCurrent(epoch) && machine.phase.value == Machine.Phase.CONNECTING) {
                withContext(NonCancellable) { teardown(); if (machine.isCurrent(epoch)) move(VpnState.Disconnected, "cancelled") }
            }
            throw e
        } catch (e: Throwable) {
            log(R.string.log_error, e.message ?: e.javaClass.simpleName)
            NetReport.add("Connect failed (${first.name}): ${e.message ?: e.javaClass.simpleName}")
            failed(e.message ?: "error")
        }
    }

    /**
     * Keeps the first server of each WireGuard key: Cloudflare allows one live session per key, so two servers
     * of one WARP account (WARP in WARP: either hop's key) in the balancer would cut each other off.
     */
    private fun onePerKey(servers: List<Server>): List<Server> {
        val used = mutableSetOf<String>()
        return servers.filter { s -> WireGuardCore.keys(s).let { k -> k.none { it in used }.also { if (it) used += k } } }
    }

    /** What Android's own start of the service connects to: the selected server, or after a kill what was connected. */
    fun poolForSystemStart(restarted: Boolean): List<Server> {
        val selected = listOfNotNull(Repository.selectedServer())
        if (!restarted) return selected
        val byId = Repository.servers.value.associateBy { it.id }
        return runCatching { Repository.readExtra(LAST_POOL) }.getOrNull().orEmpty().split(',').mapNotNull { byId[it] }.ifEmpty { selected }
    }

    /** Android killed the app with the tunnel up and restarted it: connect to the same servers again. False if there are none. */
    fun comeBack(): Boolean {
        if (isActive || searching) return true
        val pool = poolForSystemStart(restarted = true).ifEmpty { return false }
        machine.begin("connect") { if (!connectPool(pool)) notifyDropped() }
        return true
    }

    /** The system started the tunnel itself (always-on VPN, or after killing the app): show it as connected and monitor it. */
    fun onSystemStart(pool: List<Server>) {
        val server = pool.firstOrNull() ?: return
        if (machine.phase.value != Machine.Phase.DISCONNECTED) return
        machine.attempt("system") { _state.value = VpnState.Connecting(server) } ?: return
        if (!machine.to(Machine.Phase.CONNECTED, "system") { _state.value = VpnState.Connected(server, System.currentTimeMillis(), pool.size) }) return
        lastPool = pool
        log(R.string.log_connected, server.name)
        startMonitors()
        measureExit()
    }

    /**
     * Wi-Fi <-> mobile data (or another operator): the tunnel's sockets belong to the old network, so
     * reconnect with the same servers (in auto mode the balancer then re-measures them on the new one), and look
     * for others if those don't answer there.
     */
    fun onNetworkChanged(from: String, to: String) {
        // Waiting to reconnect after a drop: a new network is a good moment, no need to sit out the countdown
        if (machine.running?.kind == "reconnect" && lastPool.isNotEmpty()) { reconnectPolicy.reset(); startReconnect(lastPool); return }
        if (_state.value !is VpnState.Connected || !Repository.settings.value.reconnectOnNetworkChange) return
        val pool = lastPool.ifEmpty { return }
        cancelSearch()
        machine.begin("network") {
            delay(2000)   // let the new network settle (DHCP, DNS)
            if (_state.value !is VpnState.Connected) return@begin
            log(R.string.log_network_changed, from, to)
            if (connectPool(pool) && Repository.settings.value.autoSwitch && !tunnelAnswers()) autoSwitch()
        }
    }

    /** Re-applies settings that live in the tunnel's config (routing, sharing, WARP exit) by reconnecting. */
    fun applyNow() {
        if (_state.value !is VpnState.Connected || busy()) return
        val pool = lastPool.ifEmpty { return }
        machine.begin("apply") { connectPool(pool) }
    }

    /**
     * Disconnects: the screen says so at once, and taking the service down (up to a few seconds) runs behind it.
     * A connect started meanwhile waits for it, so the two never overlap.
     */
    fun disconnect() {
        val moved = machine.to(Machine.Phase.DISCONNECTING, "user") { _state.value = VpnState.Disconnected }
        monitorJob?.cancel()
        cancelSearch()
        reconnectPolicy.reset()
        _traffic.value = Traffic()
        clearLive()
        if (!moved && machine.phase.value == Machine.Phase.DISCONNECTED) _state.value = VpnState.Disconnected
        scope.launch {
            try {
                machine.exclusive {
                    // Idle already: only leftovers to clear, and never a connection started since
                    if (moved || machine.phase.value == Machine.Phase.DISCONNECTED) XrayVpnService.stopAndWait()
                }
            } finally {
                if (moved) machine.to(Machine.Phase.DISCONNECTED, "user")
            }
            Repository.persistUsage()
            if (moved) log(R.string.log_disconnected)
        }
    }

    // ---------------- drops and reconnecting ----------------

    /** The VPN service ended without being told to. Not a disconnect the user asked for: try to come back. */
    fun onDropped() {
        if (machine.phase.value != Machine.Phase.CONNECTED) return
        scope.launch {
            // An attempt under way (a switch) brings the service up again by itself
            if (machine.phase.value != Machine.Phase.CONNECTED) return@launch
            teardown()
            if (!move(VpnState.Error("dropped"), "drop")) return@launch
            log(R.string.log_dropped)
            recover()
        }
    }

    /** After a drop: the countdown to the next try, or a notification if the user turned that off. */
    private fun recover() {
        val pool = lastPool
        if (Repository.settings.value.autoReconnect && pool.isNotEmpty()) startReconnect(pool) else notifyDropped()
    }

    private fun notifyDropped() = Alerts.show(app, Alerts.CONNECTION, app.getString(R.string.alert_dropped), app.getString(R.string.alert_dropped_body))

    /** Tries again with growing waits, as the machine's activity: pressing connect or disconnect ends it. */
    private fun startReconnect(pool: List<Server>) {
        machine.begin("reconnect", onEnd = { _reconnect.value = null }) {
            while (true) {
                val wait = reconnectPolicy.next() ?: break
                val n = reconnectPolicy.attempts
                _reconnect.value = Reconnect(n, reconnectPolicy.maxAttempts, System.currentTimeMillis() + wait)
                log(R.string.log_reconnect_in, n, reconnectPolicy.maxAttempts, wait / 1000)
                delay(wait)
                // The same servers twice, then whichever answers now
                val ok = (if (n <= 2) connectPool(pool) else fastConnect(Repository.fastestCandidates())) && tunnelAnswers()
                if (ok) {
                    reconnectPolicy.reset()
                    Alerts.show(app, Alerts.CONNECTION, app.getString(R.string.alert_reconnected), (state.value as? VpnState.Connected)?.server?.name.orEmpty())
                    return@begin
                }
            }
            reconnectPolicy.reset()
            log(R.string.log_reconnect_gave_up)
            dropDeadTunnel()
            notifyDropped()
        }
    }

    // ---------------- where traffic leaves (measured through the tunnel) ----------------

    private val _exit = MutableStateFlow<ExitInfo?>(null)
    /** The address the internet sees now; null while not connected or not measured. */
    val exit: StateFlow<ExitInfo?> = _exit.asStateFlow()
    private val _exitBusy = MutableStateFlow(false)
    val exitBusy: StateFlow<Boolean> = _exitBusy.asStateFlow()
    private var exitJob: Job? = null

    /** Asks which address the internet sees, through the tunnel ([ExitProbe]). [force]: the user asked for it now. */
    fun measureExit(force: Boolean = false) {
        exitJob?.cancel()
        _exit.value = null
        _exitBusy.value = force || Repository.settings.value.exitCheck
        if (!_exitBusy.value) return
        exitJob = scope.launch(Dispatchers.IO) {
            delay(1_500)
            val info = runCatching { LocalRoutes.tunnel()?.let { ExitProbe.measure(LocalRoutes.via(okhttp3.OkHttpClient(), it)) } }.getOrNull()
            // Cancelled: a newer measurement (or a disconnect) owns these now
            if (!isActive) return@launch
            _exitBusy.value = false
            if (info == null || _state.value !is VpnState.Connected) return@launch
            _exit.value = info
            log(R.string.log_exit, listOfNotNull(info.ip, info.country, info.isp).joinToString(" • "))
        }
    }

    // ---------------- server finder ----------------

    /** What the finder measured for a server: real delay, then download speed for the best few, and the 0–100 score. */
    data class Found(val ms: Long, val downKBps: Long? = null, val score: Int)
    private val _found = MutableStateFlow<Map<String, Found>>(emptyMap())
    val found: StateFlow<Map<String, Found>> = _found.asStateFlow()

    /**
     * The real delay of every server given, then the download speed of the [speedChecks] best, one after another
     * (they would share the bandwidth otherwise). Results land as they come, all on one scale ([Score]).
     */
    fun runFinder(servers: List<Server>, speedChecks: Int = 6) {
        // It must not push aside a connect or a reconnect under way
        if (searching || servers.isEmpty()) return
        _found.value = emptyMap()
        machine.begin("finder") {
            val rep = reporter()
            try {
                val results = Pinger.measureAll(servers, Repository.settings.value, real = true,
                    onProgress = { d, t -> rep(SearchProgress(1, d, t)) },
                    onResult = { r ->
                        Repository.setPing(r.server.id, r.ms, r.kind)
                        _found.update { it + (r.server.id to Found(r.ms, score = if (r.ms > 0) Score.of(latencyMs = r.ms.toDouble(), lossPct = 0.0) else 0)) }
                    })
                val top = results.filter { it.ms > 0 }.sortedBy { it.ms }.take(speedChecks).map { it.server }
                val speeds = BatchTester.speeds(top, Repository.settings.value) { i, s -> rep(SearchProgress(2, i + 1, top.size, s.name)) }
                _found.update { m ->
                    m + speeds.mapNotNull { (id, sp) ->
                        val f = m[id] ?: return@mapNotNull null
                        val kbps = if (sp.ok) sp.kbps else 0L
                        id to f.copy(downKBps = kbps, score = Score.of(latencyMs = f.ms.toDouble(), lossPct = 0.0, downKBps = kbps.toDouble()))
                    }
                }
            } finally {
                Repository.saveServers()
                clearSearch()
            }
        }
    }

    fun stopFinder() { if (machine.running?.kind == "finder") cancelSearch() }

    /**
     * "Connect to fastest" within the chosen scope (all / a subscription / a group):
     *  1. real delay of every candidate, batch-tested in one core (seconds, not minutes)
     *  2. ranking by stability score (median delay + spread + failures over the last tests)
     *  3. download speed of the best few, measured BEFORE connecting; no-speed servers are left out
     *  4. connect in auto mode with the best [AUTO_POOL] servers
     */
    fun connectFastest(onNone: () -> Unit = {}) {
        if (busy()) return
        machine.begin("fastest") { if (!fastConnect(Repository.fastestCandidates())) onNone() }
    }

    /** "Switch server" (notification): the best other servers of the scope, as when the current one stops answering. */
    fun switchServer() {
        if (searching || state.value !is VpnState.Connected) return
        machine.begin("switch") { autoSwitch() }
    }

    /**
     * Stops whatever runs (a search, a reconnect countdown, a rescue) at once: its test cores stop with it, and what
     * it still reports is ignored. A connection it was starting is undone.
     */
    fun cancelSearch() {
        machine.cancelActivity()
        backupJob?.cancel()
        _search.value = null
        _emergency.value = 0
        _reconnect.value = null
    }

    /** Progress reports for the activity running the caller: dropped once that activity is cancelled or replaced. */
    private fun reporter(): (SearchProgress) -> Unit {
        val owner = machine.activity
        return { p -> if (machine.isRunning(owner)) _search.value = p }
    }

    /** The search ended: clear its progress, unless another one has started meanwhile. */
    private suspend fun clearSearch() {
        val running = machine.running
        if (running == null || running.isJob(currentCoroutineContext()[Job])) _search.value = null
    }

    /**
     * Quick connect, fast: first the servers that did best on this network lately (and a few never tried, so new ones
     * get their chance), a short test that stops at the first few answers, and connect to those. Only if none
     * answers, the full search (firewall check, every server, speed tests).
     */
    private suspend fun fastConnect(candidates: List<Server>): Boolean {
        val byId = Repository.servers.value.associateBy { it.id }
        val list = candidates.mapNotNull { byId[it.id] }
        val known = list.filter { it.score != null }.sortedBy { it.score }.take(QUICK_TRY)
        if (known.isNotEmpty()) {
            val rep = reporter()
            val tried = known + list.filter { it.score == null }.shuffled().take(QUICK_NEW)
            rep(SearchProgress(1, 0, tried.size))
            val results = try { BatchTester.raw(tried, Repository.settings.value, enough = QUICK_ENOUGH) } catch (e: CancellationException) { clearSearch(); throw e }
            results.forEach { Repository.setPing(it.server.id, it.ms, PingKind.REAL) }
            Repository.saveServers()
            val ok = results.filter { it.ms > 0 }.sortedBy { it.ms }.map { it.server }
            if (ok.isNotEmpty()) {
                rep(SearchProgress(3, ok.size, ok.size))
                try { if (connectPool(ok.take(AUTO_POOL))) return true } finally { clearSearch() }
            }
            log(R.string.log_quick_miss)
        }
        return searchAndConnect(candidates)
    }

    private val _emergency = MutableStateFlow(0)
    /** The running rescue's current step (1..[emergencySteps]), 0 = not running. */
    val emergency: StateFlow<Int> = _emergency.asStateFlow()
    private val _national = MutableStateFlow(false)
    /** The running rescue is the national-internet one (its steps differ). */
    val national: StateFlow<Boolean> = _national.asStateFlow()
    fun emergencySteps() = if (_national.value) NATIONAL_STEPS else EMERGENCY_STEPS
    const val EMERGENCY_STEPS = 4
    const val NATIONAL_STEPS = 5

    /**
     * "Nothing connects": every way in turn, each checked through the tunnel itself before it counts:
     *  1. quick connect after a fresh firewall check   2. WARP in WARP (saved, else new)
     *  3. a new plain WARP over IPv6                    4. a fresh copy of the free list, every server tested
     * Each step goes into the network report. [onDone]: whether something got through.
     */
    fun connectEmergency(onDone: (Boolean) -> Unit = {}) = rescue(national = false, onDone)

    /**
     * National internet (only Iranian sites reachable): servers inside Iran first, since behind a shutdown those
     * "bridges" with their own link abroad are usually all that works; then everything else, harder each time:
     *  1. servers inside Iran   2. every server after a fresh firewall check   3. every server with TLS fragmentation
     *  4. WARP in WARP           5. a new WARP over IPv6
     */
    fun connectNational(onDone: (Boolean) -> Unit = {}) = rescue(national = true, onDone)

    private fun rescue(national: Boolean, onDone: (Boolean) -> Unit) {
        if (busy()) return
        _national.value = national
        machine.begin(if (national) "national" else "emergency") {
            val ok = try { if (national) nationalSteps() else emergency() } finally {
                if (machine.running?.isJob(currentCoroutineContext()[Job]) != false) _emergency.value = 0
                clearSearch()
            }
            onDone(ok)
        }
    }

    private suspend fun works(name: String, step: Int, connected: Boolean): Boolean {
        val ok = connected && tunnelAnswers()
        NetReport.add("$name step $step: " + if (ok) "connected, tunnel answers" else "didn't get through")
        return ok
    }

    /** Don't leave a tunnel that doesn't carry anything. */
    private suspend fun dropDeadTunnel() {
        if (machine.phase.value == Machine.Phase.CONNECTED) {
            val epoch = machine.epoch
            teardown()
            if (machine.isCurrent(epoch)) move(VpnState.Disconnected, "dead")
        }
    }

    private suspend fun emergency(): Boolean {
        NetReport.add("Emergency mode started")
        _emergency.value = 1
        Repository.updateSettings { it.copy(cdnCheckedAt = it.cdnCheckedAt - NetKey.current) }   // check the firewall again now
        if (works("Emergency", 1, searchAndConnect(Repository.fastestCandidates()))) return true
        _emergency.value = 2
        if (works("Emergency", 2, warp(Warp.Mode.WARP_IN_WARP, null, fresh = false, connect = true).let { it == null || it == WarpFailure.PlainOnly })) return true
        _emergency.value = 3
        if (works("Emergency", 3, warp(Warp.Mode.WARP, ipv6 = true, fresh = true, connect = true) == null)) return true
        _emergency.value = 4
        Repository.refreshSubscription(Repository.BUILTIN_SUB_ID)
        if (works("Emergency", 4, searchAndConnect(Repository.servers.value))) return true
        dropDeadTunnel()
        return false
    }

    private suspend fun nationalSteps(): Boolean {
        val all = Repository.servers.value.filter { it.subscriptionId != Warp.SUB }.sortedBy { it.score ?: Long.MAX_VALUE }
        NetReport.add("National internet mode started (${NationalNet.check().name.lowercase()} network, ${all.size} servers)")
        _emergency.value = 1
        val bridges = NationalNet.bridges(all)
        NetReport.add("National: ${bridges.size} servers inside Iran" + if (!NationalNet.canClassify()) " (Iran lists not downloaded: can't tell)" else "")
        if (bridges.isNotEmpty() && works("National", 1, searchAndConnect(bridges))) return true
        _emergency.value = 2
        Repository.updateSettings { it.copy(cdnCheckedAt = it.cdnCheckedAt - NetKey.current) }
        if (works("National", 2, searchAndConnect(all))) return true
        _emergency.value = 3
        // Fragmentation for every TLS config; kept if it is what got through, otherwise the user's choice comes back
        val before = Repository.settings.value.fragmentMode
        Repository.updateSettings { it.copy(fragmentMode = com.netino.vpn.data.FragmentMode.ALWAYS) }
        if (works("National", 3, searchAndConnect(all))) return true
        Repository.updateSettings { it.copy(fragmentMode = before) }
        _emergency.value = 4
        if (works("National", 4, warp(Warp.Mode.WARP_IN_WARP, null, fresh = false, connect = true).let { it == null || it == WarpFailure.PlainOnly })) return true
        _emergency.value = 5
        if (works("National", 5, warp(Warp.Mode.WARP, ipv6 = true, fresh = true, connect = true) == null)) return true
        dropDeadTunnel()
        return false
    }

    /** How a WARP connect ended; null = connected as asked. */
    sealed interface WarpFailure {
        data object NoEndpoint : WarpFailure
        data class Account(val message: String) : WarpFailure
        data object Connect : WarpFailure
        /** Connected, but with plain WARP: WARP in WARP didn't come up on this network. */
        data object PlainOnly : WarpFailure
    }

    /**
     * "Super-fast connect": WARP needs no config from anywhere.
     *  - Saved WARP servers: connects to them *at once* (auto mode, WARP in WARP first), then checks them
     *    in the background; dead ones are deleted, and only if none answers new ones are made and used.
     *  - None saved: makes an account, scans endpoints on this network and connects to what it found.
     * [fresh]: always make new ones (the WARP sheet's button). [connect] false: only find and save.
     */
    fun connectWarp(
        mode: Warp.Mode? = null, ipv6: Boolean? = null, fresh: Boolean = false, connect: Boolean = true,
        onDone: (WarpFailure?) -> Unit = {},
    ) {
        if (busy()) return
        machine.begin("warp") {
            val r = try {
                // No mode asked (home button, widget): the battery saver tries plain WARP first, WARP in WARP if that fails
                val saver = Repository.settings.value.batterySaver
                val first = mode ?: if (saver) Warp.Mode.WARP else Warp.Mode.WARP_IN_WARP
                val r1 = warp(first, ipv6, fresh, connect)
                // (an account that couldn't be made won't be made for WARP in WARP either)
                if (mode == null && saver && (r1 == WarpFailure.NoEndpoint || r1 == WarpFailure.Connect)) warp(Warp.Mode.WARP_IN_WARP, ipv6, fresh, connect) else r1
            } finally { clearSearch() }
            onDone(r)
        }
    }

    /** WARP in WARP first; with the battery saver plain WARP first (one WireGuard layer instead of two: less CPU and heat). */
    private fun warpOrder(l: List<Server>) = l.sortedWith(compareBy<Server>(
        { (it.wgOuter == null) == !Repository.settings.value.batterySaver }, { it.score ?: Long.MAX_VALUE }))

    private suspend fun warp(mode: Warp.Mode, ipv6: Boolean?, fresh: Boolean, connect: Boolean): WarpFailure? {
        val rep = reporter()
        val saved = warpOrder(Repository.servers.value.filter { it.subscriptionId == Warp.SUB })
        if (saved.isNotEmpty() && !fresh) {
            // No waiting: up within a second or two; the balancer moves traffic off a dead one by itself
            if (connect && !connectLive(saved)) return WarpFailure.Connect
            clearSearch()   // connected: the waiting popup closes, the check runs quietly
            // Servers sharing a key with the tunnel can't be tested beside it: the tunnel's own probe checks those
            val live = checkWarp(saved)
            if (!connect) {
                if (live.isNotEmpty()) return null
            } else {
                val up = tunnelAnswers()
                NetReport.add("WARP instant connect with saved servers: tunnel " + if (up) "answers" else "doesn't answer")
                if (up) return null
                // The tunnel doesn't answer: move to the servers of other accounts that do
                val others = live.filterNot(BatchTester::inUse)
                if (others.isNotEmpty()) { connectLive(warpOrder(others)); return null }
            }
            log(R.string.log_warp_all_dead)
        } else if (saved.isNotEmpty()) {
            rep(SearchProgress(STAGE_WARP_CHECK, 0, saved.size))
            checkWarp(saved)
        }
        val found = try {
            Warp.create(mode, ipv6, Repository.settings.value) { st, d, t -> rep(SearchProgress(STAGE_WARP_CHECK + st, d, t)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log(R.string.log_warp_failed, e.message ?: e.javaClass.simpleName)
            NetReport.add("WARP failed: ${e.message ?: e.javaClass.simpleName}")
            return WarpFailure.Account(e.message ?: e.javaClass.simpleName)
        }
        if (found.isEmpty()) return WarpFailure.NoEndpoint
        Repository.addServers(found)
        log(R.string.log_warp_added, found.size)
        val plainOnly = mode == Warp.Mode.WARP_IN_WARP && found.none { it.wgOuter != null }
        if (plainOnly) log(R.string.log_warp_plain_only)
        if (connect && !connectLive(found)) return WarpFailure.Connect
        return if (plainOnly) WarpFailure.PlainOnly else null
    }

    /**
     * Tests WARP servers, records the delays and deletes the ones that didn't answer; returns the live ones, fastest first.
     * Servers with a key the tunnel uses are not tested (that would cut the tunnel off): they are kept and come last.
     */
    suspend fun checkWarp(saved: List<Server>): List<Server> {
        val results = BatchTester.raw(saved, Repository.settings.value)
        results.forEach { Repository.setPing(it.server.id, it.ms, PingKind.REAL) }
        val dead = results.filter { it.ms <= 0 }.map { it.server.id }
        Repository.deleteServers(dead)
        if (dead.isNotEmpty()) log(R.string.log_warp_removed, dead.size)
        val tested = results.mapTo(mutableSetOf()) { it.server.id }
        return results.filter { it.ms > 0 }.sortedBy { it.ms }.map { it.server } + saved.filter { it.id !in tested && BatchTester.inUse(it) }
    }

    /** Whether traffic gets through the running tunnel (its own probe inbound, so it follows the balancer). */
    private suspend fun tunnelAnswers(): Boolean = tunnelDelay() > 0

    /** Real delay through the running tunnel, -1 if it doesn't answer or isn't up. */
    suspend fun tunnelDelay(): Long = withContext(Dispatchers.IO) {
        val ep = XrayVpnService.probe ?: return@withContext -1L
        SpeedProbe.delay(ep.port, ep.user, ep.pass, Repository.settings.value.testUrl)
    }

    private suspend fun connectLive(live: List<Server>): Boolean {
        val pool = onePerKey(live).take(AUTO_POOL)
        reporter()(SearchProgress(3, pool.size, pool.size))
        return connectPool(pool)
    }

    const val LAST_OK = "last_ok"
    private const val LAST_POOL = "last_pool"

    /** The last server that connected and when (epoch ms), if it is still saved. */
    fun lastSuccessful(): Pair<Server, Long>? = runCatching {
        val (id, t) = Repository.readExtra(LAST_OK)?.split('|') ?: return null
        Repository.servers.value.firstOrNull { it.id == id }?.let { it to t.toLong() }
    }.getOrNull()

    /** Stages of [connectWarp]: 20 checking saved, 21 account, 22 scanning endpoints, 23 WARP in WARP. */
    const val STAGE_WARP_CHECK = 20

    private const val AUTO_POOL = 6
    private const val SEARCH_LIMIT_MS = 75_000L
    private const val SPEED_CHECKS = 4

    /** Sends the collected free-list results (at most once a day; the app is outside its own tunnel, so directly). */
    private suspend fun reportResults() = NetinoApi.reportResults(if (NetKey.current.startsWith("cell")) "cell" else "wifi")

    private suspend fun searchAndConnect(candidates: List<Server>): Boolean = searchAndConnect(candidates, reporter())

    private suspend fun searchAndConnect(candidates: List<Server>, rep: (SearchProgress) -> Unit): Boolean = try {
        // Stage 0: which way to Cloudflare this network's firewall allows (once per network, refreshed every few hours)
        if (CdnDetector.due(Repository.settings.value)) {
            rep(SearchProgress(0, 0, 0))
            CdnDetector.markCloudflare(candidates)
            val fresh = Repository.servers.value.associateBy { it.id }
            val r = CdnDetector.detect(candidates.mapNotNull { fresh[it.id] }, Repository.settings.value)
            if (r != null) {
                log(R.string.log_cdn_detected, r.method.name, r.working.filterValues { it > 0 }.entries.joinToString { "${it.key.name} ${it.value}/${r.tested}" })
                NetReport.add("Firewall check: ${r.method.name} chosen; " +
                    r.working.entries.joinToString { "${it.key.name} ${it.value}/${r.tested}" + (r.medianMs[it.key]?.let { ms -> " ${ms} ms" } ?: "") })
            } else NetReport.add(if (candidates.mapNotNull { fresh[it.id] }.none(XrayConfigBuilder::isCdn)) "Firewall check: no Cloudflare (CDN) config to test with"
                else "Firewall check: none of the Cloudflare configs got through with any method")
        }
        val settings = Repository.settings.value
        rep(SearchProgress(1, 0, candidates.size))
        // Hard limit: whatever finished by then is used, so a stuck test can never block the search
        val ok = java.util.concurrent.ConcurrentHashMap<String, Long>()
        val passed = try {
            withTimeoutOrNull(SEARCH_LIMIT_MS) {
                Pinger.rank(
                    Repository.servers.value.associateBy { it.id }.let { m -> candidates.map { m[it.id] ?: it } }, settings,
                    onStage = { st, d, t -> rep(SearchProgress(st, d, t)) },
                    onResult = {
                        Repository.setPing(it.server.id, it.ms, it.kind); reportTestError(it)
                        if (it.ms > 0) ok[it.server.id] = it.ms
                    },
                )
            } ?: candidates.filter { ok.containsKey(it.id) }.sortedBy { ok[it.id] }.also { log(R.string.log_search_timeout, it.size) }
        } finally {
            Repository.saveServers()
        }
        if (passed.isEmpty()) false
        else {
            // Rank by stability (history now includes this run), not by one lucky sample
            val byId = Repository.servers.value.associateBy { it.id }
            val ranked = passed.mapNotNull { byId[it.id] }.sortedBy { it.score ?: Long.MAX_VALUE }
            val top = ranked.take(SPEED_CHECKS)
            val speeds = BatchTester.speeds(top, settings) { i, s -> rep(SearchProgress(2, i + 1, top.size, s.name)) }
            top.forEach { s -> speeds[s.id]?.let { log(R.string.log_speed, s.name, it.kbps) } }
            // If the speed test itself couldn't run, don't punish the servers for it
            val fast = if (speeds.isEmpty()) top else top.filter { speeds[it.id]?.ok == true }
            (top - fast.toSet()).forEach { log(R.string.log_no_speed, it.name) }
            val pool = onePerKey(fast + ranked.drop(SPEED_CHECKS)).take(AUTO_POOL).ifEmpty {
                log(R.string.log_speed_fallback, ranked.first().name)
                ranked.take(1)
            }
            rep(SearchProgress(3, pool.size, pool.size))
            connectPool(pool)
        }
    } finally {
        clearSearch()
        scope.launch { reportResults() }
    }

    // ---------------- traffic + health ----------------
    private fun startMonitors() {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            val uid = Process.myUid()
            fun counters(): Pair<Long, Long> = when {
                // hev counts exactly what apps send/receive through the TUN
                XrayVpnService.engine == TunEngine.HEV -> HevTunnel.stats() ?: (0L to 0L)
                else -> TrafficStats.getUidRxBytes(uid).coerceAtLeast(0) to TrafficStats.getUidTxBytes(uid).coerceAtLeast(0)
            }

            var (lastRx, lastTx) = counters()
            var healthJob: Job? = null
            var stalled = 0
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            var last = SystemClock.elapsedRealtime()
            var lastHealth = last
            var lastPersist = last
            var lastCap = 0L
            var lastNotify = 0L
            var lastWidget = 0L
            window.clear(); backups.clear(); backupsAt = 0
            // Kept across reconnects: its cooldown is what stops hopping back and forth
            Repository.settings.value.failoverMode.let { if (it != failoverMode) { failoverMode = it; failover = Failover.preset(it) } }
            failover.reset()
            _health.value = null
            lastBackup = last - BACKUP_EVERY_MS + 30_000   // the first round 30 s after connecting

            while (isActive) {
                // Screen off: nobody watches the speed, so wake up rarely (each wake-up costs battery)
                val screenOn = ScreenState.on
                delay(if (screenOn) 1000 else 10_000)
                val now = SystemClock.elapsedRealtime()
                val secs = ((now - last) / 1000.0).coerceAtLeast(1.0)
                last = now
                // ---- live traffic ----
                val (rx, tx) = counters()
                val dRx = (rx - lastRx).coerceAtLeast(0); val dTx = (tx - lastTx).coerceAtLeast(0)
                lastRx = rx; lastTx = tx
                val down = (dRx / secs).toLong(); val up = (dTx / secs).toLong()
                _traffic.update { t ->
                    t.copy(downBps = down, upBps = up, sessionRx = t.sessionRx + dRx, sessionTx = t.sessionTx + dTx,
                        history = (t.history + (down to up)).takeLast(60))
                }
                Repository.addUsage(day.format(Date()), dRx, dTx)
                if (now - lastPersist >= 30_000) { lastPersist = now; Repository.persistUsage() }
                if (now - lastCap >= 5_000) { lastCap = now; if (checkCap(day.format(Date()))) return@launch }
                // Notification and widget only while someone can see them
                if (screenOn && now - lastNotify >= 2000) { lastNotify = now; ConnectionNotifier.update(app, _state.value, _traffic.value) }
                if (screenOn && now - lastWidget >= 5000) { lastWidget = now; runCatching { NetinoWidget.update(app) } }

                // ---- stall detection: apps keep sending but nothing comes back -> check right away ----
                stalled = if (screenOn && dTx > 2048 && dRx == 0L) stalled + 1 else 0
                val stallCheck = stalled >= 6
                if (stallCheck) { stalled = 0; log(R.string.log_stall) }

                // ---- health check (through the tunnel's own probe inbound, so it follows the balancer) ----
                // Each check wakes the mobile radio: with the screen off they're rare, the battery saver spaces them more
                val st = Repository.settings.value
                // (after a few failures in a row the regular pace is enough: there is probably no internet at all)
                val failing = (_health.value?.lastFailed ?: 0) in 1..5
                val every = if (failing && screenOn) RECHECK_MS else st.healthIntervalSec.coerceAtLeast(5) * 1000L *
                    (if (st.batterySaver) 2 else 1) * (if (screenOn) 1 else if (st.batterySaver) 12 else 4)
                if ((stallCheck || now - lastHealth >= every) && healthJob?.isActive != true) {
                    lastHealth = now
                    healthJob = launch(Dispatchers.IO) { healthCheck() }
                }
                // ---- alternatives, measured ahead of time while someone uses the phone ----
                if (st.autoSwitch && screenOn && now - lastBackup >= BACKUP_EVERY_MS * (if (st.batterySaver) 2 else 1)) probeBackups()
            }
        }
    }

    /** The user's data cap: warns at 80 % and 100 %, and disconnects there if asked to (true: it did). */
    private fun checkCap(day: String): Boolean {
        val s = Repository.settings.value
        val (level, told) = DataCap.due(s, Repository.usage.value, day) ?: return false
        Repository.updateSettings { it.copy(capNotified = told) }
        val full = level >= DataCap.FULL
        val off = full && s.capDisconnect
        val title = app.getString(if (full) R.string.cap_alert_full else R.string.cap_alert_80)
        logText(title)
        Alerts.show(app, Alerts.CAP, title, app.getString(if (off) R.string.cap_alert_off_body else R.string.cap_alert_body))
        if (off) disconnect()
        return off
    }

    // ---------------- health and failover ----------------

    private val window = HealthWindow()
    @Volatile private var failover = Failover()
    private var failoverMode = "balanced"
    /** Alternatives measured while connected (server id → score, 0–100), so a switch needs no search first. */
    private val backups = ConcurrentHashMap<String, Int>()
    @Volatile private var backupsAt = 0L
    @Volatile private var lastBackup = 0L
    @Volatile private var backupJob: Job? = null

    private val _health = MutableStateFlow<HealthWindow.Stats?>(null)
    /** The live connection's quality from its recent checks; null while not connected. */
    val health: StateFlow<HealthWindow.Stats?> = _health.asStateFlow()

    /** Applies at once: the running connection's next check already follows it. */
    fun setFailoverMode(mode: String) {
        Repository.updateSettings { it.copy(failoverMode = mode) }
        failoverMode = mode
        failover = Failover.preset(mode)
    }

    /** One check through the live connection, then: stay, move to a measured alternative, or search. */
    private suspend fun healthCheck() {
        val st = Repository.settings.value
        val ep = XrayVpnService.probe
        val ms = if (ep != null) SpeedProbe.delay(ep.port, ep.user, ep.pass, st.testUrl, tries = 1) else XrayCore.measureRunning(st.testUrl)
        // Disconnected or switching meanwhile: this says nothing about the connection
        if (!currentCoroutineContext().isActive || _state.value !is VpnState.Connected) return
        window.add(ms)
        val stats = window.stats() ?: return
        _health.value = stats
        if (ms <= 0) log(R.string.log_health_fail, stats.lastFailed)
        failover.observe(stats.score, ms <= 0)
        if (!st.autoSwitch || searching) return
        // First sign of trouble: know where to go by the time it is certain
        val bad = ms <= 0 || stats.score < Failover.BAD_SCORE
        if (bad && SystemClock.elapsedRealtime() - backupsAt > BACKUP_FRESH_MS) { probeBackups(); backupJob?.join() }
        if (searching || _state.value !is VpnState.Connected) return

        val dead = stats.lastFailed >= st.autoSwitchFailures.coerceAtLeast(2)
        val current = (_state.value as? VpnState.Connected)?.server
        val target = failover.decide(System.currentTimeMillis(), current?.id, stats.score, backups, dead)
        val byId = Repository.servers.value.associateBy { it.id }
        // A full re-test is the heaviest thing the app does (a core with dozens of servers, TLS handshakes, speed
        // tests): spaced out, and further each time it finds nothing better, so a network where nothing works doesn't
        // keep the CPU busy around the clock
        val gap = minOf(AUTO_SWITCH_GAP_MS shl autoSwitchMisses.coerceAtMost(4), 60 * 60_000L) * (if (ScreenState.on) 1 else 4)
        when {
            target != null && byId[target] != null -> {
                failover.switched(System.currentTimeMillis(), current?.id)
                val pool = (listOf(target) + backups.entries.sortedByDescending { it.value }.map { it.key }.filter { it != target && it != current?.id })
                    .mapNotNull { byId[it] }.take(AUTO_POOL)
                log(R.string.log_quality_switch, stats.score, byId[target]!!.name, backups[target] ?: 0)
                machine.begin("switch") {
                    if (connectPool(pool) && tunnelAnswers()) notifySwitched() else autoSwitch()
                }
            }
            // Dead and nothing measured to go to: search
            dead && (lastAutoSwitch == 0L || SystemClock.elapsedRealtime() - lastAutoSwitch >= gap) -> {
                lastAutoSwitch = SystemClock.elapsedRealtime()
                failover.switched(System.currentTimeMillis(), current?.id)
                machine.begin("switch") { autoSwitch() }
            }
        }
    }

    private fun notifySwitched() = (state.value as? VpnState.Connected)?.server?.let {
        log(R.string.log_auto_switch, it.name)
        Alerts.show(app, Alerts.CONNECTION, app.getString(R.string.alert_switched), it.name)
    }

    /**
     * The alternatives: one real delay of the best-known servers of the scope that aren't in use, scored. When the
     * live connection fails, where to go is already known.
     */
    private fun probeBackups() {
        if (backupJob?.isActive == true || searching) return
        lastBackup = SystemClock.elapsedRealtime()
        val inUse = lastPool.mapTo(mutableSetOf()) { it.id }
        val candidates = Repository.fastestCandidates().filter { it.id !in inUse && it.subscriptionId != Warp.SUB }
            .sortedBy { it.score ?: Long.MAX_VALUE }.take(BACKUP_PROBES)
        if (candidates.isEmpty()) return
        backupJob = scope.launch(Dispatchers.IO) {
            val results = BatchTester.raw(candidates, Repository.settings.value)
            if (_state.value !is VpnState.Connected) return@launch
            // None answers: more likely this network than all of them, so their history stays clean
            val any = results.any { it.ms > 0 }
            backups.clear()
            results.forEach { r ->
                if (any) Repository.setPing(r.server.id, r.ms, PingKind.REAL)
                if (r.ms > 0) backups[r.server.id] = Score.of(latencyMs = r.ms.toDouble(), lossPct = 0.0)
            }
            backupsAt = SystemClock.elapsedRealtime()
        }
    }

    /**
     * Every server in use stopped answering (in auto mode the balancer already skips single failures):
     * re-test the scope and reconnect. The failing server is left out when there was only one.
     */
    private suspend fun autoSwitch() {
        val current = (state.value as? VpnState.Connected)?.takeIf { it.pool <= 1 }?.server
        log(R.string.log_searching)
        // The best-known servers only (by stability score): enough to find a working one, a fraction of the work
        val pool = Repository.fastestCandidates().filter { it.id != current?.id }
            .ifEmpty { Repository.servers.value.filter { it.id != current?.id } }
            .sortedBy { it.score ?: Long.MAX_VALUE }.take(AUTO_SWITCH_CANDIDATES)
        if (searchAndConnect(pool)) {
            autoSwitchMisses = 0
            notifySwitched()
        } else {
            autoSwitchMisses++
            log(R.string.log_no_better)
            // The old connection is still up: keep watching it. Lost while switching: try to come back.
            when (machine.phase.value) {
                Machine.Phase.CONNECTED -> startMonitors()
                Machine.Phase.DISCONNECTED -> recover()
                else -> {}
            }
        }
    }
}
