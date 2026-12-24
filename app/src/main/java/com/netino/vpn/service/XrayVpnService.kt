package com.netino.vpn.service

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.IpPrefix
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import com.netino.vpn.core.HevTunnel
import com.netino.vpn.core.TlsPin
import com.netino.vpn.core.WireGuardCore
import com.netino.vpn.core.XrayConfigBuilder
import com.netino.vpn.core.XrayCore
import com.netino.vpn.data.Repository
import com.netino.vpn.data.Server
import com.netino.vpn.data.Protocol
import com.netino.vpn.data.WarpExit
import com.netino.vpn.core.Warp
import com.netino.vpn.data.SplitMode
import com.netino.vpn.data.TunEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * Owns the TUN interface for Xray based servers.
 *  • HEV engine (default): TUN fd → hev-socks5-tunnel → authenticated local SOCKS5 → Xray
 *  • XRAY engine: TUN fd handed directly to Xray's `tun` inbound
 */
class XrayVpnService : VpnService() {

    companion object {
        private const val HEV_MTU = 8500

        /** A start asked for by the app: its servers (several = auto mode, the balancer) and its own "it's up" signal. */
        private class Request(val pool: List<Server>) { val done = CompletableDeferred<Unit>() }
        @Volatile private var pending: Request? = null
        /** startForegroundService() was called and the service hasn't received it yet. */
        @Volatile private var starting = false
        private const val EXTRA_OWN = "own"
        @Volatile var engine: TunEngine? = null
            private set
        /** Local SOCKS inbound reserved for [com.netino.vpn.core.SpeedProbe] while connected. */
        @Volatile var probe: HevTunnel.Endpoint? = null
        /** Local UDP port whose DNS queries the core answers like an app's in the tunnel (the DNS leak test). */
        @Volatile var dnsTestPort: Int? = null
            private set
        /** WireGuard keys of the running tunnel's servers: nothing else may connect with them meanwhile. */
        @Volatile var activeKeys: Set<String> = emptySet()
        /** Android's "Always-on VPN" and "Block connections without VPN" for Netino, as of the last start (null: unknown). */
        @Volatile var alwaysOn: Boolean? = null
        @Volatile var lockdown: Boolean? = null
            private set
        @Volatile private var instance: XrayVpnService? = null
        @Volatile private var stopRequested = false

        /**
         * Brings the tunnel up with [pool] and returns once it runs (throws what went wrong otherwise). While it
         * already runs this is a seamless switch.
         * The intent carries the VpnService action so it matches the service's intent filter
         * (Android 15+/16 "safer intents" reject explicit intents that don't match a declared filter).
         */
        suspend fun startAndWait(context: Context, pool: List<Server>) {
            val request = Request(pool)
            pending = request
            stopRequested = false
            starting = true
            try {
                ContextCompat.startForegroundService(context, Intent(context, XrayVpnService::class.java)
                    .setAction(VpnService.SERVICE_INTERFACE).putExtra(EXTRA_OWN, true))
            } catch (e: Exception) {
                starting = false
                pending = null
                throw e
            }
            withTimeout(25_000) { request.done.await() }
        }

        /**
         * Stops and waits until the service is gone, so a start right after gets a fresh one (the old one's clean-up
         * would otherwise take the new tunnel's core down). No intent: starting a service from the background can throw.
         */
        suspend fun stopAndWait() {
            pending = null
            val svc = instance
            if (svc != null) svc.requestStop() else if (starting) stopRequested = true
            withTimeoutOrNull(8_000) { while (instance != null || starting) delay(30) }
        }

        val isRunning get() = instance != null

        /** After being killed: at most 3 comebacks in 10 minutes, so a core that crashes the app at every start doesn't do so forever. */
        fun mayRestart(context: Context): Boolean {
            if (!Repository.settings.value.autoReconnect || prepare(context) != null) return false
            val prefs = context.getSharedPreferences("restarts", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val recent = prefs.getString("at", null).orEmpty().split(',').mapNotNull { it.toLongOrNull() }.filter { now - it in 0..600_000 }
            if (recent.size >= 3) return false
            prefs.edit().putString("at", (recent + now).joinToString(",")).commit()
            return true
        }
    }

    // Core start can take a moment: never block the main thread
    private val worker = Executors.newSingleThreadExecutor()
    private var tun: ParcelFileDescriptor? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    /** This service was told to stop (by the app, a failed start or Android taking the permission away). */
    @Volatile private var stopping = false
    /** This service was given a tunnel to bring up. */
    private var served = false

    fun requestStop() { stopping = true; runCatching { worker.execute { shutdown() } } }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService() obliges us to call startForeground() first, even when stopping right away
        val notification = ConnectionNotifier.build(this, VpnController.state.value, VpnController.traffic.value)
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ConnectionNotifier.ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(ConnectionNotifier.ID, notification)
        }
        starting = false
        if (stopRequested) {
            stopRequested = false
            requestStop()
            return START_NOT_STICKY
        }
        val requested = pending
        pending = null
        // The app's own start whose request was already served (two starts close together): nothing to do
        if (requested == null && intent?.getBooleanExtra(EXTRA_OWN, false) == true) {
            // …unless nothing was ever served here (its request was withdrawn): don't linger without a tunnel
            if (!served) { requestStop(); return START_NOT_STICKY }
            return stickiness()
        }
        // No request: Android started it. Always-on VPN sends an intent; none means the app's process had died with
        // the tunnel up and Android brings the service back.
        if (requested == null && intent == null && !mayRestart(this)) { requestStop(); return START_NOT_STICKY }
        val pool = requested?.pool ?: VpnController.poolForSystemStart(restarted = intent == null)
        if (pool.isEmpty()) { requestStop(); return START_NOT_STICKY }
        stopping = false
        served = true
        worker.execute {
            runCatching { startTunnel(pool) }
                .onSuccess {
                    if (Repository.settings.value.autoReconnect) ComebackService.arm(this)
                    requested?.done?.complete(Unit)
                    if (requested == null) VpnController.onSystemStart(pool)
                }
                .onFailure { stopping = true; shutdown(); requested?.done?.completeExceptionally(it) }
        }
        return stickiness()
    }

    /** Sticky: if Android kills the app to free memory, it brings the tunnel back afterwards. */
    private fun stickiness() = if (Repository.settings.value.autoReconnect) START_STICKY else START_NOT_STICKY

    /**
     * The saved WARP account traffic leaves through ([AppSettings.warpExit]): the best-scoring one, as a plain WARP
     * config (WARP in WARP's outer hop is one). Not for WireGuard pools: WARP there is already the exit.
     */
    private fun warpExitFor(pool: List<Server>, s: com.netino.vpn.data.AppSettings): Server? {
        if (s.warpExit == WarpExit.OFF || pool.any { it.protocol == Protocol.WIREGUARD }) return null
        val best = Repository.servers.value.filter { it.subscriptionId == Warp.SUB }.minByOrNull { it.score ?: Long.MAX_VALUE } ?: return null
        return best.copy(wgConf = best.wgOuter ?: best.wgConf, wgOuter = null)
    }

    private fun startTunnel(pool: List<Server>) {
        val s = Repository.settings.value
        val useHev = s.tunEngine == TunEngine.HEV && HevTunnel.isSupported
        val endpoint = if (useHev) HevTunnel.newEndpoint() else null
        val probeEp = HevTunnel.newEndpoint()
        val dnsEp = HevTunnel.newEndpoint()
        val exit = warpExitFor(pool, s)
        val config = XrayConfigBuilder.buildTunnel(
            pool, s,
            if (endpoint != null) XrayConfigBuilder.Inbound.Socks(endpoint.port, endpoint.user, endpoint.pass) else XrayConfigBuilder.Inbound.Tun,
            hasGeoFiles = XrayCore.hasGeoFiles,
            pins = pool.mapNotNull { sv -> TlsPin.forServer(sv)?.let { sv.id to it } }.toMap(),
            probe = XrayConfigBuilder.Inbound.Socks(probeEp.port, probeEp.user, probeEp.pass),
            warpExit = exit,
            dnsTestPort = dnsEp.port,
        )

        val b = Builder()
            .setSession(if (pool.size > 1) "Netino Auto" else pool.first().name)
            // hev-socks5-tunnel ends TCP on the phone, so the TUN's MTU never reaches the network: a large one means
            // far fewer packets (and CPU wake-ups) for the same traffic. Xray's own TUN keeps the usual size.
            .setMtu(if (useHev) HEV_MTU else 1500)
            .addAddress("10.10.14.1", 30)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("1.1.1.1")   // intercepted by Xray and resolved with DoH inside the tunnel
        // IPv6: route everything into the tunnel so no IPv6 packet can leave the device outside the VPN.
        b.addAddress("fd66:6f:6e::1", 126).addRoute("::", 0)
        if (Build.VERSION.SDK_INT >= 29) b.setMetered(false)
        if (Build.VERSION.SDK_INT >= 33 && s.bypassLan) {
            listOf("10.0.0.0" to 8, "172.16.0.0" to 12, "192.168.0.0" to 16, "169.254.0.0" to 16)
                .forEach { (ip, len) -> b.excludeRoute(IpPrefix(InetAddress.getByName(ip), len)) }
        }

        // ---- per-app split tunnelling ----
        val sp = s.split
        when (sp.appMode) {
            SplitMode.ONLY -> sp.apps.filter { it != packageName }.forEach { runCatching { b.addAllowedApplication(it) } }
            else -> {
                b.addDisallowedApplication(packageName)   // core's own sockets must not loop into the tunnel
                if (sp.appMode == SplitMode.BYPASS) sp.apps.forEach { runCatching { b.addDisallowedApplication(it) } }
            }
        }

        val newTun = b.establish() ?: error("VPN permission revoked")
        // Seamless switch: the new interface is already up, so swap the engines and only then close the old fd.
        val old = tun
        HevTunnel.stop()
        try {
            if (endpoint != null) {
                XrayCore.start(config, 0)                       // SOCKS inbound only
                HevTunnel.start(this, newTun.fd, endpoint, HEV_MTU)
            } else {
                XrayCore.start(config, newTun.fd)               // Xray reads the TUN itself
            }
        } catch (e: Exception) {
            runCatching { newTun.close() }
            throw e
        }
        engine = if (useHev) TunEngine.HEV else TunEngine.XRAY
        probe = probeEp
        dnsTestPort = dnsEp.port
        // The WARP exit's key is in use too: tests must leave it alone while connected
        activeKeys = (pool + listOfNotNull(exit)).flatMapTo(mutableSetOf()) { WireGuardCore.keys(it) }
        exit?.let { VpnController.logText("WARP exit: ${s.warpExit.name} through ${it.name}") }
        tun = newTun
        if (Build.VERSION.SDK_INT >= 29) { alwaysOn = isAlwaysOn; lockdown = isLockdownEnabled }
        runCatching { old?.close() }
    }

    private fun shutdown() {
        ComebackService.disarm(this)
        HevTunnel.stop()
        XrayCore.stop()
        runCatching { tun?.close() }
        tun = null
        engine = null
        probe = null
        dnsTestPort = null
        activeKeys = emptySet()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onRevoke() {
        // Another VPN took over or the user revoked permission from system settings
        VpnController.disconnect()
        requestStop()
    }

    override fun onDestroy() {
        val dropped = !stopping
        ComebackService.disarm(this)
        probe = null
        dnsTestPort = null
        activeKeys = emptySet()
        HevTunnel.stop()
        XrayCore.stop()
        runCatching { tun?.close() }
        engine = null
        worker.shutdown()
        // Last: whoever waits for this service to be gone may start the next one now
        if (instance === this) instance = null
        if (dropped) VpnController.onDropped()
        super.onDestroy()
    }
}
