package com.netino.vpn.core

import com.netino.vpn.data.AppSettings
import com.netino.vpn.data.CapPeriod
import com.netino.vpn.data.DailyUsage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DataCapTest {
    private val mb = 1024L * 1024
    private val s = AppSettings(capPeriod = CapPeriod.MONTH, capMb = 1000, capDisconnect = true)
    private fun day(d: String, m: Long) = DailyUsage(d, m * mb, 0)

    @Test fun countsOnlyThisPeriod() {
        val usage = listOf(day("2026-11-30", 900), day("2026-12-01", 300), day("2026-12-23", 200))
        assertEquals(500 * mb, DataCap.status(s, usage, "2026-12-23")!!.used)
        assertEquals(200 * mb, DataCap.status(s.copy(capPeriod = CapPeriod.DAY), usage, "2026-12-23")!!.used)
        assertNull(DataCap.status(s.copy(capPeriod = CapPeriod.OFF), usage, "2026-12-23"))
    }

    @Test fun eachWarningOncePerPeriod() {
        val at80 = listOf(day("2026-12-23", 810))
        val (level, told) = DataCap.due(s, at80, "2026-12-23")!!
        assertEquals(80, level)
        val after = s.copy(capNotified = told)
        assertNull(DataCap.due(after, at80, "2026-12-23"), "already told")
        val full = DataCap.due(after, listOf(day("2026-12-23", 1000)), "2026-12-23")!!
        assertEquals(100, full.first)
        val done = s.copy(capNotified = full.second)
        assertNull(DataCap.due(done, listOf(day("2026-12-23", 1500)), "2026-12-24"), "connecting again isn't cut off again")
        assertEquals(80, DataCap.due(done, listOf(day("2027-01-02", 850)), "2027-01-02")!!.first, "a new month starts over")
    }

    @Test fun readsTheCapAsTyped() {
        assertEquals(1536, DataCap.parseGb("1.5"))
        assertEquals(1536, DataCap.parseGb("۱٫۵"))
        assertEquals(10_240, DataCap.parseGb(" 10 "))
        listOf("", "0", "-1", "abc", "NaN").forEach { assertNull(DataCap.parseGb(it), it) }
        assertEquals("1.5", DataCap.gbText(1536))
        assertEquals("10", DataCap.gbText(10_240))
    }

    @Test fun automaticConnectsStopAtACapThatDisconnects() {
        val over = listOf(day("2026-12-23", 1200))
        assertTrue(DataCap.blocksAuto(s, over, "2026-12-23"))
        assertFalse(DataCap.blocksAuto(s.copy(capDisconnect = false), over, "2026-12-23"))
        assertFalse(DataCap.blocksAuto(s, over, "2027-01-01"))
    }
}

class ReleasesTest {
    private fun rel(tag: String, file: String, pre: Boolean = false, draft: Boolean = false) =
        """{"tag_name":"$tag","draft":$draft,"prerelease":$pre,"body":null,"html_url":"p","assets":[{"name":"$file","browser_download_url":"u/$file"}]}"""
    private val list = "[" + listOf(
        rel("windows-v9.0.0", "Netino-9.0.0-windows-x64.msi"),
        rel("v2.13.0", "Netino-2.13.0-universal.apk", pre = true),
        rel("v2.9.3", "Netino-2.9.3-universal.apk"),
        rel("v2.12.0", "Netino-2.12.0-universal.apk"),
        rel("v3.0.0", "Netino-3.0.0-universal.apk", draft = true),
    ).joinToString(",") + "]"
    private fun android(tag: String, files: Set<String>) = tag.takeIf { it.startsWith("v") && files.any { f -> f.endsWith(".apk") } }?.removePrefix("v")

    @Test fun betaOnlyForThoseWhoAsked() {
        assertEquals("2.12.0", Releases.newest(list, "2.11.0", beta = false, ::android)?.version)
        val b = Releases.newest(list, "2.11.0", beta = true, ::android)!!
        assertEquals("2.13.0", b.version)
        assertTrue(b.beta)
    }

    @Test fun nothingOlderOrFromAnotherApp() {
        assertNull(Releases.newest(list, "2.12.0", beta = false, ::android))
        assertNull(Releases.newest(list, "2.13.0", beta = true, ::android))
        assertTrue(Releases.isNewer("2.10.0", "2.9.3"))
    }
}

class ExitProbeTest {
    @Test fun readsBothServices() {
        val a = ExitProbe.parseWho("""{"ip":"1.2.3.4","success":true,"country":"Germany","country_code":"DE","city":"","connection":{"isp":"Hetzner"}}""")!!
        assertEquals("Hetzner", a.isp)
        assertNull(a.city)
        assertEquals("🇩🇪", a.flag)
        assertNull(ExitProbe.parseWho("""{"success":false,"message":"rate limit"}"""))
        val b = ExitProbe.parseTrace("fl=1\nip=5.6.7.8\nloc=NL\n")!!
        assertEquals("5.6.7.8" to "NL", b.ip to b.countryCode)
        assertNull(ExitProbe.parseTrace("<html>"))
    }
}
