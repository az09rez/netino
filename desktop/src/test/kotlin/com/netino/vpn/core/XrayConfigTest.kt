package com.netino.vpn.core

import com.netino.vpn.Samples
import com.netino.vpn.core.XrayConfigBuilder.Inbound
import com.netino.vpn.data.AppSettings
import com.netino.vpn.data.CdnMethod
import com.netino.vpn.data.FragmentMode
import com.netino.vpn.data.LinkParser
import com.netino.vpn.data.Server
import com.netino.vpn.data.SplitMode
import com.netino.vpn.data.SplitTunnelSettings
import com.netino.vpn.data.WarpExit
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Every config the apps build, checked by the real Xray (`xray run -test`): the pinned version always, and in CI
 * the newest release too, so a format Xray drops is seen before the apps move to that version.
 */
class XrayConfigTest {
    private val xray = File(System.getProperty("netino.xray") ?: "xray")
    private val servers: Map<String, Server> = Samples.links.mapValues { LinkParser.parse(it.value)!! }
    private val socks = Inbound.Socks(20001, "u", "p")
    private val probe = Inbound.Socks(20002, "u", "p")

    /** null = accepted, else Xray's reason. */
    private fun rejection(config: String): String? {
        val f = File.createTempFile("netino", ".json").apply { writeText(config) }
        try {
            val out = File(f.path + ".log")
            val p = ProcessBuilder(xray.path, "run", "-test", "-c", f.path).redirectErrorStream(true).redirectOutput(out).start()
            assertTrue(p.waitFor(60, TimeUnit.SECONDS), "xray -test hangs")
            val text = out.readText(); out.delete()
            return if (p.exitValue() == 0) null else text.lines().lastOrNull { "ailed" in it } ?: text
        } finally { f.delete() }
    }

    private fun check(configs: Map<String, String>) {
        assertTrue(xray.isFile, "no Xray at $xray")
        val bad = configs.mapNotNull { (name, c) -> rejection(c)?.let { "$name: $it" } }
        assertEquals(emptyList(), bad, "Xray refuses ${bad.size} of ${configs.size}")
    }

    @Test fun everyProtocol() = check(servers.mapValues { XrayConfigBuilder.build(it.value, AppSettings(), socks, probe = probe) })

    @Test fun everyWayToCloudflare() {
        val cdn = servers.getValue("vless ws tls").copy(useCleanIp = true)
        check(CdnMethod.entries.associate { m -> m.name to XrayConfigBuilder.build(cdn, AppSettings(cdnForced = m), socks) })
    }

    @Test fun settingsThatChangeTheConfig() {
        val s = servers.getValue("vless ws tls")
        val warp = LinkParser.parseWireGuardConf(Samples.WG)!!
        val pool = servers.values.toList()
        fun one(st: AppSettings) = XrayConfigBuilder.build(s, st, socks, probe = probe)
        check(mapOf(
            "auto mode, every protocol at once" to XrayConfigBuilder.buildTunnel(pool, AppSettings(), socks, probe = probe),
            "mux" to one(AppSettings(mux = true)),
            "fragment" to one(AppSettings(fragmentMode = FragmentMode.ALWAYS)),
            "certificate pin" to XrayConfigBuilder.build(s, AppSettings(), socks, certPin = "ab".repeat(32)),
            "sharing" to one(AppSettings(lanShare = true)),
            "Iran direct" to one(AppSettings(iranDirect = true)),
            "split, bypass" to one(AppSettings(split = SplitTunnelSettings(routeMode = SplitMode.BYPASS, domains = listOf("a.com", "*.ir"), ips = listOf("1.2.3.4", "10.0.0.0/8")))),
            "split, only" to one(AppSettings(split = SplitTunnelSettings(routeMode = SplitMode.ONLY, domains = listOf("a.com")))),
            "WARP exit, all" to XrayConfigBuilder.buildTunnel(listOf(s), AppSettings(warpExit = WarpExit.ALL), socks, warpExit = warp),
            "WARP exit, sites, auto mode" to XrayConfigBuilder.buildTunnel(pool.take(3), AppSettings(warpExit = WarpExit.SITES), socks, warpExit = warp),
            "WARP in WARP" to XrayConfigBuilder.build(warp.copy(wgOuter = Samples.WG), AppSettings(), socks),
            "WARP without noise" to XrayConfigBuilder.build(warp, AppSettings(wgNoise = false), socks),
            "DNS leak test port" to XrayConfigBuilder.buildTunnel(listOf(s), AppSettings(), socks, probe = probe, dnsTestPort = 20003),
            "DNS leak test port, auto mode, Iran direct" to XrayConfigBuilder.buildTunnel(pool.take(3), AppSettings(iranDirect = true), socks,
                probe = probe, dnsTestPort = 20003),
        ))
    }

    @Test fun batchTest() = check(mapOf("batch" to XrayConfigBuilder.buildBatch(servers.values.toList(),
        servers.values.indices.map { Inbound.Socks(21000 + it, "u", "p") }, AppSettings(), emptyMap())))

    /** The nested layouts Xray 26.12.22 removed don't come back. */
    @Test fun flatSettings() = servers.forEach { (name, s) ->
        val outbound = XrayConfigBuilder.buildBatch(listOf(s), listOf(socks), AppSettings(), emptyMap())
        assertFalse("\"vnext\"" in outbound || "\"servers\"" in outbound, name)
    }
}
