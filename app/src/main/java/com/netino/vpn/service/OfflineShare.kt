package com.netino.vpn.service

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.netino.vpn.BuildConfig
import com.netino.vpn.core.NationalNet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Passing Netino itself (the installed APK) and the saved servers on to other phones with no internet at all:
 *  - [shareApk]: the system share sheet, so Quick Share / Nearby Share and Bluetooth send it phone to phone
 *  - [LocalServer]: a small web page on this phone's Wi-Fi or hotspot address. The other phone joins the hotspot
 *    (or the same Wi-Fi), scans the QR and downloads in its browser; it doesn't need Netino or any app.
 *
 * During a shutdown nothing can be downloaded from abroad, so this is how the app and configs keep spreading:
 * hand to hand, the way most people learn about tools anyway.
 */
object OfflineShare {

    /** A copy of the installed APK in the shared cache, named so the receiver sees what it is. */
    fun apkFile(ctx: Context): File? = runCatching {
        val info = ctx.applicationInfo
        // Installed from a split bundle (e.g. Play): the base APK alone wouldn't install on another phone
        if (!info.splitSourceDirs.isNullOrEmpty()) return null
        val src = File(info.sourceDir)
        val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
        val dst = File(dir, "Netino-${BuildConfig.VERSION_NAME}.apk")
        if (!dst.exists() || dst.length() != src.length()) {
            dir.listFiles { f -> f.name.startsWith("Netino-") && f.name.endsWith(".apk") && f != dst }?.forEach { it.delete() }
            src.copyTo(dst, overwrite = true)
        }
        dst
    }.getOrNull()

    /** The share sheet with the APK: Quick Share, Bluetooth and the rest work phone to phone without internet. */
    fun shareApk(ctx: Context): Boolean {
        val f = apkFile(ctx) ?: return false
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", f)
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    /**
     * This phone's address on its Wi-Fi or hotspot: a private IPv4 on a Wi-Fi / hotspot interface, never the VPN's
     * own tun or the mobile data link (strangers on the operator's network must not reach the page).
     */
    fun localAddress(): InetAddress? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .filter { n -> listOf("wlan", "ap", "swlan", "softap", "eth", "p2p").any { n.name.startsWith(it) } }
            .sortedBy { n -> if (n.name.startsWith("wlan")) 1 else 0 }   // a hotspot (ap / swlan) first: that's where receivers join
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
    }.getOrNull()

    /** The running local server's address and how many files it has handed out; null = stopped. */
    data class Serving(val url: String, val downloads: Int)

    private val _serving = MutableStateFlow<Serving?>(null)
    val serving: StateFlow<Serving?> = _serving.asStateFlow()

    @Volatile private var server: LocalServer? = null

    /** Starts the local page (stopping an earlier one). false = no Wi-Fi / hotspot address, or the port is taken. */
    @Synchronized
    fun start(ctx: Context, withServers: Boolean): Boolean {
        stop()
        val ip = localAddress() ?: return false
        val apk = apkFile(ctx)
        val pack = if (withServers) NationalNet.pack().takeIf { it.isNotBlank() } else null
        if (apk == null && pack == null) return false
        val s = runCatching { LocalServer(ip, apk, pack) }.getOrNull() ?: return false
        server = s
        _serving.value = Serving(s.url, 0)
        s.onDownload = { n -> _serving.value = _serving.value?.copy(downloads = n) }
        s.start()
        return true
    }

    @Synchronized
    fun stop() {
        server?.close(); server = null
        _serving.value = null
    }

    /**
     * A minimal HTTP/1.0 server: one page and its two files under a random path, so only people who scanned the QR
     * (or read the address off this screen) can open it. Stops itself after [IDLE_MS] without requests.
     */
    private class LocalServer(ip: InetAddress, private val apk: File?, private val pack: String?) {
        private val socket = ServerSocket().apply {
            reuseAddress = true
            // A fixed, memorable port when free; otherwise any
            runCatching { bind(InetSocketAddress(ip, PORT)) }.getOrElse { bind(InetSocketAddress(ip, 0)) }
        }
        private val token = ByteArray(6).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val url = "http://${ip.hostAddress}:${socket.localPort}/$token/"
        var onDownload: (Int) -> Unit = {}
        private val downloads = AtomicInteger()
        private val pool = Executors.newFixedThreadPool(4)
        @Volatile private var lastRequest = System.currentTimeMillis()

