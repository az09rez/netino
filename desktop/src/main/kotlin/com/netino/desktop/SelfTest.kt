package com.netino.desktop

import com.netino.vpn.core.LocalRoutes
import com.netino.vpn.core.NetReport
import com.netino.vpn.core.Warp
import com.netino.vpn.core.XrayConfigBuilder
import com.netino.vpn.core.XrayCore
import com.netino.vpn.data.LinkParser
import com.netino.vpn.data.Repository
import com.netino.vpn.data.SecureStore
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.URI
import java.net.HttpURLConnection

/**
 * `--selftest` (run by CI on Windows and on Linux): the parts that only exist on the real system (xray, the
 * proxy setting, DPAPI / the key file) checked for real. Prints one line per check; the exit code is the number of failures.
 */
object SelfTest {
    private var failures = 0
    /** Also in a file: the installed launcher is a GUI program, its console output may go nowhere. */
    private val out = java.io.File(Store.dir, "selftest.txt")

    fun report(line: String) {
        println(line)
        out.appendText(line + "\n")
    }

    private fun check(name: String, block: () -> String) {
        val r = runCatching(block)
        if (r.isFailure) failures++
        report((if (r.isSuccess) "PASS " else "FAIL ") + name + ": " + (r.getOrNull() ?: r.exceptionOrNull()?.let { "${it.javaClass.simpleName}: ${it.message}" }))
    }

