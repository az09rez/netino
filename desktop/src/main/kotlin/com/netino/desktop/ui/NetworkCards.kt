package com.netino.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.vpn.data.CdnMethod
import com.netino.vpn.data.NetKey
import com.netino.vpn.data.Repository
import com.netino.vpn.data.firewall
import kotlinx.coroutines.flow.update

@Composable
internal fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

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

/** One line for the settings row: the path chosen, or what "auto" found on this network. */
internal fun cdnSummary(forced: CdnMethod?, detected: CdnMethod?): String = if (forced != null) cdnLabel(forced) else cdnLabel(null) + " • " + when (detected) {
    null -> L.t("هنوز روی این شبکه بررسی نشده", "Not checked on this network yet")
    CdnMethod.PLAIN -> L.t("این شبکه: کانفیگ‌های کلودفلر محدودیتی ندارند", "This network: no restriction for Cloudflare configs")
    else -> L.t("این شبکه: ", "This network: ") + cdnLabel(detected) + (firewallName(detected)?.let { " ($it)" } ?: "")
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