        fun start() {
            Thread({
                while (!socket.isClosed) {
                    val c = try { socket.accept() } catch (_: SocketException) { break } catch (_: Exception) { continue }
                    lastRequest = System.currentTimeMillis()
                    pool.execute { runCatching { c.use { handle(it) } } }
                }
            }, "netino-share").apply { isDaemon = true }.start()
            Thread({
                while (!socket.isClosed) {
                    Thread.sleep(30_000)
                    if (System.currentTimeMillis() - lastRequest > IDLE_MS) { stop(); break }
                }
            }, "netino-share-idle").apply { isDaemon = true }.start()
        }

        fun close() { runCatching { socket.close() }; pool.shutdownNow() }

        private fun handle(c: Socket) {
            c.soTimeout = 15_000
            val line = BufferedReader(InputStreamReader(c.getInputStream(), Charsets.ISO_8859_1)).readLine() ?: return
            val parts = line.split(' ')
            val path = parts.getOrNull(1)?.substringBefore('?') ?: return
            val out = c.getOutputStream()
            val base = "/$token/"
            when {
                parts[0] != "GET" && parts[0] != "HEAD" -> reply(out, 405, "text/plain", "Method not allowed".toByteArray())
                path == base || path == base.dropLast(1) -> reply(out, 200, "text/html; charset=utf-8", page().toByteArray())
                path == base + APK_NAME && apk != null -> {
                    sendFile(out, apk, parts[0] == "HEAD"); onDownload(downloads.incrementAndGet())
                }
                path == base + PACK_NAME && pack != null -> {
                    reply(out, 200, "text/plain; charset=utf-8", (pack + "\n").toByteArray(), PACK_NAME); onDownload(downloads.incrementAndGet())
                }
                else -> reply(out, 404, "text/plain", "Not found".toByteArray())
            }
        }

        private fun header(out: OutputStream, code: Int, type: String, length: Long, file: String?) {
            val status = when (code) { 200 -> "OK"; 404 -> "Not Found"; else -> "Method Not Allowed" }
            val h = buildString {
                append("HTTP/1.0 $code $status\r\nContent-Type: $type\r\nContent-Length: $length\r\nCache-Control: no-store\r\nConnection: close\r\n")
                if (file != null) append("Content-Disposition: attachment; filename=\"$file\"\r\n")
                append("\r\n")
            }
            out.write(h.toByteArray(Charsets.ISO_8859_1))
        }

        private fun reply(out: OutputStream, code: Int, type: String, body: ByteArray, file: String? = null) {
            header(out, code, type, body.size.toLong(), file); out.write(body); out.flush()
        }

        private fun sendFile(out: OutputStream, f: File, headOnly: Boolean) {
            header(out, 200, "application/vnd.android.package-archive", f.length(), APK_NAME)
            if (!headOnly) f.inputStream().use { it.copyTo(out, 1 shl 16) }
            out.flush()
        }

        /** The page the other phone opens: Persian first, English below; no scripts, no outside resources. */
        private fun page(): String = buildString {
            append("<!DOCTYPE html><html lang=\"fa\" dir=\"rtl\"><head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Netino</title><style>")
            append("body{font-family:sans-serif;max-width:32rem;margin:2rem auto;padding:0 1rem;line-height:1.7;color:#1b1b1f;background:#fafafa}")
            append("a.b{display:block;padding:1rem;margin:.8rem 0;border-radius:1rem;background:#2b5bd7;color:#fff;text-align:center;text-decoration:none;font-weight:bold}")
            append("a.s{background:#e3e8f7;color:#1b2a55}p.en{direction:ltr;text-align:left;color:#555;font-size:.9rem}</style></head><body>")
            append("<h1>نتینو</h1><p>این صفحه از گوشی دوستتان باز شده و به اینترنت نیاز ندارد.</p>")
            if (apk != null) {
                append("<a class=\"b\" href=\"$APK_NAME\">دانلود برنامهٔ نتینو (${BuildConfig.VERSION_NAME}، ${apk.length() / (1 shl 20)} مگابایت)</a>")
                append("<p>بعد از دانلود فایل را باز کنید. اگر گوشی پرسید، اجازهٔ «نصب از این منبع» را بدهید.</p>")
            }
            if (pack != null) {
                append("<a class=\"b s\" href=\"$PACK_NAME\">دانلود فهرست سرورها</a>")
                append("<p>در نتینو: افزودن ← از فایل. در v2rayNG و بیشتر برنامه‌ها هم باز می‌شود.</p>")
            }
            append("<p class=\"en\">Shared from a friend's phone over Wi-Fi; no internet needed. ")
            if (apk != null) append("Download the app, open the file and allow installing from this source. ")
            if (pack != null) append("The server list imports into Netino, v2rayNG and most clients.")
            append("</p></body></html>")
        }
    }

    const val PORT = 8686
    private const val APK_NAME = "netino.apk"
    private const val PACK_NAME = "netino-servers.txt"
    private const val IDLE_MS = 20 * 60_000L
}
