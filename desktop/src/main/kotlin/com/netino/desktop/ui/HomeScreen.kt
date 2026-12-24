package com.netino.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netino.desktop.ConnState
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.desktop.Platform
import com.netino.desktop.Prefs
import com.netino.desktop.SearchProgress
import com.netino.desktop.Win
import com.netino.vpn.core.NationalNet
import com.netino.vpn.data.Repository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The home page is one centered column, never wider than this. */
private val HOME_MAX = 560.dp

@Composable
fun HomeScreen(onMessage: (String) -> Unit) {
    val state by Controller.state.collectAsState()
    val search by Controller.search.collectAsState()
    val rescue by Controller.rescue.collectAsState()
    val settings by Repository.settings.collectAsState()
    val update by com.netino.desktop.Updater.state.collectAsState()
    val idle = state is ConnState.Disconnected || state is ConnState.Error
    var netState by remember { mutableStateOf<NationalNet.State?>(null) }
    LaunchedEffect(idle) { if (idle) netState = NationalNet.check() }
    val stuck by Controller.killStuck.collectAsState()
    val held by Controller.proxyHeld.collectAsState()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewport = maxHeight
        // Centered both ways, and no wider than HOME_MAX: on a full-screen window the cards don't stretch edge to edge
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = HOME_MAX).fillMaxWidth().heightIn(min = viewport).padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
            // ---- notices ----
            val u = update
            val updateText = when (u) {
                is com.netino.desktop.Updater.State.Available -> L.t("نسخهٔ ${localDigits(u.release.version)} آماده است", "Version ${u.release.version} is available")
                is com.netino.desktop.Updater.State.Downloading -> L.t("دانلود نسخهٔ ${localDigits(u.release.version)}… ${localDigits("${(u.progress * 100).toInt()}")}٪",
                    "Downloading ${u.release.version}… ${(u.progress * 100).toInt()}%")
                is com.netino.desktop.Updater.State.Ready -> L.t("نسخهٔ ${localDigits(u.release.version)} دانلود و بررسی شد", "Version ${u.release.version} downloaded and verified")
                else -> null
            }
            val updScope = rememberCoroutineScope()
            Banner(updateText != null, BannerKind.INFO, NIcons.SystemUpdate, updateText.orEmpty(),
                when (u) {
                    is com.netino.desktop.Updater.State.Available -> L.t("به‌روزرسانی", "Update")
                    is com.netino.desktop.Updater.State.Ready -> L.t("نصب", "Install")
                    else -> null
                }) {
                when (u) {
                    is com.netino.desktop.Updater.State.Available -> updScope.launch { com.netino.desktop.Updater.download(u.release) }
                    is com.netino.desktop.Updater.State.Ready -> if (com.netino.desktop.Updater.install(u.file)) { Controller.shutdown(); kotlin.system.exitProcess(0) }
                    else -> {}
                }
            }
            // Dropped on its own: the automatic reconnect, with its countdown
            val rc by Controller.reconnect.collectAsState()
            var nowRc by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(rc) { while (rc != null) { nowRc = System.currentTimeMillis(); delay(500) } }
            Banner(rc != null, BannerKind.WARN, NIcons.Refresh,
                rc?.let { r ->
                    val secs = ((r.at - nowRc + 999) / 1000).coerceAtLeast(0)
                    L.t("اتصال قطع شد · تلاش دوباره ${localDigits("${r.attempt}")} از ${localDigits("${r.max}")}", "Connection dropped · retry ${r.attempt} of ${r.max}") +
                        if (secs > 0) L.t(" تا ${localDigits("$secs")} ثانیهٔ دیگر", " in $secs s") else L.t(" …", " …")
                }.orEmpty(), L.t("لغو", "Cancel")) { Controller.cancelSearch() }
            Banner(idle && netState == NationalNet.State.NATIONAL, BannerKind.WARN, NIcons.PublicOff,
                L.t("فقط سایت‌های ایرانی باز می‌شوند: اینترنت ملی", "Only Iranian sites open: national internet"), L.t("اتصال ویژه", "Connect")) {
                Controller.connectNational { if (!it) onMessage(L.t("هیچ راهی وصل نشد", "Nothing got through")) }
            }
            Banner(state !is ConnState.Connected && (stuck || held || com.netino.desktop.KillSwitch.active), BannerKind.BAD, NIcons.Warning,
                if (stuck) L.t("قطع امن اینترنت را بسته نگه داشته و بدون دسترسی ادمین باز نمی‌شود.", "The kill switch is blocking the internet and needs administrator rights to release.")
                else L.t("قطع امن روشن است: تا وصل شدن دوباره یا زدن «باز کردن»، اینترنت بسته است.", "Kill switch on: the internet is blocked until it reconnects or you release it."),
                if (stuck) L.t("اجرا به‌عنوان ادمین", "Run as administrator") else L.t("باز کردن", "Release"),
            ) { if (stuck) Controller.restartToRelease() else Controller.disconnect() }

            ConnectPanel(state, search, rescue, Modifier.fillMaxWidth())
            SideColumn(state, search, rescue, idle, onMessage)
            Text(L.t("Ctrl+Enter اتصال یا قطع · Ctrl+K جست‌وجو در همه‌جا", "Ctrl+Enter connect or disconnect · Ctrl+K search everywhere"),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        }
    }

    // Asked once, when Netino's service exists: anonymous results of the free list
    val hasApi = remember { com.netino.vpn.core.NetinoApi.base != null }
    if (hasApi && settings.shareResults == null) androidx.compose.material3.AlertDialog(
        onDismissRequest = {},
        title = { Text(L.t("به بهتر شدن لیست رایگان کمک می‌کنید؟", "Help improve the free list?")) },
        text = { Text(L.t("نتینو می‌تواند روزی یک بار بفرستد که کدام کانفیگ‌های رایگان روی شبکهٔ شما کار کردند: برای هر کانفیگ فقط یک کد کوتاه و اینکه وصل شد یا نه؛ نه IP، نه اطلاعات شخصی، نه سایت‌هایی که می‌روید. سرویس فقط از روی اتصال می‌فهمد از کدام اپراتور است، تا کسانی که روی همان اپراتورند اول کانفیگ‌های سالم را بگیرند. در «ابزارها» قابل تغییر است.",
            "Netino can send, once a day, which free configs worked on your network: a short code for each config and whether it connected, nothing else (no IP, personal data or browsing). The service only reads which ISP the connection comes from, so people on the same ISP get working configs first. You can change this in Tools.")) },
        confirmButton = { androidx.compose.material3.Button(onClick = { Repository.updateSettings { it.copy(shareResults = true) } }) { Text(L.t("بله، می‌فرستم", "Yes, share")) } },
        dismissButton = { TextButton(onClick = { Repository.updateSettings { it.copy(shareResults = false) } }) { Text(L.t("نه", "No")) } },
    )
}

