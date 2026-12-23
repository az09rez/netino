package com.netino.vpn.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** The address the internet sees, with its country and ISP, measured from outside through the connection. */
data class ExitInfo(val ip: String, val country: String?, val countryCode: String?, val city: String?, val isp: String?, val at: Long) {
    /** "DE" → 🇩🇪 (a globe if the country isn't known). */
    val flag: String get() {
        val c = countryCode?.uppercase()?.takeIf { it.length == 2 && it.all { ch -> ch in 'A'..'Z' } } ?: return "🌐"
        return c.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
    }
}

/**
 * Asks an echo service which address it sees: proof that traffic really leaves elsewhere. ipwho.is gives country
 * and ISP; Cloudflare's trace (address and country only) if it doesn't answer. Nothing about the user is sent.
 */
object ExitProbe {

    /** Blocking. [http] must already go through the tunnel. */
    fun measure(http: OkHttpClient): ExitInfo? {
        val c = http.newBuilder().callTimeout(12, TimeUnit.SECONDS).build()
        fun get(url: String): String? = runCatching {
            c.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()).execute()
                .use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull()
        return get("https://ipwho.is/")?.let(::parseWho) ?: get("https://1.1.1.1/cdn-cgi/trace")?.let(::parseTrace)
    }

    fun parseWho(body: String): ExitInfo? = runCatching {
        val o = Json.parseToJsonElement(body).jsonObject
        fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        if (o.text("success") == "false") null
        else ExitInfo(o.text("ip")!!, o.text("country"), o.text("country_code"), o.text("city"),
            (o["connection"] as? JsonObject)?.text("isp"), System.currentTimeMillis())
    }.getOrNull()

    fun parseTrace(body: String): ExitInfo? {
        val kv = body.lines().mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
        return kv["ip"]?.let { ExitInfo(it, null, kv["loc"], null, null, System.currentTimeMillis()) }
    }
}
