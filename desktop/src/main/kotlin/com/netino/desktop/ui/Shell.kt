package com.netino.desktop.ui

import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.desktop.ui.NIcons
import com.netino.vpn.core.Warp
import com.netino.vpn.data.Repository
import com.netino.vpn.data.Server
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** What is open in the window. How it is laid out follows the window's size: see Adaptive.kt. */
object Ui {
    /** 0 home, 1 servers, 2 settings, 4 usage. */
    val tab = MutableStateFlow(0)
    val finderOpen = MutableStateFlow(false)
    val addOpen = MutableStateFlow(false)
    /** Search everywhere (Ctrl+K): actions, pages and every setting. */
    val paletteOpen = MutableStateFlow(false)
    /** The settings page on show ("" = the list of pages). */
    val settingsCat = MutableStateFlow("")
    /** What is typed in the settings page's search. */
    val settingsQuery = MutableStateFlow("")
    /** The setting a search led to: its page scrolls to it and marks it. */
    internal val settingsFocus = MutableStateFlow<SettingEntry?>(null)
    /** The guide covers the whole window, as on the phone. */
    val guideOpen = MutableStateFlow(false)
    /** Which of its answers is open. */
    val guideTopic = MutableStateFlow(0)
    /** "Erase all data" asks first, wherever it was started from. */
    val eraseAsk = MutableStateFlow(false)

    /** The four sections, the same as on the phone. */
    val TABS = listOf(
        0 to { NavEntry(L.t("خانه", "Home"), NIcons.Shield, NIcons.ShieldFilled) },
        1 to { NavEntry(L.t("سرورها", "Servers"), NIcons.Dns, NIcons.DnsFilled) },
        4 to { NavEntry(L.t("مصرف", "Usage"), NIcons.DataUsage, NIcons.DataUsageFilled) },
        2 to { NavEntry(L.t("تنظیمات", "Settings"), NIcons.Settings, NIcons.SettingsFilled) },
    )

    /** A section, at its first page. */
    fun open(t: Int) { guideOpen.value = false; settingsCat.value = ""; settingsQuery.value = ""; settingsFocus.value = null; tab.value = t }

    /** The guide, with one of its answers open. */
    fun openGuide(topic: Int = 0) { guideTopic.value = topic; guideOpen.value = true }

    /** From a page to the one it was opened from; what was typed in the search is still there. */
    fun settingsBack() {
        settingsFocus.value = null
        settingsCat.value = if (settingsQuery.value.isNotBlank()) "" else SETTINGS_CATS.firstOrNull { it.id == settingsCat.value }?.parent.orEmpty()
    }

    /** One step back (Esc): out of the guide, a settings page or its search. False when there is nowhere to go. */
    fun back(): Boolean = when {
        guideOpen.value -> { guideOpen.value = false; true }
        tab.value == 2 && settingsCat.value.isNotEmpty() -> { settingsBack(); true }
        tab.value == 2 && settingsQuery.value.isNotEmpty() -> { settingsQuery.value = ""; true }
        else -> false
    }

    /** A settings page ("" = the list of them). */
    fun openSettings(cat: String) {
        settingsFocus.value = null
        guideOpen.value = false
        settingsCat.value = cat
        tab.value = 2
    }

    /** One setting picked from a search: its page, scrolled to it. What was typed stays, for the way back. */
    internal fun openSetting(e: SettingEntry) {
        if (e.card == "more") { eraseAsk.value = true; return }
        openSettings(if (e.cat == MAIN) "" else e.cat)
        if (e.cat == MAIN) settingsQuery.value = ""
        settingsFocus.value = e
    }
}

/** A page of one column is never wider than this (a phone's layout stretched across a monitor is hard to read). */
val PAGE_MAX = 640.dp