private fun searchFraction(p: SearchProgress?): Float {
    p ?: return 0f
    val f = if (p.total > 0) p.done.toFloat() / p.total else 0.3f
    return if (p.stage >= Controller.STAGE_WARP) ((p.stage - Controller.STAGE_WARP - 1) + f) / 3f else (p.stage + f) / 4f
}

/** The big button, what it's doing, live numbers and the connection type (system proxy / full tunnel). */
@Composable
private fun ConnectPanel(state: ConnState, search: SearchProgress?, rescue: Int, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val st = MaterialTheme.status
    val look = when {
        search != null -> ConnectLook.SEARCHING
        state is ConnState.Connected -> ConnectLook.CONNECTED
        state is ConnState.Connecting -> ConnectLook.CONNECTING
        state is ConnState.Error -> ConnectLook.ERROR
        else -> ConnectLook.OFF
    }
    val title = when (look) {
        ConnectLook.CONNECTED -> L.t("متصل و امن", "Connected and secure")
        ConnectLook.CONNECTING -> L.t("در حال اتصال…", "Connecting…")
        ConnectLook.SEARCHING -> L.t("در حال جست‌وجو…", "Searching…")
        ConnectLook.ERROR -> L.t("اتصال برقرار نشد", "Couldn't connect")
        ConnectLook.OFF -> L.t("متصل نیست", "Not connected")
    }
    val titleColor = when (look) {
        ConnectLook.CONNECTED -> st.goodText
        ConnectLook.CONNECTING, ConnectLook.SEARCHING -> st.warnText
        ConnectLook.ERROR -> st.badText
        ConnectLook.OFF -> cs.onSurface
    }
    Column(modifier.padding(vertical = 8.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ConnectButton(look, if (Controller.isActive) L.t("قطع اتصال", "Disconnect") else L.t("اتصال", "Connect"), title,
                searchFraction(search)) { Controller.toggle() }
            Text(title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp), fontWeight = FontWeight.Bold, color = titleColor,
                modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
            when (val s = state) {
                is ConnState.Connected -> {
                    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                    LaunchedEffect(s.since) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(localDigits(formatDuration(now - s.since)), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp,
                            fontFeatureSettings = "tnum"), fontWeight = FontWeight.Bold, color = cs.onSurfaceVariant)
                    }
                }
                else -> Text(
                    when {
                        search != null -> stageText(search, rescue)
                        s is ConnState.Error -> s.message
                        s is ConnState.Connecting -> s.server.name
                        else -> L.t("برای اتصال کلیک کنید", "Click to connect") + if (Prefs.hotkey) " · Ctrl+Alt+N" else ""
                    },
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            ModePicker(Modifier.padding(top = 14.dp))
        }
    }
}

