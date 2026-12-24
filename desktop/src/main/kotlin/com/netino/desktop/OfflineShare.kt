package com.netino.desktop

import com.netino.vpn.core.LocalRoutes
import com.netino.vpn.core.NationalNet
import com.netino.vpn.core.Releases
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Passing Netino and the saved servers on with no internet at all, as on the phone: a small web page on this
 * computer's Wi-Fi, cable or hotspot address, with a QR code. It gives out
 *  - this very program as its portable archive (made from the installed files)
 *  - the Android app, if it was fetched while the internet worked ([fetchApk])
 *  - the servers as a list any client imports, if the user wants that
 */
object OfflineShare {

    private val dir get() = File(Store.dir, "share").apply { mkdirs() }

    // ---------------- the files ----------------

    /** This program as an archive to unpack and run; null while developing. Made once per version. Blocking. */
    fun programFile(): File? = runCatching {
        val root = Platform.installRoot ?: return null
        val name = if (Platform.isLinux) "Netino-${Updater.version}-linux-x64.tar.gz" else "Netino-${Updater.version}-windows-x64-portable.zip"
        val out = File(dir, name)
        if (out.exists()) return out
        dir.listFiles { f -> f.name.startsWith("Netino-") && !f.name.endsWith(".apk") }?.forEach { it.delete() }
        val part = File(dir, "$name.part")
        if (Platform.isLinux) tar(root, part) else zip(root, part)
        part.renameTo(out)
        out.takeIf { it.exists() }
    }.onFailure { Controller.log("Offline share: ${it.message}") }.getOrNull()

    /** [root] as "Netino/…", with the marker that makes the copy a portable one (its updater then works that way). */
    internal fun zip(root: File, out: File) = ZipOutputStream(out.outputStream().buffered()).use { z ->
        z.setLevel(Deflater.BEST_SPEED)
        root.walkTopDown().filter { it.isFile }.forEach { f ->
            z.putNextEntry(ZipEntry("Netino/" + f.relativeTo(root).invariantSeparatorsPath))
            f.inputStream().use { it.copyTo(z, 1 shl 16) }
            z.closeEntry()
        }
        if (!File(root, "app/portable").exists()) { z.putNextEntry(ZipEntry("Netino/app/portable")); z.write("portable\n".toByteArray()); z.closeEntry() }
    }

    /** Linux: tar keeps the files executable. */
    private fun tar(root: File, out: File) {
        val stage = File(dir, "stage").apply { deleteRecursively() }
        File(stage, "${root.name}/lib/app").mkdirs()
        File(stage, "${root.name}/lib/app/portable").writeText("portable\n")
        val p = ProcessBuilder("tar", "czf", out.path, "-C", root.parentFile.path, root.name, "-C", stage.path, "${root.name}/lib/app/portable")
            .redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().readText()
        val ok = p.waitFor() == 0
        stage.deleteRecursively()
        check(ok) { text.lines().lastOrNull { it.isNotBlank() } ?: "tar failed" }
    }

    /** The Android app fetched earlier, if any. */
    fun apkFile(): File? = dir.listFiles { f -> f.name.endsWith(".apk") }?.maxByOrNull { it.lastModified() }

