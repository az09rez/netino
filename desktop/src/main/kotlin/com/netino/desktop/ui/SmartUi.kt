package com.netino.desktop.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.netino.desktop.ConnState
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.desktop.Traffic
import com.netino.desktop.ui.NIcons
import com.netino.vpn.core.DataCap
import com.netino.vpn.core.Warp
import com.netino.vpn.data.CapPeriod
import com.netino.vpn.data.DailyUsage
import com.netino.vpn.data.Repository
import com.netino.vpn.data.Server
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

// ---------------------------------------------------------------- dropped: the automatic reconnect

/** The connection dropped on its own: which try is next and in how many seconds. */
@Composable
fun ReconnectBanner() {
    val rc by Controller.reconnect.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(rc) { while (rc != null) { now = System.currentTimeMillis(); delay(500) } }
    val text = rc?.let { r ->
        val secs = ((r.at - now + 999) / 1000).coerceAtLeast(0)
        if (secs > 0) L.t("اتصال قطع شد · تلاش %1\$s از %2\$s تا %3\$s ثانیهٔ دیگر", "Connection dropped · try %1\$s of %2\$s in %3\$s s").format(localDigits("${r.attempt}"), localDigits("${r.max}"), localDigits("$secs"))
        else L.t("اتصال قطع شد · تلاش %1\$s از %2\$s…", "Connection dropped · try %1\$s of %2\$s…").format(localDigits("${r.attempt}"), localDigits("${r.max}"))
    }.orEmpty()
    Banner(rc != null, BannerKind.WARN, NIcons.Refresh, text, L.t("انصراف", "Cancel")) { Controller.cancelSearch() }
}

// ---------------------------------------------------------------- where traffic leaves + quality

