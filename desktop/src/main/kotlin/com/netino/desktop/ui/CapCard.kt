package com.netino.desktop.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.netino.desktop.L
import com.netino.vpn.core.DataCap
import com.netino.vpn.data.CapPeriod
import com.netino.vpn.data.DailyUsage
import com.netino.vpn.data.Repository
import kotlinx.coroutines.delay
import java.time.LocalDate

/** The data cap: how much of it is used, its period and size, and whether reaching it disconnects. */
@Composable
fun CapCard(usage: List<DailyUsage>) {
    val s by Repository.settings.collectAsState()
    val cs = MaterialTheme.colorScheme
    val st = MaterialTheme.status
    Card(L.t("سقف مصرف", "Data cap"), NIcons.BarChart) {
        DataCap.status(s, usage, LocalDate.now().toString())?.let { c ->
            Text(L.t("${localDigits(formatBytes(c.used))} از ${localDigits(formatBytes(c.cap))}", "${formatBytes(c.used)} of ${formatBytes(c.cap)}"),
                style = MaterialTheme.typography.bodyLarge)
            LinearProgressIndicator(progress = { c.fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(8.dp),
                color = when (c.level) { DataCap.FULL -> st.bad; DataCap.WARN -> st.warn; else -> cs.primary },
                trackColor = cs.primaryContainer, gapSize = 0.dp, drawStopIndicator = {})
        }
        Choice("", listOf(CapPeriod.OFF.name to L.t("بدون سقف", "No cap"), CapPeriod.DAY.name to L.t("روزانه", "Daily"),
            CapPeriod.MONTH.name to L.t("ماهانه", "Monthly")), s.capPeriod.name) { v ->
            Repository.updateSettings { it.copy(capPeriod = CapPeriod.valueOf(v), capNotified = "") }
        }
        if (s.capPeriod != CapPeriod.OFF) {
            var text by remember { mutableStateOf(DataCap.gbText(s.capMb)) }
            // Applied once typing stops (on the way to "10" there is a "1", which could already be used up), or on
            // leaving the page. A changed cap warns afresh.
            fun apply() {
                val mb = DataCap.parseGb(text) ?: return
                if (mb != Repository.settings.value.capMb) Repository.updateSettings { it.copy(capMb = mb, capNotified = "") }
            }
            LaunchedEffect(text) { delay(1_500); apply() }
            DisposableEffect(Unit) { onDispose { apply() } }
            OutlinedTextField(text, { text = it }, label = { Text(L.t("اندازه (گیگابایت)", "Size (GB)")) }, singleLine = true, isError = DataCap.parseGb(text) == null,
                modifier = Modifier.widthIn(max = 220.dp))
            Toggle(L.t("قطع اتصال با پر شدن سقف", "Disconnect when it's reached"),
                L.t("در ۸۰٪ هشدار می‌دهد. اگر بعد از قطع دوباره وصل شوید، تا دورهٔ بعد دیگر قطع نمی‌کند. ماه، ماه میلادی است.",
                    "Warns at 80%. If you connect again after that, it won't cut off again this period. Months are calendar months."), s.capDisconnect) { v ->
                Repository.updateSettings { it.copy(capDisconnect = v) }
            }
        }
    }
}
