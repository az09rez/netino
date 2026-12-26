package com.netino.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netino.desktop.ConfigFiles
import com.netino.desktop.ConnState
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.desktop.Platform
import com.netino.desktop.Problems
import com.netino.desktop.ui.NIcons
import com.netino.vpn.core.Warp
import com.netino.vpn.data.PingKind
import com.netino.vpn.data.Repository
import com.netino.vpn.data.Server
import com.netino.vpn.data.ServerGroup
import com.netino.vpn.data.ServerSort
import com.netino.vpn.data.Subscription
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Real delay first (lowest wins), then quick-ping results, then untested, then failed. */
private fun pingRank(s: Server) = when {
    s.lastPingMs > 0 && s.pingKind == PingKind.REAL -> 0
    s.lastPingMs > 0 -> 1
    s.lastPingMs == -1L -> 2
    else -> 3
}

private val UPDATE_HOURS = listOf(0, 1, 6, 12, 24)

/** One collapsible section of the list. */
private class Section(
    val key: String, val title: String, val servers: List<Server>,
    val sub: Subscription? = null, val group: ServerGroup? = null,
)

/** How a section's header reads: its icon, the line under the title, and how much of the subscription is used. */
/** [note]: the seller's message from the panel (its `announce` header), under the meta line. */
private class SectionLook(val icon: ImageVector, val meta: String, val warn: Boolean, val expired: Boolean, val used: Float?, val note: String? = null)

private val SectionShape = RoundedCornerShape(24.dp)
private val TopShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
private val BottomShape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)

