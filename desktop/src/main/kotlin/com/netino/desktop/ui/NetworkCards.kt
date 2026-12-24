package com.netino.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.vpn.data.AppSettings
import com.netino.vpn.data.CdnMethod
import com.netino.vpn.data.NetKey
import com.netino.vpn.data.Repository
import com.netino.vpn.data.firewall

/** The phone's network settings: DNS, leaks, the local network, multiplexing, the test address, WireGuard, Cloudflare's path. */

@Composable
internal fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Changes a setting that lives in the core's config: applied at once by reconnecting. */
private fun change(block: (AppSettings) -> AppSettings) { Repository.updateSettings(block); Controller.reapply() }

private val DNS = listOf("https://1.1.1.1/dns-query" to "Cloudflare", "https://dns.quad9.net/dns-query" to "Quad9", "https://dns.google/dns-query" to "Google")
private val TEST_URLS = listOf("https://www.gstatic.com/generate_204" to "Google", "https://cp.cloudflare.com/generate_204" to "Cloudflare")

@Composable
internal fun DnsSettings() {
    val s by Repository.settings.collectAsState()
    Choice(L.t("DNS رمزنگاری‌شده (DoH داخل تونل)", "Encrypted DNS (DoH inside the tunnel)"), DNS, s.dns) { v -> change { it.copy(dns = v) } }
    Note(L.t("پرس‌وجوی نام سایت‌ها رمزنگاری‌شده و از راه سرور فرستاده می‌شود؛ اینترنت شما آن‌ها را نمی‌بیند.",
        "Site names are looked up encrypted and through the server: your internet provider doesn't see them."))
    Toggle(L.t("جلوگیری از نشت IPv6", "Block IPv6 leaks"), L.t("سایت‌ها فقط با آدرس IPv4 باز می‌شوند", "Sites are opened by their IPv4 address only"),
        s.blockIpv6Leak) { v -> change { it.copy(blockIpv6Leak = v) } }
    Toggle(L.t("دور زدن شبکهٔ محلی", "Bypass the local network"), L.t("چاپگر، مودم و دستگاه‌های همین شبکه مستقیم در دسترس‌اند", "Printers, the router and devices on this network are reached directly"),
        s.bypassLan) { v -> change { it.copy(bypassLan = v) } }
}

@Composable
internal fun TuneSettings() {
    val s by Repository.settings.collectAsState()
    Toggle(L.t("ترکیب اتصال‌ها (Mux)", "Multiplexing (Mux)"),
        L.t("چند اتصال از یک اتصال به سرور رد می‌شوند. فقط اگر باز شدن صفحه‌ها کند است امتحان کنید؛ همهٔ سرورها پشتیبانی نمی‌کنند.",
            "Several connections share one connection to the server. Try it only if pages open slowly; not every server supports it."),
        s.mux) { v -> change { it.copy(mux = v) } }
    Choice(L.t("آدرس تست تأخیر", "Latency test address"), TEST_URLS, s.testUrl) { v -> change { it.copy(testUrl = v) } }
    Toggle(L.t("بررسی آی‌پی خروجی", "Check the exit address"),
        L.t("بعد از اتصال، از داخل VPN از ipwho.is (یا کلودفلر) پرسیده می‌شود چه آی‌پی‌ای می‌بیند", "After connecting, ipwho.is (or Cloudflare) is asked through the VPN which address it sees"),
        s.exitCheck) { v -> Repository.updateSettings { it.copy(exitCheck = v) }; if (v && Controller.isActive) Controller.measureExit() }
}

@Composable
internal fun WireGuardSettings() {
    val s by Repository.settings.collectAsState()
    Choice("MTU", listOf("0" to L.t("خودکار", "Auto"), "1280" to "1280", "1380" to "1380", "1420" to "1420"), s.wgMtu.toString()) { v -> change { it.copy(wgMtu = v.toInt()) } }
    Note(L.t("حالت خودکار از MTU خود کانفیگ استفاده می‌کند و اگر نداشت ۱۲۸۰. اگر وایرگارد وصل می‌شود ولی صفحه‌ها باز نمی‌شوند، عدد کمتری انتخاب کنید.",
        "Auto uses the config's MTU, or 1280 if it has none. Lower it if WireGuard connects but pages don't load."))
    Toggle(L.t("نویز وایرگارد", "WireGuard noise"), L.t("چند بستهٔ تصادفی قبل از هندشیک تا وایرگارد شناسایی نشود", "Random packets before the handshake so WireGuard isn't recognised"),
        s.wgNoise) { v -> change { it.copy(wgNoise = v) } }
    Note(L.t("فایل‌های ‎.conf و ‎.zip را در صفحهٔ سرورها از «افزودن» وارد کنید.", "Import .conf and .zip files with Add on the Servers page."))
}

