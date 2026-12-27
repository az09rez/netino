package com.netino.desktop.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netino.desktop.ConnState
import com.netino.desktop.Controller
import com.netino.desktop.KillSwitch
import com.netino.desktop.L
import com.netino.desktop.Prefs
import com.netino.desktop.SearchProgress
import com.netino.desktop.Traffic
import com.netino.desktop.Updater
import com.netino.desktop.ui.NIcons
import com.netino.vpn.core.NationalNet
import com.netino.vpn.core.SpeedProbe
import com.netino.vpn.data.Repository
import com.netino.vpn.data.Server
import com.netino.vpn.data.ServerGroup
import com.netino.vpn.data.Subscription
import com.netino.vpn.data.firewall
import com.netino.vpn.service.XrayVpnService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Home (docs/design/canvas/A-Home.dc.html): banners, the connect button with its status, live traffic, the current
 * server, speed test, search progress, the last good connection and the actions; or, with no servers, three ways to
 * start. Every state of the board: off, connecting, searching, connected (single / auto), error, kill switch,
 * national internet, empty.
 */
@Composable
fun HomeScreen(
    onMessage: (String) -> Unit,
) {
    val onToggle = { Controller.toggle() }
    val onPick = { s: Server -> Repository.select(s.id); Controller.connect(s) }
    val onFastest = { Controller.connectFastest { onMessage(L.t("هیچ سروری جواب نداد", "No server answered")) } }
    val onWarp = { Controller.connectWarp { if (!it) onMessage(L.t("WARP وصل نشد", "WARP didn't connect")) } }
    val onNational = {
        Controller.connectNational { if (!it) onMessage(L.t("هیچ راهی جواب نداد. هنگام قطعی معمولاً فقط سرورهای داخل ایران کار می‌کنند.", "Nothing got through. During a shutdown usually only servers inside Iran work.")) }
    }
    val onEmergency = {
        Controller.connectEmergency { if (!it) onMessage(L.t("هیچ راهی وصل نشد؛ گزارش را برای سازنده بفرستید", "Nothing got through; send the report to the developer")) }
    }
    val state by Controller.state.collectAsState()
    val traffic by Controller.traffic.collectAsState()
    val search by Controller.search.collectAsState()
    val emergencyStep by Controller.rescue.collectAsState()
    val servers by Repository.servers.collectAsState()
    val settings by Repository.settings.collectAsState()
    val selected = servers.firstOrNull { it.id == settings.selectedServerId } ?: servers.firstOrNull()
    var picker by remember { mutableStateOf(false) }
    var emergencyOpen by remember { mutableStateOf(false) }
    val reconnect by Controller.reconnect.collectAsState()

    // Size: small screens and large text get a smaller button so the rest stays visible
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints {
    val low = maxHeight < 620.dp
    val size = when {
        fontScale >= 1.5f || maxHeight < 460.dp -> ConnectSize.Tiny
        low || fontScale >= 1.3f -> ConnectSize.Compact
        else -> ConnectSize.Home
    }

    val idle = state is ConnState.Disconnected || state is ConnState.Error
    val empty = servers.isEmpty()
    // National internet (only Iranian sites answer): checked whenever the VPN is off
    var netState by remember { mutableStateOf<NationalNet.State?>(null) }
    LaunchedEffect(idle) { if (idle) netState = NationalNet.check() }
    // The kill switch (or a proxy left pointing at Netino) keeps the internet closed while it is off
    val stuck by Controller.killStuck.collectAsState()
    val held by Controller.proxyHeld.collectAsState()
    // A flow, not a look at the moment: after "Release" (done in the background) the banner goes as soon as the block does
    val blockOn by KillSwitch.on.collectAsState()
    val killed = state !is ConnState.Connected && (stuck || held || blockOn)

    val look = when {
        search != null -> ConnectLook.SEARCHING
        // Waiting to reconnect counts as connecting: the button then stops it
        state is ConnState.Connecting || reconnect != null -> ConnectLook.CONNECTING
        state is ConnState.Connected -> ConnectLook.CONNECTED
        state is ConnState.Error -> ConnectLook.ERROR
        else -> ConnectLook.OFF
    }
    // Emergency / national rescue: its own dialog shows the steps
    LaunchedEffect(emergencyStep) { if (emergencyStep > 0) emergencyOpen = true }

    // Fastest and WARP start from off: while connected or busy the big button is what stops it
    val actionsOn = !empty && search == null && reconnect == null && state !is ConnState.Connected && state !is ConnState.Connecting
    val subs by Repository.subscriptions.collectAsState()
    val groups by Repository.groups.collectAsState()
    val scopes = scopeOptions()
    val sections = homeSections(servers, subs, groups, settings.fastestScope, settings.favorites)
    val connectedId = (state as? ConnState.Connected)?.server?.id
    // Open / closed only for home: a category closed on the servers tab still shows its servers here
    var closed by remember { mutableStateOf(emptySet<String>()) }

    // The page's three parts: the button and the connection; the servers; what is about the server in use
    fun LazyListScope.status() {
        item(key = "banners") {
            Column {
                Banner(idle && netState == NationalNet.State.NATIONAL && !killed, BannerKind.WARN, NIcons.PublicOff,
                    L.t("فقط سایت‌های ایرانی جواب می‌دهند: اینترنت ملی", "Only Iranian sites answer: national internet"), L.t("اتصال", "Connect"), onNational)
                Banner(killed, BannerKind.BAD, NIcons.GppMaybe,
                    if (stuck) L.t("قطع امن اینترنت را بسته نگه داشته و بدون دسترسی ادمین باز نمی‌شود.", "The kill switch is blocking the internet and needs administrator rights to release.")
                    else L.t("قطع امن روشن است: تا وصل شدن دوباره یا زدن «باز کردن»، اینترنت بسته است.", "Kill switch on: the internet is blocked until it reconnects or you release it."),
                    if (stuck) L.t("اجرا به‌عنوان ادمین", "Run as administrator") else L.t("باز کردن", "Release")) {
                    if (stuck) Controller.restartToRelease() else Controller.disconnect()
                }
                ReconnectBanner()
            }
        }

        item(key = "hero") {
            // WARP needs no servers: from off it works on an empty list too
            val warpOn = actionsOn || (empty && idle && search == null && reconnect == null)
            Hero(look, state, search, size, empty, killed, actionsOn, warpOn, errorFirst = state is ConnState.Error,
                onToggle = onToggle, onFastest = onFastest, onWarp = onWarp)
        }

        if (state is ConnState.Connected) {
            item(key = "traffic") { TrafficCard(traffic) }
            item(key = "exit") { ExitCard() }
        }

        search?.let { s -> item(key = "search") { SearchCard(s) } }
        if (empty) item(key = "empty") { EmptyCards({ Ui.addOpen.value = true }, onWarp) { Ui.guideOpen.value = true } }
    }
    fun LazyListScope.serverList() {
        // Categories: the one picked is also where "fastest" searches
        item(key = "scopes") { ScopeChips(scopes, settings.fastestScope) }
        for (sec in sections) {
            val open = sec.key !in closed
            item(key = "h_${sec.key}") {
                HomeSectionHeader(sec.title, sec.servers.size, open, sec.servers.any { it.id == connectedId },
                    Modifier) { closed = if (sec.key in closed) closed - sec.key else closed + sec.key }
            }
            if (open) items(sec.servers, key = { "${sec.key}/${it.id}" }) { s ->
                val starred = s.id in settings.favorites
                ServerItem(
                    s, selected = s.id == selected?.id, connected = s.id == connectedId, onClick = { onPick(s) },
                    container = MaterialTheme.colorScheme.surfaceContainer,
                    subtitle = protocolLine(s),
                    modifier = Modifier,
                    trailing = { StarButton(s, starred) },
                )
            }
        }
    }
    fun LazyListScope.current() {
        // Last: the server in use (or chosen), and when off the last one that worked
        item(key = "current") {
            val connected = state as? ConnState.Connected
            val auto = (connected?.pool ?: 1) > 1
            val current = connected?.server ?: selected
            if (current != null) ServerCard(
                caption = if (auto) L.t("حالت خودکار • %1\$s سرور", "Auto mode • %1\$s servers").format(localDigits("${connected!!.pool}")) else L.t("سرور فعلی", "Current server"),
                name = if (auto) scopeLabel(settings.fastestScope) else current.name,
                avatar = { if (auto) IconAvatar(NIcons.AutoMode) else ServerAvatar(current.protocol) },
                pill = { if (state is ConnState.Error) LatencyPill(-2) else PingPill(servers.firstOrNull { it.id == current.id } ?: current) },
                onClick = { picker = true },
            )
        }
        if (state is ConnState.Disconnected && search == null) {
            item(key = "last") {
                val last = remember(servers) { lastSuccessful(servers) }
                last?.let { (server, time) -> LastConnectionCard(server, time) { onPick(server) } }
            }
        }
        if (state is ConnState.Connected) item(key = "speed") { HomeSpeedTest() }
        if (actionsOn) item(key = "emergency") {
            TextButton(onClick = { emergencyOpen = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(L.t("هیچ‌کدام وصل نمی‌شود؟ همهٔ راه‌ها را امتحان کن", "Nothing connects? Try every way"), style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.Underline),
                    textAlign = TextAlign.Center)
            }
        }
    }

    val list = rememberLazyListState()
    val beside = rememberLazyListState()
    val space = Arrangement.spacedBy(10.dp)
    if (twoPanes(maxWidth) && !empty) Panes(startWeight = 0.9f, start = {
        Column {
            HomeHeader(onMessage)
            Box(Modifier.weight(1f)) {
                LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = space, contentPadding = PaddingValues(start = 20.dp, end = 12.dp, bottom = 20.dp)) {
                    status(); current()
                }
                PageBar(rememberScrollbarAdapter(list))
            }
        }
    }, end = {
        LazyColumn(Modifier.fillMaxSize(), state = beside, verticalArrangement = space, contentPadding = PaddingValues(start = 12.dp, end = 20.dp, top = 14.dp, bottom = 20.dp)) { serverList() }
        PageBar(rememberScrollbarAdapter(beside))
    }) else PageColumn {
        Column {
            HomeHeader(onMessage)
            Box(Modifier.weight(1f)) {
                LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = space, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                    status()
                    if (!empty) { serverList(); current() }
                }
                PageBar(rememberScrollbarAdapter(list))
            }
        }
    }

    // Asked once, when Netino's service exists: anonymous results of the free list
    val hasApi = remember { com.netino.vpn.core.NetinoApi.base != null }
    if (hasApi && settings.shareResults == null) AppDialog(
        onDismissRequest = {},
        icon = { Icon(NIcons.VolunteerActivism, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text(L.t("به بهتر شدن لیست رایگان کمک می‌کنید؟", "Help improve the free list?"), textAlign = TextAlign.Center) },
        text = { Text(L.t("نتینو می‌تواند روزی یک بار بفرستد که کدام کانفیگ‌های رایگان روی شبکهٔ شما کار کردند: برای هر کانفیگ فقط یک کد کوتاه و اینکه وصل شد یا نه؛ نه IP، نه شماره، نه سایت‌هایی که می‌روید. سرویس فقط از روی اتصال می‌فهمد از کدام اپراتور است، تا کسانی که روی همان اپراتورند اول کانفیگ‌های سالم را بگیرند. در تنظیمات ← حریم خصوصی قابل تغییر است.", "Netino can send, once a day, which free configs worked on your network: a short code for each config and whether it connected, nothing else (no IP, phone number or browsing). The service only reads which operator the connection comes from, so people on the same operator get the working configs first. You can change this in Settings → Privacy.")) },
        confirmButton = { Button(onClick = { Repository.updateSettings { it.copy(shareResults = true) } }) { Text(L.t("بله، می‌فرستم", "Yes, share")) } },
        dismissButton = { TextButton(onClick = { Repository.updateSettings { it.copy(shareResults = false) } }) { Text(L.t("نه", "No")) } },
    )

    if (emergencyOpen) EmergencyDialog(
        running = emergencyStep > 0,
        onStart = onEmergency,
        onClose = { emergencyOpen = false },
    )

    if (picker) ServerPickerSheet(
        scope = settings.fastestScope,
        selectedId = selected?.id,
        onPick = { picker = false; onPick(it) },
        onDismiss = { picker = false },
    )
    }
}

