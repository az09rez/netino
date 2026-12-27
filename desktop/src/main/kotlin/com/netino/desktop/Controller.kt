package com.netino.desktop

import com.netino.vpn.core.BatchTester
import com.netino.vpn.core.CdnDetector
import com.netino.vpn.core.DataCap
import com.netino.vpn.core.ExitInfo
import com.netino.vpn.core.ExitProbe
import com.netino.vpn.core.HevTunnel
import com.netino.vpn.core.NationalNet
import com.netino.vpn.core.NetReport
import com.netino.vpn.core.Pinger
import com.netino.vpn.core.SpeedProbe
import com.netino.vpn.core.TlsPin
import com.netino.vpn.core.Warp
import com.netino.vpn.core.WireGuardCore
import com.netino.vpn.core.XrayConfigBuilder
import com.netino.vpn.core.XrayCore
import com.netino.vpn.data.AppSettings
import com.netino.vpn.data.FragmentMode
import com.netino.vpn.data.NetKey
import com.netino.vpn.data.PingKind
import com.netino.vpn.data.Protocol
import com.netino.vpn.data.Repository
import com.netino.vpn.data.Server
import com.netino.vpn.data.WarpExit
import com.netino.vpn.service.XrayVpnService
import com.netino.vpn.core.Machine
import com.netino.vpn.core.ReconnectPolicy
import com.netino.vpn.core.Failover
import com.netino.vpn.core.HealthWindow
import com.netino.vpn.core.Score
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

sealed interface ConnState {
    data object Disconnected : ConnState
    data class Connecting(val server: Server) : ConnState
    data class Connected(val server: Server, val since: Long, val pool: Int = 1) : ConnState
    data class Error(val message: String) : ConnState
}

data class Traffic(val downBps: Long = 0, val upBps: Long = 0, val sessionRx: Long = 0, val sessionTx: Long = 0)

data class LogEvent(val time: Long, val text: String)

/** Stage 0 firewall check, 1 delay tests, 2 speed tests, 3 connecting; 20+ WARP. */
data class SearchProgress(val stage: Int, val done: Int, val total: Int, val name: String? = null)

/**
 * Connection logic of the Windows app: the Android VpnController's, with Xray behind the system proxy
 * instead of a VPN interface. Quick connect, auto mode, WARP and the national-internet rescue work the same way.
 */
object Controller {

    private val errors = CoroutineExceptionHandler { _, e -> log("Error: ${e.javaClass.simpleName}: ${e.message}") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + errors)

    private val _state = MutableStateFlow<ConnState>(ConnState.Disconnected)
    val state: StateFlow<ConnState> = _state.asStateFlow()
    private val _traffic = MutableStateFlow(Traffic())
    val traffic: StateFlow<Traffic> = _traffic.asStateFlow()
    private val _log = MutableStateFlow<List<LogEvent>>(emptyList())
    val logs: StateFlow<List<LogEvent>> = _log.asStateFlow()
    private val _search = MutableStateFlow<SearchProgress?>(null)
    val search: StateFlow<SearchProgress?> = _search.asStateFlow()
    private val _rescue = MutableStateFlow(0)
    /** The national-internet rescue's current step (1..[NATIONAL_STEPS]), 0 = not running. */
    val rescue: StateFlow<Int> = _rescue.asStateFlow()
    const val NATIONAL_STEPS = 5
    const val EMERGENCY_STEPS = 4
    private val _rescueNational = MutableStateFlow(true)
    /** The running rescue is the national-internet one (else the emergency one): their steps differ. */
    val rescueNational: StateFlow<Boolean> = _rescueNational.asStateFlow()
    fun rescueSteps() = if (_rescueNational.value) NATIONAL_STEPS else EMERGENCY_STEPS

    /** Things worth a Windows notification (the window is often hidden in the tray). */
    private val _notices = kotlinx.coroutines.flow.MutableSharedFlow<Notice>(extraBufferCapacity = 8)
    val notices: kotlinx.coroutines.flow.SharedFlow<Notice> = _notices
    /** [actions]: buttons on the Windows notification, as (label, netino:// command). */
    fun notify(title: String, text: String, actions: List<Pair<String, String>> = emptyList()) {
        if (Prefs.notifications) _notices.tryEmit(Notice(title, text, actions))
    }
    private fun fastestAction() = L.t("اتصال به سریع‌ترین", "Connect to the fastest") to Commands.FASTEST

    private var monitorJob: Job? = null
    /** Phases, attempts, the one cancellable activity and the exclusive section (see [Machine]). */
    val machine = Machine(scope)
    private val searching get() = machine.running != null
    /** Looking for a server or testing (background tests after a subscription update wait for it). */
    val isSearching get() = searching
    private var connectJob: Job? = null
    private val reconnectPolicy = ReconnectPolicy()

    /** An automatic reconnect after a drop: try [attempt] of [max], at [at] (wall clock). */
    data class Reconnect(val attempt: Int, val max: Int, val at: Long)
    private val _reconnect = MutableStateFlow<Reconnect?>(null)
    val reconnect: StateFlow<Reconnect?> = _reconnect.asStateFlow()
    @Volatile private var lastPool: List<Server> = emptyList()
    @Volatile private var metricsPort = 0
    @Volatile private var lastAutoSwitch = 0L
    @Volatile private var autoSwitchMisses = 0

    private const val AUTO_POOL = 6
    /** Quick connect's first try: this many of the best-known servers, connecting once this many answered. */
    private const val QUICK_TRY = 12
    private const val QUICK_ENOUGH = 3
    private const val BACKGROUND_TESTS = 100
    private const val HEALTH_EVERY_MS = 8_000L
    private const val BACKUP_EVERY_MS = 120_000L
    private const val BACKUP_PROBES = 6
    private const val SEARCH_LIMIT_MS = 75_000L
    private const val SPEED_CHECKS = 4
    private const val AUTO_SWITCH_GAP_MS = 5 * 60_000L
    private const val AUTO_SWITCH_CANDIDATES = 40
    const val STAGE_WARP = 20
    private const val STAY_EVERY_MS = 120_000L
    const val TUN_NAME = "Netino"
    /** This computer's own proxy (system proxy, programs set by hand). */
    const val LOCAL_SOCKS = 10808
    const val LOCAL_HTTP = 10809
    /** Shared with other devices on the network (phones on the same Wi-Fi). */
    const val LAN_SOCKS = 10810
    const val LAN_HTTP = 10811

    fun init() {
        XrayCore.onStatus = { msg -> if (msg.contains("error", true) || msg.contains("failed", true)) log("Xray: $msg") }
        XrayCore.onExit = { scope.launch { onDrop() } }
        watchNetwork()
        // Netino's service: its address, and the anonymous free-list results (if the user agreed)
        scope.launch { delay(20_000); com.netino.vpn.core.NetinoApi.discover(); reportResults() }
        // Firewall checks, WARP registration and endpoint scans: step by step in the log
        NetReport.onAdd = { log("• $it") }
        Repository.onServersRemoved = { removed, left ->
            val used = (left + removed.filter(BatchTester::inUse)).flatMapTo(mutableSetOf()) { it.warpRegs }
            val gone = removed.flatMap { it.warpRegs }.distinct().filter { it !in used }
            if (gone.isNotEmpty()) scope.launch { Warp.unregister(gone, Repository.settings.value) }
        }
        // A crash last time may have left Windows pointing at a proxy that no longer exists
        runCatching { SystemProxy.disable() }
        // ... or the firewall blocking everything (kill switch); without administrator rights it can't be undone here
        if (KillSwitch.leftOver()) runCatching { KillSwitch.disable() }.onFailure { _killStuck.value = true }
    }

