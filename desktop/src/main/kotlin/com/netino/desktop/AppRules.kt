package com.netino.desktop

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Which programs use the VPN: all of them, all but the listed ones, or only the listed ones. */
enum class AppMode { OFF, BYPASS, ONLY }

/**
 * Per-program routing, as rules in Xray's config: Xray finds out which program opened each connection. Applies to
 * this computer's own inbounds ([local]) only: the probe must keep measuring the proxy, and other devices on the
 * network aren't programs here.
 */
object AppRules {

    /** [routing] (as the shared builder made it) with the rules for [apps] added. */
    fun apply(routing: JsonObject, mode: AppMode, apps: List<String>, local: List<String>): JsonObject {
        if (mode == AppMode.OFF || apps.isEmpty()) return routing
        val rules = routing["rules"]!!.jsonArray.map { it.jsonObject }
        val process = "process" to strings(apps)
        val inbound = "inboundTag" to strings(local)
        val direct = "outboundTag" to JsonPrimitive("direct")
        if (mode == AppMode.BYPASS) {
            // After the probe / LAN guard rules, before everything else
            val at = rules.indexOfFirst { local.first() in it.tags() }.let { if (it < 0) rules.size else it }
            val rule = JsonObject(mapOf(inbound, process, direct))
            return routing.with(rules.take(at) + rule + rules.drop(at))
        }
        // Only these programs. Xray can't say "every program but", so the listed ones get their own copy of the
        // rules (ads, Iranian sites, split sites, WARP, ...), then the proxy; whatever is left goes direct. The
        // originals stay after that for the other inbounds (devices the connection is shared with).
        val at = rules.indexOfLast { "inboundTag" in it } + 1
        val common = rules.drop(at)
        val proxy: Pair<String, JsonElement> =
            routing["balancers"]?.jsonArray?.firstOrNull()?.jsonObject?.get("tag")?.let { "balancerTag" to it } ?: ("outboundTag" to JsonPrimitive("proxy"))
        val network = "network" to JsonPrimitive("tcp,udp")
        val mine = common.map { JsonObject(it + inbound + process) } +
            JsonObject(mapOf(inbound, process, network, proxy)) +
            JsonObject(mapOf(inbound, network, direct))
        return routing.with(rules.take(at) + mine + common)
    }

    /** "Game" → "Game.exe" on Windows; only the name of a path. */
    fun name(typed: String, windows: Boolean = Platform.isWindows): String {
        val n = typed.trim().trim('"').substringAfterLast('\\').substringAfterLast('/').trim()
        return if (n.isEmpty() || !windows || '.' in n) n else "$n.exe"
    }

    private fun strings(l: List<String>) = JsonArray(l.map(::JsonPrimitive))
    private fun JsonObject.tags() = this["inboundTag"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
    private fun JsonObject.with(rules: List<JsonObject>) = JsonObject(this + ("rules" to JsonArray(rules)))
}
