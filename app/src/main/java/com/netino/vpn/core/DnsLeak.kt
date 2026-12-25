package com.netino.vpn.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.security.SecureRandom

/**
 * DNS leak test with bash.ws (the service the common `dnsleaktest.sh` uses): a fresh id, a few look-ups of
 * `<n>.<id>.bash.ws` the way an app in the tunnel would make them, then bash.ws lists the DNS servers that asked it
 * for those names. Netino answers apps' DNS with DNS-over-HTTPS through the proxy, so only the encrypted DNS
 * provider (Cloudflare, Quad9, ...) should appear; a server in the user's own country means a leak.
 *
 * Only the parts without Android are here (the query packet, the answer); the app runs it (DnsLeakCheck).
 */
object DnsLeak {
    const val ID_URL = "https://bash.ws/id"
    fun resultUrl(id: String) = "https://bash.ws/dnsleak/test/$id?json"
    fun names(id: String, count: Int = 6) = (1..count).map { "$it.$id.bash.ws" }

    /** One DNS server that asked bash.ws, or the address the site saw the test from (kind IP). */
    data class Resolver(val ip: String, val country: String?, val countryCode: String?, val asn: String?)

    data class Result(val exit: Resolver?, val dns: List<Resolver>) {
        /** DNS servers in [homeCountry] (the network's own country, usually IR): their operator sees every site asked for. */
        fun leaks(homeCountry: String = "IR"): List<Resolver> = dns.filter { it.countryCode.equals(homeCountry, ignoreCase = true) }
    }

    /** An id is a short token of letters and digits; anything else isn't used in a name or an address. */
    fun validId(text: String?): String? = text?.trim()?.takeIf { Regex("^[A-Za-z0-9]{4,64}$").matches(it) }

    /** bash.ws' JSON list: `{"ip", "country", "country_name", "asn", "type": "ip" | "dns" | "conclusion"}`. */
    fun parse(body: String): Result? = runCatching {
        val items = Json.parseToJsonElement(body).jsonArray.mapNotNull { it as? JsonObject }
        fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        fun JsonObject.resolver() = text("ip")?.let { Resolver(it, text("country_name"), text("country"), text("asn")) }
        val exit = items.firstOrNull { it.text("type") == "ip" }?.resolver()
        val dns = items.filter { it.text("type") == "dns" }.mapNotNull { it.resolver() }.distinctBy { it.ip }
        Result(exit, dns)
    }.getOrNull()

    /** A plain A query for [name], as an app sends it. */
    fun query(name: String, id: Int = SecureRandom().nextInt(0x10000)): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id shr 8); out.write(id and 0xff)
        out.write(0x01); out.write(0x00)                 // recursion desired
        out.write(0); out.write(1)                       // one question
        repeat(6) { out.write(0) }                       // no answers, authority or additional records
        name.trimEnd('.').split('.').forEach { label ->
            val b = label.toByteArray(Charsets.US_ASCII)
            require(b.size in 1..63)
            out.write(b.size); out.write(b)
        }
        out.write(0)
        out.write(0); out.write(1)                       // type A
        out.write(0); out.write(1)                       // class IN
        return out.toByteArray()
    }
}
