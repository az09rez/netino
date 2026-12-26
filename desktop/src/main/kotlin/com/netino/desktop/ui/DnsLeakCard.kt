package com.netino.desktop.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.netino.desktop.ConnState
import com.netino.desktop.Controller
import com.netino.desktop.DnsLeakCheck
import com.netino.desktop.L
import kotlinx.coroutines.launch

/** Which DNS servers see the sites asked for while connected (see [com.netino.vpn.core.DnsLeak]); as on Android. */
@Composable
fun DnsLeakCard() {
    val state by Controller.state.collectAsState()
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<DnsLeakCheck.Outcome?>(null) }
    val connected = state is ConnState.Connected
    val cs = MaterialTheme.colorScheme
    val title = L.t("تست نشت DNS", "DNS leak test")
    SectionCard(title) {
        Text(L.t("نشان می‌دهد هنگام اتصال، کدام سرورهای DNS سایت‌هایی را که باز می‌کنید می‌بینند. فقط DNS رمزنگاری‌شدهٔ شما باید دیده شود، نه DNS اینترنت‌تان.",
            "Shows which DNS servers see the sites you open while connected. Only your encrypted DNS should, not your internet provider's."),
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp, bottom = 8.dp).searchTarget(title))
        when (val o = outcome) {
            is DnsLeakCheck.Outcome.Done -> {
                val leaks = o.result.leaks()
                val (text, color) = when {
                    leaks.isNotEmpty() -> L.t("نشت: %1\$s سرور DNS در ایران سایت‌های شما را می‌بیند", "Leak: %1\$s DNS server in Iran sees your sites")
                        .format(localDigits("${leaks.size}")) to cs.error
                    o.result.dns.isEmpty() -> L.t("هیچ سروری درخواست نداد؛ دوباره امتحان کنید", "No server asked; try again") to cs.onSurfaceVariant
                    else -> L.t("نشتی نیست: فقط DNS رمزنگاری‌شده بیرون از ایران سایت‌ها را می‌بیند", "No leak: only encrypted DNS outside Iran sees your sites") to MaterialTheme.status.good
                }
                Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = color, modifier = Modifier.padding(bottom = 4.dp))
                o.result.dns.forEach { r ->
                    val leak = r in leaks
                    Text(listOfNotNull(r.ip, r.country, r.asn).joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                        color = if (leak) cs.error else cs.onSurface, fontWeight = if (leak) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(vertical = 2.dp))
                }
                o.result.exit?.let { e ->
                    Text(L.t("دیده‌شده از: %1\$s", "Seen from: %1\$s").format(listOfNotNull(e.ip, e.country).joinToString(" · ")),
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
                Spacer(Modifier.size(8.dp))
            }
            DnsLeakCheck.Outcome.NoAnswer -> Text(L.t("سرویس تست جواب نداد. کمی بعد دوباره امتحان کنید.", "The test service didn't answer. Try again in a little while."),
                style = MaterialTheme.typography.bodySmall, color = cs.error, modifier = Modifier.padding(bottom = 8.dp))
            DnsLeakCheck.Outcome.NotConnected, null -> Unit
        }
        FilledTonalButton(
            enabled = connected && !running,
            onClick = {
                running = true
                scope.launch {
                    outcome = DnsLeakCheck.run()
                    running = false
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(bottom = 8.dp),
        ) {
            Text(when {
                running -> L.t("در حال تست…", "Testing…")
                connected -> L.t("شروع تست", "Start the test")
                else -> L.t("اول وصل شوید", "Connect first")
            })
        }
    }
}