    fun log(text: String) = _log.update { (it + LogEvent(System.currentTimeMillis(), text)).takeLast(300) }

    val isActive get() = _state.value is ConnState.Connected || _state.value is ConnState.Connecting

    fun toggle() = if (isActive || searching) disconnect() else connectFastestOrSelected()

    /** The main button: the selected server, or quick connect when nothing is selected yet. */
    fun connectFastestOrSelected() {
        val s = Repository.selectedServer()
        if (s != null && Repository.settings.value.selectedServerId != null) connect(s) else connectFastest()
    }

    /** A user's action: a running reconnect countdown gives way; another search (a double click) doesn't. */
    private fun busy(): Boolean {
        val a = machine.running ?: return false
        if (a.kind == "reconnect") { cancelSearch(); return false }
        return true
    }

    fun connect(server: Server? = Repository.selectedServer()) {
        cancelSearch()
        connectJob = scope.launch { connectPool(listOfNotNull(server)) }
    }

    /** Settings that live in the core's config (routing, fragment, proxy): applied by reconnecting. */
    fun reapply() {
        if (_state.value !is ConnState.Connected || searching) return
        val pool = lastPool.ifEmpty { return }
        connectJob?.cancel()
        connectJob = scope.launch { connectPool(pool) }
    }

    /**
     * Disconnects: the screen says so at once, and the clean-up (Windows proxy, core, kill switch, which can take a
     * few seconds) runs behind it. A connect started meanwhile waits for it, so the two never overlap.
     */
    fun disconnect() {
        userStopped = true
        monitorJob?.cancel()
        cancelSearch()
        connectJob?.cancel()
        val was = _state.value
        _traffic.value = Traffic()
        exitJob?.cancel(); _exit.value = null; _health.value = null
        // Idle already (an error, or never connected): only the leftovers to clear
        if (!machine.to(Machine.Phase.DISCONNECTING, "user")) {
            _state.value = if (was is ConnState.Error) ConnState.Disconnected else was
            scope.launch { machine.exclusive { cleanup(); releaseKillSwitch() } }
            return
        }
        _state.value = ConnState.Disconnected
        scope.launch {
            try {
                machine.exclusive {
                    cleanup()
                    releaseKillSwitch()
                }
            } finally {
                machine.to(Machine.Phase.DISCONNECTED, "user")
            }
            Repository.persistUsage()
            log(L.t("قطع شد", "Disconnected"))
        }
    }

    /** Called on exit: never leave Windows pointing at a proxy that is gone (or the kill switch on). */
    private val shutDown = java.util.concurrent.atomic.AtomicBoolean(false)
    fun shutdown() {
        // Once: the exit hook calls it again after quit(), and must not wait on what quit() gave up waiting for
        if (!shutDown.compareAndSet(false, true)) return
        monitorJob?.cancel()
        cleanup()
        releaseKillSwitch()
        Repository.persistUsage()
    }

    /**
     * The kill switch in system-proxy mode: once connected with it on, the proxy setting stays on Netino through drops,
     * reconnects and server switches, so what follows it can't go out directly. Lifted like the firewall's block.
     */
    private val _proxyHeld = MutableStateFlow(false)
    val proxyHeld: StateFlow<Boolean> = _proxyHeld.asStateFlow()
    /** The user pressed disconnect since the last start: nothing brings the connection back by itself. */
    @Volatile private var userStopped = false

    private val _killStuck = MutableStateFlow(false)
    /** The kill switch is on and couldn't be released (Netino runs without administrator rights). */
    val killStuck: StateFlow<Boolean> = _killStuck.asStateFlow()

    /** Lets traffic out again; the kill switch only comes off when the user disconnects or exits. */
    fun releaseKillSwitch() {
        if (_proxyHeld.value) { _proxyHeld.value = false; runCatching { SystemProxy.disable() } }
        if (!KillSwitch.active) { _killStuck.value = false; return }
        runCatching { KillSwitch.disable() }
            .onSuccess { _killStuck.value = false; log(L.t("قطع امن خاموش شد", "Kill switch off")) }
            .onFailure { _killStuck.value = true; log(L.t("قطع امن خاموش نشد: ${Problems.text(it)}", "Couldn't turn the kill switch off: ${Problems.text(it)}")) }
    }

    /**
     * Stops a search at once: its test cores are stopped too (tests waiting on a server would otherwise run to
     * their timeout), and whatever it still reports is ignored. A connection it had started is undone.
     */
    fun cancelSearch() {
        val had = machine.cancelActivity()
        backgroundJob?.cancel()
        // Off the UI thread: a core may take a moment to exit
        if (had) scope.launch(Dispatchers.IO) { runCatching { XrayCore.stopAllTestCores() } }
        _search.value = null
        _rescue.value = 0
        _reconnect.value = null
    }

