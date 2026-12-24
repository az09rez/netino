package com.netino.vpn.data

import com.netino.vpn.Samples
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a pasted link or a subscription turns into. */
class LinkParserTest {
    private fun parse(name: String) = assertNotNull(LinkParser.parse(Samples.links.getValue(name)), name)

    @Test fun everySampleIsRead() = Samples.links.forEach { (name, link) -> assertNotNull(LinkParser.parse(link), name) }

    @Test fun vmess() {
        val s = parse("vmess ws tls"); val x = s.xray!!
        assertEquals(Protocol.VMESS, s.protocol)
        assertEquals("VM آلمان", s.name)
        assertEquals("vm.example.com" to 443, s.address to s.port)
        assertEquals(Samples.UUID, x.uuid)
        assertEquals(listOf("ws", "cdn.example.com", "/ws?ed=2048", "tls", "sni.example.com", "firefox"),
            listOf(x.network, x.host, x.path, x.security, x.sni, x.fingerprint))
        assertEquals("", parse("vmess http header").xray!!.security, "\"none\" means no TLS")
        assertEquals("svc", parse("vmess grpc").xray!!.serviceName)
    }

    @Test fun vless() {
        val x = parse("vless reality vision").xray!!
        assertEquals(listOf("reality", "xtls-rprx-vision", Samples.PBK, "ab12", "/", "www.example.com"),
            listOf(x.security, x.flow, x.publicKey, x.shortId, x.spiderX, x.sni))
        assertEquals("multi", parse("vless reality grpc").xray!!.mode)
        assertEquals("h2,http/1.1", parse("vless ws tls").xray!!.alpn)
        assertEquals("2606:4700::1" to 8443, parse("vless ipv6").let { it.address to it.port })
    }

    @Test fun trojanPasswordsKeepTheirCharacters() {
        val s = parse("trojan")
        assertEquals("p@ss+w#rd", s.xray!!.uuid)
        assertEquals("tls", s.xray.security, "Trojan is TLS unless it says otherwise")
    }

    @Test fun shadowsocks() {
        val s = parse("ss sip002")
        assertEquals(listOf("aes-256-gcm", "pass:word", "SS 1"), listOf(s.xray!!.method, s.xray.uuid, s.name))
        val legacy = LinkParser.parse("ss://" + Samples.b64("aes-128-gcm:pw@9.9.9.9:8388") + "#old")!!
        assertEquals("9.9.9.9" to "pw", legacy.address to legacy.xray!!.uuid)
        // SIP002 allows a slash after the port, and the padding of the base64 part is often percent-encoded
        val slash = LinkParser.parse("ss://" + Samples.b64("aes-128-gcm:pw").replace("=", "%3D") + "@9.9.9.9:8388/#s")
        assertEquals("aes-128-gcm" to "pw", slash?.xray?.let { it.method to it.uuid })
        assertNull(LinkParser.parse("ss://" + Samples.b64("aes-128-gcm:pw") + "@9.9.9.9:8388/?plugin=obfs-local%3Bobfs%3Dhttp#p"), "plugins can't work")
    }

    @Test fun wireGuard() {
        val s = parse("wireguard")
        assertEquals(Protocol.WIREGUARD, s.protocol)
        assertTrue(s.wgConf!!.contains("Reserved = 1,2,3"))
        assertNull(LinkParser.parseWireGuardConf(Samples.WG.replace("MTU = 1280", "Jc = 4")), "AmneziaWG obfuscation isn't plain WireGuard")
        assertNull(LinkParser.parseWireGuardConf(Samples.WG.replace(Samples.KEY, "short")))
    }

    @Test fun subscriptions() {
        val good = listOf(Samples.links.getValue("vmess tcp"), Samples.links.getValue("trojan"), Samples.links.getValue("socks"))
        val body = (listOf("# comment", "", "ssr://unsupported", "vless://broken", "https://example.com") + good).joinToString("\r\n")
        assertEquals(3, LinkParser.parseMany(body).size)
        val wrapped = LinkParser.parseMany(Samples.b64(body).chunked(76).joinToString("\n"), "sub1")
        assertEquals(3, wrapped.size)
        assertTrue(wrapped.all { it.subscriptionId == "sub1" })
        assertEquals(1, LinkParser.parseMany("\uFEFF" + Samples.WG).size)
        listOf("", "   ", "hello", "vmess://", "vmess://e30=", "vless://@:0", "ss://", "{", "[]").forEach {
            assertEquals(0, LinkParser.parseMany(it).size, it)
        }
    }

