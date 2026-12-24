package com.netino.desktop

import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ElevationTest {
    @Test fun asksOnlyWhereItKeepsTheSameAccount() {
        assertTrue(Elevation.needed(windows = true, elevated = false, installed = true, token = Elevation.Token.LIMITED))
        assertFalse(Elevation.needed(true, elevated = true, installed = true, token = Elevation.Token.FULL), "already administrator: no endless restarts")
        assertFalse(Elevation.needed(true, false, true, Elevation.Token.DEFAULT), "a standard account would become another person's")
        assertFalse(Elevation.needed(true, false, true, null))
        assertFalse(Elevation.needed(true, false, installed = false, token = Elevation.Token.LIMITED), "no launcher while developing")
        assertFalse(Elevation.needed(windows = false, elevated = false, installed = true, token = null), "Linux stays as it is")
    }

    @Test fun logonTaskIsValidXml() {
        val exe = "C:\\Users\\R&D <x>\\Netino\\Netino.exe"
        val xml = Autostart.taskXml(exe, "PC\\رضا & co")
        assertTrue(xml.startsWith("<?xml"))
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(org.xml.sax.InputSource(xml.reader()))
        fun text(tag: String) = doc.getElementsByTagName(tag).item(0).textContent
        assertEquals(exe, text("Command"))
        assertEquals("--tray", text("Arguments"))
        assertEquals("PC\\رضا & co", text("UserId"))
        assertEquals("HighestAvailable", text("RunLevel"))
        assertEquals("PT0S", text("ExecutionTimeLimit"))
    }
}