@Composable
private fun LiveTile(label: String, value: String, modifier: Modifier) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest.let {
        if (isDarkSurface()) MaterialTheme.colorScheme.surfaceContainerHigh else it }, modifier = modifier) {
        Column(Modifier.padding(10.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontFeatureSettings = "tnum"), fontWeight = FontWeight.Bold,
                maxLines = 1)
        }
    }
}

/** Bits per second, as speed tests and ISPs say it. */
internal fun formatBits(bytesPerSec: Long): String {
    val bits = bytesPerSec * 8.0
    return localDigits(when {
        bits >= 1_000_000 -> "%.1f Mbps".format(java.util.Locale.US, bits / 1_000_000)
        bits >= 1_000 -> "%.0f Kbps".format(java.util.Locale.US, bits / 1_000)
        else -> "%.0f bps".format(java.util.Locale.US, bits)
    })
}

/** System proxy or full tunnel, right under the button (without administrator rights the tunnel asks to restart as one). */
@Composable
private fun ModePicker(modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    val tun by Prefs.tunFlow.collectAsState()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(L.t("نوع اتصال", "Connection type"), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).border(1.dp, cs.outline, RoundedCornerShape(22.dp))) {
            listOf(false to (L.t("پراکسی سیستم", "System proxy") to NIcons.Public), true to (L.t("تونل کامل", "Full tunnel") to NIcons.ShieldPerson))
                .forEach { (value, p) ->
                    val (label, icon) = p
                    val on = tun == value
                    Row(
                        Modifier.weight(1f).heightIn(min = 44.dp).background(if (on) cs.primaryContainer else Color.Transparent)
                            .selectable(on, role = Role.RadioButton) { Controller.setTunnel(value) },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    ) {
                        Icon(icon, null, Modifier.size(18.dp), tint = if (on) cs.onPrimaryContainer else cs.onSurface)
                        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (on) cs.onPrimaryContainer else cs.onSurface, maxLines = 1)
                    }
                }
        }
        Text(
            if (tun) L.t("همهٔ برنامه‌ها، حتی بازی‌ها و تلگرام دسکتاپ · با دسترسی ادمین", "Every program, games and desktop apps too · needs administrator")
            else L.t("مرورگرها و بیشتر برنامه‌ها · بدون نیاز به ادمین", "Browsers and most programs · no administrator needed"),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = cs.onSurfaceVariant, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** The server that last connected, and when, with "reconnect" (shown while disconnected). */
@Composable
private fun LastConnectionCard() {
    val servers by Repository.servers.collectAsState()
    val (id, at) = Prefs.lastConnection.split('|').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1)?.toLongOrNull() ?: 0L) }
    val server = servers.firstOrNull { it.id == id } ?: return
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(24.dp), color = Color.Transparent, border = BorderStroke(1.dp, cs.outlineVariant), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(NIcons.History, null, tint = cs.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(L.t("آخرین اتصال", "Last connection") + (if (at > 0) " · " + ago(at) else ""), style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant, maxLines = 1)
                Text(server.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            androidx.compose.material3.FilledTonalButton(onClick = { Controller.connect(server) }, modifier = Modifier.heightIn(min = 40.dp)) {
                Text(L.t("اتصال دوباره", "Reconnect"), fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

/** "5 minutes ago", "yesterday", … in the app's language. */
private fun ago(at: Long): String {
    val min = ((System.currentTimeMillis() - at) / 60_000).coerceAtLeast(0)
    return when {
        min < 1 -> L.t("همین الان", "just now")
        min < 60 -> L.t("${localDigits("$min")} دقیقه پیش", "$min min ago")
        min < 24 * 60 -> L.t("${localDigits("${min / 60}")} ساعت پیش", "${min / 60} h ago")
        min < 48 * 60 -> L.t("دیروز", "yesterday")
        else -> L.t("${localDigits("${min / (24 * 60)}")} روز پیش", "${min / (24 * 60)} days ago")
    }
}

/** Current server, the search, the connection's details, and the other ways to connect. */
@Composable
private fun SideColumn(state: ConnState, search: SearchProgress?, rescue: Int, idle: Boolean, onMessage: (String) -> Unit) {
    ServerCard()
    if (idle && search == null) LastConnectionCard()
    search?.let { p ->
        val warp = p.stage >= Controller.STAGE_WARP
        val steps = if (warp) 3 else 4
        val cur = if (warp) p.stage - Controller.STAGE_WARP - 1 else p.stage
        ProgressCard(stageText(p, rescue), steps, cur.coerceIn(0, steps - 1), if (p.total > 0) p.done.toFloat() / p.total else null) { Controller.cancelSearch() }
    }
    if (state is ConnState.Connected) ConnectionDetails()
    // The other ways to connect, while not connected (search everywhere has them all the time)
    if (state !is ConnState.Connected && search == null) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.FilledTonalButton(
                onClick = { Controller.connectFastest { onMessage(L.t("هیچ سروری جواب نداد", "No server answered")) } },
                shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) {
                Icon(NIcons.Speed, null); Spacer(Modifier.width(6.dp))
                Text(L.t("سریع‌ترین", "Fastest") + " • " + scopeLabel(), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            }
            ScopeButton()
            androidx.compose.material3.Button(
                onClick = { Controller.connectWarp { if (!it) onMessage(L.t("WARP وصل نشد", "WARP didn't connect")) } },
                shape = RoundedCornerShape(16.dp), modifier = Modifier.heightIn(min = 48.dp),
            ) { Icon(NIcons.Bolt, null); Spacer(Modifier.width(6.dp)); Text("WARP", fontWeight = FontWeight.SemiBold) }
        }
        // Last resort, once the usual buttons haven't worked
        if (idle) TextButton(onClick = {
            Controller.connectEmergency { if (!it) onMessage(L.t("هیچ راهی وصل نشد؛ گزارش را برای سازنده بفرستید", "Nothing got through; send the report to the developer")) }
        }, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)) {
            Text(L.t("هیچ‌چیز وصل نمی‌شود؟ همهٔ راه‌ها را امتحان کن", "Nothing connects? Try every way"), textDecoration = TextDecoration.Underline)
        }
    }
}

/** The last minute's download and upload, as on the phone's home page; newest at the end of the line. */
@Composable
private fun TrafficChart() {
    val cs = MaterialTheme.colorScheme
    val points by Controller.history.collectAsState()
    val down = cs.primary
    val up = if (isDarkSurface()) Color(0xFF9BE05A) else BrandGreenDeep
    val top = points.maxOfOrNull { maxOf(it.first, it.second) } ?: 0L
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(72.dp)
            .semantics { contentDescription = L.t("سرعت در ۶۰ ثانیهٔ اخیر", "Speed over the last 60 seconds") }) {
            drawLine(cs.outlineVariant, androidx.compose.ui.geometry.Offset(0f, size.height), androidx.compose.ui.geometry.Offset(size.width, size.height), 1.dp.toPx())
            if (points.size < 2) return@Canvas
            // A quiet connection stays a flat line: the scale starts at 10 KB/s
            val max = top.coerceAtLeast(10 * 1024).toFloat()
            val step = size.width / 59
            fun line(value: (Pair<Long, Long>) -> Long) = androidx.compose.ui.graphics.Path().apply {
                points.forEachIndexed { i, p ->
                    val x = size.width - (points.lastIndex - i) * step
                    val y = size.height * (1f - 0.95f * value(p) / max)
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
            }
            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx())
            drawPath(line { it.first }, down, style = stroke)
            drawPath(line { it.second }, up, style = stroke)
        }
        Text(L.t("۶۰ ثانیهٔ اخیر · بیشترین ", "Last 60 seconds · highest ") + formatBits(top), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
    }
}

/** While connected: speeds and volume on one line; opened, the exit address, quality, how programs reach Netino, and the speed test. */
@Composable
private fun ConnectionDetails() {
    val cs = MaterialTheme.colorScheme
    val traffic by Controller.traffic.collectAsState()
    var open by remember { mutableStateOf(false) }
    val motion = LocalMotion.current
    Surface(shape = RoundedCornerShape(16.dp), color = Color.Transparent, border = BorderStroke(1.dp, cs.outlineVariant), modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.heightIn(min = 48.dp).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(NIcons.BarChart, null, tint = cs.primary)
                Text(L.t("جزئیات اتصال", "Connection details"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text("↓ " + formatBits(traffic.downBps) + "  ↑ " + formatBits(traffic.upBps),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = cs.onSurfaceVariant, maxLines = 1)
                }
                Icon(if (open) NIcons.ExpandLess else NIcons.ExpandMore, if (open) L.t("بستن", "Collapse") else L.t("باز کردن", "Expand"), tint = cs.onSurfaceVariant)
            }
            androidx.compose.animation.AnimatedVisibility(open, enter = androidx.compose.animation.expandVertically(motion.spec(Motion.Medium)),
                exit = androidx.compose.animation.shrinkVertically(motion.spec(200))) {
                Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiveTile("↓ " + L.t("دانلود", "Download"), formatBits(traffic.downBps), Modifier.weight(1f))
                        LiveTile("↑ " + L.t("آپلود", "Upload"), formatBits(traffic.upBps), Modifier.weight(1f))
                        LiveTile(L.t("حجم", "Volume"), localDigits(formatBytes(traffic.sessionRx + traffic.sessionTx)), Modifier.weight(1f))
                    }
                    TrafficChart()
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(NIcons.CheckCircle, null, Modifier.size(18.dp), tint = MaterialTheme.status.goodText)
                        Text(
                            if (Prefs.tunMode) L.t("تونل کامل: همهٔ برنامه‌ها از نتینو رد می‌شوند", "Full tunnel: every program goes through Netino")
                            else if (Prefs.systemProxy) L.t("پراکسی ${Platform.nameFa} روی نتینو تنظیم شد", "The ${Platform.nameEn} proxy points at Netino")
                            else L.t("پراکسی: HTTP ${Controller.LOCAL_HTTP} • SOCKS ${Controller.LOCAL_SOCKS}", "Proxy: HTTP ${Controller.LOCAL_HTTP} • SOCKS ${Controller.LOCAL_SOCKS}"),
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                        )
                    }
                    TunnelStatusCard()
                    SpeedTestCard()
                }
            }
        }
    }
}