    /** Copy / QR of a server gives back the same server. */
    @Test fun linksSurviveARoundTrip() = Samples.links.forEach { (name, link) ->
        val s = LinkParser.parse(link)!!
        if (s.protocol != Protocol.WIREGUARD) {
            val again = assertNotNull(LinkParser.parse(LinkBuilder.build(s)), name)
            fun key(v: Server) = listOf(v.protocol, v.address, v.port, v.name, v.xray!!.copy(
                headerType = v.xray.headerType.takeIf { it != "none" }.orEmpty(),
                // VMess links carry one field for both
                path = if (v.xray.network == "grpc") "" else v.xray.path,
                serviceName = if (v.xray.network == "grpc") v.xray.serviceName else ""))
            assertEquals(key(s), key(again), name)
        }
    }
}

class JsonConfigParserTest {
    private val old = """{"remarks":"نام","outbounds":[{"tag":"proxy","protocol":"vless","settings":{"vnext":[{"address":"a.example.com","port":443,
        "users":[{"id":"${Samples.UUID}","encryption":"none","flow":"xtls-rprx-vision"}]}]},"streamSettings":{"network":"tcp","security":"tls",
        "tlsSettings":{"serverName":"s.example.com","alpn":["h2"]}}},{"protocol":"freedom"}]}"""

    /** The nested layout and the flat one that replaced it give the same server. */
    @Test fun bothXrayLayouts() {
        val a = JsonConfigParser.parse(old).single()
        assertEquals("نام", a.name)
        assertEquals("s.example.com" to "xtls-rprx-vision", a.xray!!.sni to a.xray.flow)
        val flat = """{"tag":"proxy","protocol":"vless","settings":{"address":"a.example.com","port":443,"id":"${Samples.UUID}","encryption":"none",
            "flow":"xtls-rprx-vision"},"streamSettings":{"network":"tcp","security":"tls","tlsSettings":{"serverName":"s.example.com","alpn":["h2"]}}}"""
        assertEquals(a.xray, JsonConfigParser.parse(flat).single().xray)
        val trojan = JsonConfigParser.parse("""{"protocol":"trojan","settings":{"address":"t.example.com","port":443,"password":"pw"}}""").single()
        assertEquals("pw", trojan.xray!!.uuid)
        val ss = JsonConfigParser.parse("""{"protocol":"shadowsocks","settings":{"address":"1.1.1.1","port":1,"method":"aes-128-gcm","password":"pw"}}""").single()
        assertEquals("aes-128-gcm" to "pw", ss.xray!!.method to ss.xray.uuid)
        val socks = JsonConfigParser.parse("""{"protocol":"socks","settings":{"address":"1.1.1.1","port":1,"user":"u","pass":"pw"}}""").single()
        assertEquals("u" to "pw", socks.xray!!.user to socks.xray.uuid)
    }

    @Test fun singBox() {
        val s = JsonConfigParser.parse("""{"outbounds":[{"type":"direct"},{"type":"vless","tag":"sb","server":"b.example.com","server_port":443,
            "uuid":"${Samples.UUID}","tls":{"enabled":true,"server_name":"s.example.com","reality":{"enabled":true,"public_key":"${Samples.PBK}","short_id":"ab"}},
            "transport":{"type":"ws","path":"/p","headers":{"Host":"h.example.com"}}}]}""").single()
        assertEquals(listOf("sb", "reality", "ws", "h.example.com"), listOf(s.name, s.xray!!.security, s.xray.network, s.xray.host))
    }
}

class ClashParserTest {
    @Test fun proxies() {
        val l = LinkParser.parseMany("""
port: 7890
proxies:
  - name: "یک: ws"   # comment
    type: vmess
    server: v.example.com
    port: 443
    uuid: ${Samples.UUID}
    alterId: 0
    cipher: auto
    tls: true
    network: ws
    ws-opts:
      path: /ws
      headers:
        Host: h.example.com
  - {name: two, type: ss, server: 1.2.3.4, port: 8388, cipher: aes-256-gcm, password: "a:b#c"}
  - {name: plugin, type: ss, server: 1.2.3.4, port: 8388, cipher: aes-256-gcm, password: x, plugin: obfs}
  - {name: three, type: vless, server: r.example.com, port: 443, uuid: ${Samples.UUID}, tls: true, servername: s.example.com, flow: xtls-rprx-vision, reality-opts: {public-key: ${Samples.PBK}, short-id: ab}}
  - {name: tuic, type: tuic, server: 1.2.3.4, port: 1}
proxy-groups:
  - name: auto
    type: url-test
""".trim())
        assertEquals(listOf("یک: ws", "two", "three"), l.map { it.name })
        assertEquals("h.example.com" to "/ws", l[0].xray!!.host to l[0].xray!!.path)
        assertEquals("a:b#c", l[1].xray!!.uuid)
        assertEquals("reality" to "ab", l[2].xray!!.security to l[2].xray!!.shortId)
    }
}