    /**
     * Progress reporting for the activity running the caller: once that activity is cancelled or replaced, its
     * reports are dropped (they would bring a cancelled search's card back on screen).
     */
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
     * Every change of the connection goes through here: the state the screen shows moves only if the machine
     * accepts the move (a late result can't bring back a state the user already left).
     */
    private fun move(s: ConnState, reason: String = ""): Boolean {
        val phase = when (s) {
            is ConnState.Connecting -> Machine.Phase.CONNECTING
            is ConnState.Connected -> Machine.Phase.CONNECTED
            else -> Machine.Phase.DISCONNECTED
        }
        val ok = machine.phase.value == phase || machine.to(phase, reason)
        if (ok) _state.value = s
        return ok
    }

    /**
     * One attempt: up to [AUTO_POOL] servers in one core. Waits for a disconnect still cleaning up, claims a new
     * epoch, brings the connection up inside the exclusive section, and only then says "connected", if the attempt
     * is still the current one (the user may have pressed disconnect meanwhile). Any failure takes down whatever
     * was brought up (the core, the Windows proxy) before reporting it.
     */
    private suspend fun connectPool(requested: List<Server>): Boolean {
        val pool = onePerKey(requested)
        val first = pool.firstOrNull() ?: run { move(ConnState.Error(L.t("سروری نیست", "no server"))); return false }
        machine.phase.first { it != Machine.Phase.DISCONNECTING }
        Repository.select(first.id)
        val epoch = machine.attempt("connect") { _state.value = ConnState.Connecting(first) } ?: return false
        return try {
            withTimeoutOrNull(8_000) { coroutineScope { pool.map { async(Dispatchers.IO) { TlsPin.forServer(it) } }.awaitAll() } }
            machine.exclusive { withContext(Dispatchers.IO) { startEngine(pool) } }
            // Superseded while starting (a disconnect, another attempt): that one owns the clean-up
            if (!machine.isCurrent(epoch) || !move(ConnState.Connected(first, System.currentTimeMillis(), pool.size), "up")) return false
            lastPool = pool
            reconnectPolicy.reset()
            measureExit()
            Prefs.lastConnection = "${first.id}|${System.currentTimeMillis()}"
            log(if (pool.size > 1) L.t("وصل شد (خودکار، ${pool.size} سرور): ${first.name}", "Connected (auto, ${pool.size} servers): ${first.name}")
                else L.t("وصل شد: ${first.name}", "Connected: ${first.name}"))
            NetReport.add("Connected: ${first.name}" + if (pool.size > 1) " (auto, ${pool.size} servers)" else "")
            startMonitors()
            true
        } catch (e: NeedsAdmin) {
            rollback(epoch)
            _needsAdmin.value = AdminAsk.CONNECT
            if (machine.isCurrent(epoch)) move(ConnState.Error(L.t("تونل کامل دسترسی ادمین می‌خواهد", "The full tunnel needs administrator rights")))
            false
        } catch (e: CancellationException) {
            if (machine.isCurrent(epoch) && machine.phase.value == Machine.Phase.CONNECTING) {
                move(ConnState.Disconnected, "cancelled")
                withContext(kotlinx.coroutines.NonCancellable) { machine.exclusive { cleanup() } }
            }
            throw e
        } catch (e: Throwable) {
            val msg = Problems.text(e)
            log(L.t("خطا: $msg", "Error: $msg"))
            NetReport.add("Connect failed (${first.name}): $msg")
            rollback(epoch)
            if (machine.isCurrent(epoch)) move(ConnState.Error(msg), "failed")
            false
        }
    }

    /** A failed attempt: take down what it brought up, unless a newer attempt already owns the system. */
    private suspend fun rollback(epoch: Int) {
        if (machine.isCurrent(epoch)) withContext(kotlinx.coroutines.NonCancellable) { machine.exclusive { cleanup() } }
    }

    // ---------------- drops and reconnecting ----------------

    /**
     * The core stopped on its own (a crash, killed from outside). Not a disconnect the user asked for: the kill
     * switch keeps blocking, and unless the user turned it off, Netino tries again with growing waits, first the
     * same servers, then a quick connect.
     */
    private suspend fun onDrop() {
        if (machine.phase.value != Machine.Phase.CONNECTED) return
        log(L.t("هستهٔ Xray متوقف شد", "Xray core stopped"))
        monitorJob?.cancel()
        val pool = lastPool
        machine.exclusive { cleanup() }
        move(ConnState.Error(L.t("اتصال قطع شد", "the connection dropped")), "drop")
        _exit.value = null; _health.value = null
        _traffic.value = Traffic()
        if ((Prefs.autoReconnect || Prefs.stayConnected) && pool.isNotEmpty()) startReconnect(pool)
        else notifyDropped()
    }

    /** The kill switch is holding traffic back now (firewall or proxy). */
    val blocking get() = KillSwitch.active || _proxyHeld.value

    private fun notifyDropped() = notify(L.t("اتصال نتینو قطع شد", "Netino disconnected"),
        if (blocking) L.t("قطع امن اینترنت را بسته نگه داشته است", "The kill switch keeps the internet blocked")
        else L.t("برنامه‌ها حالا بدون VPN وصل می‌شوند", "Programs now connect without the VPN"),
        listOfNotNull(fastestAction(), if (blocking) L.t("باز کردن اینترنت", "Release the internet") to Commands.RELEASE else null))

    /** The reconnect countdown, as the machine's activity: pressing connect or disconnect ends it. */
    private fun startReconnect(pool: List<Server>) {
        machine.begin("reconnect", onEnd = { _reconnect.value = null }) {
            while (true) {
                // "Stay connected": after the usual tries, a try every two minutes for as long as it takes
                val wait = reconnectPolicy.next() ?: if (Prefs.stayConnected) { reconnectPolicy.reset(); STAY_EVERY_MS } else break
                val n = reconnectPolicy.attempts
                _reconnect.value = Reconnect(n, reconnectPolicy.maxAttempts, System.currentTimeMillis() + wait)
                log(L.t("اتصال دوباره ${n} از ${reconnectPolicy.maxAttempts} تا ${wait / 1000} ثانیهٔ دیگر", "Reconnect $n of ${reconnectPolicy.maxAttempts} in ${wait / 1000} s"))
                delay(wait)
                // The same servers twice, then whichever answers now
                val ok = if (n <= 2 && pool.isNotEmpty()) connectPool(pool) && tunnelDelay() > 0 else fastConnect(Repository.fastestCandidates()) && tunnelDelay() > 0
                if (ok) {
                    log(L.t("دوباره وصل شد", "Reconnected"))
                    notify(L.t("نتینو دوباره وصل شد", "Netino reconnected"), (state.value as? ConnState.Connected)?.server?.name.orEmpty())
                    return@begin
                }
            }
            log(L.t("اتصال دوباره ممکن نشد", "Couldn't reconnect"))
            if (machine.phase.value == Machine.Phase.CONNECTED) {
                monitorJob?.cancel(); machine.exclusive { cleanup() }; move(ConnState.Disconnected, "gave up")
            }
            reconnectPolicy.reset()
            notifyDropped()
        }
    }

    /** Connects when Netino starts; with "stay connected", keeps trying (the network may not be up yet at sign-in). */
    fun connectAtStart() {
        userStopped = false
        connectFastestOrSelected()
        if (Prefs.stayConnected) scope.launch {
            delay(3_000)
            withTimeoutOrNull(3 * 60_000L) { while (machine.running != null || _state.value is ConnState.Connecting) delay(1_000) }
            if (!userStopped && _state.value !is ConnState.Connected && !searching) startReconnect(listOfNotNull(Repository.selectedServer()))
        }
    }

    private fun onePerKey(servers: List<Server>): List<Server> {
        val used = mutableSetOf<String>()
        return servers.filter { s -> WireGuardCore.keys(s).let { k -> k.none { it in used }.also { if (it) used += k } } }
    }

    private fun warpExitFor(pool: List<Server>, s: AppSettings): Server? {
        if (s.warpExit == WarpExit.OFF || pool.any { it.protocol == Protocol.WIREGUARD }) return null
        val best = Repository.servers.value.filter { it.subscriptionId == Warp.SUB }.minByOrNull { it.score ?: Long.MAX_VALUE } ?: return null
        return best.copy(wgConf = best.wgOuter ?: best.wgConf, wgOuter = null)
    }

    /** Starts Xray with SOCKS + HTTP on this computer, then points Windows at it. */
    /** The full tunnel was asked for without administrator rights: the UI offers to restart Netino as administrator. */
    class NeedsAdmin : Exception("administrator rights needed for the full tunnel")

    /** Why the administrator dialog is up: a switch to the full tunnel, or a connect in full-tunnel mode. */
    enum class AdminAsk { SWITCH, CONNECT }
    private val _needsAdmin = MutableStateFlow<AdminAsk?>(null)
    val needsAdmin: StateFlow<AdminAsk?> = _needsAdmin.asStateFlow()
    fun dismissAdmin() { _needsAdmin.value = null }

    /** Connection type: the system proxy at once; the full tunnel at once as administrator, else after restarting as one. */
    fun setTunnel(on: Boolean) {
        if (on == Prefs.tunMode) return
        // Linux: proxy mode only in this first version (the full tunnel needs root and its own routing)
        if (on && !Win.isWindows) return
        if (on && Win.isWindows && !Win.isAdmin) { _needsAdmin.value = AdminAsk.SWITCH; return }
        Prefs.tunMode = on
        reapply()
    }

    /**
     * Starts Netino again as administrator (Windows asks) with the full tunnel on, and exits this one. Connects
     * right away when it was connected or connecting. False if Windows didn't start it (the prompt was declined).
     */
    fun restartAsAdmin(): Boolean {
        val connect = _needsAdmin.value == AdminAsk.CONNECT || isActive
        _needsAdmin.value = null
        val before = Prefs.tunMode
        Prefs.tunMode = true
        if (!Win.restartElevated(if (connect) "--restarted --connect" else "--restarted")) { Prefs.tunMode = before; return false }
        shutdown()
        kotlin.system.exitProcess(0)
    }

    /** The kill switch is stuck on: restart as administrator only to release it (the connection type stays). */
    fun restartToRelease(): Boolean {
        _needsAdmin.value = null
        if (!Win.restartElevated("--restarted")) return false
        shutdown()
        kotlin.system.exitProcess(0)
    }

    /** Name of the network interface traffic leaves through directly, found before the tunnel's routes exist. */
    @Volatile private var directInterface: String? = null

    private fun startEngine(pool: List<Server>) {
        val s = Repository.settings.value
        val tun = Prefs.tunMode && Win.isWindows
        if (tun && !Win.isAdmin) throw NeedsAdmin()
        // Looked up while no tunnel of ours is up (a reconnect keeps the one found before)
        if (tun && (XrayCore.outboundInterface == null || !XrayCore.isRunning)) directInterface = Win.defaultInterface()
        val unused = HevTunnel.newEndpoint()
        val probe = HevTunnel.newEndpoint()
        // The DNS leak test's port: a DNS query sent here is answered like one from a program using the connection
        val dnsTest = HevTunnel.newEndpoint()
        val exit = warpExitFor(pool, s)
        val config = XrayConfigBuilder.buildTunnel(
            // Sharing with other devices: the builder's LAN inbounds (local network only), on their own ports
            pool, s.copy(lanShare = Prefs.shareLan, lanSocksPort = LAN_SOCKS, lanHttpPort = LAN_HTTP),
            XrayConfigBuilder.Inbound.Socks(unused.port, unused.user, unused.pass),
            hasGeoFiles = XrayCore.hasGeoFiles,
            pins = pool.mapNotNull { sv -> TlsPin.forServer(sv)?.let { sv.id to it } }.toMap(),
            probe = XrayConfigBuilder.Inbound.Socks(probe.port, probe.user, probe.pass),
            warpExit = exit,
            dnsTestPort = dnsTest.port,
        )
        metricsPort = HevTunnel.newEndpoint().port
        XrayCore.outboundInterface = null
        XrayCore.start(localInbounds(config, s, metricsPort, tun))
        XrayCore.outboundInterface = if (tun) directInterface else null
        if (tun) log(L.t("تونل کامل فعال شد (کارت شبکهٔ Netino)", "Full tunnel on (Netino network adapter)") + (directInterface?.let { " • $it" } ?: ""))
        XrayVpnService.probe = probe
        XrayVpnService.dnsTestPort = dnsTest.port
        XrayVpnService.isRunning = true
        XrayVpnService.activeKeys = (pool + listOfNotNull(exit)).flatMapTo(mutableSetOf()) { WireGuardCore.keys(it) }
        exit?.let { log("WARP exit: ${s.warpExit.name} through ${it.name}") }
        if (!tun && Prefs.systemProxy) {
            SystemProxy.enable(LOCAL_HTTP, s.bypassLan)
            if (SystemProxy.supported) log(L.t("پراکسی ${Platform.nameFa} تنظیم شد: 127.0.0.1:$LOCAL_HTTP", "${Platform.nameEn} proxy set: 127.0.0.1:$LOCAL_HTTP"))
            else log(L.t("تنظیم پراکسی این میزکار پیدا نشد؛ برنامه‌ها را دستی روی 127.0.0.1:$LOCAL_HTTP (HTTP) یا $LOCAL_SOCKS (SOCKS5) بگذارید",
                "This desktop's proxy setting wasn't found; set programs by hand to 127.0.0.1:$LOCAL_HTTP (HTTP) or $LOCAL_SOCKS (SOCKS5)"))
        }
        if (Prefs.shareLan) {
            Lan.allowInbound()
            log(L.t("اشتراک با دستگاه‌های دیگر: ${Lan.addresses().joinToString()} (HTTP $LAN_HTTP • SOCKS $LAN_SOCKS)",
                "Shared with other devices: ${Lan.addresses().joinToString()} (HTTP $LAN_HTTP • SOCKS $LAN_SOCKS)"))
        }
        // Kill switch: the firewall with the full tunnel, the proxy setting held with the system proxy
        val hold = !tun && Prefs.killSwitch && Prefs.systemProxy && SystemProxy.supported
        if (tun && Prefs.killSwitch) runCatching { KillSwitch.enable() }
            .onSuccess { log(L.t("قطع امن روشن است: اگر تونل قطع شود، اینترنت بسته می‌ماند", "Kill switch on: if the tunnel drops, the internet stays blocked")) }
            .onFailure { log(L.t("قطع امن روشن نشد: ${Problems.text(it)}", "Kill switch failed: ${Problems.text(it)}")) }
        else if (KillSwitch.active) releaseKillSwitch()
        _proxyHeld.value = hold
    }

    /**
     * The builder's tunnel inbound (password SOCKS, made for hev on Android) becomes what Windows programs use:
     * SOCKS5 and HTTP without a password on 127.0.0.1, and with [tun] Xray's own TUN (Wintun) before them, which
     * adds the system routes and takes DNS over itself. Plus Xray's metrics endpoint, for the live speed.
     */
    private fun localInbounds(config: String, s: AppSettings, metrics: Int, tun: Boolean): String {
        val root = Json.parseToJsonElement(config).jsonObject
        val listen = "127.0.0.1"
        val inbounds = root["inbounds"]!!.jsonArray.flatMap { ib ->
            val o = ib.jsonObject
            if (o["tag"]?.jsonPrimitive?.content != XrayConfigBuilder.IN_TAG) return@flatMap listOf(ib)
            val sniffing = o["sniffing"] ?: JsonObject(emptyMap())
            listOfNotNull(
                if (tun) buildJsonObject {
                    put("tag", XrayConfigBuilder.IN_TAG); put("port", 0); put("protocol", "tun")
                    put("settings", buildJsonObject {
                        put("name", TUN_NAME); put("mtu", 1500); put("userLevel", 8)
                        put("gateway", JsonArray(listOf(JsonPrimitive("172.19.0.1/30"), JsonPrimitive("fdfe:dcba:9876::1/126"))))
                        // Windows asks this address, inside the TUN; the "in" + port 53 rule hands it to Xray's DNS (DoH through the proxy)
                        put("dns", JsonArray(listOf(JsonPrimitive("172.19.0.2"))))
                        put("autoSystemRoutingTable", JsonArray(listOf(JsonPrimitive("0.0.0.0/0"), JsonPrimitive("::/0"))))
                        // Windows 11 also asks every other interface's DNS server: those answers would be the filtered ones
                        put("autoSystemWfpBlockLeak", JsonArray(listOf(JsonPrimitive("dns"))))
                    })
                    put("sniffing", sniffing)
                } else null,
                buildJsonObject {
                    put("tag", if (tun) "in-socks" else XrayConfigBuilder.IN_TAG); put("listen", listen); put("port", LOCAL_SOCKS); put("protocol", "socks")
                    put("settings", buildJsonObject { put("auth", "noauth"); put("udp", true); put("userLevel", 8) })
                    put("sniffing", sniffing)
                },
                buildJsonObject {
                    put("tag", "in-http"); put("listen", listen); put("port", LOCAL_HTTP); put("protocol", "http")
                    put("settings", buildJsonObject { put("userLevel", 8) })
                    put("sniffing", sniffing)
                },
            )
        }
        val out = root.toMutableMap<String, JsonElement>()
        out["inbounds"] = JsonArray(inbounds)
        out["metrics"] = buildJsonObject { put("tag", "metrics"); put("listen", "127.0.0.1:$metrics") }
        // Per program: some go direct (banks, games, ...), or only some use the VPN
        val local = listOfNotNull(XrayConfigBuilder.IN_TAG, "in-http", if (tun) "in-socks" else null)
        out["routing"] = AppRules.apply(root["routing"]!!.jsonObject, Prefs.appMode, if (Prefs.appMode == AppMode.ONLY) Prefs.vpnApps else Prefs.directApps, local)
        return JsonObject(out).toString()
    }

    private fun cleanup() {
        if (!_proxyHeld.value) runCatching { SystemProxy.disable() }
        XrayCore.stop()
        XrayCore.outboundInterface = null
        XrayVpnService.probe = null
        XrayVpnService.dnsTestPort = null
        XrayVpnService.isRunning = false
        XrayVpnService.activeKeys = emptySet()
    }

    // ---------------- quick connect / WARP / national internet ----------------

    fun connectFastest(onNone: () -> Unit = {}) {
        if (busy()) return
        machine.begin("fastest") { if (!fastConnect(Repository.fastestCandidates())) { log(L.t("هیچ سروری جواب نداد", "No server answered")); onNone() } }
    }

    /** WARP: saved accounts first (connect at once, check in the background), else new ones. */
    fun connectWarp(fresh: Boolean = false, ipv6: Boolean? = null, onDone: (Boolean) -> Unit = {}) {
        if (busy()) return
        machine.begin("warp") {
            val ok = try { warp(if (Prefs.warpInWarp) Warp.Mode.WARP_IN_WARP else Warp.Mode.WARP, ipv6, fresh) } finally { clearSearch() }
            onDone(ok)
        }
    }

    /**
     * National internet (only Iranian sites reachable): servers inside Iran first, then every server, then every
     * server with TLS fragmentation, then WARP in WARP and a new WARP over IPv6. Each step is checked through the
     * connection itself before it counts.
     */
    fun connectNational(onDone: (Boolean) -> Unit = {}) {
        if (busy()) return
        _rescueNational.value = true
        machine.begin("national") {
            val ok = try { nationalSteps() } finally { _rescue.value = 0; clearSearch() }
            onDone(ok)
        }
    }

    /**
     * "Nothing connects" (same as the phone's): every way in turn, each checked through the tunnel itself:
     *  1. quick connect after a fresh firewall check   2. WARP in WARP (saved, else new)
     *  3. a new plain WARP over IPv6                    4. a fresh copy of the free list, every server tested
     */
    fun connectEmergency(onDone: (Boolean) -> Unit = {}) {
        if (busy()) return
        _rescueNational.value = false
        machine.begin("emergency") {
            val ok = try { emergencySteps() } finally { _rescue.value = 0; clearSearch() }
            onDone(ok)
        }
    }

    private suspend fun emergencySteps(): Boolean {
        NetReport.add("Emergency mode started")
        _rescue.value = 1
        Repository.updateSettings { it.copy(cdnCheckedAt = it.cdnCheckedAt - NetKey.current) }
        if (works(1, searchAndConnect(Repository.fastestCandidates()))) return true
        _rescue.value = 2
        if (works(2, warp(Warp.Mode.WARP_IN_WARP, null, fresh = false))) return true
        _rescue.value = 3
        if (works(3, warp(Warp.Mode.WARP, ipv6 = true, fresh = true))) return true
        _rescue.value = 4
        Repository.refreshSubscription(Repository.BUILTIN_SUB_ID)
        if (works(4, searchAndConnect(Repository.servers.value.filter { it.subscriptionId != Warp.SUB }))) return true
        if (_state.value is ConnState.Connected) {
            monitorJob?.cancel(); machine.exclusive { cleanup() }; move(ConnState.Disconnected, "rescue failed"); _traffic.value = Traffic()
        }
        return false
    }

    private suspend fun works(step: Int, connected: Boolean): Boolean {
        val ok = connected && tunnelDelay() > 0
        NetReport.add((if (_rescueNational.value) "National" else "Emergency") + " step $step: " + if (ok) "connected, tunnel answers" else "didn't get through")
        return ok
    }

    private suspend fun nationalSteps(): Boolean {
        val all = Repository.servers.value.filter { it.subscriptionId != Warp.SUB }.sortedBy { it.score ?: Long.MAX_VALUE }
        NetReport.add("National internet mode started (${NationalNet.check().name.lowercase()} network, ${all.size} servers)")
        _rescue.value = 1
        val bridges = NationalNet.bridges(all)
        log(L.t("${bridges.size} سرور داخل ایران", "${bridges.size} servers inside Iran"))
        if (bridges.isNotEmpty() && works(1, searchAndConnect(bridges))) return true
        _rescue.value = 2
        Repository.updateSettings { it.copy(cdnCheckedAt = it.cdnCheckedAt - NetKey.current) }
        if (works(2, searchAndConnect(all))) return true
        _rescue.value = 3
        val before = Repository.settings.value.fragmentMode
        Repository.updateSettings { it.copy(fragmentMode = FragmentMode.ALWAYS) }
        if (works(3, searchAndConnect(all))) return true
        Repository.updateSettings { it.copy(fragmentMode = before) }
        _rescue.value = 4
        if (works(4, warp(Warp.Mode.WARP_IN_WARP, null, fresh = false))) return true
        _rescue.value = 5
        if (works(5, warp(Warp.Mode.WARP, ipv6 = true, fresh = true))) return true
        if (_state.value is ConnState.Connected) {
            monitorJob?.cancel(); machine.exclusive { cleanup() }; move(ConnState.Disconnected, "rescue failed"); _traffic.value = Traffic()
        }
        return false
    }

    private suspend fun warp(mode: Warp.Mode, ipv6: Boolean?, fresh: Boolean): Boolean {
        val rep = reporter()
        val saved = Repository.servers.value.filter { it.subscriptionId == Warp.SUB }.sortedBy { it.score ?: Long.MAX_VALUE }
        if (saved.isNotEmpty() && !fresh) {
            if (connectLive(saved)) {
                clearSearch()
                if (tunnelDelay() > 0) { checkWarp(saved); return true }
            }
            val live = checkWarp(saved).filterNot(BatchTester::inUse)
            if (live.isNotEmpty() && connectLive(live) && tunnelDelay() > 0) return true
            log(L.t("هیچ‌کدام از سرورهای WARP ذخیره‌شده جواب نداد", "None of the saved WARP servers answered"))
        }
        val found = try {
            Warp.create(mode, ipv6, Repository.settings.value) { st, d, t -> rep(SearchProgress(STAGE_WARP + st, d, t)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log(L.t("ساخت WARP نشد: ${Problems.text(e)}", "WARP failed: ${Problems.text(e)}"))
            NetReport.add("WARP failed: ${e.message ?: e.javaClass.simpleName}")
            return false
        }
        if (found.isEmpty()) { log(L.t("هیچ نقطهٔ اتصال WARP روی این شبکه جواب نداد", "No WARP endpoint answered on this network")); return false }
        Repository.addServers(found)
        log(L.t("${found.size} سرور WARP اضافه شد", "${found.size} WARP servers added"))
        return connectLive(found)
    }

    /** The WARP section's check: tests the saved ones and deletes those that don't answer. [onDone]: how many work, how many went. */
    fun checkWarpServers(onDone: (Int, Int) -> Unit) {
        if (busy()) return
        machine.begin("test") {
            val saved = Repository.servers.value.filter { it.subscriptionId == Warp.SUB }
            reporter()(SearchProgress(1, 0, saved.size))
            try { val live = checkWarp(saved); onDone(live.size, saved.size - live.size) } finally { clearSearch() }
        }
    }

    /**
     * Which way to Cloudflare gets through on this network, now: every method on a few Cloudflare configs.
     * [onDone]: how many configs there were to test with, and the outcome (null: none got through).
     */
    fun detectCdn(onDone: (Int, CdnDetector.Outcome?) -> Unit) {
        if (busy()) return
        machine.begin("cdn") {
            reporter()(SearchProgress(0, 0, 0))
            try {
                CdnDetector.markCloudflare(Repository.servers.value)
                val list = Repository.servers.value.filter(XrayConfigBuilder::isCdn)
                val r = if (list.isEmpty()) null else CdnDetector.detect(list, Repository.settings.value)
                r?.let { NetReport.add("Firewall check: ${it.method.name} chosen") }
                onDone(list.size, r)
            } finally { clearSearch() }
        }
    }

    private suspend fun checkWarp(saved: List<Server>): List<Server> {
        val results = BatchTester.raw(saved, Repository.settings.value)
        results.forEach { Repository.setPing(it.server.id, it.ms, PingKind.REAL) }
        val dead = results.filter { it.ms <= 0 }.map { it.server.id }
        Repository.deleteServers(dead)
        val tested = results.mapTo(mutableSetOf()) { it.server.id }
        return results.filter { it.ms > 0 }.sortedBy { it.ms }.map { it.server } + saved.filter { it.id !in tested && BatchTester.inUse(it) }
    }

    private suspend fun connectLive(live: List<Server>): Boolean {
        val pool = onePerKey(live).take(AUTO_POOL)
        reporter()(SearchProgress(3, pool.size, pool.size))
        return connectPool(pool)
    }

    /** Real delay through the running connection, -1 if it doesn't answer or isn't up. */
    suspend fun tunnelDelay(): Long = withContext(Dispatchers.IO) {
        val ep = XrayVpnService.probe ?: return@withContext -1L
        SpeedProbe.delay(ep.port, ep.user, ep.pass, Repository.settings.value.testUrl)
    }

    /** Tests [servers] and records the results, for the Servers page: the real delay through each, or a quick ping of its address. */
    fun testServers(servers: List<Server>, real: Boolean = true) {
        if (searching || servers.isEmpty()) return
        machine.begin("test") {
            val rep = reporter()
            try {
                Pinger.measureAll(servers, Repository.settings.value, real = real,
                    onProgress = { d, t -> rep(SearchProgress(1, d, t)) },
                    onResult = { r ->
                        Repository.setPing(r.server.id, r.ms, r.kind)
                        if (r.ms <= 0 && r.error != null) log("✗ ${r.server.name}: ${r.error}")
                    })
            } finally {
                Repository.saveServers()
                clearSearch()
            }
        }
    }

    /**
     * Quick connect, fast: first the servers that did best on this network lately, a short test that stops at the
     * first few answers, and connect to those. Only if none answers, the full search (every server, speed tests).
     * The servers not tried are tested afterwards in the background, so the next quick connect knows them too.
     */
    private suspend fun fastConnect(candidates: List<Server>): Boolean {
        val byId = Repository.servers.value.associateBy { it.id }
        val list = candidates.mapNotNull { byId[it.id] }
        val known = list.filter { it.score != null }.sortedBy { it.score }.take(QUICK_TRY)
        val rep = reporter()
        if (known.isNotEmpty()) {
            rep(SearchProgress(1, 0, known.size))
            val results = BatchTester.raw(known, Repository.settings.value, enough = QUICK_ENOUGH)
            results.forEach { Repository.setPing(it.server.id, it.ms, PingKind.REAL) }
            Repository.saveServers()
            val ok = results.filter { it.ms > 0 }.sortedBy { it.ms }.map { it.server }
            if (ok.isNotEmpty()) {
                rep(SearchProgress(3, ok.size, ok.size))
                if (connectPool(onePerKey(ok).take(AUTO_POOL))) {
                    clearSearch()
                    val tried = results.mapTo(mutableSetOf()) { it.server.id }
                    testInBackground(list.filter { it.id !in tried })
                    return true
                }
            }
            log(L.t("سرورهای خوب قبلی جواب ندادند؛ تست همهٔ سرورها", "The servers that worked before didn't answer; testing all"))
        }
        return searchAndConnect(candidates)
    }

    private var backgroundJob: Job? = null

    /** Real delay of [servers] while connected, quietly (no progress on screen); results land as they come. */
    private fun testInBackground(servers: List<Server>) {
        if (servers.isEmpty()) return
        backgroundJob?.cancel()
        backgroundJob = scope.launch {
            delay(5_000)
            val me = currentCoroutineContext()[Job]
            try {
                Pinger.measureAll(servers.take(BACKGROUND_TESTS), Repository.settings.value, real = true,
                    // A cancelled run's cores are stopped under it: those failures aren't the servers'
                    onResult = { r -> if (me?.isActive == true) Repository.setPing(r.server.id, r.ms, r.kind) })
            } finally {
                Repository.saveServers()
            }
        }
    }

    // ---------------- network changes and sleep ----------------

    /**
     * Every few seconds: has the network changed (another Wi-Fi, a cable, a new address) or did Windows just wake
     * up? Then check the connection and reconnect if it no longer answers (the full tunnel always reconnects on a
     * new network: its routes belong to the old one). Also keeps [NetKey] on the current network, so the servers'
     * history (and quick connect) is per network, as on the phone.
     */
    private fun watchNetwork() = scope.launch(Dispatchers.IO) {
        var sig = netSignature()
        NetKey.current = netKey()
        var tick = System.currentTimeMillis()
        while (isActive) {
            delay(5_000)
            val now = System.currentTimeMillis()
            val woke = now - tick > 30_000
            tick = now
            val s = netSignature()
            val changed = s != sig
            if (!changed && !woke) continue
            sig = s
            NetKey.current = netKey()
            if (s.isEmpty()) continue   // offline: wait for a network
            log(if (woke) L.t("ویندوز از خواب بیدار شد", "Windows woke up") else L.t("شبکه عوض شد", "The network changed"))
            runCatching { afterNetworkChange(changed) }
        }
    }

    private suspend fun afterNetworkChange(changed: Boolean) {
        if (!Repository.settings.value.reconnectOnNetworkChange) return
        if (_state.value !is ConnState.Connected || searching) return
        delay(3_000)   // let the new network settle (address, DNS)
        if (_state.value !is ConnState.Connected || searching) return
        if (!(changed && Prefs.tunMode) && tunnelDelay() > 0) { log(L.t("اتصال برقرار است", "The connection still works")); return }
        val pool = lastPool.ifEmpty { return }
        log(L.t("اتصال دوباره…", "Reconnecting…"))
        // From scratch: the full tunnel looks up the new network's interface again
        machine.exclusive { cleanup() }
        connectJob?.cancel()
        connectJob = scope.launch {
            if ((!connectPool(pool) || tunnelDelay() <= 0) && !searching) machine.begin("switch") { autoSwitch() }
        }
    }

    /** The network interfaces in use (not loopback, not Netino's own tunnel adapter) with their IPv4 address. */
    private fun netInterfaces(): List<Pair<java.net.NetworkInterface, java.net.Inet4Address>> = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .filter { ni -> runCatching { ni.isUp && !ni.isLoopback && !ni.isVirtual }.getOrDefault(false) &&
                listOf(ni.name, ni.displayName.orEmpty()).none { it.contains(TUN_NAME, true) || it.contains("wintun", true) } }
            .mapNotNull { ni ->
                ni.inetAddresses.toList().filterIsInstance<java.net.Inet4Address>()
                    .firstOrNull { !it.isLinkLocalAddress && !it.hostAddress.startsWith("172.19.0.") }?.let { ni to it }
            }
            .sortedBy { it.first.index }
    }.getOrDefault(emptyList())

    private fun netSignature() = netInterfaces().map { (ni, a) -> ni.name + "=" + a.hostAddress }.sorted().joinToString(";")

    /** "pc:<adapter>:<network>", e.g. pc:Wi-Fi:192.168.1: the same Wi-Fi gets the same key next time. */
    private fun netKey() = netInterfaces().firstOrNull()?.let { (ni, a) -> "pc:" + ni.displayName.orEmpty().take(40) + ":" + a.hostAddress.substringBeforeLast('.') } ?: "other"

    private suspend fun searchAndConnect(candidates: List<Server>): Boolean {
        val rep = reporter()
        return try {
        if (CdnDetector.due(Repository.settings.value)) {
            rep(SearchProgress(0, 0, 0))
            CdnDetector.markCloudflare(candidates)
            val fresh = Repository.servers.value.associateBy { it.id }
            val r = CdnDetector.detect(candidates.mapNotNull { fresh[it.id] }, Repository.settings.value)
            if (r != null) NetReport.add("Firewall check: ${r.method.name} chosen")
        }
        val settings = Repository.settings.value
        rep(SearchProgress(1, 0, candidates.size))
        val ok = ConcurrentHashMap<String, Long>()
        val passed = try {
            withTimeoutOrNull(SEARCH_LIMIT_MS) {
                Pinger.rank(
                    Repository.servers.value.associateBy { it.id }.let { m -> candidates.map { m[it.id] ?: it } }, settings,
                    onStage = { st, d, t -> rep(SearchProgress(st, d, t)) },
                    onResult = {
                        Repository.setPing(it.server.id, it.ms, it.kind)
                        if (it.ms > 0) ok[it.server.id] = it.ms
                    },
                )
            } ?: candidates.filter { ok.containsKey(it.id) }.sortedBy { ok[it.id] }
        } finally {
            Repository.saveServers()
        }
        if (passed.isEmpty()) false
        else {
            val byId = Repository.servers.value.associateBy { it.id }
            val ranked = passed.mapNotNull { byId[it.id] }.sortedBy { it.score ?: Long.MAX_VALUE }
            val top = ranked.take(SPEED_CHECKS)
            val speeds = BatchTester.speeds(top, settings) { i, s -> rep(SearchProgress(2, i + 1, top.size, s.name)) }
            val fast = if (speeds.isEmpty()) top else top.filter { speeds[it.id]?.ok == true }
            val pool = onePerKey(fast + ranked.drop(SPEED_CHECKS)).take(AUTO_POOL).ifEmpty { ranked.take(1) }
            rep(SearchProgress(3, pool.size, pool.size))
            connectPool(pool)
        }
    } finally {
        clearSearch()
        scope.launch { reportResults() }
    }
    }

    /**
     * Free-list results, at most once a day. The service reads the ISP from the connection and only counts ones from
     * Iran: in proxy mode Netino's own requests go out directly, so they count; through the full tunnel they arrive
     * from the server's country and are ignored.
     */
    private suspend fun reportResults() = com.netino.vpn.core.NetinoApi.reportResults("pc")

    // ---------------- live speed + health ----------------

    /** The last minute's speed (down, up in bytes per second), oldest first, for the home page's chart. */
    private val _history = MutableStateFlow<List<Pair<Long, Long>>>(emptyList())
    val history: StateFlow<List<Pair<Long, Long>>> = _history.asStateFlow()
    private const val HISTORY = 60

    /** Total bytes up / down of every outbound, from Xray's metrics endpoint. */
    private fun counters(): Pair<Long, Long>? = runCatching {
        val c = URI("http://127.0.0.1:$metricsPort/debug/vars").toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
        c.connectTimeout = 1000; c.readTimeout = 1000
        val text = try { c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
        val outbound = Json.parseToJsonElement(text).jsonObject["stats"]?.jsonObject?.get("outbound")?.jsonObject ?: return null
        var up = 0L; var down = 0L
        for ((_, v) in outbound) {
            val o = v.jsonObject
            up += o["uplink"]?.jsonPrimitive?.longOrNull ?: 0
            down += o["downlink"]?.jsonPrimitive?.longOrNull ?: 0
        }
        down to up
    }.getOrNull()

    private fun startMonitors() {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            var (lastRx, lastTx) = counters() ?: (0L to 0L)
            var healthJob: Job? = null
            var powerAt = 0L
            var saving = false
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            var last = System.currentTimeMillis()
            var lastHealth = last - HEALTH_EVERY_MS + 2_000   // the first check soon: a server that answers nothing must not look fine
            var lastBackup = last - BACKUP_EVERY_MS + 30_000   // the first round 30 s after connecting
            var backupJob: Job? = null
            _history.value = emptyList()
            window.clear(); backups.clear(); failover.reset(); _health.value = null
            var lastPersist = last
            while (isActive) {
                // Hidden in the tray: nobody watches the speed
                delay(if (Prefs.windowVisible) 1000 else 10_000)
                val now = System.currentTimeMillis()
                // The battery saver, on a laptop's battery: the checks through the connection come less often
                val slow = if (now - powerAt > 30_000) { powerAt = now; (Repository.settings.value.batterySaver && Win.onBattery()).also { saving = it } } else saving
                val every = if (slow) 4 else 1
                val secs = ((now - last) / 1000.0).coerceAtLeast(1.0)
                last = now
                val (rx, tx) = counters() ?: (lastRx to lastTx)
                val dRx = (rx - lastRx).coerceAtLeast(0); val dTx = (tx - lastTx).coerceAtLeast(0)
                lastRx = rx; lastTx = tx
                _traffic.update { it.copy(downBps = (dRx / secs).toLong(), upBps = (dTx / secs).toLong(), sessionRx = it.sessionRx + dRx, sessionTx = it.sessionTx + dTx) }
                _history.update { (it + ((dRx / secs).toLong() to (dTx / secs).toLong())).takeLast(HISTORY) }
                Repository.addUsage(day.format(Date()), dRx, dTx)
                if (now - lastPersist >= 60_000) { lastPersist = now; Repository.persistUsage() }
                if (checkCap(day.format(Date()))) return@launch

                if (now - lastHealth >= HEALTH_EVERY_MS * every && healthJob?.isActive != true) {
                    lastHealth = now
                    healthJob = launch(Dispatchers.IO) { healthCheck() }
                }
                if (now - lastBackup >= BACKUP_EVERY_MS * every && backupJob?.isActive != true && !searching) {
                    lastBackup = now
                    backupJob = launch(Dispatchers.IO) { probeBackups() }
                }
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
        val title = if (full) L.t("سقف مصرف پر شد", "Data cap reached") else L.t("۸۰٪ سقف مصرف استفاده شد", "80% of the data cap used")
        log(title)
        notify(title, if (off) L.t("نتینو قطع شد. اگر دوباره وصل شوید، تا دورهٔ بعد دیگر قطع نمی‌کند.", "Netino disconnected. If you connect again, it won't cut off again this period.")
            else L.t("سقف را از صفحهٔ مصرف تغییر دهید.", "Change the cap on the Usage page."))
        if (off) disconnect()
        return off
    }

    // ---------------- where traffic leaves (measured through the tunnel) ----------------

    private val _exit = MutableStateFlow<ExitInfo?>(null)
    val exit: StateFlow<ExitInfo?> = _exit.asStateFlow()
    /** Being asked right now. */
    private val _exitBusy = MutableStateFlow(false)
    val exitBusy: StateFlow<Boolean> = _exitBusy.asStateFlow()
    private var exitJob: Job? = null

    /** Which address the internet sees ([ExitProbe]), asked through Netino's own local port, as the user's programs go. */
    fun measureExit(force: Boolean = false) {
        exitJob?.cancel()
        _exit.value = null
        _exitBusy.value = false
        if (!force && !Repository.settings.value.exitCheck) return
        _exitBusy.value = true
        exitJob = scope.launch(Dispatchers.IO) {
            if (!force) delay(1_500)
            val info = ExitProbe.measure(okhttp3.OkHttpClient.Builder()
                .proxy(Proxy(Proxy.Type.SOCKS, java.net.InetSocketAddress("127.0.0.1", LOCAL_SOCKS))).build())
            // Asked again meanwhile: the newer question answers
            if (coroutineContext[Job]?.isActive == false) return@launch
            if (_state.value is ConnState.Connected) _exit.value = info
            _exitBusy.value = false
            info?.let { log(L.t("آی‌پی خروجی: ${it.ip}", "Exit address: ${it.ip}") + listOfNotNull(it.country, it.isp).joinToString("") { p -> " • $p" }) }
        }
    }

    // ---------------- server finder ----------------

    /** What the finder measured for a server: real delay, then download speed for the best few, and the score. */
    data class Found(val ms: Long, val downKBps: Double? = null, val score: Int)
    private val _found = MutableStateFlow<Map<String, Found>>(emptyMap())
    val found: StateFlow<Map<String, Found>> = _found.asStateFlow()

    /**
     * The finder's test: the real delay of every server given, then the download speed of the [speedChecks] best,
     * one after another (they'd share the bandwidth otherwise). Results land as they come, scored on one 0–100 scale.
     */
    fun runFinder(servers: List<Server>, speedChecks: Int = 8) {
        if (busy() || servers.isEmpty()) return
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
                Repository.saveServers()
                val top = results.filter { it.ms > 0 }.sortedBy { it.ms }.take(speedChecks).map { it.server }
                val speeds = BatchTester.speeds(top, Repository.settings.value) { i, s -> rep(SearchProgress(2, i + 1, top.size, s.name)) }
                _found.update { m ->
                    m + speeds.mapNotNull { (id, sp) ->
                        val f = m[id] ?: return@mapNotNull null
                        val kbps = if (sp.ok) sp.kbps.toDouble() else 0.0
                        id to f.copy(downKBps = kbps, score = Score.of(latencyMs = f.ms.toDouble(), lossPct = 0.0, downKBps = kbps))
                    }
                }
            } finally {
                clearSearch()
            }
        }
    }

    // ---------------- health and failover ----------------

    private val window = HealthWindow()
    private var failover = Failover.preset(Prefs.failoverMode)
    /** Alternatives measured while connected (server id → score, 0–100), so a switch needs no search first. */
    private val backups = ConcurrentHashMap<String, Int>()

    /** The live connection's quality from its recent probes, for the screen; null while not connected. */
    private val _health = MutableStateFlow<HealthWindow.Stats?>(null)
    val health: StateFlow<HealthWindow.Stats?> = _health.asStateFlow()

    /** Connected, but the last checks got nothing back: the screen must not call this protected and fine. */
    val silent = combine(state, health) { s, h -> s is ConnState.Connected && (h?.lastFailed ?: 0) >= 2 }.stateIn(scope, SharingStarted.Eagerly, false)

    fun setFailoverMode(mode: String) { Prefs.failoverMode = mode; failover = Failover.preset(mode) }

    /** One probe through the live connection, then: stay, move to a measured alternative, or search. */
    private suspend fun healthCheck() {
        val st = Repository.settings.value
        val ep = XrayVpnService.probe ?: return
        val ms = SpeedProbe.delay(ep.port, ep.user, ep.pass, st.testUrl, tries = 1, timeoutMs = 5000)
        window.add(ms)
        val stats = window.stats() ?: return
        if (_state.value !is ConnState.Connected) return
        _health.value = stats
        if (ms <= 0) log(L.t("بررسی اتصال ناموفق (${stats.lastFailed})", "Health check failed (${stats.lastFailed})"))
        failover.observe(stats.score, ms <= 0)
        if (!st.autoSwitch || searching) return
        // Dead: several probes in a row got nothing back
        val dead = stats.lastFailed >= maxOf(st.autoSwitchFailures, 3)
        val current = (_state.value as? ConnState.Connected)?.server
        val target = failover.decide(System.currentTimeMillis(), current?.id, stats.score, backups, dead)
        val byId = Repository.servers.value.associateBy { it.id }
        val gap = minOf(AUTO_SWITCH_GAP_MS shl autoSwitchMisses.coerceAtMost(4), 60 * 60_000L)
        when {
            target != null && byId[target] != null -> {
                failover.switched(System.currentTimeMillis(), current?.id)
                val pool = (listOf(target) + backups.entries.sortedByDescending { it.value }.map { it.key }.filter { it != target && it != current?.id })
                    .mapNotNull { byId[it] }.take(AUTO_POOL)
                log(L.t("کیفیت اتصال پایین آمد (${stats.score})؛ رفتن به ${byId[target]!!.name} (${backups[target]})",
                    "Connection quality dropped (${stats.score}); moving to ${byId[target]!!.name} (${backups[target]})"))
                machine.begin("switch") {
                    window.clear()
                    if (connectPool(pool) && tunnelDelay() > 0) notify(L.t("سرور عوض شد", "Server switched"), pool.first().name)
                    else autoSwitch()
                }
            }
            // Dead and nothing measured to go to: search, as before (spaced out after misses)
            dead && System.currentTimeMillis() - lastAutoSwitch >= gap -> {
                lastAutoSwitch = System.currentTimeMillis()
                failover.switched(System.currentTimeMillis(), current?.id)
                machine.begin("switch") { window.clear(); autoSwitch() }
            }
        }
    }

    /**
     * The alternatives, measured ahead of time: the best-known servers of the scope that aren't in use, one real
     * delay each, scored. When the live connection fails, where to go is already known.
     */
    private suspend fun probeBackups() {
        val inUse = lastPool.mapTo(mutableSetOf()) { it.id }
        val candidates = Repository.fastestCandidates().filter { it.id !in inUse && it.subscriptionId != Warp.SUB }
            .sortedBy { it.score ?: Long.MAX_VALUE }.take(BACKUP_PROBES)
        if (candidates.isEmpty()) return
        val results = runCatching { BatchTester.raw(candidates, Repository.settings.value) }.getOrDefault(emptyList())
        // A search started meanwhile stops every test core: those failures aren't the servers'
        if (_state.value !is ConnState.Connected || searching) return
        backups.clear()
        results.forEach { r ->
            Repository.setPing(r.server.id, r.ms, PingKind.REAL)
            if (r.ms > 0) backups[r.server.id] = Score.of(latencyMs = r.ms.toDouble(), lossPct = 0.0)
        }
    }

    private suspend fun autoSwitch() {
        val current = (state.value as? ConnState.Connected)?.takeIf { it.pool <= 1 }?.server
        log(L.t("اتصال جواب نمی‌دهد؛ جست‌وجوی سرور بهتر…", "Connection not answering; looking for a better server…"))
        val pool = Repository.fastestCandidates().filter { it.id != current?.id }
            .ifEmpty { Repository.servers.value.filter { it.id != current?.id } }
            .sortedBy { it.score ?: Long.MAX_VALUE }.take(AUTO_SWITCH_CANDIDATES)
        if (searchAndConnect(pool)) {
            autoSwitchMisses = 0
            (state.value as? ConnState.Connected)?.server?.let { notify(L.t("سرور عوض شد", "Server switched"), it.name) }
        } else {
            autoSwitchMisses++
            log(L.t("سرور بهتری پیدا نشد", "No better server found"))
            notify(L.t("اتصال جواب نمی‌دهد", "The connection isn't answering"), L.t("سرور بهتری پیدا نشد؛ دوباره امتحان می‌شود", "No better server found; it will try again"),
                listOf(fastestAction()))
            startMonitors()
        }
    }
}
