package com.netino.desktop

import com.netino.desktop.ui.freeName
import com.netino.desktop.ui.packForQr
import com.netino.vpn.Samples
import com.netino.vpn.data.LinkParser
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Config files, the offline share page, the app lock's hash and the kill switch's recovery script. */
class DesktopFilesTest {
    private val dir: File = Files.createTempDirectory("netino-test").toFile()
    @AfterTest fun clean() { dir.deleteRecursively() }

    private fun file(name: String, text: String) = File(dir, name).apply { writeText(text) }

    @Test fun importsConfZipAndText() {
        val conf = file("de-frankfurt.conf", Samples.WG)
        val links = file("list.txt", Samples.links.values.take(2).joinToString("\n"))
        val bad = file("notes.txt", "hello")
        val zip = File(dir, "wg.zip").also { f ->
            ZipOutputStream(f.outputStream()).use { z ->
                z.putNextEntry(ZipEntry("folder/nl.conf")); z.write(Samples.WG.toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("readme.md")); z.write("x".toByteArray()); z.closeEntry()
            }
        }
        val p = ConfigFiles.parse(listOf(conf, links, bad, zip))
        assertEquals(4, p.servers.size)
        assertEquals(1, p.invalid)
        assertEquals(listOf("de-frankfurt", "nl"), p.servers.filter { it.wgConf != null }.map { it.name })
    }

    @Test fun savedWireGuardFileReadsBack() {
        val s = LinkParser.parseWireGuardConf(Samples.WG, "آلمان Frankfurt 1")!!
        val (name, text) = ConfigFiles.wireGuardFiles(s).single()
        assertTrue(Regex("[A-Za-z0-9_=+.-]{1,15}\\.conf").matches(name), name)
        assertEquals(s.address, ConfigFiles.parse(listOf(file(name, text))).servers.single().address)
        assertEquals(listOf("outer", "inner"), ConfigFiles.wireGuardFiles(s.copy(wgOuter = Samples.WG)).map { it.first.substringAfterLast('_').removeSuffix(".conf") })
    }

    @Test fun neverOverAFile() {
        assertEquals("a.conf", freeName(dir, "a.conf").name)
        file("a.conf", "")
        assertEquals("a-2.conf", freeName(dir, "a.conf").name)
    }

    @Test fun sharePage() {
        val program = File(dir, "Netino.zip").apply { writeBytes(ByteArray(300_000) { it.toByte() }) }
        val s = OfflineShare.LocalServer(InetAddress.getLoopbackAddress(), listOf(
            OfflineShare.Item(program.name, "", file = program), OfflineShare.Item("servers.txt", "", text = "vless://x\n")))
        s.start()
        try {
            fun get(url: String) = URI(url).toURL().openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection
            val page = get(s.url)
            assertEquals(200, page.responseCode)
            val html = page.inputStream.bufferedReader().readText()
            assertTrue("Netino.zip" in html && "servers.txt" in html)
            assertTrue(program.readBytes().contentEquals(get(s.url + "Netino.zip").inputStream.readBytes()))
            assertEquals("vless://x\n", get(s.url + "servers.txt").inputStream.bufferedReader().readText())
            // Without the random path, and outside the listed files, there is nothing
            val root = s.url.substringBefore("://") + "://" + URI(s.url).authority + "/"
            assertEquals(404, get(root).responseCode)
            assertEquals(404, get(s.url + "../store.key").responseCode)
        } finally { s.close() }
    }

    @Test fun portableCopy() {
        val root = File(dir, "app").apply { File(this, "app").mkdirs(); File(this, "Netino.exe").writeText("x"); File(this, "app/a.jar").writeText("y") }
        val out = File(dir, "out.zip")
        OfflineShare.zip(root, out)
        ZipFile(out).use { z -> assertEquals(setOf("Netino/Netino.exe", "Netino/app/a.jar", "Netino/app/portable"), z.entries().toList().map { it.name }.toSet()) }
    }

    @Test fun packFitsAQr() {
        val links = List(50) { "vless://" + "a".repeat(100) + it }
        val p = packForQr(links)
        assertTrue(p.length in 1000..1200)
        assertEquals(links.first(), p.lines().first())
        assertEquals("", packForQr(listOf("x".repeat(2000))))
    }

    @Test fun lockHash() {
        val h = AppLock.hash("رمز1234")
        assertTrue(AppLock.check("رمز1234", h))
        assertFalse(AppLock.check("رمز1235", h))
        assertFalse(AppLock.check("", ""))
        assertNotEquals(h, AppLock.hash("رمز1234"), "salted")
    }

    @Test fun olderVersionsFirewallIsPutBack() {
        val saved = "Domain=NotConfigured=True\nPrivate=Allow=True\nPublic=Block=True\nEvil'; calc=Allow=True\nPublic=Foo=True"
        val c = KillSwitch.Legacy.restoreCommands(saved)
        assertTrue("Set-NetFirewallProfile -Name 'Private' -DefaultOutboundAction Allow" in c)
        assertTrue("Set-NetFirewallProfile -Name 'Public' -DefaultOutboundAction Block" in c, "the user's own policy")
        assertFalse(c.any { "calc" in it || "Foo" in it })
        assertTrue(KillSwitch.Legacy.restoreCommands("").first().contains("-All -DefaultOutboundAction NotConfigured"), "nothing saved: Windows' default")
    }

    @Test fun killSwitchFilters() {
        assertEquals(0xAC130001.toInt(), Wfp.v4(KillSwitch.TUN_V4))
        val m = com.sun.jna.Memory(16)
        with(Wfp) { m.putGuid(0, java.util.UUID.fromString("c38d57d1-05a7-4c33-904f-7fbceee60e82")) }
        assertEquals("d1578dc3a705334c904f7fbceee60e82", m.getByteArray(0, 16).joinToString("") { "%02x".format(it) }, "GUID as Windows lays it out")
        val rules = Wfp.rules(listOf("C:\\Netino\\Netino.exe", "C:\\Netino\\xray.exe"), KillSwitch.TUN_V4, KillSwitch.TUN_V6, "C:\\Windows\\System32\\svchost.exe")
        for (f in Wfp.Family.entries) {
            val fam = rules.filter { it.family == f }
            val blocks = fam.filter { !it.permit }
            assertEquals(1, blocks.size, "one block per family")
            assertTrue(blocks.single().conds.isEmpty() && blocks.single().weight == 0, "it blocks everything, below every permit")
            assertTrue(fam.filter { it.permit }.all { it.weight > 0 && it.conds.isNotEmpty() }, "no permit without a condition")
            assertTrue(fam.any { r -> r.conds.any { it == Wfp.Cond.App("C:\\Netino\\xray.exe") } }, "Xray gets out")
        }
        // Windows' DNS client only to port 53, never svchost as a whole
        val dns = rules.filter { r -> r.conds.any { it is Wfp.Cond.App && it.path.endsWith("svchost.exe") } }
        assertTrue(dns.isNotEmpty() && dns.all { r -> r.conds.contains(Wfp.Cond.RemotePort(53)) })
    }
}