@Composable
fun AppShell(onMessage: (String) -> Unit, page: @Composable (Int) -> Unit) {
    val tab by Ui.tab.collectAsState()
    val finder by Ui.finderOpen.collectAsState()
    val adding by Ui.addOpen.collectAsState()
    val palette by Ui.paletteOpen.collectAsState()
    val guide by Ui.guideOpen.collectAsState()
    val erase by Ui.eraseAsk.collectAsState()
    val settings by Repository.settings.collectAsState()
    val cs = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = cs.background, contentColor = cs.onBackground) {
        if (!settings.introDone) { PageColumn { IntroScreen(onMessage) }; return@Surface }
        BoxWithConstraints {
            val nav = navKind(maxWidth)
            val items = Ui.TABS.map { it.second() }
            val selected = Ui.TABS.indexOfFirst { it.first == tab }
            val saved = rememberSaveableStateHolder()
            CompositionLocalProvider(LocalNavKind provides nav) {
                // One tree for every size, so that resizing keeps where each page was scrolled to and what was open on it
                Row(Modifier.fillMaxSize()) {
                    if (nav != NavKind.BAR) SideNav(nav, items, selected) { i -> Ui.open(Ui.TABS[i].first) }
                    Column(Modifier.weight(1f)) {
                        Box(Modifier.weight(1f)) {
                            if (guide) PageColumn { GuideScreen(onBack = { Ui.guideOpen.value = false }) }
                            else saved.SaveableStateProvider(tab) { page(tab) }
                        }
                        if (nav == NavKind.BAR && !guide) NetinoNavBar(items, selected) { i -> Ui.open(Ui.TABS[i].first) }
                    }
                }
            }
        }
    }
    if (palette) CommandPalette(onMessage, onDismiss = { Ui.paletteOpen.value = false })
    if (finder) FinderSheet(onPick = { Ui.finderOpen.value = false; Controller.connect(it) }, onDismiss = { Ui.finderOpen.value = false })
    if (adding) AddServerSheet(onDismiss = { Ui.addOpen.value = false }, onMessage = onMessage)
    if (erase) EraseDialog(null, onDismiss = { Ui.eraseAsk.value = false }) {
        Ui.eraseAsk.value = false
        onMessage(L.t("همهٔ اطلاعات پاک شد", "Everything was erased"))
    }
}

@Composable
internal fun PageColumn(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { Box(Modifier.widthIn(max = PAGE_MAX).fillMaxSize()) { content() } }

/** A keyboard key, as it's written on the keyboard (always left to right). */
@Composable
internal fun Kbd(keys: String) {
    val cs = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Surface(shape = RoundedCornerShape(5.dp), color = Color.Transparent, border = BorderStroke(1.dp, cs.outline)) {
            Text(keys, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp))
        }
    }
}

// ---------------------------------------------------------------- search everywhere

internal class PaletteItem(val icon: ImageVector, val label: String, val where: String, val keys: String, val shortcut: String? = null, val run: () -> Unit)

/** Every action, page and setting, found by any word in either language; arrows and Enter pick one. */
internal fun paletteItems(onMessage: (String) -> Unit): List<PaletteItem> {
    val action = L.t("کار", "Action")
    val page = L.t("صفحه", "Page")
    val settings = L.t("تنظیمات", "Settings")
    val nothing = L.t("هیچ راهی وصل نشد", "Nothing got through")
    return listOf(
        PaletteItem(NIcons.PowerSettingsNew, L.t("اتصال یا قطع", "Connect or disconnect"), action, "connect disconnect اتصال قطع وصل", "Ctrl+Enter") { Controller.toggle() },
        PaletteItem(NIcons.RocketLaunch, L.t("اتصال سریع", "Quick connect"), action, "fastest best سریع بهترین") {
            Controller.connectFastest { onMessage(L.t("هیچ سروری جواب نداد", "No server answered")) }
        },
        PaletteItem(NIcons.Bolt, L.t("اتصال فوق‌سریع (WARP)", "Super-fast connect (WARP)"), action, "warp cloudflare کلودفلر") {
            Controller.connectWarp { if (!it) onMessage(L.t("WARP وصل نشد", "WARP didn't connect")) }
        },
        PaletteItem(NIcons.PublicOff, L.t("اتصال در حالت اینترنت ملی", "Connect in national internet mode"), action, "national internet shutdown اینترنت ملی قطعی") {
            Controller.connectNational { if (!it) onMessage(nothing) }
        },
        PaletteItem(NIcons.Warning, L.t("حالت اضطراری: همهٔ راه‌ها", "Emergency mode: try every way"), action, "emergency rescue nothing connects اضطراری وصل نمی‌شود") {
            Controller.connectEmergency { if (!it) onMessage(nothing) }
        },
        PaletteItem(NIcons.Search, L.t("سرور یاب: امتیاز همهٔ سرورها", "Server finder: score every server"), action, "finder score find سرور یاب امتیاز") { Ui.finderOpen.value = true },
        PaletteItem(NIcons.Add, L.t("افزودن سرور یا اشتراک", "Add a server or subscription"), action, "add paste clipboard qr import افزودن کلیپ‌بورد چسباندن", "Ctrl+N") { Ui.addOpen.value = true },
        PaletteItem(NIcons.NetworkCheck, L.t("تست همهٔ سرورها", "Test all servers"), action, "test ping delay تست تأخیر پینگ") {
            Controller.testServers(Repository.servers.value.filter { it.subscriptionId != Warp.SUB })
        },
        PaletteItem(NIcons.Shield, L.t("خانه", "Home"), page, "home خانه", "Ctrl+1") { Ui.open(0) },
        PaletteItem(NIcons.Dns, L.t("سرورها", "Servers"), page, "servers subscriptions groups سرورها اشتراک گروه", "Ctrl+2") { Ui.open(1) },
        PaletteItem(NIcons.DataUsage, L.t("مصرف", "Usage"), page, "usage data volume مصرف حجم", "Ctrl+3") { Ui.open(4) },
        PaletteItem(NIcons.Settings, settings, page, "settings تنظیمات", "Ctrl+,") { Ui.open(2) },
    ) + SETTINGS_CATS.map { c -> PaletteItem(c.icon, c.title(), settings, c.keys, null) { Ui.openSettings(c.id) } }
}

