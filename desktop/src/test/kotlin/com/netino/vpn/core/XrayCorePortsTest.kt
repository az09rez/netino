package com.netino.vpn.core

import com.netino.vpn.Samples
import com.netino.vpn.data.AppSettings
import com.netino.vpn.data.LinkParser
import kotlin.test.Test
import kotlin.test.assertEquals

class XrayCorePortsTest {
    /** The core is ready once its TCP inbounds answer: the DNS leak test's UDP-only port never would, and mustn't hold up a connection. */
    @Test fun waitsOnlyForTcpInbounds() {
        val s = LinkParser.parse(Samples.links.values.first())!!
        val config = XrayConfigBuilder.buildTunnel(listOf(s), AppSettings(), XrayConfigBuilder.Inbound.Socks(20001, "u", "p"),
            probe = XrayConfigBuilder.Inbound.Socks(20002, "u", "p"), dnsTestPort = 20003)
        assertEquals(listOf(20001, 20002), XrayCore.inboundPorts(config).sorted())
    }
}
