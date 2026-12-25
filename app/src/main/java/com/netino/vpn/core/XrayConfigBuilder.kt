package com.netino.vpn.core

import com.netino.vpn.data.AppSettings
import com.netino.vpn.data.CdnMethod
import com.netino.vpn.data.FragmentMode
import com.netino.vpn.data.Protocol
import com.netino.vpn.data.Server
import com.netino.vpn.data.SplitMode
import com.netino.vpn.data.WarpExit
import com.netino.vpn.data.XrayOutbound
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Builds a full Xray JSON config:
 *   tun inbound (fd supplied by VpnService) -> routing (split tunnel, LAN, ads, DNS) -> proxy / direct / block.
 * DNS is answered by Xray's DNS module using DNS-over-HTTPS *through the proxy*, so the ISP never sees queries.
 */
object XrayConfigBuilder {

    val PRIVATE_CIDRS = listOf(
        "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "127.0.0.0/8",
        "100.64.0.0/10", "fc00::/7", "fe80::/10", "::1/128",
    )

    /** Where traffic enters the core. */
    sealed interface Inbound {
        /** Delay tests: libv2ray strips inbounds/DNS/routing and only keeps the outbound. */
        data object None : Inbound
        /** Xray's own TUN inbound reading the VpnService fd (xray.tun.fd). */
        data object Tun : Inbound
        /** Local SOCKS5 for hev-socks5-tunnel; random per-session credentials so no other app can use it. */
        data class Socks(val port: Int, val user: String, val pass: String) : Inbound
    }

    const val IN_TAG = "in"

    /**
     * @param certPin SHA-256 of the server certificate for configs with allowInsecure (see [TlsPin])
     * @param probe extra local SOCKS inbound used to test real throughput while connected
     */
    fun build(
        server: Server, s: AppSettings, inbound: Inbound, hasGeoFiles: Boolean = false,
        certPin: String? = null, probe: Inbound.Socks? = null,
    ): String = buildTunnel(listOf(server), s, inbound, hasGeoFiles, certPin?.let { mapOf(server.id to it) }.orEmpty(), probe)

    /** Tag of the balancer used in auto mode. */
    private const val AUTO = "auto"

