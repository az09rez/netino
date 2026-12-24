package com.netino.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.desktop.LogEvent
import com.netino.desktop.Platform
import com.netino.desktop.Prefs
import com.netino.vpn.core.NetReport
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LogScreen(onMessage: (String) -> Unit) {
    val log by Controller.logs.collectAsState()
    val list = rememberLazyListState()
    val time = SimpleDateFormat("HH:mm:ss", Locale.US)
    val hasApi = remember { com.netino.vpn.core.NetinoApi.base != null }
    var sending by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // The per-network report (same as the Android app's), for sending to support
            OutlinedButton(onClick = {
                Qr.copy(reportText(log))
                onMessage(L.t("گزارش کپی شد", "Report copied"))
            }) { Text(L.t("کپی گزارش شبکه", "Copy network report")) }
            if (hasApi) Button(onClick = { sending = true }) { Text(L.t("ارسال برای سازنده", "Send to developer")) }
        }
        if (sending) SendReportDialog(
            reportText(log),
            onMessage,
        ) { sending = false }
        // Filter: everything, problems only, or connection events; plus a search box
        var filter by remember { mutableStateOf(0) }
        var query by remember { mutableStateOf("") }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            listOf(L.t("همه", "All"), L.t("خطاها", "Problems"), L.t("اتصال", "Connection")).forEachIndexed { i, label ->
                androidx.compose.material3.FilterChip(filter == i, onClick = { filter = i }, elevation = null, label = { Text(label) },
                    leadingIcon = if (filter == i) { { androidx.compose.material3.Icon(NIcons.Check, null, Modifier.size(18.dp)) } } else null)
            }
        }
        SearchField(query, { query = it }, L.t("جست‌وجو در گزارش", "Search the log"), Modifier.fillMaxWidth())
        val shown = log.filter { e ->
            (query.isBlank() || e.text.contains(query, true)) && when (filter) {
                1 -> isProblem(e.text)
                2 -> CONNECTION_WORDS.any { e.text.contains(it, true) }
                else -> true
            }
        }
        // Newest at the bottom: follow it
        LaunchedEffect(shown.size) { if (shown.isNotEmpty()) list.scrollToItem(shown.size - 1) }
        androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (shown.isEmpty()) Text(L.t("چیزی پیدا نشد", "Nothing found"), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            LazyColumn(state = list, contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
                items(shown) { e ->
                    Text(time.format(Date(e.time)) + "  " + e.text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = if (isProblem(e.text)) MaterialTheme.status.badText else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** The per-network report (same as the phone's) with the events under it, for support; no keys or config links in it. */
internal fun reportText(log: List<LogEvent>): String {
    val time = SimpleDateFormat("HH:mm:ss", Locale.US)
    return NetReport.text(listOf("Netino for ${Platform.nameEn} ${System.getProperty("jpackage.app-version") ?: "dev"}", "Xray ${com.netino.vpn.core.XrayCore.version}",
        "Mode: " + if (Prefs.tunMode) "full tunnel" else "proxy")) + "\n\n" + log.joinToString("\n") { time.format(Date(it.time)) + "  " + it.text }
}

private val PROBLEM_WORDS = listOf("error", "failed", "✗", "خطا", "ناموفق", "نشد", "stopped", "didn't", "not answering", "جواب نداد", "جواب نمی‌دهد")
private val CONNECTION_WORDS = listOf("connect", "وصل", "قطع", "اتصال", "switch", "عوض", "network", "شبکه", "woke", "بیدار", "tunnel", "تونل", "proxy", "پراکسی")

private fun isProblem(text: String) = PROBLEM_WORDS.any { text.contains(it, true) }

/** The report to the developer (Netino's service forwards it to Telegram), with an optional note and contact. */
@Composable
private fun SendReportDialog(report: String, onMessage: (String) -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    AppDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(L.t("ارسال گزارش برای سازندهٔ نتینو", "Send the report to Netino's developer")) },
        text = {
            Column(Modifier.widthIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(note, { note = it }, label = { Text(L.t("چه اتفاقی افتاد؟ (اختیاری)", "What happened? (optional)")) }, minLines = 3, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(contact, { contact = it }, singleLine = true, label = { Text(L.t("آیدی تلگرام یا ایمیل برای جواب (اختیاری)", "Telegram ID or email for a reply (optional)")) }, modifier = Modifier.fillMaxWidth())
                Text(L.t("در گزارش هیچ کلید یا لینک کانفیگی نیست؛ فقط رفتار شبکه و رویدادهای اتصال.", "The report has no keys or config links: only how the network behaved and connection events."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    val r = com.netino.vpn.core.NetinoApi.sendIssue(report, note, contact, com.netino.desktop.Platform.nameEn + " " + (System.getProperty("jpackage.app-version") ?: "dev"))
                    busy = false
                    if (r.isSuccess) { onMessage(L.t("فرستاده شد. ممنون!", "Sent. Thank you!")); onDismiss() }
                    else onMessage(L.t("فرستاده نشد: ${r.exceptionOrNull()?.message}", "Couldn't send: ${r.exceptionOrNull()?.message}"))
                }
            }) { Text(if (busy) L.t("در حال ارسال…", "Sending…") else L.t("ارسال", "Send")) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(L.t("انصراف", "Cancel")) } },
    )
}
