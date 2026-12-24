package com.netino.vpn

import java.util.Base64

/** Share links of every kind the apps take, with made-up credentials. */
object Samples {
    const val UUID = "b831381d-6324-4d53-ad4f-8cda48b30811"
    const val KEY = "yKxM3e2W3m2q0o3bV5mCw3b0m0c2b1V9sQyJ1c1v5kI="
    const val PBK = "yKxM3e2W3m2q0o3bV5mCw3b0m0c2b1V9sQyJ1c1v5kI"

    fun b64(s: String): String = Base64.getEncoder().encodeToString(s.toByteArray())

    fun vmess(vararg extra: Pair<String, String>): String {
        val f = linkedMapOf("v" to "2", "ps" to "VM آلمان", "add" to "vm.example.com", "port" to "443", "id" to UUID, "aid" to "0",
            "scy" to "auto", "net" to "ws", "type" to "none", "host" to "cdn.example.com", "path" to "/ws?ed=2048", "tls" to "tls",
            "sni" to "sni.example.com", "alpn" to "http/1.1", "fp" to "firefox") + extra
        return "vmess://" + b64(f.entries.joinToString(",", "{", "}") { "\"${it.key}\":\"${it.value}\"" })
    }

    const val WG = """[Interface]
PrivateKey = $KEY
Address = 172.16.0.2/32, 2606:4700:110:8a36::2/128
DNS = 1.1.1.1
MTU = 1280
Reserved = 1, 2, 3

[Peer]
PublicKey = $KEY
AllowedIPs = 0.0.0.0/0, ::/0
Endpoint = 162.159.192.1:2408
PersistentKeepalive = 25"""

    /** name → link; each must become a config Xray accepts. */
    val links: Map<String, String> = linkedMapOf(
        "vmess ws tls" to vmess(),
        "vmess tcp" to vmess("net" to "tcp", "tls" to "", "aid" to "64"),
        "vmess http header" to vmess("net" to "tcp", "type" to "http", "tls" to "none"),
        "vmess grpc" to vmess("net" to "grpc", "path" to "svc"),
        "vless reality vision" to "vless://$UUID@1.2.3.4:443?type=tcp&security=reality&flow=xtls-rprx-vision&sni=www.example.com&fp=chrome&pbk=$PBK&sid=ab12&spx=%2F#R",
        "vless reality grpc" to "vless://$UUID@1.2.3.4:443?type=grpc&serviceName=svc&mode=multi&security=reality&sni=www.example.com&pbk=$PBK#RG",
        "vless ws tls" to "vless://$UUID@vl.example.com:443?type=ws&security=tls&sni=a.example.com&host=a.example.com&path=%2Fws%3Fed%3D2048&alpn=h2%2Chttp%2F1.1#W",
        "vless xhttp" to "vless://$UUID@vl.example.com:443?type=xhttp&security=tls&host=a.example.com&path=%2Fx&mode=packet-up#X",
        "vless httpupgrade" to "vless://$UUID@vl.example.com:443?type=httpupgrade&security=tls&path=%2Fu#U",
        "vless ipv6" to "vless://$UUID@[2606:4700::1]:8443?security=tls&sni=a.example.com#six",
        "vless kcp" to "vless://$UUID@10.0.0.5:4000?type=kcp&security=none#K",
        "trojan" to "trojan://p%40ss%2Bw%23rd@tr.example.com:443?sni=tr.example.com#T",
        "trojan with old flow" to "trojan://pw@tr.example.com:443?security=tls&flow=xtls-rprx-direct#TF",
        "trojan ws" to "trojan://pw@tr.example.com:443?type=ws&host=h.example.com&path=%2Ft&security=tls#TW",
        "ss sip002" to "ss://${b64("aes-256-gcm:pass:word")}@5.6.7.8:8388#SS%201",
        "ss 2022" to "ss://2022-blake3-aes-128-gcm:${b64("0123456789abcdef").replace("=", "%3D")}@5.6.7.8:8388#SS22",
        "socks" to "socks://${b64("me:secret")}@5.6.7.8:1080#S",
        "socks open" to "socks://5.6.7.8:1080#S0",
        "hysteria2" to "hysteria2://pw@hy.example.com:8443?sni=hy.example.com#H",
        "wireguard" to "wireguard://${KEY.replace("=", "%3D")}@162.159.192.1:2408?publickey=${KEY.replace("=", "%3D")}&address=172.16.0.2%2F32&mtu=1280&reserved=1,2,3#WG",
    )
}