    /**
     * Full config for the tunnel. With one server it is a plain proxy. With several ([pool] size > 1) it is
     * **auto mode**: every server is an outbound, Xray's burstObservatory measures them in the background
     * and the leastLoad balancer sends each new connection to the best one (lowest stable delay), so a
     * dying server is avoided within seconds without reconnecting the VPN.
     */
    fun buildTunnel(
        pool: List<Server>, s: AppSettings, inbound: Inbound, hasGeoFiles: Boolean = false,
        pins: Map<String, String> = emptyMap(), probe: Inbound.Socks? = null, warpExit: Server? = null,
        dnsTestPort: Int? = null,
    ): String {
        require(pool.isNotEmpty())
        val auto = pool.size > 1
        // WARP exit: a WireGuard outbound to a saved WARP account, dialed through the proxy
        val exit = warpExit?.takeIf { s.warpExit != WarpExit.OFF }?.wgConf?.let(WireGuardCore::parse)
        val root = buildJsonObject {
            // no access log = no browsing history; "error": on a filtering network every failed connection was a warning
            putJsonObject("log") { put("loglevel", "error"); put("access", "none") }
            putJsonObject("policy") {
                putJsonObject("levels") { putJsonObject("8") { put("handshake", 4); put("connIdle", 300); put("uplinkOnly", 1); put("downlinkOnly", 1) } }
                putJsonObject("system") { put("statsOutboundUplink", true); put("statsOutboundDownlink", true) }
            }
            putJsonObject("stats") {}
            putJsonArray("inbounds") {
                if (inbound != Inbound.None) addJsonObject {
                    put("tag", IN_TAG)
                    when (inbound) {
                        is Inbound.Socks -> {
                            put("listen", "127.0.0.1")
                            put("port", inbound.port)
                            put("protocol", "socks")
                            putJsonObject("settings") {
                                put("auth", "password")
                                putJsonArray("accounts") { addJsonObject { put("user", inbound.user); put("pass", inbound.pass) } }
                                put("udp", true)
                                put("userLevel", 8)
                            }
                        }
                        else -> {
                            put("protocol", "tun")
                            putJsonObject("settings") { put("name", "xray0"); put("MTU", 1500); put("userLevel", 8) }
                        }
                    }
                    putJsonObject("sniffing") {
                        put("enabled", s.sniffing)
                        putJsonArray("destOverride") { add("http"); add("tls"); add("quic") }
                        put("routeOnly", true)
                    }
                }
                // Sharing with other devices: SOCKS5 + HTTP on every interface (Wi-Fi, hotspot), same routing as the phone
                if (s.lanShare && inbound != Inbound.None) {
                    val auth = s.lanAuth && s.lanUser.isNotBlank()
                    addJsonObject {
                        put("tag", LAN_SOCKS); put("listen", "0.0.0.0"); put("port", s.lanSocksPort); put("protocol", "socks")
                        putJsonObject("settings") {
                            put("auth", if (auth) "password" else "noauth")
                            if (auth) putJsonArray("accounts") { addJsonObject { put("user", s.lanUser); put("pass", s.lanPass) } }
                            put("udp", true)
                            put("userLevel", 8)
                        }
                        lanSniffing(s)
                    }
                    addJsonObject {
                        put("tag", LAN_HTTP); put("listen", "0.0.0.0"); put("port", s.lanHttpPort); put("protocol", "http")
                        putJsonObject("settings") {
                            if (auth) putJsonArray("accounts") { addJsonObject { put("user", s.lanUser); put("pass", s.lanPass) } }
                            put("userLevel", 8)
                        }
                        lanSniffing(s)
                    }
                }
                // DNS leak test: a DNS query sent here is answered exactly like one from an app in the tunnel (rule 1)
                if (dnsTestPort != null && inbound != Inbound.None) addJsonObject {
                    put("tag", DNS_TEST)
                    put("listen", "127.0.0.1")
                    put("port", dnsTestPort)
                    put("protocol", "dokodemo-door")
                    putJsonObject("settings") { put("address", "1.1.1.1"); put("port", 53); put("network", "udp"); put("userLevel", 8) }
                }
                if (probe != null && inbound != Inbound.None) addJsonObject {
                    put("tag", "probe")
                    put("listen", "127.0.0.1")
                    put("port", probe.port)
                    put("protocol", "socks")
                    putJsonObject("settings") {
                        put("auth", "password")
                        putJsonArray("accounts") { addJsonObject { put("user", probe.user); put("pass", probe.pass) } }
                        put("udp", false)
                        put("userLevel", 8)
                    }
                }
            }
            putJsonArray("outbounds") {
                if (auto) pool.forEachIndexed { i, sv -> addProxy(sv, "proxy-$i", s, pins[sv.id]) }
                else addProxy(pool[0], "proxy", s, pins[pool[0].id])
                addJsonObject { put("tag", "direct"); put("protocol", "freedom"); putJsonObject("settings") { put("domainStrategy", "UseIP") } }
                if (exit != null) addJsonObject {
                    put("tag", WARP_EXIT)
                    put("protocol", "wireguard")
                    // Reached from the proxy's server abroad, so any WARP endpoint works; the network's filtering doesn't apply
                    put("settings", wgSettings(exit.copy(peers = exit.peers.map { it.copy(endpoint = WARP_EXIT_ENDPOINT) }), if (s.wgMtu > 0) s.wgMtu else null))
                    // dialerProxy takes one outbound: in auto mode the best server at connect time carries it
                    putJsonObject("streamSettings") { putJsonObject("sockopt") { put("dialerProxy", if (auto) "proxy-0" else "proxy") } }
                }
                helperOutbounds()
                addJsonObject { put("tag", "block"); put("protocol", "blackhole") }
                addJsonObject { put("tag", "dns-out"); put("protocol", "dns") }
            }
            putJsonObject("dns") {
                put("tag", "dns-module")
                put("queryStrategy", if (s.blockIpv6Leak) "UseIPv4" else "UseIP")
                putJsonArray("servers") {
                    // Iranian sites going direct are resolved by the network's own DNS: the answer suits a direct connection
                    if (s.iranDirect) addJsonObject {
                        put("address", "localhost")
                        put("domains", JsonArray(iranDomains(hasGeoFiles).map(::JsonPrimitive)))
                        put("skipFallback", true)
                    }
                    add(s.dns); add("1.1.1.1")
                }
            }
            putJsonObject("routing") {
                // AsIs: domains go to the server unresolved (like NPV / v2rayNG defaults) — no dependency on DNS
                // for every connection. IP rules for sniffed domains are only needed when the user split-tunnels by IP.
                val ipSplit = s.split.routeMode != SplitMode.OFF && s.split.ips.isNotEmpty()
                put("domainStrategy", if (ipSplit) "IPIfNonMatch" else "AsIs")
                put("rules", rules(s, hasGeoFiles, auto, exit != null))
                if (auto) putJsonArray("balancers") {
                    addJsonObject {
                        put("tag", AUTO)
                        putJsonArray("selector") { add("proxy-") }
                        putJsonObject("strategy") {
                            put("type", "leastLoad")
                            putJsonObject("settings") {
                                put("expected", 2)          // keep the best 2 in rotation
                                put("maxRTT", "3s")
                                put("tolerance", 0.15)      // ignore servers that fail >15 % of probes
                                putJsonArray("baselines") { add("300ms"); add("800ms"); add("1500ms") }
                            }
                        }
                        put("fallbackTag", "proxy-0")
                    }
                }
            }
            if (auto) putJsonObject("burstObservatory") {
                putJsonArray("subjectSelector") { add("proxy-") }
                putJsonObject("pingConfig") {
                    put("destination", s.testUrl)
                    // Every measurement goes out through each server: rarer with the battery saver
                    put("interval", if (s.batterySaver) "3m" else "1m")
                    put("sampling", 3)
                    put("timeout", "5s")
                }
            }
        }
        return root.toString()
    }

