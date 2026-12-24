package com.netino.vpn.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DnsLeakTest {
    private val answer = """[
        {"ip":"203.0.113.7","country":"NL","country_name":"Netherlands","asn":"AS64500 Example Hosting","type":"ip"},
        {"ip":"172.68.1.1","country":"DE","country_name":"Germany","asn":"AS13335 Cloudflare","type":"dns"},
        {"ip":"172.68.1.1","country":"DE","country_name":"Germany","asn":"AS13335 Cloudflare","type":"dns"},
        {"ip":"5.200.200.200","country":"IR","country_name":"Iran","asn":"AS12880 ITC","type":"dns"},
        {"ip":"DNS may be leaking.","country":"","country_name":"","asn":"","type":"conclusion"}
    ]"""

    @Test fun readsTheServersThatAsked() {
        val r = DnsLeak.parse(answer)!!
        assertEquals("203.0.113.7", r.exit?.ip)
        assertEquals(listOf("172.68.1.1", "5.200.200.200"), r.dns.map { it.ip })
        assertEquals(listOf("5.200.200.200"), r.leaks().map { it.ip })
    }

    @Test fun noLeakWhenOnlyTheEncryptedDnsAsks() {
        val r = DnsLeak.parse("""[{"ip":"1.2.3.4","country":"DE","country_name":"Germany","asn":"AS13335","type":"dns"}]""")!!
        assertTrue(r.leaks().isEmpty())
    }

    @Test fun somethingElseIsNoAnswer() {
        assertNull(DnsLeak.parse("<html>blocked</html>"))
        assertNull(DnsLeak.validId("<html>"))
        assertNull(DnsLeak.validId("abc/../x"))
        assertEquals("a1B2c3D4", DnsLeak.validId(" a1B2c3D4\n"))
    }

    @Test fun queryIsAPlainAQuestion() {
        val q = DnsLeak.query("1.abc.bash.ws", id = 0x1234)
        val expected = byteArrayOf(0x12, 0x34, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0,
            1, '1'.code.toByte(), 3, 'a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte(),
            4, 'b'.code.toByte(), 'a'.code.toByte(), 's'.code.toByte(), 'h'.code.toByte(), 2, 'w'.code.toByte(), 's'.code.toByte(),
            0, 0, 1, 0, 1)
        assertContentEquals(expected, q)
    }
}
