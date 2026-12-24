package com.netino.desktop

import com.netino.vpn.Samples
import com.netino.vpn.core.XrayConfigBuilder
import com.netino.vpn.core.XrayConfigBuilder.Inbound
import com.netino.vpn.data.AppSettings
import com.netino.vpn.data.LinkParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AppRulesTest {
    private val pool = Samples.links.values.mapNotNull { LinkParser.parse(it) }.take(3)
    private val local = listOf(XrayConfigBuilder.IN_TAG)

    private fun config(auto: Boolean): JsonObject = Json.parseToJsonElement(XrayConfigBuilder.buildTunnel(
        if (auto) pool else pool.take(1), AppSettings(), Inbound.Socks(20001, "u", "p"), probe = Inbound.Socks(20002, "u", "p"))).jsonObject

    private fun JsonObject.rules() = this["rules"]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.list(k: String) = this[k]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
    private fun JsonObject.out() = (this["outboundTag"] ?: this["balancerTag"])?.jsonPrimitive?.content

    @Test fun offOrEmptyChangesNothing() {
        val r = config(false)["routing"]!!.jsonObject
        assertEquals(r, AppRules.apply(r, AppMode.OFF, listOf("a.exe"), local))
        assertEquals(r, AppRules.apply(r, AppMode.ONLY, emptyList(), local), "an empty list must not send everything outside the VPN")
    }

    @Test fun bypassSendsTheListedOnesDirect() {
        val r = config(false)["routing"]!!.jsonObject
        val rules = AppRules.apply(r, AppMode.BYPASS, listOf("bank.exe"), local).rules()
        val mine = rules.single { "process" in it }
        assertEquals("direct", mine.out())
        assertEquals(listOf("bank.exe"), mine.list("process"))
        assertEquals(local, mine.list("inboundTag"))
        assertEquals(r.rules(), rules - mine)
    }

    @Test fun onlySendsTheRestDirect() = listOf(false, true).forEach { auto ->
        val r = config(auto)["routing"]!!.jsonObject
        val rules = AppRules.apply(r, AppMode.ONLY, listOf("game.exe"), local).rules()
        val catchAll = rules.last { "process" in it }
        assertTrue(catchAll.out() != "direct", "the listed program ends at the proxy (auto=$auto)")
        val rest = rules[rules.indexOfLast { "process" in it } + 1]
        assertEquals("direct", rest.out())
        assertEquals(local, rest.list("inboundTag"))
        assertTrue(rules.filter { "process" in it }.all { it.list("inboundTag") == local }, "the probe and shared devices keep their own rules")
    }

    /** The real Xray takes them. */
    @Test fun xrayAccepts() {
        val xray = File(System.getProperty("netino.xray") ?: "xray")
        assertTrue(xray.isFile, "no Xray at $xray")
        for (auto in listOf(false, true)) for (mode in listOf(AppMode.BYPASS, AppMode.ONLY)) {
            val c = config(auto)
            val f = File.createTempFile("netino", ".json")
            try {
                f.writeText(JsonObject(c + ("routing" to AppRules.apply(c["routing"]!!.jsonObject, mode, listOf("chrome.exe", "Telegram.exe"), local))).toString())
                val log = File(f.path + ".log")
                val p = ProcessBuilder(xray.path, "run", "-test", "-c", f.path).redirectErrorStream(true).redirectOutput(log).start()
                assertTrue(p.waitFor(60, TimeUnit.SECONDS), "xray -test hangs")
                val text = log.readText(); log.delete()
                assertEquals(0, p.exitValue(), "$mode auto=$auto: $text")
            } finally { f.delete() }
        }
    }

    @Test fun names() {
        assertEquals("Game.exe", AppRules.name(" Game ", windows = true))
        assertEquals("chrome.exe", AppRules.name("\"C:\\Program Files\\Google\\chrome.exe\"", windows = true))
        assertEquals("firefox", AppRules.name("/usr/bin/firefox", windows = false))
        assertEquals("", AppRules.name("  ", windows = true))
    }
}
