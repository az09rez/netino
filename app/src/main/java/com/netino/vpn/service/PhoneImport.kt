package com.netino.vpn.service

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * "Send from your phone" for TVs: typing a vless:// link or a subscription address with a remote is miserable, and a TV
 * has no camera and usually no clipboard. So the TV shows a QR of a small page on its own Wi-Fi / Ethernet address;
 * the phone scans it, its browser opens the page, the link is pasted there and sent, and the TV imports it.
 *
 * Only on the local network (never the VPN's tun or mobile data), under a random path, while the dialog is open,
 * and stops itself after [IDLE_MS] without requests. The page has no scripts and loads nothing from outside.
 */
object PhoneImport {

    /** The page's address and how many times something was sent to it; null = stopped. */
    data class Receiving(val url: String, val received: Int)

    private val _receiving = MutableStateFlow<Receiving?>(null)
    val receiving: StateFlow<Receiving?> = _receiving.asStateFlow()

    @Volatile private var server: Server? = null

    /** Starts the page (stopping an earlier one); [onText] gets what was sent, on the main thread. false = no local address. */
    @Synchronized
    fun start(onText: (String) -> Unit): Boolean {
        stop()
        val ip = OfflineShare.localAddress() ?: return false
        val main = Handler(Looper.getMainLooper())
        val s = runCatching { Server(ip) { text -> main.post { onText(text) } } }.getOrNull() ?: return false
        server = s
        _receiving.value = Receiving(s.url, 0)
        s.onReceived = { n -> _receiving.value = _receiving.value?.copy(received = n) }
        s.start()
        return true
    }

    @Synchronized
    fun stop() {
        server?.close(); server = null
        _receiving.value = null
    }

    private class Server(ip: InetAddress, private val onText: (String) -> Unit) {
        private val socket = ServerSocket().apply {
            reuseAddress = true
            runCatching { bind(InetSocketAddress(ip, PORT)) }.getOrElse { bind(InetSocketAddress(ip, 0)) }
        }
        private val token = ByteArray(6).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val url = "http://${ip.hostAddress}:${socket.localPort}/$token/"
        var onReceived: (Int) -> Unit = {}
        private var received = 0
        private val pool = Executors.newFixedThreadPool(3)
        @Volatile private var lastRequest = System.currentTimeMillis()

        fun start() {
            Thread({
                while (!socket.isClosed) {
                    val c = try { socket.accept() } catch (_: SocketException) { break } catch (_: Exception) { continue }
                    lastRequest = System.currentTimeMillis()
                    pool.execute { runCatching { c.use { handle(it) } } }
                }
            }, "netino-phone-import").apply { isDaemon = true }.start()
            Thread({
                while (!socket.isClosed) {
                    Thread.sleep(30_000)
                    if (System.currentTimeMillis() - lastRequest > IDLE_MS) { stop(); break }
                }
            }, "netino-phone-import-idle").apply { isDaemon = true }.start()
        }

        fun close() { runCatching { socket.close() }; pool.shutdownNow() }

        private fun handle(c: Socket) {
            c.soTimeout = 15_000
            // ISO-8859-1: one char per byte, so the body can be read by its byte length from the same reader
            val reader = BufferedReader(InputStreamReader(c.getInputStream(), Charsets.ISO_8859_1))
            val parts = (reader.readLine() ?: return).split(' ')
            var length = 0
            while (true) {
                val h = reader.readLine() ?: break
                if (h.isEmpty()) break
                if (h.startsWith("content-length:", ignoreCase = true)) length = h.substringAfter(':').trim().toIntOrNull() ?: 0
            }
            val path = parts.getOrNull(1)?.substringBefore('?') ?: return
            val out = c.getOutputStream()
            val base = "/$token/"
            val ours = path == base || path == base.dropLast(1)
            when {
                !ours -> reply(out, 404, "text/plain", "Not found")
                parts[0] == "GET" || parts[0] == "HEAD" -> reply(out, 200, "text/html; charset=utf-8", page(sent = false))
                parts[0] != "POST" -> reply(out, 405, "text/plain", "Method not allowed")
                length <= 0 || length > MAX_BYTES -> reply(out, 413, "text/plain", "Too large")
                else -> {
                    val buf = CharArray(length)
                    var n = 0
                    while (n < length) { val r = reader.read(buf, n, length - n); if (r < 0) break; n += r }
                    val text = String(buf, 0, n).split('&').firstOrNull { it.startsWith("t=") }?.removePrefix("t=")
                        ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }?.trim().orEmpty()
                    if (text.isNotEmpty()) {
                        onText(text)
                        onReceived(synchronized(this) { ++received })
                    }
                    reply(out, 200, "text/html; charset=utf-8", page(sent = text.isNotEmpty()))
                }
            }
        }

        private fun reply(out: OutputStream, code: Int, type: String, body: String) {
            val bytes = body.toByteArray()
            val status = when (code) { 200 -> "OK"; 404 -> "Not Found"; 413 -> "Payload Too Large"; else -> "Method Not Allowed" }
            out.write(("HTTP/1.0 $code $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\n" +
                "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
            out.write(bytes); out.flush()
        }

        /** Persian first, English below, as on the offline share page. */
        private fun page(sent: Boolean): String = buildString {
            append("<!DOCTYPE html><html lang=\"fa\" dir=\"rtl\"><head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Netino TV</title><style>")
            append("body{font-family:sans-serif;max-width:32rem;margin:2rem auto;padding:0 1rem;line-height:1.7;color:#1b1b1f;background:#fafafa}")
            append("textarea{width:100%;box-sizing:border-box;min-height:10rem;direction:ltr;font-family:monospace;padding:.6rem;border-radius:.8rem;border:1px solid #bbb}")
            append("button{width:100%;padding:1rem;margin:.8rem 0;border:0;border-radius:1rem;background:#2b5bd7;color:#fff;font-size:1.05rem;font-weight:bold}")
            append("p.ok{background:#e3f4e6;color:#14532d;padding:.7rem 1rem;border-radius:.8rem}p.en{direction:ltr;text-align:left;color:#555;font-size:.9rem}")
            append("</style></head><body><h1>نتینو روی تلویزیون</h1>")
            if (sent) append("<p class=\"ok\">به تلویزیون رسید. نتیجه روی صفحهٔ تلویزیون نشان داده می‌شود. اگر چیز دیگری هم دارید، همین‌جا بفرستید.</p>")
            append("<p>لینک کانفیگ (vless، vmess و …)، لینک اشتراک یا متن کانفیگ را اینجا بچسبانید و «بفرست» را بزنید.</p>")
            append("<form method=\"post\" accept-charset=\"utf-8\"><textarea name=\"t\" required placeholder=\"vless://…  https://…\"></textarea>")
            append("<button type=\"submit\">بفرست به تلویزیون</button></form>")
            append("<p class=\"en\">Paste a config link (vless, vmess …), a subscription address or a config, and send it to Netino on the TV.</p>")
            append("</body></html>")
        }
    }

    const val PORT = 8687
    private const val MAX_BYTES = 512 * 1024
    private const val IDLE_MS = 20 * 60_000L
}