    private val http by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }

    /** Fetches the newest Android app (the one file for every phone) and checks it against the release's checksums. */
    suspend fun fetchApk(onProgress: (Float) -> Unit): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            var last: Throwable? = null
            for (c in listOfNotNull(http, LocalRoutes.tunnel()?.let { LocalRoutes.via(http, it) })) {
                try { return@runCatching fetchApk(c, onProgress) } catch (e: Exception) { last = e }
            }
            throw last ?: IllegalStateException(L.t("راهی به اینترنت نیست", "No way to the internet"))
        }
    }

    internal fun apkName(files: Set<String>) = files.firstOrNull { it.endsWith("-universal.apk") }

    private fun fetchApk(c: OkHttpClient, onProgress: (Float) -> Unit): File {
        fun text(url: String) = c.newCall(Request.Builder().url(url).build()).execute().use { r -> if (!r.isSuccessful) throw Problems.Http(r.code); r.body!!.string() }
        val r = Releases.newest(text(Releases.URL), "0", false) { tag, files ->
            tag.takeIf { Regex("v\\d.*").matches(it) && apkName(files) != null && SUMS in files }?.removePrefix("v")
        } ?: error(L.t("نسخهٔ اندروید پیدا نشد", "No Android release was found"))
        val name = apkName(r.assets.keys)!!
        val out = File(dir, name)
        if (out.exists()) return out
        val expected = text(r.assets.getValue(SUMS)).lineSequence().map { it.trim().split(Regex("\\s+")) }
            .firstOrNull { it.size >= 2 && it.last().removePrefix("*") == name }?.first() ?: error(L.t("این نسخه فهرست بررسی سلامت ندارد", "This release has no checksum for the file"))
        val part = File(dir, "$name.part")
        val md = MessageDigest.getInstance("SHA-256")
        c.newCall(Request.Builder().url(r.assets.getValue(name)).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw Problems.Http(resp.code)
            val total = resp.body!!.contentLength()
            resp.body!!.byteStream().use { input ->
                part.outputStream().use { o ->
                    val buf = ByteArray(1 shl 16)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n); md.update(buf, 0, n); done += n
                        if (total > 0) onProgress((done.toFloat() / total).coerceAtMost(1f))
                    }
                }
            }
        }
        if (md.digest().joinToString("") { "%02x".format(it) } != expected.lowercase()) { part.delete(); error(L.t("فایل دریافت‌شده سالم نیست؛ دوباره امتحان کنید", "The downloaded file is damaged; try again")) }
        dir.listFiles { f -> f.name.endsWith(".apk") }?.forEach { it.delete() }
        part.renameTo(out)
        return out
    }

    // ---------------- the page ----------------

    /** The running page's address and how many files it has handed out; null = stopped. */
    data class Serving(val url: String, val downloads: Int)

    private val _serving = MutableStateFlow<Serving?>(null)
    val serving: StateFlow<Serving?> = _serving.asStateFlow()
    @Volatile private var server: LocalServer? = null

    /** Starts the page on [address] (one of [Lan.addresses]), stopping an earlier one. False if it couldn't. Blocking. */
    @Synchronized
    fun start(address: String, withServers: Boolean): Boolean {
        stop()
        val files = buildList {
            programFile()?.let { add(Item(it.name, L.t("نتینو برای ${Platform.nameFa}", "Netino for ${Platform.nameEn}"), file = it)) }
            apkFile()?.let { add(Item(it.name, L.t("نتینو برای اندروید", "Netino for Android"), file = it)) }
            if (withServers) NationalNet.pack().takeIf { it.isNotBlank() }?.let { add(Item(PACK, L.t("فهرست سرورها", "Server list"), text = it + "\n")) }
        }
        if (files.isEmpty()) return false
        allowInbound()
        val s = runCatching { LocalServer(InetAddress.getByName(address), files) }.getOrNull() ?: return false
        server = s
        _serving.value = Serving(s.url, 0)
        s.start()
        return true
    }

    @Synchronized
    fun stop() {
        server?.close(); server = null
        _serving.value = null
    }

    /** As administrator the firewall is opened for the page (local network only); otherwise Windows asks the user. */
    private fun allowInbound() {
        if (!Win.isWindows || !Win.isAdmin) return
        val exe = Win.selfExe ?: return
        runCatching {
            Win.powershell("""
                if (-not (Get-NetFirewallRule -Group 'Netino share page' -ErrorAction SilentlyContinue)) {
                  New-NetFirewallRule -Group 'Netino share page' -DisplayName 'Netino: offline share page' -Direction Inbound -Action Allow -Program ${Win.psQuote(exe)} -RemoteAddress LocalSubnet -Profile Any | Out-Null
                }
            """.trimIndent())
        }.onFailure { Controller.log("Share page firewall rule: ${it.message}") }
    }

    internal class Item(val name: String, val label: String, val file: File? = null, val text: String? = null)

    /**
     * A minimal HTTP/1.0 server: one page and its files under a random path, so only people who scanned the QR (or
     * read the address off this screen) can open it. Stops itself after [IDLE_MS] without requests.
     */
    internal class LocalServer(ip: InetAddress, private val files: List<Item>) {
        private val socket = ServerSocket().apply {
            reuseAddress = !Platform.isWindows   // there it would let another program take the same port
            // A fixed, memorable port when free; otherwise any
            runCatching { bind(InetSocketAddress(ip, PORT)) }.getOrElse { bind(InetSocketAddress(ip, 0)) }
        }
        private val token = ByteArray(6).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val url = "http://${ip.hostAddress}:${socket.localPort}/$token/"
        private val downloads = AtomicInteger()
        private val pool = Executors.newFixedThreadPool(4) { r -> Thread(r, "netino-share-client").apply { isDaemon = true } }
        @Volatile private var lastRequest = System.currentTimeMillis()

        fun start() {
            Thread({
                while (!socket.isClosed) {
                    val c = try { socket.accept() } catch (_: SocketException) { break } catch (_: Exception) { continue }
                    lastRequest = System.currentTimeMillis()
                    runCatching { pool.execute { runCatching { c.use { handle(it) } } } }
                }
            }, "netino-share").apply { isDaemon = true }.start()
            Thread({
                while (!socket.isClosed) {
                    Thread.sleep(30_000)
                    if (System.currentTimeMillis() - lastRequest > IDLE_MS) { if (server === this) stop() else close(); break }
                }
            }, "netino-share-idle").apply { isDaemon = true }.start()
        }

        fun close() { runCatching { socket.close() }; pool.shutdownNow() }

        private fun handle(c: Socket) {
            c.soTimeout = 15_000
            val parts = (BufferedReader(InputStreamReader(c.getInputStream(), Charsets.ISO_8859_1)).readLine() ?: return).split(' ')
            val path = parts.getOrNull(1)?.substringBefore('?') ?: return
            val out = c.getOutputStream()
            val base = "/$token/"
            val head = parts[0] == "HEAD"
            val item = files.firstOrNull { path == base + it.name }
            when {
                parts[0] != "GET" && !head -> reply(out, 405, "text/plain", "Method not allowed".toByteArray(), head)
                path == base || path == base.dropLast(1) -> reply(out, 200, "text/html; charset=utf-8", page().toByteArray(), head)
                item != null -> {
                    val body = item.text?.toByteArray()
                    header(out, 200, if (body != null) "text/plain; charset=utf-8" else if (item.name.endsWith(".apk")) "application/vnd.android.package-archive" else "application/octet-stream",
                        body?.size?.toLong() ?: item.file!!.length(), item.name)
                    if (!head) {
                        if (body != null) out.write(body) else item.file!!.inputStream().use { it.copyTo(out, 1 shl 16) }
                        out.flush()
                        val n = downloads.incrementAndGet()
                        if (server === this) _serving.value = _serving.value?.copy(downloads = n)
                    }
                    lastRequest = System.currentTimeMillis()
                }
                else -> reply(out, 404, "text/plain", "Not found".toByteArray(), head)
            }
        }

        private fun header(out: OutputStream, code: Int, type: String, length: Long, file: String?) {
            val status = when (code) { 200 -> "OK"; 404 -> "Not Found"; else -> "Method Not Allowed" }
            out.write(buildString {
                append("HTTP/1.0 $code $status\r\nContent-Type: $type\r\nContent-Length: $length\r\nCache-Control: no-store\r\nConnection: close\r\n")
                if (file != null) append("Content-Disposition: attachment; filename=\"$file\"\r\n")
                append("\r\n")
            }.toByteArray(Charsets.ISO_8859_1))
        }

        private fun reply(out: OutputStream, code: Int, type: String, body: ByteArray, head: Boolean) {
            header(out, code, type, body.size.toLong(), null)
            if (!head) out.write(body)
            out.flush()
        }

        /** Persian first, English below; no scripts, nothing from outside. */
        private fun page(): String = buildString {
            append("<!DOCTYPE html><html lang=\"fa\" dir=\"rtl\"><head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Netino</title><style>")
            append("body{font-family:sans-serif;max-width:32rem;margin:2rem auto;padding:0 1rem;line-height:1.7;color:#1b1b1f;background:#fafafa}")
            append("a.b{display:block;padding:1rem;margin:.8rem 0;border-radius:1rem;background:#2b5bd7;color:#fff;text-align:center;text-decoration:none;font-weight:bold}")
            append("a.s{background:#e3e8f7;color:#1b2a55}p.en{direction:ltr;text-align:left;color:#555;font-size:.9rem}</style></head><body>")
            append("<h1>نتینو</h1><p>این صفحه از کامپیوتر دوستتان باز شده و به اینترنت نیاز ندارد.</p>")
            files.forEach { f ->
                val size = f.file?.let { " (${it.length() / (1 shl 20)} مگابایت)" }.orEmpty()
                val fa = when { f.text != null -> "دانلود فهرست سرورها"; f.name.endsWith(".apk") -> "دانلود نتینو برای اندروید"; Platform.isLinux -> "دانلود نتینو برای لینوکس"; else -> "دانلود نتینو برای ویندوز" }
                append("<a class=\"b${if (f.text != null) " s" else ""}\" href=\"${f.name}\">$fa$size</a><p>")
                append(when {
                    f.text != null -> "در نتینو: افزودن ← از فایل. در v2rayNG و بیشتر برنامه‌ها هم باز می‌شود."
                    f.name.endsWith(".apk") -> "بعد از دانلود فایل را باز کنید. اگر گوشی پرسید، اجازهٔ «نصب از این منبع» را بدهید."
                    Platform.isLinux -> "فایل را باز (extract) کنید و bin/Netino را اجرا کنید. نصب لازم ندارد."
                    else -> "فایل را از حالت فشرده خارج کنید و Netino.exe را اجرا کنید. نصب لازم ندارد."
                })
                append("</p>")
            }
            append("<p class=\"en\">Shared from a friend's computer over the local network; no internet needed. ")
            append("Android: open the file and allow installing from this source. Computer: unpack it and run Netino. The server list imports into Netino, v2rayNG and most clients.</p></body></html>")
        }
    }

    const val PORT = 8686
    private const val PACK = "netino-servers.txt"
    private const val SUMS = "SHA256SUMS.txt"
    private const val IDLE_MS = 20 * 60_000L
}
