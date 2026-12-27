package com.netino.desktop

import kotlin.test.Test
import kotlin.test.assertEquals

class UpdaterRestartTest {
    /** After an update the new version connects again only if this one was connected and reconnecting is on (as on Android). */
    @Test fun connectsAgainOnlyIfItWasConnected() {
        assertEquals("--restarted --connect", Updater.restartArgs(connected = true, reconnect = true))
        assertEquals("--restarted", Updater.restartArgs(connected = true, reconnect = false))
        assertEquals("--restarted", Updater.restartArgs(connected = false, reconnect = true))
    }
}