    fun run(): Int {
        out.delete()
        check("xray") { XrayCore.version.also { require(it != "?") { "xray.exe not found" } } }
        // Not bundled any more: downloaded as on a first start
        check("geo") {
            kotlinx.coroutines.runBlocking { com.netino.vpn.core.GeoFiles.update() }.getOrThrow()
            "hasGeo=${XrayCore.hasGeoFiles} ir=${"ir" in XrayCore.geoIpTags} sites=${XrayCore.geoSiteTags.size}".also { require(XrayCore.hasGeoFiles) }
        }
        check("store") {
            val s = SecureStore(Store.context)
            s.write("selftest", "سلام")
            (s.read("selftest") ?: error("unreadable")).also { require(it == "سلام") }
        }
        check("builtin list") { "${Repository.subscriptions.value.size} subscriptions" }
        val port = ServerSocket(0).use { it.localPort }
        check("core + proxy") {
            XrayCore.start("""{"log":{"loglevel":"error"},"inbounds":[{"listen":"127.0.0.1","port":$port,"protocol":"http"}],"outbounds":[{"protocol":"freedom"}]}""")
            try {
                if (Platform.isLinux) return@check linuxProxyTest(port)
                val before = SystemProxy.current()
                SystemProxy.enable(port)
                val set = SystemProxy.current()
                require(set?.proxyOn == true && set.server == "127.0.0.1:$port") { "WinINet has $set" }
                val c = URI("https://www.gstatic.com/generate_204").toURL()
                    .openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))) as HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 10_000
                val code = c.responseCode
                SystemProxy.disable()
                val after = SystemProxy.current()
                "HTTP $code through xray; set $set; restored $after (was $before)".also { require(code == 204 && after?.flags == before?.flags && after?.proxyOn != true) }
            } finally {
                SystemProxy.disable()
                XrayCore.stop()
            }
        }
        if (Platform.isWindows) check("proxy guard") {
            // Netino gone while the proxy is on: the guard alone turns it off, and the next start puts the old setting back
            val before = SystemProxy.current()
            try {
                SystemProxy.enable(port)
                val gone = ProcessBuilder("cmd", "/c", "exit").start().also { it.waitFor() }.pid()
                val p = ProxyGuard.watch(gone, "no-such-program")
                val ended = p.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)
                val after = SystemProxy.current()
                SystemProxy.disable()
                val back = SystemProxy.current()
                "ended $ended, after $after, restored $back".also { require(ended && after?.proxyOn == false && back?.flags == before?.flags) { it } }
            } finally { SystemProxy.disable() }
        }
        // The DNS leak test's way: a query on the DNS test port answered by Xray's DNS module, as for a program
        check("dns test port") { dnsTestPortTest() }
        check("fragment core") { (LocalRoutes.withFragmentCore { "socks ${it.port}" } ?: error("didn't start")) }
        check("offline delay") {
            val s = LinkParser.parse("vless://11111111-2222-3333-4444-555555555555@127.0.0.1:9?encryption=none&security=tls&sni=example.com&type=ws#t")!!
            val d = XrayCore.measureOffline(XrayConfigBuilder.build(s, Repository.settings.value, XrayConfigBuilder.Inbound.None))
            "$d".also { require(d.ms < 0) }
        }
        check("qr") {
            val text = "vless://11111111-2222-3333-4444-555555555555@example.com:443?security=tls#نتینو"
            val read = com.netino.desktop.ui.Qr.decode(com.netino.desktop.ui.Qr.encodeImage(text)!!)
            "read back: ${read.size} code".also { require(read == listOf(text)) { "got $read" } }
        }
        check("warp") { warpTest() }
        if (Platform.isLinux) {
            check("autostart") { if (!Autostart.available) "skipped (not installed)" else { Autostart.enabled = true; val on = Autostart.enabled; Autostart.enabled = false; "on=$on off=${!Autostart.enabled}".also { require(on && !Autostart.enabled) } } }
            check("update channel") { "${UpdateChannel.current.tagPrefix} ${UpdateChannel.current.installedSuffix} portable=${Updater.portable}".also { require(UpdateChannel.current == UpdateChannel.LINUX) } }
            return failures
        }
        check("administrator") { "elevated ${Win.isAdmin}, token ${Elevation.token()}".also { require(Win.isAdmin && Elevation.token() != null) { it } } }
        check("autostart") { autostartTest() }
        val iface = Win.defaultInterface()
        check("default interface") { iface ?: error("not found") }
        check("full tunnel") { tunTest(iface) }
        check("kill switch after an update") { legacyTest() }
        check("kill switch leaks") { leakTest() }
        return failures
    }

    /** A DNS question to a dokodemo-door inbound tagged as the builder's DNS test one gets an answer from Xray's DNS module. */
    private fun dnsTestPortTest(): String {
        val port = java.net.DatagramSocket(0).use { it.localPort }
        XrayCore.start("""{"log":{"loglevel":"error"},
            "inbounds":[{"tag":"${XrayConfigBuilder.DNS_TEST}","listen":"127.0.0.1","port":$port,"protocol":"dokodemo-door",
              "settings":{"address":"1.1.1.1","port":53,"network":"udp"}}],
            "outbounds":[{"tag":"direct","protocol":"freedom"},{"tag":"dns-out","protocol":"dns"}],
            "dns":{"servers":["1.1.1.1","8.8.8.8"],"queryStrategy":"UseIPv4"},
            "routing":{"rules":[{"inboundTag":["${XrayConfigBuilder.DNS_TEST}"],"port":"53","outboundTag":"dns-out"}]}}""")
        try {
            Thread.sleep(500)
            java.net.DatagramSocket().use { sock ->
                sock.soTimeout = 8_000
                val q = com.netino.vpn.core.DnsLeak.query("www.gstatic.com")
                sock.send(java.net.DatagramPacket(q, q.size, java.net.InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port))
                val buf = ByteArray(1500)
                val p = java.net.DatagramPacket(buf, buf.size)
                sock.receive(p)
                val answers = ((buf[6].toInt() and 0xff) shl 8) or (buf[7].toInt() and 0xff)
                return "${p.length} bytes, $answers answers".also { require(p.length > 12 && answers > 0) { it } }
            }
        } finally {
            XrayCore.stop()
        }
    }

    /** Linux: traffic through xray, and the desktop's proxy setting (GNOME / KDE) set and put back, when there is one. */
    private fun linuxProxyTest(port: Int): String {
        val c = URI("https://www.gstatic.com/generate_204").toURL()
            .openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))) as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 10_000
        val code = c.responseCode
        require(code == 204) { "HTTP $code through xray" }
        if (!LinuxProxy.available) return "HTTP $code through xray; no desktop proxy setting here"
        val before = LinuxProxy.current()
        SystemProxy.enable(port)
        val set = LinuxProxy.current()
        SystemProxy.disable()
        val after = LinuxProxy.current()
        return "HTTP $code through xray; set $set; restored $after (was $before)".also {
            require(set != null && "127.0.0.1" in set && "$port" in set && after == before) { it }
        }
    }

    /** "Start with Windows" of an older version (a Run key) becomes a logon task with administrator rights, and goes when turned off. */
    private fun autostartTest(): String {
        if (!Autostart.available || Autostart.enabled) return "skipped (not a packaged copy, or in use)"
        val run = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
        val hkcu = com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER
        try {
            Autostart.runKeyOn("\"${Win.launcher}\" --tray")
            Autostart.refresh()
            val old = com.sun.jna.platform.win32.Advapi32Util.registryValueExists(hkcu, run, "Netino")
            val task = ProcessBuilder("schtasks.exe", "/query", "/tn", "Netino", "/xml").start().inputStream.readAllBytes().toString(Charsets.ISO_8859_1).replace("\u0000", "")
            val on = Autostart.enabled
            Autostart.enabled = false
            val good = "HighestAvailable" in task && "PT0S" in task && "--tray" in task && "<DisallowStartIfOnBatteries>false" in task
            return "on $on, run key left $old, task right $good, off ${!Autostart.enabled}".also { require(on && !old && good && !Autostart.enabled) { "$it: $task" } }
        } finally { Autostart.enabled = false }
    }

    /** WARP from scratch, as the WARP button does: an account, an endpoint scan, then real traffic through it. */
    private fun warpTest(): String = kotlinx.coroutines.runBlocking {
        val log = mutableListOf<String>()
        NetReport.onAdd = { log += it }
        try {
            val found = Warp.create(Warp.Mode.WARP, ipv6 = false, settings = Repository.settings.value, keep = 1)
            require(found.isNotEmpty()) { "no endpoint answered; " + log.joinToString(" | ") }
            val d = XrayCore.measureOffline(XrayConfigBuilder.build(found.first(), Repository.settings.value, XrayConfigBuilder.Inbound.None))
            Warp.unregister(found.flatMap { it.warpRegs }, Repository.settings.value)
            "${found.first().name}: scan ${found.first().lastPingMs} ms, real delay $d".also { require(d.ms > 0) { "$it; " + log.joinToString(" | ") } }
        } finally {
            NetReport.onAdd = {}
        }
    }

    /**
     * The real TUN (the runner is administrator): a request made without any proxy must come out of Xray, and a
     * test core bound to the physical interface must still reach the internet beside it.
     */
    private fun tunTest(iface: String?): String {
        require(Win.isAdmin) { "not administrator" }
        val metrics = ServerSocket(0).use { it.localPort }
        XrayCore.start("""{"log":{"loglevel":"error"},
            "inbounds":[{"tag":"in","port":0,"protocol":"tun","settings":{"name":"${Controller.TUN_NAME}","mtu":1500,
              "gateway":["172.19.0.1/30","fdfe:dcba:9876::1/126"],"dns":["172.19.0.2"],
              "autoSystemRoutingTable":["0.0.0.0/0","::/0"],"autoSystemWfpBlockLeak":["dns"]},
              "sniffing":{"enabled":true,"destOverride":["http","tls"],"routeOnly":true}}],
            "outbounds":[{"tag":"direct","protocol":"freedom"},{"tag":"dns-out","protocol":"dns"}],
            "dns":{"servers":["1.1.1.1"],"queryStrategy":"UseIPv4"},
            "routing":{"rules":[{"inboundTag":["in"],"port":"53","outboundTag":"dns-out"}]},
            "stats":{},"policy":{"system":{"statsOutboundDownlink":true}},
            "metrics":{"tag":"metrics","listen":"127.0.0.1:$metrics"}}""")
        try {
            Thread.sleep(3000)   // adapter, addresses and routes
            val c = URI("http://connectivitycheck.gstatic.com/generate_204").toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
            c.connectTimeout = 10_000; c.readTimeout = 10_000
            val code = c.responseCode
            val vars = URI("http://127.0.0.1:$metrics/debug/vars").toURL().openConnection(Proxy.NO_PROXY).getInputStream().bufferedReader().readText()
            val down = Regex("\"direct\"\\s*:\\s*\\{[^}]*\"downlink\"\\s*:\\s*(\\d+)").find(vars)?.groupValues?.get(1)?.toLong() ?: 0
            require(code == 204 && down > 0) { "HTTP $code, $down bytes through Xray" }
            // A test core beside the tunnel, bound to the real interface
            XrayCore.outboundInterface = iface
            val bound = LocalRoutes.withFragmentCore { ep -> com.netino.vpn.core.SpeedProbe.delay(ep.port, ep.user, ep.pass, "https://www.gstatic.com/generate_204") } ?: -1
            val tunText = "HTTP $code with $down bytes through the TUN; test core on $iface: ${bound} ms".also { require(bound > 0) { it } }
            // Kill switch: another program (PowerShell) gets out through the tunnel, not without it, and again once released
            KillSwitch.enable()
            val withTunnel = psFetch()
            XrayCore.outboundInterface = null
            XrayCore.stop()
            Thread.sleep(2000)
            val withoutTunnel = psFetch()
            KillSwitch.disable()
            val released = psFetch()
            return "$tunText; kill switch: tunnel $withTunnel, dropped $withoutTunnel, released $released".also {
                require(withTunnel && !withoutTunnel && released) { it }
            }
        } finally {
            runCatching { KillSwitch.disable() }
            XrayCore.outboundInterface = null
            XrayCore.stop()
        }
    }

    /** An update from 3.2.0 after a crash with its kill switch on: the firewall it left blocking is put back once. */
    private fun legacyTest(): String {
        require(Win.isAdmin) { "not administrator" }
        fun defaults() = Win.powershell("Get-NetFirewallProfile | ForEach-Object { \"SAVED \" + ${'$'}_.Name + \"=\" + ${'$'}_.DefaultOutboundAction + \"=\" + ${'$'}_.Enabled }")
            .lines().filter { it.startsWith("SAVED ") }.joinToString("\n") { it.removePrefix("SAVED ").trim() }
        val before = defaults()
        try {
            Win.powershell("""
                New-NetFirewallRule -Group 'Netino Kill Switch' -DisplayName 'Netino: left over' -Direction Outbound -Action Allow -Program 'C:\Netino-selftest.exe' | Out-Null
                Set-NetFirewallProfile -All -DefaultOutboundAction Block
            """.trimIndent())
            Store.write("killswitch", before)
            val blocked = !psFetch()
            val left = KillSwitch.leftOver()
            KillSwitch.disable()
            val after = defaults()
            val rules = Win.powershell("@(Get-NetFirewallRule -Group 'Netino Kill Switch' -ErrorAction SilentlyContinue).Count").trim().lines().last().trim()
            val back = psFetch()
            return "blocked $blocked, found $left, firewall as before ${after == before}, rules left $rules, internet back $back".also {
                require(blocked && left && after == before && rules == "0" && back && Store.read("killswitch") == null) { it }
            }
        } finally {
            runCatching { Win.powershell(KillSwitch.Legacy.restoreCommands(before).joinToString("\n")) }
            Store.delete("killswitch")
        }
    }

    /**
     * What a user's computer has and the runner doesn't: a program with its own "allow" rule in Windows Firewall (Store
     * apps, many installers), and Windows Firewall turned off (another antivirus). Neither may get out while it is on.
     */
    private fun leakTest(): String {
        require(Win.isAdmin) { "not administrator" }
        val ps = System.getenv("SystemRoot") + "\\System32\\WindowsPowerShell\\v1.0\\powershell.exe"
        val group = "'Netino self-test'"
        val profiles = Win.powershell("Get-NetFirewallProfile | ForEach-Object { \"FW \" + ${'$'}_.Name + \"=\" + ${'$'}_.Enabled }")
            .lines().filter { it.startsWith("FW ") }.map { it.removePrefix("FW ").trim().split('=') }
        try {
            KillSwitch.enable()
            val plain = !psFetch()
            Win.powershell("New-NetFirewallRule -Group $group -DisplayName 'Netino self-test: allowed program' -Direction Outbound -Action Allow -Program ${Win.psQuote(ps)} | Out-Null")
            val allowRule = !psFetch()
            Win.powershell("Get-NetFirewallRule -Group $group -ErrorAction SilentlyContinue | Remove-NetFirewallRule")
            Win.powershell("Set-NetFirewallProfile -All -Enabled False")
            val firewallOff = !psFetch()
            profiles.forEach { (n, e) -> Win.powershell("Set-NetFirewallProfile -Name '$n' -Enabled $e") }
            KillSwitch.disable()
            val released = psFetch()
            return "blocked: plain $plain, program with an allow rule $allowRule, firewall off $firewallOff; released $released".also {
                require(plain && allowRule && firewallOff && released) { it }
            }
        } finally {
            runCatching { Win.powershell("Get-NetFirewallRule -Group $group -ErrorAction SilentlyContinue | Remove-NetFirewallRule") }
            profiles.forEach { (n, e) -> runCatching { Win.powershell("Set-NetFirewallProfile -Name '$n' -Enabled $e") } }
            runCatching { KillSwitch.disable() }
        }
    }

    /** A request by another program (PowerShell), as the firewall sees any program but Netino and Xray. */
    private fun psFetch(): Boolean = runCatching {
        Win.powershell("(Invoke-WebRequest -UseBasicParsing -TimeoutSec 8 'http://connectivitycheck.gstatic.com/generate_204').StatusCode", 40).contains("204")
    }.getOrDefault(false)
}