    /**
     * One core, many servers: server i is reachable through the authenticated local SOCKS inbound [ports] i.
     * Used to test a whole list in parallel instead of starting a core per server.
     */
    fun buildBatch(
        servers: List<Server>, ports: List<Inbound.Socks>, s: AppSettings, pins: Map<String, String>, forceFragment: Boolean = false,
    ): String = buildJsonObject {
        putJsonObject("log") { put("loglevel", "none"); put("access", "none") }
        putJsonArray("inbounds") {
            ports.forEachIndexed { i, ep ->
                addJsonObject {
                    put("tag", "t$i"); put("listen", "127.0.0.1"); put("port", ep.port); put("protocol", "socks")
                    putJsonObject("settings") {
                        put("auth", "password")
                        putJsonArray("accounts") { addJsonObject { put("user", ep.user); put("pass", ep.pass) } }
                        put("udp", false)
                    }
                }
            }
        }
        putJsonArray("outbounds") {
            servers.forEachIndexed { i, sv -> addProxy(sv, "o$i", s.copy(mux = false), pins[sv.id], forceFragment) }
            helperOutbounds()
        }
        putJsonObject("routing") {
            putJsonArray("rules") { servers.indices.forEach { i -> addJsonObject { putJsonArray("inboundTag") { add("t$i") }; put("outboundTag", "o$i") } } }
        }
    }.toString()

    /**
     * Chained outbounds the proxies dial through (sockopt.dialerProxy):
     *  - "fragment": splits the TLS ClientHello into small pieces so DPI can't read the SNI
     *  - "noise": sends random UDP packets before WireGuard's handshake so it isn't fingerprinted
     */
    private fun kotlinx.serialization.json.JsonArrayBuilder.helperOutbounds() {
        addJsonObject {
            put("tag", "fragment"); put("protocol", "freedom")
            putJsonObject("settings") {
                putJsonObject("fragment") { put("packets", "tlshello"); put("length", "100-200"); put("interval", "10-20") }
            }
        }
        addJsonObject {
            put("tag", "noise"); put("protocol", "freedom")
            putJsonObject("settings") {
                putJsonArray("noises") {
                    repeat(2) { addJsonObject { put("type", "rand"); put("packet", "50-100"); put("delay", "10-16") } }
                }
            }
        }
    }

    fun usesFragment(server: Server, s: AppSettings, force: Boolean = false): Boolean {
        val x = server.xray ?: return false
        if (server.protocol == Protocol.HYSTERIA2 || x.security !in setOf("tls", "reality")) return false
        return force || s.fragmentMode == FragmentMode.ALWAYS || (s.fragmentMode == FragmentMode.AUTO && server.needsFragment)
    }

    /** Rule target: the single proxy, or the balancer in auto mode. */
    private fun kotlinx.serialization.json.JsonObjectBuilder.toProxy(auto: Boolean) =
        if (auto) put("balancerTag", AUTO) else put("outboundTag", "proxy")

