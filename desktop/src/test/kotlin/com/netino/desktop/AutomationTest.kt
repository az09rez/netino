package com.netino.desktop

import com.netino.desktop.Automation.Act
import com.netino.desktop.Automation.Now
import com.netino.desktop.Automation.Rules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutomationTest {
    private fun now(min: Int = 600, net: String = "pc:home:1", apps: Set<String> = emptySet(), on: Boolean = false, may: Boolean = true, time: Long = 0) =
        Now(time, min, net, apps, on, may)

    @Test fun quietHoursPastMidnight() {
        assertTrue(Automation.inQuiet(23 * 60, 7 * 60, 60))
        assertTrue(Automation.inQuiet(23 * 60, 7 * 60, 23 * 60))
        assertFalse(Automation.inQuiet(23 * 60, 7 * 60, 7 * 60))
        assertTrue(Automation.inQuiet(60, 120, 90))
        assertFalse(Automation.inQuiet(60, 60, 60), "the same time twice is no time at all")
    }

    @Test fun quietHoursTurnOffAndBackOn() {
        val r = Rules(quiet = true, quietFrom = 60, quietTo = 120)
        val d = Automation.Decider("pc:home:1")
        assertNull(d.step(r, now(59, on = true)))
        assertEquals(Act.DISCONNECT, d.step(r, now(60, on = true)))
        assertNull(d.step(r, now(61, on = true)), "turned on by hand in quiet hours: left alone")
        assertNull(d.step(r, now(90)))
        assertEquals(Act.CONNECT, d.step(r, now(120)))
        assertNull(d.step(r, now(121)))
        // Was off before: stays off after
        val e = Automation.Decider("pc:home:1")
        assertNull(e.step(r, now(60))); assertNull(e.step(r, now(120)))
    }

    @Test fun networks() {
        val r = Rules(onUntrusted = true, offTrusted = true, trusted = setOf("pc:home:1"))
        val d = Automation.Decider("pc:home:1")
        assertNull(d.step(r, now()))
        assertEquals(Act.CONNECT, d.step(r, now(net = "pc:cafe:2")))
        assertNull(d.step(r, now(net = "pc:cafe:2")), "a manual disconnect there sticks")
        assertNull(d.step(r, now(net = "other", on = true)), "no network is not a new one")
        assertEquals(Act.DISCONNECT, d.step(r, now(on = true)))
        assertNull(d.step(r, now(on = true)), "a manual connect at home sticks")
    }

    @Test fun programs() {
        val r = Rules(apps = setOf("Telegram.exe"))
        val open = setOf("telegram.exe")
        val d = Automation.Decider("pc:home:1")
        assertEquals(Act.CONNECT, d.step(r, now(apps = open)))
        assertNull(d.step(r, now(apps = open, on = true)))
        assertNull(d.step(r, now(on = true, time = 1_000)))
        assertNull(d.step(r, now(on = true, time = 100_000)))
        assertEquals(Act.DISCONNECT, d.step(r, now(on = true, time = 121_000)))
        // Connected by hand before the program opened: never disconnected by it
        val e = Automation.Decider("pc:home:1")
        assertNull(e.step(r, now(apps = open, on = true)))
        assertNull(e.step(r, now(on = true, time = 1_000)))
        assertNull(e.step(r, now(on = true, time = 500_000)))
        // A manual disconnect while it runs sticks
        val f = Automation.Decider("pc:home:1")
        assertEquals(Act.CONNECT, f.step(r, now(apps = open)))
        assertNull(f.step(r, now(apps = open, on = true)))
        assertNull(f.step(r, now(apps = open)))
    }

    @Test fun waitsForASearchToEnd() {
        val r = Rules(apps = setOf("a.exe"))
        val d = Automation.Decider("pc:home:1")
        assertNull(d.step(r, now(apps = setOf("a.exe"), may = false)))
        assertEquals(Act.CONNECT, d.step(r, now(apps = setOf("a.exe"))))
    }
}