/** The server that last connected, and when. */
private fun lastSuccessful(servers: List<Server>): Pair<Server, Long>? {
    val p = Prefs.lastConnection.split('|')
    return servers.firstOrNull { it.id == p[0] }?.let { it to (p.getOrNull(1)?.toLongOrNull() ?: 0L) }
}

// ---------------------------------------------------------------- header

@Composable
private fun HomeHeader(onMessage: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // The side menu and the rail already carry the logo
        if (LocalNavKind.current == NavKind.BAR) Image(painterResource("netino.png"), null, Modifier.size(36.dp))
        Text(if (LocalNavKind.current == NavKind.MENU) L.t("خانه", "Home") else L.t("نتینو", "Netino"), style = MaterialTheme.typography.titleLarge)
        UpdateBadge(onMessage)
        Spacer(Modifier.weight(1f))
        TipButton(NIcons.Search, L.t("سرور یاب", "Server finder"), { Ui.finderOpen.value = true })
        TipButton(NIcons.HelpOutline, L.t("راهنما", "Guide"), { Ui.guideOpen.value = true })
    }
}

// ---------------------------------------------------------------- the big button, status, two actions

/**
 * The top of home: the big connect button, the status under it, and under that "fastest" (rocket) and WARP
 * (lightning) as two boxes side by side. The two boxes work from off; after an error "fastest" is the filled one.
 */
