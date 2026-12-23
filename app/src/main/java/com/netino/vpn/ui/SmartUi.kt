package com.netino.vpn.ui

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.netino.vpn.R
import com.netino.vpn.core.DataCap
import com.netino.vpn.core.Warp
import com.netino.vpn.data.CapPeriod
import com.netino.vpn.data.DailyUsage
import com.netino.vpn.data.Repository
import com.netino.vpn.data.Server
import com.netino.vpn.service.VpnController
import com.netino.vpn.service.VpnState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------- dropped: the automatic reconnect

/** The connection dropped on its own: which try is next and in how many seconds. */
@Composable
fun ReconnectBanner() {
    val rc by VpnController.reconnect.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(rc) { while (rc != null) { now = System.currentTimeMillis(); delay(500) } }
    val text = rc?.let { r ->
        val secs = ((r.at - now + 999) / 1000).coerceAtLeast(0)
        if (secs > 0) stringResource(R.string.reconnect_in, localDigits("${r.attempt}"), localDigits("${r.max}"), localDigits("$secs"))
        else stringResource(R.string.reconnect_now, localDigits("${r.attempt}"), localDigits("${r.max}"))
    }.orEmpty()
    Banner(rc != null, BannerKind.WARN, Icons.Outlined.Refresh, text, stringResource(R.string.cancel)) { VpnController.disconnect() }
}

// ---------------------------------------------------------------- where traffic leaves + quality

/** The address the internet sees, measured through the tunnel; opened, the connection's measured quality. */
@Composable
fun ExitCard() {
    val cs = MaterialTheme.colorScheme
    val exit by VpnController.exit.collectAsStateWithLifecycle()
    val busy by VpnController.exitBusy.collectAsStateWithLifecycle()
    val health by VpnController.health.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    Surface(onClick = { open = !open }, shape = MaterialTheme.shapes.large, color = cs.surfaceContainer,
        modifier = Modifier.fillMaxWidth().animateContentSize(LocalMotion.current.spec(Motion.Medium))) {
        Column {
            Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val e = exit
                if (e?.countryCode != null) Text(e.flag, style = MaterialTheme.typography.titleLarge)
                else Icon(Icons.Outlined.Public, null, tint = cs.primary)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.exit_title), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    if (e == null) Text(stringResource(if (busy) R.string.exit_measuring else R.string.exit_unknown), style = MaterialTheme.typography.bodyMedium)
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
                Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = cs.onSurfaceVariant)
            }
            if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                exit?.isp?.let { Detail(stringResource(R.string.exit_isp), it) }
                health?.let { h ->
                    Detail(stringResource(R.string.quality), localDigits("${h.score} / 100"))
                    h.latencyMs?.let { Detail(stringResource(R.string.latency), localDigits("${it.toLong()}") + " ms") }
                    h.jitterMs?.let { Detail(stringResource(R.string.jitter), localDigits("${it.toLong()}") + " ms") }
                    Detail(stringResource(R.string.loss), localDigits("${h.lossPct.toInt()}") + "%")
                }
                TextButton(onClick = { VpnController.measureExit(force = true) }, enabled = !busy) { Text(stringResource(R.string.exit_again)) }
            }
        }
    }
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
    val cd = stringResource(R.string.quality_cd, localDigits("$score"))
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
    val all by Repository.servers.collectAsStateWithLifecycle()
    val subs by Repository.subscriptions.collectAsStateWithLifecycle()
    val groups by Repository.groups.collectAsStateWithLifecycle()
    val found by VpnController.found.collectAsStateWithLifecycle()
    val search by VpnController.search.collectAsStateWithLifecycle()
    val state by VpnController.state.collectAsStateWithLifecycle()
    val reconnect by VpnController.reconnect.collectAsStateWithLifecycle()
    val options = scopeOptions(subs, groups)
    var scope by remember { mutableStateOf("all") }
    val list = remember(all, groups, scope) { Repository.fastestCandidates(scope).filter { it.subscriptionId != Warp.SUB } }
    val ranked = remember(list, found) {
        list.sortedWith(compareByDescending<Server> { found[it.id]?.score ?: -1 }.thenBy { if (it.lastPingMs > 0) it.lastPingMs else Long.MAX_VALUE })
    }
    ModalBottomSheet(onDismissRequest = { VpnController.stopFinder(); onDismiss() }, containerColor = if (isDarkSurface()) cs.surfaceContainer else cs.background) {
        Column(Modifier.navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.finder), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.finder_desc), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(options, key = { it.first }) { (key, label) ->
                    FilterChip(scope == key, onClick = { scope = key }, label = { Text(label, maxLines = 1) }, shape = RoundedCornerShape(12.dp))
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val p = search
                if (p != null) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(if (p.stage == 2) R.string.finder_speed else R.string.finder_delay, localDigits("${p.done}"), localDigits("${p.total}")),
                            style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(progress = { if (p.total > 0) p.done.toFloat() / p.total else 0f },
                            modifier = Modifier.fillMaxWidth().height(6.dp), trackColor = cs.primaryContainer, gapSize = 0.dp, drawStopIndicator = {})
                    }
                    TextButton(onClick = { VpnController.stopFinder() }) { Text(stringResource(R.string.stop)) }
                } else {
                    Text(stringResource(R.string.finder_count, localDigits("${list.size}")), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Button(onClick = { VpnController.runFinder(list) },
                        enabled = list.isNotEmpty() && state !is VpnState.Connecting && reconnect == null) { Text(stringResource(R.string.finder_start)) }
                }
            }
            LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                items(ranked, key = { it.id }) { s ->
                    val f = found[s.id]
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(s) }.heightIn(min = 60.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ServerAvatar(s.protocol, 36)
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            f?.downKBps?.let {
                                Text("↓ " + localDigits(formatBits(it * 1024)), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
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
    val s by Repository.settings.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val st = MaterialTheme.status
    SectionCard(stringResource(R.string.cap_title)) {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        DataCap.status(s, usage, today)?.let { c ->
            Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.cap_used, localDigits(formatBytes(c.used)), localDigits(formatBytes(c.cap))), style = MaterialTheme.typography.bodyLarge)
                LinearProgressIndicator(progress = { c.fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(8.dp),
                    color = when (c.level) { DataCap.FULL -> st.bad; DataCap.WARN -> st.warn; else -> cs.primary },
                    trackColor = cs.primaryContainer, gapSize = 0.dp, drawStopIndicator = {})
            }
        }
        Segmented(listOf(CapPeriod.OFF to stringResource(R.string.cap_off), CapPeriod.DAY to stringResource(R.string.cap_day),
            CapPeriod.MONTH to stringResource(R.string.cap_month)), s.capPeriod) { v ->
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
            OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.cap_size)) }, singleLine = true,
                isError = DataCap.parseGb(text) == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
            ToggleRow(stringResource(R.string.cap_disconnect), s.capDisconnect, desc = stringResource(R.string.cap_disconnect_desc)) { v ->
                Repository.updateSettings { it.copy(capDisconnect = v) }
            }
        }
    }
}