@Composable
fun ServersScreen(onMessage: (String) -> Unit) {
    val servers by Repository.servers.collectAsState()
    val subs by Repository.subscriptions.collectAsState()
    val groups by Repository.groups.collectAsState()
    val settings by Repository.settings.collectAsState()
    val state by Controller.state.collectAsState()
    val connectedId = (state as? ConnState.Connected)?.server?.id
    // While connected or connecting a click moves to that server; otherwise it only chooses it
    val onPick = { s: Server -> if (state is ConnState.Connected || state is ConnState.Connecting) Controller.connect(s) else Repository.select(s.id) }
    val onConnect = { s: Server -> Controller.connect(s) }
    val search by Controller.search.collectAsState()
    // A test of the list, as opposed to a search that ends in a connection
    val progress = search?.takeIf { it.stage == 1 && state !is ConnState.Connecting }?.let { it.done to it.total }
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme

    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val sort = settings.serverSort
    var refreshing by remember { mutableIntStateOf(0) }
    var subToDelete by remember { mutableStateOf<Subscription?>(null) }
    var subInterval by remember { mutableStateOf<Subscription?>(null) }
    var groupsFor by remember { mutableStateOf<Server?>(null) }
    var qrFor by remember { mutableStateOf<Server?>(null) }
    var newGroup by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<ServerGroup?>(null) }
    var groupToDelete by remember { mutableStateOf<ServerGroup?>(null) }
    // "My servers" and WARP have no record of their own: deleting them deletes their servers
    var serversToDelete by remember { mutableStateOf<Section?>(null) }
    var sharing by remember { mutableStateOf<Section?>(null) }
    var sortMenu by remember { mutableStateOf(false) }
    var testMenu by remember { mutableStateOf(false) }
    // A deleted server is only hidden for a few seconds, so "undo" can bring it back untouched
    // (deleting for real also unregisters WARP accounts, which can't be undone).
    var pending by remember { mutableStateOf<Server?>(null) }
    fun commitDelete() { pending?.let { Repository.deleteServer(it.id) }; pending = null }
    fun delete(s: Server) { commitDelete(); pending = s }
    LaunchedEffect(pending) { if (pending != null) { delay(5000); commitDelete() } }
    DisposableEffect(Unit) { onDispose { pending?.let { Repository.deleteServer(it.id) } } }

    // WARP servers have their own check (it removes the dead ones), so "test all" leaves them out
    fun test(real: Boolean, list: List<Server> = Repository.servers.value.filter { it.subscriptionId != Warp.SUB }) = Controller.testServers(list, real)

    fun List<Server>.shown(): List<Server> = filter { it.id != pending?.id }
        .filter { query.isBlank() || it.name.contains(query, true) || it.address.contains(query, true) }
        .let { l ->
            when (sort) {
                ServerSort.DEFAULT -> l
                ServerSort.PING -> l.sortedWith(compareBy<Server>({ pingRank(it) }, { it.lastPingMs }))
                ServerSort.NAME -> l.sortedBy { it.name.lowercase() }
            }
        }

    // The user's own servers first, then WARP, then one section per subscription, then custom groups
    val manualTitle = L.t("سرورهای من", "My servers")
    val sections = listOf(Section("manual", manualTitle, servers.filter { it.subscriptionId == null })) +
        Section(Warp.SUB, L.t("WARP", "WARP"), servers.filter { it.subscriptionId == Warp.SUB }) +
        subs.filter { !it.builtIn }.map { sub -> Section(sub.id, subTitle(sub), servers.filter { it.subscriptionId == sub.id }, sub = sub) } +
        subs.filter { it.builtIn }.map { sub -> Section(sub.id, subTitle(sub), servers.filter { it.subscriptionId == sub.id }, sub = sub) } +
        groups.map { Section("g:${it.id}", it.name, Repository.groupServers(it, servers), group = it) }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val columns = if (twoPanes(maxWidth)) 2 else 1
        Column(Modifier.widthIn(max = if (columns == 2) PAGE_WIDE else PAGE_MAX).fillMaxSize()) {
            // ---- top bar: the title, or a search box that grows from the icons to where the title was ----
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AnimatedContent(
                    searching, Modifier.weight(1f), label = "search",
                    transitionSpec = { (fadeIn() + expandHorizontally(expandFrom = Alignment.End)) togetherWith (fadeOut() + shrinkHorizontally()) },
                ) { open ->
                    if (open) {
                        val focus = remember { FocusRequester() }
                        LaunchedEffect(Unit) { focus.requestFocus() }
                        OutlinedTextField(
                            query, { query = it }, singleLine = true, placeholder = { Text(L.t("جستجو", "Search")) },
                            leadingIcon = { Icon(NIcons.Search, null) }, shape = CircleShape,
                            modifier = Modifier.fillMaxWidth().padding(start = 8.dp).focusRequester(focus).onPreviewKeyEvent { e ->
                                (e.key == Key.Escape && e.type == KeyEventType.KeyDown).also { if (it) { searching = false; query = "" } }
                            },
                        )
                    } else {
                        Text(L.t("سرورها", "Servers"), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 24.sp),
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp))
                    }
                }
                TipButton(if (searching) NIcons.Close else NIcons.Search, if (searching) L.t("بستن جستجو", "Close search") else L.t("جستجو", "Search"),
                    { searching = !searching; if (!searching) query = "" })
                Box {
                    val sortName = sortLabel(sort)
                    TipButton(NIcons.Sort, L.t("مرتب‌سازی: %1\$s", "Sort: %1\$s").format(sortName), { sortMenu = true })
                    DropdownMenu(sortMenu, onDismissRequest = { sortMenu = false }, shape = MaterialTheme.shapes.medium) {
                        ServerSort.entries.forEach { s ->
                            DropdownMenuItem({ Text(sortLabel(s)) }, { sortMenu = false; Repository.updateSettings { it.copy(serverSort = s) } },
                                leadingIcon = { RadioButton(s == sort, onClick = null) })
                        }
                        HorizontalDivider()
                        MenuItem(L.t("گروه جدید", "New group"), NIcons.CreateNewFolder) { sortMenu = false; newGroup = true }
                        DropdownMenuItem({ Text(L.t("به‌روزرسانی اشتراک‌ها", "Update subscriptions")) }, enabled = refreshing == 0, onClick = {
                            sortMenu = false
                            scope.launch { refreshing++; Repository.refreshAllSubscriptions(); refreshing-- }
                        }, leadingIcon = { Icon(NIcons.Refresh, null) })
                    }
                }
                Box {
                    val testing = progress != null
                    TipButton(
                        NIcons.NetworkCheck, if (testing) L.t("توقف", "Stop") else L.t("تست همه", "Test all"),
                        onClick = { if (testing) Controller.cancelSearch() else testMenu = true },
                        enabled = testing || search == null,
                        modifier = Modifier.semantics { stateDescription = if (testing) L.t("در حال تست", "Testing") else "" },
                        colors = if (testing) IconButtonDefaults.iconButtonColors(containerColor = cs.primaryContainer, contentColor = cs.onPrimaryContainer)
                        else IconButtonDefaults.iconButtonColors(contentColor = cs.onSurfaceVariant),
                    )
                    DropdownMenu(testMenu, onDismissRequest = { testMenu = false }, shape = MaterialTheme.shapes.medium) {
                        MenuItem(L.t("تأخیر واقعی", "Real delay"), NIcons.Speed) { testMenu = false; test(true) }
                        MenuItem(L.t("پینگ سریع", "Quick ping"), NIcons.NetworkPing) { testMenu = false; test(false) }
                        MenuItem(L.t("سرور یاب", "Server finder"), NIcons.Search) { testMenu = false; Ui.finderOpen.value = true }
                    }
                }
                Tip(L.t("افزودن سرور", "Add server")) { Surface(onClick = { Ui.addOpen.value = true }, shape = RoundedCornerShape(16.dp), color = cs.primaryContainer, contentColor = cs.onPrimaryContainer,
                    modifier = Modifier.padding(start = 4.dp).size(48.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(NIcons.Add, L.t("افزودن سرور", "Add server")) }
                } }
            }
            progress?.let { (d, t) ->
                LinearProgressIndicator(
                    progress = { if (t == 0) 0f else d.toFloat() / t },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(4.dp)
                        .semantics { contentDescription = L.t("در حال تست %1\$s/%2\$s", "Testing %1\$s/%2\$s").format(localDigits("${d}"), localDigits("${t}")) },
                    color = cs.primary, trackColor = cs.primaryContainer, gapSize = 0.dp, drawStopIndicator = {},
                )
            }

            val list = rememberLazyListState()
            // What was just added is at the top: shown, wherever the list was
            val own = servers.count { it.subscriptionId == null } + subs.size * 100_000
            var before by remember { mutableIntStateOf(own) }
            LaunchedEffect(own) { if (own > before) list.animateScrollToItem(0); before = own }
            Box(Modifier.weight(1f)) {
                LazyColumn(
                    Modifier.fillMaxSize(), state = list,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = if (pending != null) 88.dp else 16.dp),
                ) {
                    // Always the first item: a list keeps its first visible one in place, so new servers would open above it
                    item(key = "top") { Spacer(Modifier.height(1.dp)) }
                    if (servers.isEmpty()) item {
                        Text(L.t("هنوز سروری ندارید. «افزودن» را بزنید و لینک کانفیگ یا اشتراک را بچسبانید.", "No servers yet. Click \"Add\" and paste a config or subscription link."), Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge,
                            color = cs.onSurfaceVariant)
                    }
                    var first = true
                    for (sec in sections) {
                        val shown = sec.servers.shown()
                        if ((sec.key == "manual" || sec.key == Warp.SUB) && sec.servers.isEmpty()) continue
                        if (query.isNotBlank() && shown.isEmpty()) continue
                        // Saved in settings, so a closed section stays closed across tabs and restarts
                        val open = query.isNotBlank() || sec.key !in settings.collapsed
                        val withRows = open && shown.isNotEmpty()
                        val top = if (first) 0.dp else 12.dp
                        first = false
                        item(key = "h_${sec.key}") {
                            SectionHeader(
                                sec, look = sectionLook(sec), count = sec.servers.size,
                                containsConnected = sec.servers.any { it.id == connectedId },
                                expanded = open, shape = if (withRows) TopShape else SectionShape,
                                refreshing = refreshing > 0 && sec.sub != null,
                                modifier = Modifier.padding(top = top).animateItem(),
                                onToggle = { Repository.toggleCollapsed(sec.key) },
                                onTest = if (sec.key == Warp.SUB) { {
                                    // WARP servers are free to make again: the ones that no longer answer are removed
                                    Controller.checkWarpServers { ok, gone ->
                                        onMessage(L.t("%1\$s سالم • %2\$s پاک شد", "%1\$s working • %2\$s removed").format(localDigits("$ok"), localDigits("$gone")))
                                    }
                                } } else { { test(true, sec.servers) } },
                                onRefresh = sec.sub?.let { s -> { scope.launch {
                                    refreshing++
                                    Repository.refreshSubscription(s.id).onFailure { onMessage(subscriptionMessage(it)) }
                                    refreshing--
                                }; Unit } },
                                onInterval = sec.sub?.let { s -> { subInterval = s } },
                                onRename = sec.group?.let { g -> { renaming = g } },
                                // Every category but Netino's own can be deleted and shared
                                onDelete = sec.group?.let { g -> { groupToDelete = g } }
                                    ?: sec.sub?.let { s -> if (s.builtIn) null else { { subToDelete = s } } }
                                    ?: if (sec.sub == null && sec.servers.isNotEmpty()) { { serversToDelete = sec } } else null,
                                onShare = if (sec.sub?.builtIn == true || (sec.servers.isEmpty() && sec.sub == null)) null else { { sharing = sec } },
                                // Links the panel sent with the subscription (checked when it was updated: web pages and Telegram only)
                                onSupport = sec.sub?.supportUrl?.takeIf { it.isNotBlank() }?.let { u -> { openPanelLink(u, onMessage) } },
                                onWebPage = sec.sub?.webPageUrl?.takeIf { it.isNotBlank() }?.let { u -> { openPanelLink(u, onMessage) } },
                            )
                        }
                        // A wide window: two servers to a row, inside the same card
                        if (withRows) itemsIndexed(shown.chunked(columns), key = { _, row -> "${sec.key}/${row[0].id}" }) { i, row ->
                            val last = i == (shown.size - 1) / columns
                            Column(Modifier.animateItem().clip(if (last) BottomShape else RectangleShape).background(cs.surfaceContainer)) {
                                if (i == 0) HorizontalDivider(color = cs.outlineVariant)
                                Row {
                                    for (s in row) ServerItem(
                                        s, selected = s.id == settings.selectedServerId, connected = s.id == connectedId,
                                        onClick = { onPick(s) },
                                        onConnect = { onConnect(s) },
                                        onCopy = { Qr.copy(Repository.serverLink(s)); onMessage(L.t("کپی شد", "Copied")) },
                                        onTest = { Controller.testServers(listOf(s)) },
                                        onSaveConf = if (s.wgConf != null) ({ saveConf(s, onMessage) }) else null,
                                        onQr = { qrFor = s },
                                        onDelete = { delete(s) },
                                        onGroups = { groupsFor = s },
                                        onRemoveFromGroup = sec.group?.let { g -> { Repository.setInGroup(g.id, s.id, false) } },
                                        testing = progress != null && s.lastPingMs == -1L,
                                        shape = RectangleShape, container = cs.surfaceContainer, modifier = Modifier.weight(1f),
                                    )
                                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
                PageBar(rememberScrollbarAdapter(list))
            }
        }

        // ---- "deleted · undo" ----
        AnimatedVisibility(pending != null, Modifier.align(Alignment.BottomCenter), enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 }) {
            var last by remember { mutableStateOf("") }
            pending?.let { last = it.name }
            Surface(shape = RoundedCornerShape(14.dp), color = cs.inverseSurface, contentColor = cs.inverseOnSurface, shadowElevation = 4.dp,
                modifier = Modifier.widthIn(max = PAGE_MAX).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
                Row(Modifier.heightIn(min = 52.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(L.t("سرور «%1\$s» حذف شد", "Server “%1\$s” deleted").format(last), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                        modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { pending = null }, colors = ButtonDefaults.textButtonColors(contentColor = cs.inversePrimary)) {
                        Text(L.t("برگرداندن", "Undo"), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

// ---------------- dialogs ----------------
    subToDelete?.let { sub ->
        ConfirmDelete(L.t("اشتراک «%1\$s» و همه سرورهای آن حذف شود؟", "Delete subscription \"%1\$s\" and all its servers?").format(sub.name), onDismiss = { subToDelete = null }) { Repository.deleteSubscription(sub.id) }
    }
    groupToDelete?.let { g ->
        ConfirmDelete(L.t("گروه «%1\$s» حذف شود؟ خود سرورها باقی می‌مانند.", "Delete group \"%1\$s\"? The servers themselves are kept.").format(g.name), onDismiss = { groupToDelete = null }) { Repository.deleteGroup(g.id) }
    }
    serversToDelete?.let { sec ->
        ConfirmDelete(L.t("«%1\$s» و %2\$s سرور آن حذف شود؟", "Delete \"%1\$s\" and its %2\$s servers?").format(sec.title, localDigits("${sec.servers.size}")), onDismiss = { serversToDelete = null }) {
            commitDelete()
            Repository.deleteServers(sec.servers.map { it.id })
        }
    }
    sharing?.let { sec -> ShareSectionDialog(sec, onMessage) { sharing = null } }
    subInterval?.let { sub ->
        val current = subs.firstOrNull { it.id == sub.id }?.updateHours ?: sub.updateHours
        AppDialog(
            onDismissRequest = { subInterval = null },
            title = { Text(L.t("به‌روزرسانی خودکار", "Auto update")) },
            text = {
                Column {
                    UPDATE_HOURS.forEach { h ->
                        Row(
                            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                                .clickable { Repository.setSubscriptionInterval(sub.id, h); subInterval = null }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = h == current, onClick = { Repository.setSubscriptionInterval(sub.id, h); subInterval = null })
                            Text(intervalLabel(h))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { subInterval = null }) { Text(L.t("انصراف", "Cancel")) } },
        )
    }
    groupsFor?.let { s -> GroupPicker(s, groups, onDismiss = { groupsFor = null }) }
    qrFor?.let { s -> QrDialog(s.name, Repository.serverLink(s), L.t("با Netino یا v2rayNG روی گوشی اسکن کنید.", "Scan it with Netino or v2rayNG on the phone.")) { qrFor = null } }
    if (newGroup) NameDialog(L.t("گروه جدید", "New group"), "", onDismiss = { newGroup = false }) { Repository.createGroup(it) }
    renaming?.let { g -> NameDialog(L.t("تغییر نام", "Rename"), g.name, onDismiss = { renaming = null }) { Repository.renameGroup(g.id, it) } }
}

@Composable
private fun ConfirmDelete(text: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AppDialog(
    onDismissRequest = onDismiss,
    title = { Text(L.t("حذف", "Delete")) },
    text = { Text(text) },
    confirmButton = { TextButton(onClick = { onConfirm(); onDismiss() }) { Text(L.t("حذف", "Delete"), color = Bad) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(L.t("انصراف", "Cancel")) } },
)

@Composable
private fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(L.t("نام گروه", "Group name")) }, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(name); onDismiss() }) { Text(L.t("ذخیره", "Save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(L.t("انصراف", "Cancel")) } },
    )
}

/** Tick the groups a server belongs to, or create a new group containing it. */
@Composable
private fun GroupPicker(server: Server, groups: List<ServerGroup>, onDismiss: () -> Unit) {
    var newName by remember { mutableStateOf("") }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(L.t("گروه‌ها…", "Groups…")) },
        text = {
            Column {
                Text(server.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                groups.forEach { g ->
                    val member = server.id in g.serverIds
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                            .clickable { Repository.setInGroup(g.id, server.id, !member) }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(member, onCheckedChange = { Repository.setInGroup(g.id, server.id, it) })
                        Icon(NIcons.Folder, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(g.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(newName, { newName = it }, singleLine = true, label = { Text(L.t("گروه جدید", "New group")) },
                    modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (newName.isNotBlank()) Repository.createGroup(newName, listOf(server.id))
                onDismiss()
            }) { Text(L.t("تمام", "Done")) }
        },
    )
}

@Composable
private fun sectionLook(sec: Section): SectionLook {
    val sub = sec.sub
    val n = localDigits("${sec.servers.size}")
    return when {
        sec.group != null -> SectionLook(NIcons.Folder, L.t("گروه · %1\$s سرور", "Group · %1\$s servers").format(n), false, false, null)
        sec.key == "manual" -> SectionLook(NIcons.Person, L.t("%1\$s سرور", "%1\$s servers").format(n), false, false, null)
        sec.key == Warp.SUB -> SectionLook(NIcons.Bolt, L.t("اتصال فوق‌سریع کلودفلر", "Cloudflare’s super-fast connection"), false, false, null)
        sub == null -> SectionLook(NIcons.Dns, L.t("%1\$s سرور", "%1\$s servers").format(n), false, false, null)
        sub.builtIn -> {
            val updated = if (sub.lastUpdated > 0) ago(sub.lastUpdated) else null
            SectionLook(NIcons.Lock, listOfNotNull(L.t("حذف‌نشدنی", "Can’t be removed"), L.t("%1\$s کانفیگ", "%1\$s configs").format(n),
                updated?.let { L.t("به‌روز شده %1\$s", "updated %1\$s").format(it) }).joinToString(" · "), false, false, null)
        }
        else -> {
            val parts = mutableListOf<String>()
            var used: Float? = null
            if (sub.total > 0) {
                parts += L.t("%1\$s از %2\$s", "%1\$s of %2\$s").format(localDigits(formatBytes(sub.used.coerceAtMost(sub.total))), localDigits(formatBytes(sub.total)))
                used = (sub.used.toDouble() / sub.total).toFloat().coerceIn(0f, 1f)
            }
            val msLeft = sub.expire * 1000 - System.currentTimeMillis()
            val expired = (sub.expire > 0 && msLeft <= 0) || (used != null && used >= 1f)
            if (sub.expire > 0 && msLeft > 0) {
                val days = (msLeft / 86_400_000L).toInt()
                parts += L.t("%1\$s روز مانده", "%1\$s days left").format(localDigits("$days"))
            }
            if (expired) { parts.clear(); parts += L.t("تمام شده · تمدید کنید", "Expired · renew it") }
            if (parts.isEmpty()) {
                parts += L.t("%1\$s سرور", "%1\$s servers").format(n)
                if (sub.updateHours > 0) parts += intervalLabel(sub.updateHours)
            }
            val warn = !expired && ((used ?: 0f) >= 0.8f || (sub.expire > 0 && msLeft < 3 * 86_400_000L))
            SectionLook(if (expired) NIcons.CloudOff else NIcons.CloudSync, parts.joinToString(" · "), warn, expired,
                if (expired) 1f else used, sub.announce.ifBlank { null })
        }
    }
}

/** A section's header: tap to open or close it; its menu tests, refreshes or deletes it. */
@Composable
private fun SectionHeader(
    sec: Section, look: SectionLook, count: Int, containsConnected: Boolean, expanded: Boolean, shape: Shape, refreshing: Boolean,
    modifier: Modifier, onToggle: () -> Unit, onTest: () -> Unit, onRefresh: (() -> Unit)?, onInterval: (() -> Unit)?,
    onRename: (() -> Unit)?, onDelete: (() -> Unit)?, onShare: (() -> Unit)? = null,
    onSupport: (() -> Unit)? = null, onWebPage: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val st = MaterialTheme.status
    val tone = when { look.expired -> cs.error; look.warn -> st.warnText; else -> null }
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, LocalMotion.current.spec(Motion.Medium))
    var menu by remember { mutableStateOf(false) }
    val expandedLabel = (if (expanded) L.t("باز", "Expanded") else L.t("بسته", "Collapsed"))
    // A right click opens the same menu as ⋮ (share, delete...)
    Surface(shape = shape, color = cs.surfaceContainer,
        modifier = modifier.fillMaxWidth().clip(shape).clickable(onClick = onToggle).rightClick { menu = true }
            .semantics { stateDescription = expandedLabel }) {
        Column {
            Row(Modifier.heightIn(min = 60.dp).padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(look.icon, null, Modifier.size(28.dp), tint = tone ?: cs.primary)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(sec.title, style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp), fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (containsConnected) {
                            Spacer(Modifier.width(6.dp))
                            Box(Modifier.size(8.dp).clip(CircleShape).background(st.good))
                        }
                    }
                    Text(look.meta, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                        fontWeight = if (tone != null) FontWeight.SemiBold else FontWeight.Normal, color = tone ?: cs.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    look.note?.let { note ->
                        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 2.dp)) {
                            Icon(NIcons.Notifications, L.t("پیام فروشنده", "Seller's message"), Modifier.size(16.dp).padding(top = 1.dp), tint = cs.primary)
                            Text(note, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = cs.onSurface,
                                maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (refreshing && onRefresh != null) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(localDigits("$count"), style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = cs.onSurfaceVariant)
                Icon(NIcons.ExpandMore, null, Modifier.rotate(rotation), tint = cs.onSurfaceVariant)
                Box {
                    IconButton(onClick = { menu = true }) { Icon(NIcons.MoreVert, L.t("گزینه‌های %1\$s", "Options for %1\$s").format(sec.title), tint = cs.onSurfaceVariant) }
                    DropdownMenu(menu, onDismissRequest = { menu = false }, shape = MaterialTheme.shapes.medium) {
                        MenuItem(L.t("تأخیر واقعی", "Real delay"), NIcons.Speed) { menu = false; onTest() }
                        onRefresh?.let { MenuItem(L.t("به‌روزرسانی", "Refresh"), NIcons.Refresh) { menu = false; it() } }
                        onInterval?.let { MenuItem(L.t("به‌روزرسانی خودکار", "Auto update"), NIcons.Schedule) { menu = false; it() } }
                        onRename?.let { MenuItem(L.t("تغییر نام", "Rename"), NIcons.DriveFileRenameOutline) { menu = false; it() } }
                        onShare?.let { MenuItem(L.t("اشتراک‌گذاری", "Share"), NIcons.Share) { menu = false; it() } }
                        onSupport?.let { MenuItem(L.t("پشتیبانی", "Support"), NIcons.SupportAgent) { menu = false; it() } }
                        onWebPage?.let { MenuItem(L.t("صفحهٔ اشتراک", "Subscription page"), NIcons.Language) { menu = false; it() } }
                        onDelete?.let {
                            DropdownMenuItem({ Text(L.t("حذف", "Delete"), color = cs.error) }, { menu = false; it() },
                                leadingIcon = { Icon(NIcons.Delete, null, tint = cs.error) })
                        }
                    }
                }
            }
            look.used?.let { f ->
                LinearProgressIndicator(
                    progress = { f },
                    color = if (look.expired) cs.error else if (look.warn) st.warn else cs.primary,
                    trackColor = cs.outlineVariant, gapSize = 0.dp, drawStopIndicator = {},
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp).height(6.dp).clip(CircleShape),
                )
            }
        }
    }
}

/** Opens a subscription's support or web page link in the browser or Telegram. */
private fun openPanelLink(url: String, onMessage: (String) -> Unit) {
    if (!Platform.openLink(url)) onMessage(L.t("برنامه‌ای در این کامپیوتر این لینک را باز نمی‌کند", "No program on this computer opens this link"))
}

private fun sortLabel(s: ServerSort) = when (s) {
    ServerSort.DEFAULT -> L.t("پیش‌فرض", "Default"); ServerSort.PING -> L.t("سریع‌ترین", "Fastest"); ServerSort.NAME -> L.t("نام", "Name")
}

@Composable
private fun MenuItem(label: String, icon: ImageVector, onClick: () -> Unit) =
    DropdownMenuItem({ Text(label) }, onClick, leadingIcon = { Icon(icon, null) })

@Composable
private fun intervalLabel(hours: Int): String =
    if (hours == 0) L.t("خاموش", "Off") else L.t("هر %1\$s ساعت", "Every %1\$s hours").format(localDigits("${hours}"))

/** Shares a category: its subscription link (if it has one) or its configs, as text or as a file Netino imports back. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShareSectionDialog(sec: Section, onMessage: (String) -> Unit, onDismiss: () -> Unit) {
    var qr by remember { mutableStateOf(false) }
    fun copy(text: String) { Qr.copy(text); onMessage(L.t("کپی شد", "Copied")) }
    val cs = MaterialTheme.colorScheme
    val links = remember(sec) { sec.servers.map { Repository.serverLink(it) }.filter { it.isNotBlank() }.joinToString("\n") }
    AppDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(NIcons.Share, null) },
        title = { Text(L.t("اشتراک‌گذاری «%1\$s»", "Share \"%1\$s\"").format(sec.title), textAlign = TextAlign.Center) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                sec.sub?.let { sub ->
                    Text(L.t("لینک اشتراک", "Subscription link"), style = MaterialTheme.typography.titleSmall)
                    Text(L.t("همان آدرسی که اضافه کردید: هر کس آن را بگیرد فهرست و به‌روزرسانی‌هایش را دارد.", "The address you added: whoever gets it receives the list and its updates."), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { copy(sub.url) }) { Text(L.t("کپی", "Copy")) }
                        OutlinedButton(onClick = { qr = true }) { Text(L.t("نمایش QR", "Show QR")) }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 6.dp), color = cs.outlineVariant)
                }
                Text(L.t("کانفیگ‌ها (%1\$s)", "Configs (%1\$s)").format(localDigits("${sec.servers.size}")), style = MaterialTheme.typography.titleSmall)
                Text(L.t("همهٔ سرورهای آن، حتی اگر لینک اشتراک را دیگر ندارید. نتینو هم متن و هم فایل را وارد می‌کند.", "Every server in it, even if you no longer have the subscription link. Netino imports both the text and the file."), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (links.isNotEmpty()) {
                        FilledTonalButton(onClick = { copy(links) }) { Text(L.t("کپی متن", "Copy as text")) }
                    }
                    OutlinedButton(onClick = { saveSection(sec, onMessage); onDismiss() }) { Text(L.t("ذخیره به صورت فایل", "Save as a file")) }
                }
                Text(L.t("هر کسی این‌ها را داشته باشد می‌تواند از این سرورها استفاده کند.", "Anyone who has these can use the servers."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.status.warnText)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(L.t("بستن", "Close")) } },
    )
    sec.sub?.let { if (qr) QrDialog(sec.title, it.url, L.t("با گوشی اسکن کنید تا این اشتراک آنجا هم اضافه شود.", "Scan it with the phone to add this subscription there too.")) { qr = false } }
}

/** A category's configs as one text file, which Netino imports back. */
private fun saveSection(sec: Section, onMessage: (String) -> Unit) {
    val folder = pickFolder(System.getProperty("user.home"), L.t("ذخیرهٔ کانفیگ‌ها در", "Save the configs in")) ?: return
    val name = "Netino-" + sec.title.replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-').ifEmpty { "servers" } + ".txt"
    save(onMessage) { listOf(freeName(java.io.File(folder), name).apply { writeText(sec.servers.map { Repository.serverLink(it) }.filter { it.isNotBlank() }.joinToString("\n")) }) }
}

/** A WireGuard / WARP server as the .conf file its own app reads. */
private fun saveConf(s: Server, onMessage: (String) -> Unit) {
    val folder = pickFolder(System.getProperty("user.home"), L.t("ذخیرهٔ فایل وایرگارد در", "Save the WireGuard file in")) ?: return
    save(onMessage) { ConfigFiles.wireGuardFiles(s).map { (n, t) -> freeName(java.io.File(folder), n).apply { writeText(t) } } }
}

/** Writes the files, then shows them in their folder; [freeName] keeps it from ever going over one that is already there. */
private fun save(onMessage: (String) -> Unit, write: () -> List<java.io.File>) = runCatching(write)
    .onSuccess { f -> f.firstOrNull()?.let { Platform.reveal(it) }; onMessage(L.t("ذخیره شد: ", "Saved: ") + f.joinToString { it.name }) }
    .onFailure { onMessage(L.t("ذخیره نشد: ${Problems.text(it)}", "Couldn't save: ${Problems.text(it)}")) }

/** "name.conf", or "name-2.conf" when that exists. */
internal fun freeName(dir: java.io.File, name: String): java.io.File =
    generateSequence(1) { it + 1 }.map { i -> java.io.File(dir, if (i == 1) name else name.substringBeforeLast('.') + "-$i." + name.substringAfterLast('.')) }.first { !it.exists() }