@Composable
private fun Hero(
    look: ConnectLook, state: ConnState, search: SearchProgress?, size: ConnectSize, empty: Boolean, killed: Boolean,
    actionsOn: Boolean, warpOn: Boolean, errorFirst: Boolean, onToggle: () -> Unit, onFastest: () -> Unit, onWarp: () -> Unit,
) {
    val st = MaterialTheme.status
    val silent by Controller.silent.collectAsState()
    val title = when {
        empty -> L.t("هنوز سروری ندارید", "No servers yet")
        look == ConnectLook.SEARCHING -> L.t("در حال جست‌وجو…", "Searching…")
        look == ConnectLook.CONNECTING -> L.t("در حال اتصال…", "Connecting…")
        look == ConnectLook.CONNECTED && silent -> L.t("متصل است، ولی سرور جواب نمی‌دهد", "Connected, but the server isn't answering")
        look == ConnectLook.CONNECTED -> L.t("متصل و امن", "Protected")
        look == ConnectLook.ERROR -> L.t("اتصال برقرار نشد", "Connection failed")
        else -> L.t("متصل نیست", "Not connected")
    }
    val titleColor = when (look) {
        ConnectLook.CONNECTED -> if (silent) st.warnText else st.goodText
        ConnectLook.CONNECTING, ConnectLook.SEARCHING -> st.warnText
        ConnectLook.ERROR -> MaterialTheme.colorScheme.error
        ConnectLook.OFF -> MaterialTheme.colorScheme.onSurface
    }
    val on = look == ConnectLook.CONNECTED || look == ConnectLook.CONNECTING || look == ConnectLook.SEARCHING
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ConnectButton(
            look, size,
            label = (if (on) L.t("قطع اتصال", "Disconnect") else L.t("اتصال", "Connect")),
            stateLabel = title,
            searchProgress = searchFraction(search),
            enabled = !empty,
            onClick = onToggle,
        )
        Spacer(Modifier.height(8.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = titleColor, textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        val sub = MaterialTheme.typography.bodyMedium
        val variant = MaterialTheme.colorScheme.onSurfaceVariant
        when {
            state is ConnState.Connected -> {
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(state.since) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
                RollingText(localDigits(formatDuration(now - state.since)), MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = variant)
            }
            search != null -> Text(searchLine(search, state), style = sub, color = variant, textAlign = TextAlign.Center)
            state is ConnState.Connecting -> Text(state.server.name, style = sub, color = variant, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            state is ConnState.Error -> Text(state.message, style = sub, color = variant, textAlign = TextAlign.Center)
            empty -> Text(L.t("یک سرور اضافه کنید یا WARP را بزنید", "Add a server or use WARP"), style = sub, color = variant, textAlign = TextAlign.Center)
            killed -> Text(L.t("اتصال قطع شد؛ برای امنیت، اینترنت بسته ماند.", "The connection dropped; the internet stays blocked for safety."), style = sub, color = variant, textAlign = TextAlign.Center)
            else -> Text(L.t("برای اتصال کلیک کنید", "Click to connect") + if (Prefs.hotkey) " · Ctrl+Alt+N" else "", style = sub, color = variant, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionBox(NIcons.RocketLaunch, L.t("سریع‌ترین", "Fastest"), L.t("اتصال به سریع‌ترین", "Connect to fastest"),
                enabled = actionsOn, filled = errorFirst, onClick = onFastest, modifier = Modifier.weight(1f))
            ActionBox(NIcons.Bolt, L.t("WARP", "WARP"), L.t("اتصال فوق‌سریع", "Super-fast connect"),
                enabled = warpOn, filled = !errorFirst, onClick = onWarp, modifier = Modifier.weight(1f))
        }
    }
}

/** One of the two boxes under the connect button: "fastest" or WARP, icon and name, 56dp high. */
@Composable
private fun ActionBox(
    icon: ImageVector, label: String, description: String, enabled: Boolean, filled: Boolean, onClick: () -> Unit, modifier: Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val bg = when { !enabled -> cs.surfaceContainerHigh; filled -> cs.primary; else -> cs.primaryContainer }
    val fg = when { !enabled -> cs.onSurfaceVariant.copy(alpha = 0.6f); filled -> cs.onPrimary; else -> cs.onPrimaryContainer }
    Surface(
        onClick = onClick, enabled = enabled, shape = MaterialTheme.shapes.medium, color = bg, contentColor = fg,
        modifier = modifier.heightIn(min = ActionHeight).semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center) {
            Icon(icon, null, Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge.copy(fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---------------------------------------------------------------- connected: traffic + speed test

/** Bits per second, as speed tests and providers write them (bytes/s in, "4.2 Mbps" out). */
internal fun formatBits(bytesPerSec: Long): String {
    val bits = bytesPerSec * 8.0
    return when {
        bits >= 1_000_000 -> "%.1f Mbps".format(java.util.Locale.US, bits / 1_000_000)
        bits >= 1_000 -> "%.0f Kbps".format(java.util.Locale.US, bits / 1_000)
        else -> "%.0f bps".format(java.util.Locale.US, bits)
    }
}

/** Down / up / this session; tapping it opens the last 60 seconds as a chart. */
@Composable
private fun TrafficCard(traffic: Traffic) {
    val history by Controller.history.collectAsState()
    val motion = LocalMotion.current
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(onClick = { open = !open }, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().animateContentSize(motion.spec(Motion.Medium))) {
        Column {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TrafficValue(NIcons.ArrowDownward, MaterialTheme.colorScheme.primary, L.t("دانلود", "Download"), localDigits(formatBits(traffic.downBps)), Modifier.weight(1f))
                TrafficValue(NIcons.ArrowUpward, MaterialTheme.colorScheme.secondary, L.t("آپلود", "Upload"), localDigits(formatBits(traffic.upBps)), Modifier.weight(1f))
                TrafficValue(NIcons.DataUsage, MaterialTheme.colorScheme.onSurfaceVariant, L.t("این نشست", "This session"),
                    localDigits(formatBytes(traffic.sessionRx + traffic.sessionTx)), Modifier.weight(1f))
                Icon(if (open) NIcons.ExpandLess else NIcons.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AreaChart(history.map { it.first }, Modifier.fillMaxWidth().height(44.dp), up = history.map { it.second })
                Text(L.t("سرعت ۶۰ ثانیهٔ اخیر", "Speed, last 60 seconds"), style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TrafficValue(icon: ImageVector, tint: Color, label: String, value: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp), tint = tint)
            Spacer(Modifier.width(2.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        RollingText(value, MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
    }
}

private data class SpeedResult(val ms: Long, val downKbps: Long, val upKbps: Long)

/** The speed test goes on, and its result stays, while its card is scrolled out of sight or another section is open. */
private object HomeSpeed {
    val open = mutableStateOf(false)
    val running = mutableStateOf(false)
    val result = mutableStateOf<SpeedResult?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    init {
        // Another server or no connection: the old numbers say nothing about it
        scope.launch {
            Controller.state.map { (it as? ConnState.Connected)?.since }.distinctUntilChanged().drop(1).collect {
                job?.cancel(); running.value = false; result.value = null
            }
        }
    }

    fun run() {
        if (running.value) return
        val ep = XrayVpnService.probe ?: return
        running.value = true
        job = scope.launch(Dispatchers.IO) {
            val ms = SpeedProbe.delay(ep.port, ep.user, ep.pass, Repository.settings.value.testUrl, tries = 3)
            val down = SpeedProbe.run(ep.port, ep.user, ep.pass, timeoutMs = 10_000).kbps
            val up = SpeedProbe.upload(ep.port, ep.user, ep.pass).kbps
            if (!isActive) return@launch   // the connection it measured is gone
            result.value = SpeedResult(ms, down, up)
            running.value = false
        }
    }
}

/** Speed test through the running connection; collapsed by default (its header shows the last download speed). */
@Composable
private fun HomeSpeedTest() {
    val motion = LocalMotion.current
    var open by HomeSpeed.open
    val running by HomeSpeed.running
    val result by HomeSpeed.result
    fun mbps(kbps: Long) = "%.1f Mbps".format(java.util.Locale.US, kbps * 8 / 1000.0)
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().animateContentSize(motion.spec(Motion.Medium))) {
        Column {
            Surface(onClick = { open = !open; if (open && result == null) HomeSpeed.run() }, color = Color.Transparent) {
                Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(NIcons.Speed, null, tint = MaterialTheme.colorScheme.primary)
                    Text(L.t("تست سرعت", "Speed test"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    result?.takeIf { it.downKbps > 0 }?.let { Text("↓ " + localDigits(mbps(it.downKbps)), style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    Icon(if (open) NIcons.ExpandLess else NIcons.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
                val r = result
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallTile(L.t("تأخیر", "Latency"), r?.let { if (it.ms > 0) localDigits("${it.ms}") + "ms" else "—" } ?: "…", Modifier.weight(1f))
                    SmallTile(L.t("دانلود", "Download"), r?.let { if (it.downKbps > 0) localDigits(mbps(it.downKbps)) else "—" } ?: "…", Modifier.weight(1f))
                    SmallTile(L.t("آپلود", "Upload"), r?.let { if (it.upKbps > 0) localDigits(mbps(it.upKbps)) else "—" } ?: "…", Modifier.weight(1f))
                }
                if (!running && r != null && r.ms <= 0 && r.downKbps <= 0) Text(L.t("سرور جواب نداد؛ سرور دیگری را امتحان کنید", "The server didn't answer; try another one"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    if (r != null) TextButton(onClick = {
                        val text = "Netino speed test\nPing: ${if (r.ms > 0) "${r.ms} ms" else "-"}   Download: ${mbps(r.downKbps)}   Upload: ${mbps(r.upKbps)}"
                        Qr.copy(text)
                    }) {
                        Icon(NIcons.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(L.t("کپی نتیجه", "Copy result"))
                    }
                    FilledTonalButton(onClick = HomeSpeed::run, enabled = !running) { Text(L.t("تست دوباره", "Test again")) }
                }
            }
        }
    }
}

@Composable
private fun SmallTile(label: String, value: String, modifier: Modifier) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = modifier) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, fontFeatureSettings = "tnum"), fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

// ---------------------------------------------------------------- searching

/** Steps of the running search: quick connect (firewall, servers, speed, connect) or WARP (saved, account, scan, chain). */
@Composable
private fun SearchCard(search: SearchProgress) {
    val warp = search.stage >= Controller.STAGE_WARP
    val steps = if (warp) listOf(L.t("سرورهای ذخیره", "Saved"), L.t("ساخت حساب", "Account"),
        L.t("جست‌وجو", "Scan"), L.t("WARP در WARP", "WARP in WARP"))
    else listOf(L.t("فایروال", "Firewall"), L.t("تست سرورها", "Servers"), L.t("تست سرعت", "Speed"), L.t("اتصال", "Connect"))
    val current = (if (warp) search.stage - Controller.STAGE_WARP else search.stage).coerceIn(0, 3)
    // The firewall check and account steps have no count: indeterminate
    val fraction = if (search.total > 0) search.done.toFloat() / search.total else null
    ProgressCard(
        title = L.t("مرحلهٔ %1\$s از %2\$s · %3\$s", "Step %1\$s of %2\$s · %3\$s").format(localDigits("${current + 1}"), localDigits("4"), searchLine(search, ConnState.Disconnected)),
        steps = steps, current = current, fraction = fraction, onCancel = { Controller.cancelSearch() },
    )
}

// ---------------------------------------------------------------- off: last good connection + actions

@Composable
private fun LastConnectionCard(server: Server, time: Long, onReconnect: () -> Unit) {
    val ago = ago(time)
    Surface(shape = RoundedCornerShape(20.dp), color = Color.Transparent, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(NIcons.History, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(L.t("آخرین اتصال موفق · %1\$s", "Last successful · %1\$s").format(ago), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                NameText(server.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            }
            FilledTonalButton(onClick = onReconnect, modifier = Modifier.heightIn(min = 40.dp), contentPadding = PaddingValues(horizontal = 14.dp)) {
                Text(L.t("اتصال دوباره", "Reconnect"))
            }
        }
    }
}

/** Where the server list and "fastest" look: all servers, the user's own, one subscription or one group. */
@Composable
private fun ScopeChips(options: List<Pair<String, String>>, scopeKey: String) {
    val current = options.firstOrNull { it.first == scopeKey }?.first ?: "all"
    ChipRow(contentPadding = PaddingValues(vertical = 2.dp)) {
        items(options, key = { it.first }) { (key, label) ->
            // No elevation: the shadow under the mouse showed through the unfilled chip as a gray box
            FilterChip(current == key, onClick = { pickScope(key) }, elevation = null,
                label = { Text(label, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = if (current == key) { { Icon(NIcons.Check, null, Modifier.size(18.dp)) } } else null,
                shape = RoundedCornerShape(12.dp), modifier = Modifier.height(36.dp).widthIn(max = 220.dp))
        }
    }
}

/** Picks the category "fastest" searches; the current server moves to its best one if it isn't in it. */
private fun pickScope(key: String) {
    Repository.updateSettings { it.copy(fastestScope = key) }
    val pool = Repository.fastestCandidates(key)
    if (pool.none { it.id == Repository.settings.value.selectedServerId }) {
        pool.minByOrNull { it.score ?: if (it.lastPingMs > 0) it.lastPingMs * 10 else Long.MAX_VALUE }?.let { Repository.select(it.id) }
    }
}

/** A category of the home list: its key (the same as on the servers tab, so open / closed is shared), name, servers. */
private class HomeSection(val key: String, val title: String, val servers: List<Server>)

/** The home list: with "all", every source in its own section (groups only hold copies); otherwise only the one picked. */
@Composable
private fun homeSections(
    servers: List<Server>, subs: List<Subscription>, groups: List<ServerGroup>,
    scope: String, favorites: Set<String>,
): List<HomeSection> {
    val manual = L.t("سرورهای من", "My servers")
    val warp = L.t("WARP", "WARP")
    val builtin = L.t("نتینو (رایگان، تست خودکار)", "Netino (free, auto-tested)")
    return remember(servers, subs, groups, scope, favorites, manual, warp, builtin) {
        fun order(l: List<Server>) = l.sortedWith(compareBy<Server>(
            { if (it.id in favorites) 0 else 1 }, { it.score ?: Long.MAX_VALUE }, { if (it.lastPingMs > 0) it.lastPingMs else Long.MAX_VALUE }))
        val all = buildList {
            add(HomeSection("manual", manual, servers.filter { it.subscriptionId == null }))
            add(HomeSection(com.netino.vpn.core.Warp.SUB, warp, servers.filter { it.subscriptionId == com.netino.vpn.core.Warp.SUB }))
            subs.filter { !it.builtIn }.forEach { s -> add(HomeSection(s.id, subTitle(s), servers.filter { it.subscriptionId == s.id })) }
            subs.filter { it.builtIn }.forEach { s -> add(HomeSection(s.id, builtin, servers.filter { it.subscriptionId == s.id })) }
        }
        val picked = when {
            scope == "manual" -> all.filter { it.key == "manual" }
            scope.startsWith("sub:") -> all.filter { it.key == scope.removePrefix("sub:") }
            scope.startsWith("group:") -> groups.firstOrNull { it.id == scope.removePrefix("group:") }
                ?.let { g -> listOf(HomeSection("g:${g.id}", g.name, Repository.groupServers(g, servers))) }.orEmpty()
            else -> all
        }.filter { it.servers.isNotEmpty() }
        // A category that is empty now (or was deleted) shows everything, as "fastest" then does
        picked.ifEmpty { all.filter { it.servers.isNotEmpty() } }.map { HomeSection(it.key, it.title, order(it.servers)) }
    }
}

/** A category's title in the home list: tap to open or close it. */
@Composable
private fun HomeSectionHeader(title: String, count: Int, open: Boolean, containsConnected: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val state = (if (open) L.t("باز", "Expanded") else L.t("بسته", "Collapsed"))
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onToggle).heightIn(min = 44.dp)
        .padding(horizontal = 4.dp).semantics { stateDescription = state },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp), fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (containsConnected) Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.status.good))
        Spacer(Modifier.weight(1f))
        Text(localDigits("$count"), style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = cs.onSurfaceVariant)
        Icon(if (open) NIcons.ExpandLess else NIcons.ExpandMore, null, tint = cs.onSurfaceVariant)
    }
}

/** Star a server to keep it at the top of its category. */
@Composable
private fun StarButton(s: Server, starred: Boolean) {
    val label = (if (starred) L.t("برداشتن ستاره از %1\$s", "Unstar %1\$s") else L.t("ستاره‌دار کردن %1\$s", "Star %1\$s")).format(s.name)
    IconButton(onClick = { Repository.toggleFavorite(s.id) }, modifier = Modifier.semantics { this.selected = starred }) {
        Icon(if (starred) NIcons.StarFilled else NIcons.StarOutline, label,
            tint = if (starred) (if (isDarkSurface()) Color(0xFFFBBF24) else Color(0xFFB7791F)) else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------------------------------------------------------- empty

/** No servers yet: add one, WARP (needs none), or the guide. Netino's free list is fetched meanwhile. */
@Composable
private fun EmptyCards(onAdd: () -> Unit, onWarp: () -> Unit, onGuide: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var attempt by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(attempt) {
        loading = true
        failed = null
        Repository.refreshSubscription(Repository.BUILTIN_SUB_ID).onFailure { failed = subscriptionMessage(it) }
        loading = false
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        EmptyCard(NIcons.AddCircleOutline, L.t("افزودن سرور", "Add server"), L.t("کانفیگ، لینک اشتراک یا QR", "Config, subscription link or QR"), cs.primary, cs.onPrimary, onAdd)
        EmptyCard(NIcons.Bolt, L.t("اتصال فوق‌سریع", "Super-fast connect"), L.t("بدون نیاز به سرور، با WARP", "No server needed, uses WARP"), cs.primaryContainer, cs.onPrimaryContainer, onWarp)
        EmptyCard(NIcons.HelpOutline, L.t("راهنما", "Guide"), L.t("از کجا کانفیگ بگیرم؟", "Where do I get a config?"), cs.surfaceContainer, cs.onSurface, onGuide)
        // Netino's own free list: arriving, or why not
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (loading) androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Icon(NIcons.Warning, null, Modifier.size(18.dp), tint = MaterialTheme.status.warnText)
            Text(if (loading) L.t("در حال دریافت سرورهای رایگان نتینو…", "Getting Netino's free servers…") else listOfNotNull(L.t("لیست سرورهای رایگان نرسید", "The free server list didn't arrive"), failed).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
            if (!loading && failed != null) TextButton(onClick = { attempt++ }) { Text(L.t("تلاش دوباره", "Retry")) }
        }
    }
}

@Composable
private fun EmptyCard(icon: ImageVector, title: String, sub: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = MaterialTheme.shapes.large, color = bg, contentColor = fg, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(icon, null, Modifier.size(28.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(sub, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), color = fg.copy(alpha = 0.85f))
            }
            Icon(NIcons.KeyboardArrowRight, null)
        }
    }
}

// ---------------------------------------------------------------- dialogs

/**
 * Emergency / national rescue: before it starts, its steps and "Start"; while it runs, each step's state
 * (failed, testing, queued). Hiding keeps it running; Stop cancels it.
 */
@Composable
private fun EmergencyDialog(running: Boolean, onStart: () -> Unit, onClose: () -> Unit) {
    val step by Controller.rescue.collectAsState()
    val national by Controller.rescueNational.collectAsState()
    val search by Controller.search.collectAsState()
    val state by Controller.state.collectAsState()
    // Closes by itself once the rescue ends connected
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(running, state) {
        if (running) started = true
        if (started && !running && state is ConnState.Connected) onClose()
    }
    val names = if (national && started) listOf(L.t("سرورهای داخل ایران", "servers inside Iran"), L.t("همهٔ سرورها بعد از تشخیص دوبارهٔ فایروال", "every server after a new firewall check"), L.t("همهٔ سرورها با تکه‌تکه کردن TLS", "every server with TLS fragmentation"), L.t("WARP در WARP", "WARP in WARP"), L.t("WARP جدید از راه IPv6", "a new WARP over IPv6"))
        else listOf(L.t("اتصال سریع بعد از تشخیص دوبارهٔ فایروال", "quick connect after a new firewall check"), L.t("WARP در WARP", "WARP in WARP"), L.t("WARP جدید از راه IPv6", "a new WARP over IPv6"), L.t("لیست رایگان تازه، تست همهٔ سرورها", "a fresh free list, every server tested"))
    val cs = MaterialTheme.colorScheme
    AppDialog(
        onDismissRequest = { if (!running) onClose() },
        icon = { Icon(NIcons.Warning, null, tint = cs.primary) },
        title = { Text((if (national && started) L.t("اینترنت ملی", "National internet") else L.t("همهٔ راه‌ها را امتحان می‌کنیم", "We'll try every way")), textAlign = TextAlign.Center) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(L.t("این کار چند دقیقه طول می‌کشد. می‌توانید این پنجره را ببندید؛ کار در پس‌زمینه ادامه پیدا می‌کند.", "This takes a few minutes. You can close this window; it keeps going in the background."), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                names.forEachIndexed { i, res ->
                    val n = i + 1
                    val failed = started && (n < step || (!running && step == 0))
                    val testing = running && n == step
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(26.dp).clip(CircleShape).background(when {
                            testing -> cs.primary; failed -> cs.errorContainer; else -> cs.surfaceContainerHighest
                        }), contentAlignment = Alignment.Center) {
                            Text(localDigits("$n"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
                                color = when { testing -> cs.onPrimary; failed -> cs.error; else -> cs.onSurfaceVariant })
                        }
                        Text(res, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                            color = if (testing || failed) cs.onSurface else cs.onSurfaceVariant)
                        Text((when { testing -> L.t("در حال تست", "Testing"); failed -> L.t("ناموفق", "Failed"); else -> L.t("در صف", "Queued") }),
                            style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    }
                }
                if (running) Text(searchLine(search, state), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        },
        confirmButton = {
            if (running) TextButton(onClick = onClose) { Text(L.t("پنهان کن", "Hide")) }
            else Button(onClick = { started = true; onStart() }) { Text(L.t("شروع", "Start")) }
        },
        dismissButton = {
            TextButton(onClick = { if (running) Controller.cancelSearch(); onClose() }) {
                Text((if (running) L.t("توقف", "Stop") else L.t("انصراف", "Cancel")), color = if (running) cs.error else cs.primary)
            }
        },
    )
}

// ---------------------------------------------------------------- shared helpers

/** One line describing the running search (quick connect or WARP). */
@Composable
private fun searchLine(search: SearchProgress?, state: ConnState): String = when (search?.stage) {
    null -> if (state is ConnState.Connecting) L.t("در حال اتصال…", "Connecting…") else L.t("تست تأخیر واقعی… %1\$s از %2\$s", "Real delay test… %1\$s/%2\$s").format(localDigits("${0}"), localDigits("${0}"))
    0 -> L.t("تشخیص فایروال این شبکه…", "Detecting the firewall on this network…")
    1 -> L.t("تست سرورها: %1\$s از %2\$s", "Testing servers: %1\$s of %2\$s").format(localDigits("${search.done}"), localDigits("${search.total}"))
    2 -> L.t("بررسی سرعت %1\$s از %2\$s: %3\$s", "Checking speed %1\$s/%2\$s: %3\$s").format(localDigits("${search.done}"), localDigits("${search.total}"), search.name.orEmpty())
    Controller.STAGE_WARP -> L.t("بررسی %1\$s سرور WARP ذخیره‌شده…", "Checking your %1\$s saved WARP servers…").format(localDigits("${search.total}"))
    Controller.STAGE_WARP + 1 -> L.t("ساخت حساب WARP…", "Creating a WARP account…")
    Controller.STAGE_WARP + 2 -> L.t("تست endpointهای WARP: %1\$s از %2\$s", "Testing WARP endpoints: %1\$s/%2\$s").format(localDigits("${search.done}"), localDigits("${search.total}"))
    Controller.STAGE_WARP + 3 -> L.t("بررسی WARP در WARP…", "Checking WARP in WARP…")
    else -> L.t("اتصال در حالت خودکار (%1\$s سرور)…", "Connecting in auto mode (%1\$s servers)…").format(localDigits("${search.total}"))
}

/** Overall progress of a search over its four steps (for the ring around the button). */
private fun searchFraction(search: SearchProgress?): Float {
    if (search == null) return 0f
    val f = if (search.total == 0) 0f else search.done.toFloat() / search.total
    val step = (if (search.stage >= Controller.STAGE_WARP) search.stage - Controller.STAGE_WARP else search.stage).coerceIn(0, 3)
    return (step + f) / 4f
}

/** "New version" chip next to the app name; downloads, verifies and installs the new version. */
@Composable
private fun UpdateBadge(onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val st by Updater.state.collectAsState()
    var ask by remember { mutableStateOf<Updater.Release?>(null) }
    val (label, release) = when (val u = st) {
        is Updater.State.Available -> L.t("نسخهٔ جدید", "New version") to u.release
        is Updater.State.Downloading -> localDigits("${(u.progress * 100).toInt()}٪") to null
        is Updater.State.Ready -> L.t("نصب آپدیت", "Install update") to u.release
        else -> return
    }
    Surface(
        onClick = {
            when (val u = st) {
                is Updater.State.Ready -> installUpdate(u.file)
                else -> ask = release
            }
        },
        enabled = release != null,
        shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Row(Modifier.height(28.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(NIcons.SystemUpdate, null, Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
    ask?.let { r ->
        AppDialog(
            onDismissRequest = { ask = null },
            icon = { Icon(NIcons.SystemUpdate, null) },
            title = { Text((if (r.beta) L.t("نسخهٔ آزمایشی %1\$s نتینو آماده است", "Test version %1\$s of Netino is available") else L.t("نسخهٔ %1\$s نتینو آمده", "Netino %1\$s is available")).format(r.version)) },
            text = { Text((if (r.beta) L.t("این را می‌بینید چون نسخه‌های آزمایشی در تنظیمات روشن است.", "You see this because test versions are on in Settings.") + "\n\n" else "") + L.t("نسخهٔ جدید از گیت‌هاب دانلود و درستی فایل بررسی می‌شود، بعد «نصب آپدیت» را بزنید. سرورها و تنظیمات شما حفظ می‌شوند.", "The new version is downloaded from GitHub and the file is verified; then press Install update. Your servers and settings are kept.")) },
            confirmButton = {
                Button(onClick = { ask = null; scope.launch { Updater.download(r) } }) {
                    Text(L.t("آپدیت کن", "Update"))
                }
            },
            dismissButton = { TextButton(onClick = { ask = null }) { Text(L.t("بعداً", "Later")) } },
        )
    }
}

/** Where "fastest" and the pickers look: everything, my servers, a subscription or a group. */
@Composable
internal fun scopeOptions(): List<Pair<String, String>> {
    val subs by Repository.subscriptions.collectAsState()
    val groups by Repository.groups.collectAsState()
    return buildList {
        add("all" to L.t("همهٔ سرورها", "All servers"))
        add("manual" to L.t("سرورهای من", "My servers"))
        subs.forEach { add("sub:${it.id}" to subTitle(it)) }
        groups.forEach { add("group:${it.id}" to it.name) }
    }
}

/** A subscription's name in lists: Netino's own free list, the name it was given, or its address. */
internal fun subTitle(s: Subscription) = if (s.builtIn) L.t("نتینو (رایگان، تست خودکار)", "Netino (free, auto-tested)") else s.name.ifBlank { s.url }

@Composable
private fun scopeLabel(scope: String): String {
    val options = scopeOptions()
    return options.firstOrNull { it.first == scope }?.second ?: options.first().second
}

/** "5 minutes ago", "yesterday", … in the app's language. */
internal fun ago(at: Long): String {
    val min = ((System.currentTimeMillis() - at) / 60_000).coerceAtLeast(0)
    return when {
        min < 1 -> L.t("همین الان", "just now")
        min < 60 -> L.t("${localDigits("$min")} دقیقه پیش", "$min min ago")
        min < 24 * 60 -> L.t("${localDigits("${min / 60}")} ساعت پیش", "${min / 60} h ago")
        min < 48 * 60 -> L.t("دیروز", "yesterday")
        else -> L.t("${localDigits("${min / (24 * 60)}")} روز پیش", "${min / (24 * 60)} days ago")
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
    AppDialog(
        onDismissRequest = { Controller.dismissAdmin() },
        icon = { Icon(NIcons.Security, null, tint = cs.primary) },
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