/** Every single setting, listed once something is typed: picking one opens its card. */
internal fun settingItems(): List<PaletteItem> = SETTINGS_INDEX.filter { it.shown() }.map { e ->
    val c = SETTINGS_CATS.firstOrNull { it.id == e.cat }   // none: a row on the main settings page itself
    val settings = L.t("تنظیمات", "Settings")
    PaletteItem(c?.icon ?: NIcons.Settings, e.title, if (c == null) settings else settings + " · " + c.title(), e.keys) { Ui.openSetting(e) }
}

@Composable
private fun CommandPalette(onMessage: (String) -> Unit, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    var active by remember { mutableIntStateOf(0) }
    val items = remember { paletteItems(onMessage) }
    val single = remember { settingItems() }
    val found = (if (query.isBlank()) items else items + single).filter { matches(query, it.label + " " + it.where + " " + it.keys) }
    val focus = remember { FocusRequester() }
    val list = rememberLazyListState()
    LaunchedEffect(active) { if (active < found.size) list.animateScrollToItem((active - 2).coerceAtLeast(0)) }
    fun pick(i: Int) { found.getOrNull(i)?.let { onDismiss(); it.run() } }
    AppDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(20.dp),
        confirmButton = {},
        text = {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it; active = 0 }, singleLine = true, shape = RoundedCornerShape(14.dp),
                    placeholder = { Text(L.t("جست‌وجوی تنظیمات و کارها…", "Search settings and actions…"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(NIcons.Search, null) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) false else when (e.key) {
                            Key.DirectionDown -> { active = (active + 1).coerceAtMost((found.size - 1).coerceAtLeast(0)); true }
                            Key.DirectionUp -> { active = (active - 1).coerceAtLeast(0); true }
                            Key.Enter, Key.NumPadEnter -> { pick(active); true }
                            Key.Escape -> { onDismiss(); true }
                            else -> false
                        }
                    })
                LaunchedEffect(Unit) { focus.requestFocus() }   // in the dialog's own content: the field is there by now
                if (found.isEmpty()) Text(L.t("چیزی پیدا نشد", "Nothing found"), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp))
                LazyColumn(Modifier.heightIn(max = 400.dp), state = list) {
                    itemsIndexed(found, key = { _, it -> it.label + it.where }) { i, item ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (i == active) cs.surfaceContainerHigh else Color.Transparent)
                            .clickable { pick(i) }.semantics { selected = i == active }.heightIn(min = 52.dp).padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(item.icon, null, tint = cs.primary)
                            Column(Modifier.weight(1f)) {
                                Text(item.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(item.where, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                            item.shortcut?.let { Kbd(it) }
                        }
                    }
                }
                Text(L.t("↑↓ جابه‌جایی · Enter باز کردن · Esc بستن", "↑↓ move · Enter open · Esc close"), style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant)
            }
        },
    )
}
