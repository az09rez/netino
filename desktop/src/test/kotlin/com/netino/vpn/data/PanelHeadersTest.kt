package com.netino.vpn.data

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals

class PanelHeadersTest {
    @Test fun keepsWebAndTelegramLinksOnly() {
        assertEquals("https://t.me/seller", PanelHeaders.link(" https://t.me/seller "))
        assertEquals("http://panel.example:2096/sub/abc", PanelHeaders.link("http://panel.example:2096/sub/abc"))
        assertEquals("tg://resolve?domain=seller", PanelHeaders.link("tg://resolve?domain=seller"))
        assertEquals("", PanelHeaders.link("intent://scan/#Intent;scheme=zxing;end"))
        assertEquals("", PanelHeaders.link("javascript:alert(1)"))
        assertEquals("", PanelHeaders.link("file:///sdcard/x"))
        assertEquals("", PanelHeaders.link("tg://resolve?domain=a b"))
        assertEquals("", PanelHeaders.link(null))
    }

    @Test fun announceIsOneShortParagraph() {
        val msg = "Renew before Friday.\nNew servers in Germany!"
        assertEquals("Renew before Friday. New servers in Germany!", PanelHeaders.announce(msg))
        val b64 = "base64:" + Base64.getEncoder().encodeToString("تمدید تا جمعه".toByteArray())
        assertEquals("تمدید تا جمعه", PanelHeaders.announce(b64))
        assertEquals(300, PanelHeaders.announce("x".repeat(1000)).length)
        assertEquals("", PanelHeaders.announce("  "))
    }
}