/** The address the internet sees, measured through the tunnel; opened, the connection's measured quality. */
@Composable
fun ExitCard() {
    val cs = MaterialTheme.colorScheme
    val exit by Controller.exit.collectAsState()
    val busy by Controller.exitBusy.collectAsState()
    val health by Controller.health.collectAsState()
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(onClick = { open = !open }, shape = MaterialTheme.shapes.large, color = cs.surfaceContainer,
        modifier = Modifier.fillMaxWidth().animateContentSize(LocalMotion.current.spec(Motion.Medium))) {
        Column {
            Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val e = exit
                if (e?.countryCode != null) CountryChip(e.countryCode!!)
                else Icon(NIcons.Public, null, tint = cs.primary)
                Column(Modifier.weight(1f)) {
                    Text(L.t("ترافیک از اینجا بیرون می‌رود", "Traffic leaves from here"), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    if (e == null) Text((if (busy) L.t("در حال سنجش آی‌پی خروجی…", "Measuring the exit address…") else L.t("آی‌پی خروجی سنجیده نشده", "Exit address not measured")), style = MaterialTheme.typography.bodyMedium)
                    else {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(e.ip, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        listOfNotNull(e.city, e.country).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                health?.let { QualityBars(it.score) }
                Icon(if (open) NIcons.ExpandLess else NIcons.ExpandMore, null, tint = cs.onSurfaceVariant)
            }
            if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                exit?.isp?.let { Detail(L.t("ارائه‌دهنده", "Provider"), it) }
                health?.let { h ->
                    Detail(L.t("کیفیت", "Quality"), localDigits("${h.score} / 100"))
                    h.latencyMs?.let { Detail(L.t("تأخیر", "Latency"), localDigits("${it.toLong()}") + " ms") }
                    h.jitterMs?.let { Detail(L.t("لرزش", "Jitter"), localDigits("${it.toLong()}") + " ms") }
                    Detail(L.t("بستهٔ گم‌شده", "Loss"), localDigits("${h.lossPct.toInt()}") + "%")
                }
                TextButton(onClick = { Controller.measureExit(force = true) }, enabled = !busy) { Text(L.t("سنجش دوباره", "Measure again")) }
            }
        }
    }
}

/** Windows draws no flag emoji, so the country is its two letters. */
@Composable
private fun CountryChip(code: String) = Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
    Text(code.uppercase(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
}

@Composable
private fun Detail(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

/** Four bars, filled by the 0–100 score. */
@Composable
private fun QualityBars(score: Int) {
    val st = MaterialTheme.status
    val color = when { score >= 70 -> st.good; score >= 40 -> st.warn; else -> st.bad }
    val filled = ((score + 24) / 25).coerceIn(0, 4)
    val cd = L.t("کیفیت %1\$s از ۱۰۰", "Quality %1\$s of 100").format(localDigits("$score"))
    Row(Modifier.semantics { contentDescription = cd }, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        for (i in 0 until 4) Box(Modifier.width(4.dp).height((6 + i * 4).dp).clip(RoundedCornerShape(1.dp))
            .background(if (i < filled) color else MaterialTheme.colorScheme.outlineVariant))
    }
}

// ---------------------------------------------------------------- server finder

/**
 * Real delay of every server of a scope, then the download speed of the best, all as one 0–100 score; a tap
 * connects. Closing it stops the test.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinderSheet(onPick: (Server) -> Unit, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val all by Repository.servers.collectAsState()
    val groups by Repository.groups.collectAsState()
    val found by Controller.found.collectAsState()
    val search by Controller.search.collectAsState()
    val state by Controller.state.collectAsState()
    val reconnect by Controller.reconnect.collectAsState()
    val options = scopeOptions()
    var scope by remember { mutableStateOf("all") }
    val list = remember(all, groups, scope) { Repository.fastestCandidates(scope).filter { it.subscriptionId != Warp.SUB } }
    val ranked = remember(list, found) {
        list.sortedWith(compareByDescending<Server> { found[it.id]?.score ?: -1 }.thenBy { if (it.lastPingMs > 0) it.lastPingMs else Long.MAX_VALUE })
    }
    NetinoSheet({ Controller.cancelSearch(); onDismiss() }) {
        Column(Modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(L.t("سرور یاب", "Server finder"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(L.t("تأخیر واقعی همهٔ سرورها، بعد سرعت دانلود بهترین‌ها؛ همه در یک امتیاز ۰ تا ۱۰۰. برای اتصال روی سرور بزنید.", "The real delay of every server, then the download speed of the best; all in one 0–100 score. Tap one to connect."), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            ChipRow(contentPadding = PaddingValues(horizontal = 16.dp)) {
                items(options, key = { it.first }) { (key, label) ->
                    FilterChip(scope == key, onClick = { scope = key }, elevation = null, label = { Text(label, maxLines = 1) }, shape = RoundedCornerShape(12.dp))
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val p = search
                if (p != null) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text((if (p.stage == 2) L.t("سرعت %1\$s از %2\$s", "Speed %1\$s of %2\$s") else L.t("تأخیر %1\$s از %2\$s", "Delay %1\$s of %2\$s")).format(localDigits("${p.done}"), localDigits("${p.total}")),
                            style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(progress = { if (p.total > 0) p.done.toFloat() / p.total else 0f },
                            modifier = Modifier.fillMaxWidth().height(6.dp), trackColor = cs.primaryContainer, gapSize = 0.dp, drawStopIndicator = {})
                    }
                    TextButton(onClick = { Controller.cancelSearch() }) { Text(L.t("توقف", "Stop")) }
                } else {
                    Text(L.t("%1\$s سرور", "%1\$s servers").format(localDigits("${list.size}")), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Button(onClick = { Controller.runFinder(list) },
                        enabled = list.isNotEmpty() && state !is ConnState.Connecting && reconnect == null) { Text(L.t("شروع تست", "Start the test")) }
                }
            }
            LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                items(ranked, key = { it.id }) { s ->
                    val f = found[s.id]
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(s) }.heightIn(min = 60.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ServerAvatar(s.protocol, 36)
                        Column(Modifier.weight(1f)) {
                            NameText(s.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            f?.downKBps?.let {
                                Text("↓ " + localDigits(formatBits((it * 1024).toLong())), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                        }
                        PingPill(s)
                        ScoreChip(f?.score)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreChip(score: Int?) {
    val st = MaterialTheme.status
    val cs = MaterialTheme.colorScheme
    val (bg, fg) = when {
        score == null -> cs.surfaceContainerHigh to cs.onSurfaceVariant
        score >= 70 -> st.goodContainer to st.goodText
        score >= 40 -> st.warnContainer to st.warnText
        else -> st.badContainer to st.badText
    }
    Box(Modifier.width(44.dp).height(28.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        Text(score?.let { localDigits("$it") } ?: "—", color = fg, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
}

// ---------------------------------------------------------------- data cap

/** The data cap: how much of it is used, its period and size, and whether reaching it disconnects. */
@Composable
fun CapCard(usage: List<DailyUsage>) {
    val s by Repository.settings.collectAsState()
    val cs = MaterialTheme.colorScheme
    val st = MaterialTheme.status
    SectionCard(L.t("سقف مصرف", "Data cap")) {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        DataCap.status(s, usage, today)?.let { c ->
            Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(L.t("%1\$s از %2\$s", "%1\$s of %2\$s").format(localDigits(formatBytes(c.used)), localDigits(formatBytes(c.cap))), style = MaterialTheme.typography.bodyLarge)
                LinearProgressIndicator(progress = { c.fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(8.dp),
                    color = when (c.level) { DataCap.FULL -> st.bad; DataCap.WARN -> st.warn; else -> cs.primary },
                    trackColor = cs.primaryContainer, gapSize = 0.dp, drawStopIndicator = {})
            }
        }
        Segmented(listOf(CapPeriod.OFF to L.t("بدون سقف", "No cap"), CapPeriod.DAY to L.t("روزانه", "Daily"),
            CapPeriod.MONTH to L.t("ماهانه", "Monthly")), s.capPeriod) { v ->
            Repository.updateSettings { it.copy(capPeriod = v, capNotified = "") }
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
            OutlinedTextField(text, { text = it }, label = { Text(L.t("اندازه (گیگابایت)", "Size (GB)")) }, singleLine = true,
                isError = DataCap.parseGb(text) == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
            ToggleRow(L.t("قطع اتصال با پر شدن سقف", "Disconnect when it's reached"), s.capDisconnect, desc = L.t("در ۸۰٪ هشدار می‌دهد. اگر بعد از قطع دوباره وصل شوید، تا دورهٔ بعد دیگر قطع نمی‌کند. ماه، ماه میلادی است.", "Warns at 80%. If you connect again after that, it won't cut off again this period. Months are Gregorian.")) { v ->
                Repository.updateSettings { it.copy(capDisconnect = v) }
            }
        }
    }
}