/**
 * The full tunnel needs administrator rights: shown when switching to it, or connecting in that mode, while
 * Netino runs without them. Confirming brings up Windows' own prompt and restarts Netino as administrator.
 */
@Composable
fun AdminDialog(onMessage: (String) -> Unit) {
    val ask by Controller.needsAdmin.collectAsState()
    val why = ask ?: return
    val cs = MaterialTheme.colorScheme
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { Controller.dismissAdmin() },
        icon = { Icon(NIcons.ShieldPerson, null, tint = cs.primary) },
        title = { Text(L.t("تونل کامل دسترسی ادمین می‌خواهد", "The full tunnel needs administrator rights"), textAlign = TextAlign.Center) },
        text = { Text(
            if (why == Controller.AdminAsk.CONNECT) L.t("برای اینکه همهٔ برنامه‌ها از نتینو رد شوند، نتینو یک بار دیگر با دسترسی ادمین باز می‌شود و وصل می‌شود. یا با پراکسی سیستم وصل شوید.",
                "So that every program goes through Netino, it opens again with administrator rights and connects. Or connect with the system proxy.")
            else L.t("برای اینکه همهٔ برنامه‌ها از نتینو رد شوند، نتینو یک بار دیگر با دسترسی ادمین باز می‌شود. اگر وصل هستید، اتصال چند ثانیه قطع می‌شود.",
                "So that every program goes through Netino, it opens again with administrator rights. If connected, the connection drops for a few seconds."),
        ) },
        confirmButton = { androidx.compose.material3.Button(onClick = {
            if (!Controller.restartAsAdmin()) onMessage(L.t("اجرا با دسترسی ادمین انجام نشد (اجازهٔ ویندوز داده نشد)", "Couldn't restart as administrator (Windows' prompt was declined)"))
        }) { Text(L.t("اجرای دوباره به‌عنوان ادمین", "Restart as administrator")) } },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (why == Controller.AdminAsk.CONNECT) TextButton(onClick = {
                    Controller.dismissAdmin(); Prefs.tunMode = false; Controller.connectFastestOrSelected()
                }) { Text(L.t("وصل با پراکسی سیستم", "Connect with the system proxy")) }
                TextButton(onClick = { Controller.dismissAdmin() }) { Text(L.t("لغو", "Cancel")) }
            }
        },
    )
}

private fun stageText(p: SearchProgress, rescue: Int): String {
    val steps = Controller.rescueSteps()
    val step = if (rescue > 0) L.t("مرحلهٔ $rescue از $steps • ", "Step $rescue of $steps • ") else ""
    return step + when (p.stage) {
        0 -> L.t("بررسی فایروال این شبکه…", "Checking this network's firewall…")
        1 -> L.t("تست سرورها ${p.done}/${p.total}", "Testing servers ${p.done}/${p.total}")
        2 -> L.t("تست سرعت ${p.done}/${p.total}", "Speed test ${p.done}/${p.total}") + (p.name?.let { " • $it" } ?: "")
        3 -> L.t("اتصال…", "Connecting…")
        Controller.STAGE_WARP + 1 -> L.t("ساخت حساب WARP…", "Making a WARP account…")
        Controller.STAGE_WARP + 2 -> L.t("جست‌وجوی نقطهٔ اتصال WARP ${p.done}/${p.total}", "Scanning WARP endpoints ${p.done}/${p.total}")
        Controller.STAGE_WARP + 3 -> L.t("بررسی WARP در WARP…", "Checking WARP in WARP…")
        else -> L.t("لطفاً صبر کنید…", "Please wait…")
    }
}