    private fun rules(s: AppSettings, geo: Boolean, auto: Boolean, exit: Boolean) = buildJsonArray {
        // 0. Speed probe always measures the proxy itself, whatever the split-tunnel rules say
        addJsonObject { putJsonArray("inboundTag") { add("probe") }; toProxy(auto) }
        // 0b. The shared proxy listens on every interface (mobile data too, where the address can be public):
        //     only devices on the local network (Wi-Fi, hotspot) may use it
        if (s.lanShare) addJsonObject {
            putJsonArray("inboundTag") { add(LAN_SOCKS); add(LAN_HTTP) }
            put("source", JsonArray(PUBLIC_V4.map(::JsonPrimitive)))
            put("outboundTag", "block")
        }
        // 1. DNS from apps -> Xray DNS module; DNS module's own queries -> proxy (DoH inside the tunnel)
        addJsonObject { putJsonArray("inboundTag") { add(IN_TAG); add(DNS_TEST) }; put("port", "53"); put("outboundTag", "dns-out") }
        addJsonObject { putJsonArray("inboundTag") { add("dns-module") }; toProxy(auto) }
        // 2. Ads / trackers
        // (only tags the downloaded geosite.dat has: an unknown tag makes Xray refuse the whole config)
        val ads = listOf("category-ads-all", "category-ads-ir").filter { geo && it in XrayCore.geoSiteTags }
        if (s.blockAds && ads.isNotEmpty()) addJsonObject { put("domain", JsonArray(ads.map { JsonPrimitive("geosite:$it") })); put("outboundTag", "block") }
        // 3. LAN
        if (s.bypassLan) addJsonObject { putJsonArray("ip") { PRIVATE_CIDRS.forEach { add(it) } }; put("outboundTag", "direct") }
        // 3b. Iranian sites direct (faster, keeps the config's traffic, and sites that refuse foreign IPs work)
        if (s.iranDirect) {
            addJsonObject { put("domain", JsonArray(iranDomains(geo).map(::JsonPrimitive))); put("outboundTag", "direct") }
            if (geo && "ir" in XrayCore.geoIpTags) addJsonObject { putJsonArray("ip") { add("geoip:ir") }; put("outboundTag", "direct") }
        }
        // 3c. Sites that refuse data-centre IPs (captchas, AI services, streaming) leave through WARP
        if (exit && s.warpExit == WarpExit.SITES) addJsonObject { put("domain", JsonArray(WARP_EXIT_SITES.map(::JsonPrimitive))); put("outboundTag", WARP_EXIT) }
        // 4. User split tunnel (domains / IPs)
        val sp = s.split
        val domains = sp.domains.mapNotNull { normalizeDomain(it, geo) }
        val ips = sp.ips.mapNotNull { normalizeIp(it, geo) }
        when (sp.routeMode) {
            SplitMode.BYPASS -> {
                if (domains.isNotEmpty()) addJsonObject { put("domain", JsonArray(domains.map(::JsonPrimitive))); put("outboundTag", "direct") }
                if (ips.isNotEmpty()) addJsonObject { put("ip", JsonArray(ips.map(::JsonPrimitive))); put("outboundTag", "direct") }
            }
            SplitMode.ONLY -> {
                if (domains.isNotEmpty()) addJsonObject { put("domain", JsonArray(domains.map(::JsonPrimitive))); toProxy(auto) }
                if (ips.isNotEmpty()) addJsonObject { put("ip", JsonArray(ips.map(::JsonPrimitive))); toProxy(auto) }
                addJsonObject { put("network", "tcp,udp"); put("outboundTag", "direct") }
            }
            SplitMode.OFF -> Unit
        }
        // Everything else: the proxy (first outbound by default; the balancer must be named explicitly), or WARP
        if (exit && s.warpExit == WarpExit.ALL && sp.routeMode != SplitMode.ONLY) addJsonObject { put("network", "tcp,udp"); put("outboundTag", WARP_EXIT) }
        else if (auto && sp.routeMode != SplitMode.ONLY) addJsonObject { put("network", "tcp,udp"); toProxy(true) }
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.lanSniffing(s: AppSettings) = putJsonObject("sniffing") {
        put("enabled", s.sniffing)
        putJsonArray("destOverride") { add("http"); add("tls"); add("quic") }
        put("routeOnly", true)
    }

    /** .ir, popular Iranian services on other domains, and with the geo files every site listed as Iranian. */
    private fun iranDomains(geo: Boolean) = listOf("domain:ir") + IRAN_SITES +
        listOf("ir", "category-ir").filter { geo && it in XrayCore.geoSiteTags }.map { "geosite:$it" }

    /** Iranian services that don't use .ir (the geo files aren't bundled, so these are listed here). */
    private val IRAN_SITES = listOf(
        "aparat.com", "digikala.com", "digistyle.com", "filimo.com", "telewebion.com", "varzesh3.com", "torob.com",
        "sheypoor.com", "bale.ai", "eitaa.com", "snapp.taxi", "tapsi.cab", "arvancloud.com", "zarinpal.com",
        "namasha.com", "ninisite.com",
    ).map { "domain:$it" }

    /** IPv4 minus private, link-local, loopback and CGNAT ranges (whose devices may use the shared proxy). */
    private val PUBLIC_V4 = listOf(
        "0.0.0.0/5", "8.0.0.0/7", "11.0.0.0/8", "12.0.0.0/6", "16.0.0.0/4", "32.0.0.0/3", "64.0.0.0/3", "96.0.0.0/6", "100.0.0.0/10",
        "100.128.0.0/9", "101.0.0.0/8", "102.0.0.0/7", "104.0.0.0/5", "112.0.0.0/5", "120.0.0.0/6", "124.0.0.0/7", "126.0.0.0/8",
        "128.0.0.0/3", "160.0.0.0/5", "168.0.0.0/8", "169.0.0.0/9", "169.128.0.0/10", "169.192.0.0/11", "169.224.0.0/12",
        "169.240.0.0/13", "169.248.0.0/14", "169.252.0.0/15", "169.255.0.0/16", "170.0.0.0/7", "172.0.0.0/12", "172.32.0.0/11",
        "172.64.0.0/10", "172.128.0.0/9", "173.0.0.0/8", "174.0.0.0/7", "176.0.0.0/4", "192.0.0.0/9", "192.128.0.0/11",
        "192.160.0.0/13", "192.169.0.0/16", "192.170.0.0/15", "192.172.0.0/14", "192.176.0.0/12", "192.192.0.0/10", "193.0.0.0/8",
        "194.0.0.0/7", "196.0.0.0/6", "200.0.0.0/5", "208.0.0.0/4", "224.0.0.0/3",
    )

    const val DNS_TEST = "dns-test"
    const val LAN_SOCKS = "lan-socks"
    const val LAN_HTTP = "lan-http"
    private const val WARP_EXIT = "warp-exit"
    private const val WARP_EXIT_ENDPOINT = "162.159.192.1:2408"

    /** Sites that block or captcha data-centre IPs but accept Cloudflare WARP's. */
    private val WARP_EXIT_SITES = listOf(
        "domain:google.com", "domain:gstatic.com", "domain:recaptcha.net",
        "domain:openai.com", "domain:chatgpt.com", "domain:oaistatic.com", "domain:oaiusercontent.com",
        "domain:claude.ai", "domain:anthropic.com", "domain:gemini.google.com", "domain:perplexity.ai",
        "domain:spotify.com", "domain:scdn.co", "domain:spotifycdn.com",
        "domain:netflix.com", "domain:nflxvideo.net", "domain:paypal.com", "domain:x.com", "domain:twitter.com",
    )

    /** example.com -> domain:example.com, *.ir / .ir -> regexp, prefixed forms pass through. */
    fun normalizeDomain(raw: String, geo: Boolean): String? {
        val d = raw.trim().lowercase().removePrefix("http://").removePrefix("https://").substringBefore('/')
        if (d.isEmpty()) return null
        return when {
            d.startsWith("geosite:") -> if (geo && d.removePrefix("geosite:") in XrayCore.geoSiteTags) d else null
            d.startsWith("domain:") || d.startsWith("full:") || d.startsWith("regexp:") || d.startsWith("keyword:") -> d
            d.startsWith("*.") -> "domain:" + d.removePrefix("*.")
            d.startsWith(".") -> "domain:" + d.removePrefix(".")
            else -> "domain:$d"
        }
    }

    fun normalizeIp(raw: String, geo: Boolean): String? {
        val ip = raw.trim()
        if (ip.isEmpty()) return null
        if (ip.startsWith("geoip:")) return if (geo && ip.lowercase().removePrefix("geoip:") in XrayCore.geoIpTags) ip.lowercase() else null
        return if (Regex("""^[0-9a-fA-F:.]+(/\d{1,3})?$""").matches(ip)) ip else null
    }

    // ---------------- outbound ----------------

    /** The proxy outbound plus, for WARP in WARP, its outer hop (tag "wow-<tag>", outside the "proxy-" selectors). */
    private fun kotlinx.serialization.json.JsonArrayBuilder.addProxy(
        sv: Server, tag: String, s: AppSettings, certPin: String?, forceFragment: Boolean = false,
    ) {
        add(proxyOutbound(sv, tag, s, certPin, forceFragment))
        val outer = sv.wgOuter?.takeIf { sv.protocol == Protocol.WIREGUARD } ?: return
        add(buildJsonObject {
            put("tag", "wow-$tag")
            put("protocol", "wireguard")
            put("settings", wgSettings(WireGuardCore.parse(outer) ?: error("invalid WireGuard config"), if (s.wgMtu > 0) s.wgMtu else null))
            if (s.wgNoise) putJsonObject("streamSettings") { putJsonObject("sockopt") { put("dialerProxy", "noise") } }
        })
    }

    private fun wgSettings(c: WireGuardCore.Conf, mtu: Int?): JsonObject = buildJsonObject {
        put("secretKey", c.privateKey)
        putJsonArray("address") { c.addresses.forEach { add(it) } }
        putJsonArray("peers") {
            c.peers.forEach { p ->
                addJsonObject {
                    put("publicKey", p.publicKey)
                    p.presharedKey?.let { put("preSharedKey", it) }
                    put("endpoint", WireGuardCore.resolveEndpoint(p.endpoint))
                    // keeps the NAT mapping of mobile carriers open
                    put("keepAlive", p.keepalive ?: 25)
                    putJsonArray("allowedIPs") { add("0.0.0.0/0"); add("::/0") }
                }
            }
        }
        // Oversized packets are silently dropped on many mobile networks: default 1280
        put("mtu", mtu ?: c.mtu ?: 1280)
        put("noKernelTun", true)
        if (c.reserved != null) putJsonArray("reserved") { c.reserved.forEach { add(it) } }
    }
    private fun proxyOutbound(server0: Server, tag: String, s: AppSettings, certPin: String?, forceFragment: Boolean = false): JsonObject = buildJsonObject {
        put("tag", tag)
        val method = cdnMethodFor(server0, s)
        // Clean IP: dial the scanned Cloudflare IP; SNI / Host still carry the original domain (see stream())
        val dial = when (method) {
            CdnMethod.ECH, CdnMethod.FF -> s.cleanIp.ifBlank { DEFAULT_CF_V4 }
            CdnMethod.IPV6, CdnMethod.IPV6_FF -> s.cleanIp6.ifBlank { DEFAULT_CF_V6 }
            CdnMethod.PLAIN -> s.cleanIp.takeIf { server0.useCleanIp && it.isNotBlank() && server0.protocol != Protocol.WIREGUARD }
        }
        val server = if (dial != null)
            server0.copy(address = dial, xray = server0.xray?.let { x ->
                x.copy(host = x.host.ifBlank { server0.address }, sni = x.sni.ifBlank { if (x.security.isNotBlank()) server0.address else "" })
            }) else server0
        val x = server.xray ?: XrayOutbound()
        when (server.protocol) {
            // Flat "settings" (address, port and the user's fields side by side): Xray 26.12.22 removed the nested
            // vnext[] / servers[] layout (the app ships 26.12.22; the desktop apps still 26.9.30, which takes it too). XrayConfigTest checks both.
            Protocol.VMESS -> {
                put("protocol", "vmess")
                putJsonObject("settings") {
                    put("address", server.address); put("port", server.port)
                    put("id", x.uuid); put("security", x.method.ifBlank { "auto" }); put("level", 8)
                }
            }
            Protocol.VLESS -> {
                put("protocol", "vless")
                putJsonObject("settings") {
                    put("address", server.address); put("port", server.port)
                    put("id", x.uuid); put("encryption", x.encryption.ifBlank { "none" }); put("level", 8)
                    if (x.flow.isNotBlank()) put("flow", x.flow)
                }
            }
            Protocol.TROJAN -> {
                put("protocol", "trojan")
                // No "flow": Xray dropped it for Trojan and refuses the config when it is there
                putJsonObject("settings") {
                    put("address", server.address); put("port", server.port); put("password", x.uuid); put("level", 8)
                }
            }
            Protocol.SHADOWSOCKS -> {
                put("protocol", "shadowsocks")
                putJsonObject("settings") {
                    put("address", server.address); put("port", server.port); put("method", x.method); put("password", x.uuid); put("level", 8)
                }
            }
            Protocol.SOCKS -> {
                put("protocol", "socks")
                putJsonObject("settings") {
                    put("address", server.address); put("port", server.port)
                    if (x.user.isNotBlank()) { put("user", x.user); put("pass", x.uuid) }
                }
            }
            Protocol.HYSTERIA2 -> {
                // Requires an Xray core with the hysteria outbound (Xray-core 25.x+ builds of libv2ray).
                put("protocol", "hysteria")
                putJsonObject("settings") { put("version", 2); put("address", server.address); put("port", server.port) }
            }
            Protocol.WIREGUARD -> {
                // Xray's userspace WireGuard (gVisor); no kernel TUN on Android
                val c = WireGuardCore.parse(server.wgConf.orEmpty()) ?: error("invalid WireGuard config")
                put("protocol", "wireguard")
                // Inside WARP in WARP the packets get another WireGuard header: leave room for it
                val inner = server.wgOuter != null
                put("settings", wgSettings(c, if (s.wgMtu > 0) s.wgMtu - (if (inner) 80 else 0) else if (inner) minOf(c.mtu ?: 1200, 1200) else null))
                when {
                    inner -> putJsonObject("streamSettings") { putJsonObject("sockopt") { put("dialerProxy", "wow-$tag") } }
                    s.wgNoise -> putJsonObject("streamSettings") { putJsonObject("sockopt") { put("dialerProxy", "noise") } }
                }
                return@buildJsonObject
            }
        }
        val stream = stream(server, x, certPin, method)
        // The CDN methods shape the ClientHello themselves (finalmask); the fragment chain would undo that
        val fragment = method == CdnMethod.PLAIN && usesFragment(server, s, forceFragment)
        put("streamSettings", if (!fragment) stream else JsonObject(stream + ("sockopt" to buildJsonObject { put("dialerProxy", "fragment") })))
        if (s.mux && x.flow.isBlank() && server.protocol != Protocol.HYSTERIA2) {
            putJsonObject("mux") { put("enabled", true); put("concurrency", 8) }
        }
    }

    private fun stream(server: Server, x0: XrayOutbound, certPin: String?, method: CdnMethod = CdnMethod.PLAIN): JsonObject = buildJsonObject {
        // CDN configs often set only one of host / sni; the CDN needs the domain in both the HTTP Host
        // header and the TLS SNI, otherwise the server's IP ends up there and the request is rejected.
        val x = x0.copy(host = x0.host.ifBlank { x0.sni.takeIf { !isIp(it) }.orEmpty() })
        if (server.protocol == Protocol.HYSTERIA2) {
            put("network", "hysteria")
            putJsonObject("hysteriaSettings") { put("version", 2); put("auth", x.uuid) }
            put("security", "tls")
            putJsonObject("tlsSettings") { tls(server, x, certPin, defaultAlpn = "h3") }
            return@buildJsonObject
        }
        val net = x.network.ifBlank { "tcp" }.let { if (it == "http") "h2" else it }
        put("network", net)
        when (net) {
            "ws" -> putJsonObject("wsSettings") { put("path", x.path.ifBlank { "/" }); if (x.host.isNotBlank()) put("host", x.host) }
            "grpc" -> putJsonObject("grpcSettings") { put("serviceName", x.serviceName.ifBlank { x.path }); put("multiMode", x.mode == "multi") }
            "httpupgrade" -> putJsonObject("httpupgradeSettings") { put("path", x.path.ifBlank { "/" }); if (x.host.isNotBlank()) put("host", x.host) }
            "xhttp", "splithttp" -> putJsonObject("xhttpSettings") {
                put("path", x.path.ifBlank { "/" }); if (x.host.isNotBlank()) put("host", x.host); put("mode", x.mode.ifBlank { "auto" })
            }
            "h2" -> putJsonObject("httpSettings") { put("path", x.path.ifBlank { "/" }); if (x.host.isNotBlank()) putJsonArray("host") { x.host.split(',').forEach { add(it.trim()) } } }
            "kcp" -> putJsonObject("kcpSettings") { putJsonObject("header") { put("type", x.headerType.ifBlank { "none" }) }; if (x.path.isNotBlank()) put("seed", x.path) }
            "tcp", "raw" -> if (x.headerType == "http") putJsonObject("tcpSettings") { putJsonObject("header") {
                put("type", "http")
                putJsonObject("request") {
                    putJsonArray("path") { add(x.path.ifBlank { "/" }) }
                    putJsonObject("headers") { putJsonArray("Host") { add(x.host.ifBlank { server.address }) } }
                }
            } }
        }
        when (x.security) {
            "tls" -> { put("security", "tls"); putJsonObject("tlsSettings") { tls(server, x, certPin, method = method) } }
            "reality" -> {
                put("security", "reality")
                putJsonObject("realitySettings") {
                    put("serverName", x.sni)
                    put("fingerprint", x.fingerprint.ifBlank { "chrome" })
                    put("publicKey", x.publicKey)
                    put("shortId", x.shortId)
                    put("spiderX", x.spiderX)
                }
            }
            else -> put("security", "none")
        }
        if (method == CdnMethod.FF || method == CdnMethod.IPV6_FF) putJsonObject("finalmask") {
            // "tlshello-0-len": an empty handshake record, then the whole ClientHello, sent in one write.
            // DPI that reads the SNI from the first record sees nothing; Cloudflare accepts it.
            putJsonArray("tcp") { addJsonObject {
                put("type", "fragment")
                putJsonObject("settings") {
                    put("packets", "tlshello")
                    putJsonArray("lengths") { add("0"); add("16384") }
                    put("delay", "0")
                }
            } }
        }
    }

    private fun isIp(s: String) = s.isNotEmpty() && (s.contains(':') || s.all { it.isDigit() || it == '.' })

    private fun kotlinx.serialization.json.JsonObjectBuilder.tls(
        server: Server, x: XrayOutbound, certPin: String?, defaultAlpn: String = "", method: CdnMethod = CdnMethod.PLAIN,
    ) {
        put("serverName", x.sni.ifBlank { x.host.split(',').first().trim().ifBlank { server.address } })
        // Xray 26 rejects the whole config if "allowInsecure" is present; pinning replaces it
        if (certPin != null) put("pinnedPeerCertSha256", certPin)
        when (method) {
            CdnMethod.PLAIN -> put("fingerprint", x.fingerprint.ifBlank { "chrome" })   // mimic a real browser (uTLS)
            CdnMethod.ECH -> { put("fingerprint", "chrome"); put("echConfigList", ECH_CONFIG) }
            CdnMethod.IPV6, CdnMethod.IPV6_FF -> put("fingerprint", "chrome")
            // Go's own TLS stack with a Python-like cipher list: a ClientHello the Irancell DPI lets through
            CdnMethod.FF -> { put("fingerprint", "unsafe"); put("cipherSuites", SEMI_PYTHON) }
        }
        val alpn = if (method == CdnMethod.PLAIN) x.alpn.ifBlank { defaultAlpn } else cdnAlpn(x.network)
        if (alpn.isNotBlank()) putJsonArray("alpn") { alpn.split(',').forEach { add(it.trim()) } }
    }

    /** Cloudflare only speaks these on each transport; a wrong ALPN breaks the connection after the handshake. */
    private fun cdnAlpn(network: String) = when (network) {
        "xhttp", "splithttp" -> "h2,http/1.1"
        "grpc", "h2", "http" -> "h2"
        else -> "http/1.1"   // ws, httpupgrade
    }

    /** Defaults when the user hasn't scanned for a clean IP. */
    const val DEFAULT_CF_V4 = "188.114.97.6"
    const val DEFAULT_CF_V6 = "2a06:98c1:3121::7"
    /** Cloudflare's shared ECH config, fetched as a DNS HTTPS record. */
    private const val ECH_CONFIG = "cloudflare-ech.com+udp://1.1.1.1"
    private const val SEMI_PYTHON = "TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384:TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384:" +
        "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256:TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256:" +
        "TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256:TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256"

    private val CDN_NETWORKS = setOf("ws", "httpupgrade", "xhttp", "splithttp", "grpc", "h2", "http")

    /** A TLS config behind Cloudflare (CDN or Worker) that the CDN methods can rewrite. */
    fun isCdn(server: Server): Boolean {
        val x = server.xray ?: return false
        return server.useCleanIp && x.security == "tls" && x.network in CDN_NETWORKS &&
            server.protocol != Protocol.WIREGUARD && server.protocol != Protocol.HYSTERIA2
    }

    fun cdnMethodFor(server: Server, s: AppSettings): CdnMethod =
        if (!isCdn(server)) CdnMethod.PLAIN else server.cdnOverride ?: s.cdnMethod
}
