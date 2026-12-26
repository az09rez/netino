package com.netino.desktop

import com.netino.vpn.core.DnsLeak
import com.netino.vpn.core.LocalRoutes
import com.netino.vpn.service.XrayVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * The Android app's DNS leak test on the desktop: [DnsLeak] on the running connection. The look-ups go to the
 * core's DNS test port, so they take the same way as a program's DNS (the port 53 rule -> Xray's DNS module ->
 * encrypted DNS through the proxy); the two requests to bash.ws go through the connection's probe, so a
 * filtered bash.ws still answers.
 */
object DnsLeakCheck {
    sealed interface Outcome {
        data class Done(val result: DnsLeak.Result) : Outcome
        /** Not connected (or the connection has no test port). */
        data object NotConnected : Outcome
        /** bash.ws didn't answer, or answered something else. */
        data object NoAnswer : Outcome
    }

    suspend fun run(): Outcome = withContext(Dispatchers.IO) {
        val ep = LocalRoutes.tunnel() ?: return@withContext Outcome.NotConnected
        val port = XrayVpnService.dnsTestPort ?: return@withContext Outcome.NotConnected
        val http = LocalRoutes.via(OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build(), ep)
        fun get(url: String): String? = runCatching {
            http.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()).execute()
                .use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull()
        val id = DnsLeak.validId(get(DnsLeak.ID_URL)) ?: return@withContext Outcome.NoAnswer
        coroutineScope { DnsLeak.names(id).map { name -> async { lookUp(name, port) } }.awaitAll() }
        // bash.ws lists the servers a moment after they asked
        delay(1_000)
        val result = get(DnsLeak.resultUrl(id))?.let(DnsLeak::parse) ?: return@withContext Outcome.NoAnswer
        if (result.dns.isEmpty() && result.exit == null) Outcome.NoAnswer else Outcome.Done(result)
    }

    /** One query to the DNS test port; the answer itself doesn't matter, only who asked bash.ws for the name. */
    private fun lookUp(name: String, port: Int) = runCatching {
        DatagramSocket().use { sock ->
            sock.soTimeout = 4_000
            val q = DnsLeak.query(name)
            sock.send(DatagramPacket(q, q.size, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port))
            val buf = ByteArray(1500)
            try { sock.receive(DatagramPacket(buf, buf.size)) } catch (_: SocketTimeoutException) { }
        }
    }
}
