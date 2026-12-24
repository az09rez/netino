package com.netino.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import com.netino.desktop.ui.Ui
import com.netino.vpn.data.LinkParser
import com.netino.vpn.data.Repository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Rectangle
import java.awt.Robot
import java.awt.Window
import java.awt.event.InputEvent
import java.io.File
import javax.imageio.ImageIO

/**
 * The self-test's window part: every section at a small, a medium and a large size and maximised. With NETINO_SHOTS
 * (a folder), a picture of each as it is on the screen, and of the window while the mouse moves and resizes it.
 */
object WindowSizes {
    private val dir = System.getenv("NETINO_SHOTS")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }

    suspend fun run(window: Window, state: WindowState) {
        if (dir != null) { Prefs.setLanguage(true); sampleServers(); withContext(Dispatchers.IO) { Robot().mouseMove(2, 2) } }
        val sizes = listOf("small" to DpSize(420.dp, 700.dp), "medium" to DpSize(800.dp, 720.dp), "large" to DpSize(1200.dp, 760.dp))
        for ((name, size) in sizes) {
            state.size = size
            sections(window, name)
        }
        if (dir != null) drag(window)
        state.placement = WindowPlacement.Maximized
        sections(window, "maximised")
        val full = window.size
        state.placement = WindowPlacement.Floating
        delay(1000)
        SelfTest.report("PASS sizes: maximised ${full.width}x${full.height}, back to ${window.width}x${window.height}, scale ${window.graphicsConfiguration.defaultTransform.scaleX}")
    }

    private suspend fun sections(window: Window, name: String) {
        for ((tab, page) in listOf(0 to "home", 1 to "servers", 4 to "usage", 2 to "settings")) {
            Ui.open(tab)
            delay(if (dir != null) 1200 else 500)
            shot(window, "$name-$page")
        }
        Ui.open(0)
    }

    private suspend fun shot(window: Window, name: String) = withContext(Dispatchers.IO) {
        dir?.let { ImageIO.write(Robot().createScreenCapture(Rectangle(window.locationOnScreen, window.size)), "png", File(it, "$name.png")) }
    }

    /** What the user sees with the button held down: moving by the title bar, then resizing by the right edge. */
    private suspend fun drag(window: Window) = withContext(Dispatchers.IO) {
        window.setLocation(40, 40)
        window.toFront()
        delay(800)
        val robot = Robot().apply { autoDelay = 8 }
        suspend fun pull(name: String, x: Int, y: Int, dx: Int, dy: Int) {
            robot.mouseMove(x, y); robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
            try {
                for (i in 1..30) {
                    robot.mouseMove(x + dx * i / 30, y + dy * i / 30)
                    if (i % 10 == 0) shot(window, "$name-$i")
                }
            } finally { robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK) }
            delay(500)
        }
        pull("moving", window.x + window.width / 2, window.y + 14, 160, 90)
        pull("resizing", window.x + window.width - 4, window.y + window.height / 2, -420, 0)
        pull("growing", window.x + window.width - 4, window.y + window.height / 2, 420, 0)
        shot(window, "after-drag")
    }

    private fun sampleServers() {
        val links = listOf("آلمان ۱" to "vless", "هلند" to "vless", "Finland 2" to "trojan", "France" to "trojan", "ترکیه" to "vless", "Sweden | fast" to "trojan")
        Repository.addServers(links.mapIndexedNotNull { i, (name, kind) ->
            val fragment = java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")
            LinkParser.parse("$kind://11111111-2222-3333-4444-55555555555$i@192.0.2.${i + 1}:443?security=tls&type=ws&host=example.com&path=%2F#$fragment")
        })
    }
}