internal fun cdnLabel(m: CdnMethod?): String = when (m) {
    null -> L.t("خودکار (تشخیص برای هر شبکه)", "Auto (detect per network)")
    CdnMethod.PLAIN -> L.t("همان تنظیمات کانفیگ", "As in the config")
    CdnMethod.ECH -> L.t("ECH (نام سایت پنهان)", "ECH (hidden site name)")
    CdnMethod.IPV6 -> "IPv6"
    CdnMethod.IPV6_FF -> "IPv6 + F&F"
    CdnMethod.FF -> L.t("F&F (رکورد خالی + سایفر پایتون)", "F&F (empty record + Python ciphers)")
}

private fun firewallName(m: CdnMethod) = when (m.firewall()) {
    "mci" -> L.t("فایروال نوع همراه اول", "MCI-type firewall")
    "irancell" -> L.t("فایروال نوع ایرانسل", "Irancell-type firewall")
    else -> null
}

/** How CDN and Worker configs reach Cloudflare: chosen by hand, or found by testing every method on this network. */
@Composable
internal fun CdnPath(onMessage: (String) -> Unit) {
    val s by Repository.settings.collectAsState()
    val search by Controller.search.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    Note(L.t("کانفیگ‌های CDN و ورکر از چه راهی از فایروال رد شوند. خودکار: همهٔ روش‌ها روی شبکهٔ شما تست می‌شوند و روشی که کار کند برای همان شبکه به خاطر سپرده می‌شود.",
        "How CDN and Worker configs reach Cloudflare through the firewall. Auto tests every method on your network and remembers the one that works."))
    Column {
        (listOf<CdnMethod?>(null) + CdnMethod.entries).forEach { m ->
            val on = s.cdnForced == m
            Row(Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton) { change { it.copy(cdnForced = m) } }.heightIn(min = 40.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RadioButton(on, onClick = null)
                Text(cdnLabel(m) + (m?.let(::firewallName)?.let { " • $it" } ?: ""), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    val detected = s.cdnByNet[NetKey.current]
    if (s.cdnForced == null) Text(when (detected) {
        null -> L.t("هنوز روی این شبکه بررسی نشده", "Not checked on this network yet")
        CdnMethod.PLAIN -> L.t("این شبکه: کانفیگ‌های کلودفلر محدودیتی ندارند", "This network: no restriction for Cloudflare configs")
        else -> L.t("این شبکه: ", "This network: ") + cdnLabel(detected)
    }, style = MaterialTheme.typography.bodyMedium)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilledTonalButton(enabled = search == null, onClick = {
            busy = true; result = ""
            Controller.detectCdn { n, o ->
                busy = false
                result = when {
                    n == 0 -> L.t("کانفیگ کلودفلری برای تست نیست. یک کانفیگ CDN یا ورکر اضافه کنید یا لیست رایگان را آپدیت کنید.",
                        "No Cloudflare configs to test with. Add a CDN / Worker config or update the free list.")
                    o == null -> L.t("الان هیچ روشی روی این شبکه رد نشد", "No method got through on this network right now")
                    else -> L.t("بهترین: ", "Best: ") + cdnLabel(o.method) + "\n" + CdnMethod.entries.joinToString("\n") { m ->
                        cdnLabel(m) + ": " + localDigits("${o.working[m] ?: 0}/${o.tested}") + (o.medianMs[m]?.let { " • " + localDigits("$it") + " ms" } ?: "")
                    }
                }
                if (n > 0 && o != null) { onMessage(L.t("مسیر کلودفلر این شبکه پیدا شد", "Found this network's Cloudflare path")); Controller.reapply() }
            }
        }) { Text(L.t("تشخیص الان", "Detect now")) }
        // Cancelled from elsewhere (another connect): the search is gone, and so is this
        if (busy && search != null) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
    }
    if (result.isNotEmpty()) Note(result)
}
