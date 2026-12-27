package com.netino.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netino.desktop.Autostart
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.desktop.Platform
import com.netino.desktop.Prefs
import com.netino.desktop.Problems
import com.netino.desktop.SystemProxy
import com.netino.desktop.Traffic
import com.netino.desktop.Updater
import com.netino.desktop.Win
import com.netino.desktop.ui.NIcons
import com.netino.vpn.core.GeoFiles
import com.netino.vpn.core.Warp
import com.netino.vpn.core.XrayCore
import com.netino.vpn.data.AppSettings
import com.netino.vpn.data.FragmentMode
import com.netino.vpn.data.NetKey
import com.netino.vpn.data.Repository
import com.netino.vpn.data.Server
import com.netino.vpn.data.WarpExit
import java.io.File
import java.net.Proxy
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A settings page, the same ones as on the phone: icon tile, title, what's inside. The ones with a [parent] open from a
 * row on that page and aren't in the list. [keys]: the words that find it, in both languages.
 */
internal class SettingsCat(
    val id: String, val icon: ImageVector, val tint: Tint, val title: () -> String, val desc: () -> String, val keys: String, val parent: String? = null,
)

internal val SETTINGS_CATS = listOf(
    SettingsCat("general", NIcons.Tune, Tint.BLUE, { L.t("عمومی", "General") }, { L.t("زبان، پوسته و اندازهٔ متن", "Language, theme and text size") },
        both("ظاهر دسترس‌پذیری", "appearance accessibility")),
    SettingsCat("connection", NIcons.AutoMode, Tint.TEAL, { L.t("اتصال هوشمند", "Smart connection") },
        { if (Platform.isWindows) L.t("پراکسی یا تونل کامل، Kill Switch، تعویض خودکار، اتصال دوباره، MTU", "Proxy or full tunnel, kill switch, auto switch, reconnecting, MTU")
            else L.t("Kill Switch، تعویض خودکار، اتصال دوباره، MTU", "Kill switch, auto switch, reconnecting, MTU") },
        both("اتصال نوع ویندوز لینوکس سینی", "connection type Windows Linux tray")),
    SettingsCat("anti", NIcons.Security, Tint.GREEN, { L.t("ضد فیلترینگ", "Anti-censorship") },
        { L.t("WARP، مسیر کلودفلر، تکه‌تکه کردن TLS، IP تمیز", "WARP, Cloudflare route, TLS fragmentation, clean IP") }, both("فیلتر فرگمنت", "filtering")),
    SettingsCat("routing", NIcons.AltRoute, Tint.PURPLE, { L.t("مسیریابی و اشتراک‌گذاری", "Routing and sharing") },
        { L.t("سایت‌های ایرانی مستقیم، خروج از راه WARP، اشتراک با دستگاه‌های دیگر، تونل جداگانه", "Iranian sites direct, exit through WARP, sharing with other devices, split tunnel") },
        both("روتینگ مسیر", "routing direct")),
    SettingsCat("auto", NIcons.Schedule, Tint.BLUE, { L.t("خودکار", "Automatic") },
        { L.t("روشن و خاموش بر اساس شبکه یا ساعت، اتصال خودکار برای برنامه‌ها", "On / off by network or time, auto-connect for apps") }, both("زمان‌بندی", "schedule")),
    SettingsCat("privacy", NIcons.Lock, Tint.ROSE, { L.t("حریم خصوصی و امنیت", "Privacy & security") },
        { L.t("DNS، مسدود کردن تبلیغات، قفل برنامه، اعلان‌ها", "DNS, ad blocking, app lock, notifications") }, both("رمز اعلان", "password")),
    SettingsCat("backup", NIcons.Backup, Tint.TEAL, { L.t("پشتیبان‌گیری", "Backup") },
        { L.t("پشتیبان رمزدار از سرورها و تنظیمات", "Encrypted backup of servers and settings") }, both("بازگردانی فایل", "restore file nbk")),
    SettingsCat("national", NIcons.PublicOff, Tint.AMBER, { L.t("اینترنت ملی", "National internet") },
        { L.t("وصل شدن وقتی فقط سایت‌های ایرانی باز می‌شوند، و آماده شدن برای آن", "Connecting when only Iranian sites work, and getting ready for it") }, both("قطعی", "shutdown")),
    SettingsCat("split", NIcons.AltRoute, Tint.PURPLE, { L.t("تونل جداگانه (Split Tunnel)", "Split tunneling") },
        { L.t("برنامه‌ها، سایت‌ها و IPهایی که با یا بدون VPN وصل شوند", "Choose apps, sites and IPs that bypass or use the VPN") }, both("روتینگ", "routing"), parent = "routing"),
    SettingsCat("autoapps", NIcons.AppShortcut, Tint.BLUE, { L.t("اتصال خودکار برای برنامه‌ها", "Auto-connect for apps") },
        { L.t("وقتی برنامه‌های انتخابی باز هستند وصل شو", "Connect while chosen apps are open") }, "", parent = "auto"),
    SettingsCat("log", NIcons.ReceiptLong, Tint.BLUE, { L.t("گزارش شبکه", "Network report") },
        { L.t("رویدادهای اتصال، کپی گزارش و ارسال برای سازنده", "Connection events, copying the report, sending it to the developer") }, both("لاگ خطا عیب‌یابی", "log errors troubleshooting"), parent = ""),
)

/** For the self-test, which draws them all ("" is the list of pages). */
fun settingsCategories(): List<String> = listOf("") + SETTINGS_CATS.map { it.id }

@Composable
fun SettingsScreen(onMessage: (String) -> Unit) {
    val page by Ui.settingsCat.collectAsState()
    val query by Ui.settingsQuery.collectAsState()
    val focus by Ui.settingsFocus.collectAsState()
    val cat = SETTINGS_CATS.firstOrNull { it.id == page }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        if (twoPanes(maxWidth)) WideSettings(cat, query, focus, onMessage)
        else Box(Modifier.widthIn(max = PAGE_MAX)) { NarrowSettings(cat, page, query, focus, onMessage) }
    }
}

/** The phone's way: the list of pages, and each page in its place. */
@Composable
private fun NarrowSettings(cat: SettingsCat?, page: String, query: String, focus: SettingEntry?, onMessage: (String) -> Unit) {
    val cards = settingCards(onMessage)
    val searching = cat == null && query.isNotBlank()
    // Each page, and each search, starts at its top; the main page keeps its place
    val main = rememberScrollState()
    val inner = key(page, query) { rememberScrollState() }
    WithSearchFocus(focus) {
        Column(Modifier.fillMaxSize()) {
            if (cat == null) Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PageTitle(L.t("تنظیمات", "Settings"), Modifier.padding(top = 4.dp))
                SettingsSearchField(query) { Ui.settingsQuery.value = it }
            } else Row(Modifier.heightIn(min = 64.dp).padding(start = 8.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = { Ui.settingsBack() }) { Icon(NIcons.ArrowBack, L.t("بازگشت", "Back")) }
                Text(cat.title(), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp), fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() })
            }
            // The report scrolls by itself
            if (cat?.id == "log") { LogScreen(onMessage); return@Column }
            val scroll = if (cat != null || searching) inner else main
            Box(Modifier.weight(1f)) {
                Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 16.dp, end = 16.dp, top = if (cat == null) 12.dp else 4.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when {
                        searching -> SettingsResults(query)
                        cat != null -> cards.filter { it.cat == cat.id }.forEach { c -> key(c.id) { Box(Modifier.cardTarget(c.id)) { c.content() } } }
                        else -> {
                            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                                Column(Modifier.padding(vertical = 4.dp)) {
                                    SETTINGS_CATS.filter { it.parent == null }.forEach { c -> CategoryRow(c) { Ui.openSettings(c.id) } }
                                }
                            }
                            cards.filter { it.cat == MAIN }.forEach { c -> key(c.id) { Box(Modifier.cardTarget(c.id)) { c.content() } } }
                        }
                    }
                }
                PageBar(rememberScrollbarAdapter(scroll))
            }
        }
    }
}

@Composable
private fun WithSearchFocus(focus: SettingEntry?, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalSearchFocus provides focus?.let { f -> remember(f) { SearchFocus(f.title, f.card) { Ui.settingsFocus.value = null } } }, content = content)

/** A wide window: the list of pages stays at the side, and the one picked (or what a search finds) is beside it. */
@Composable
private fun WideSettings(picked: SettingsCat?, query: String, focus: SettingEntry?, onMessage: (String) -> Unit) {
    val searching = picked == null && query.isNotBlank()
    val cat = picked ?: SETTINGS_CATS.first()
    val cards = settingCards(onMessage)
    val left = rememberScrollState()
    val right = key(cat.id, searching, query) { rememberScrollState() }
    WithSearchFocus(focus) {
        Row(Modifier.widthIn(max = PAGE_WIDE).fillMaxSize()) {
            Column(Modifier.width(360.dp).fillMaxHeight()) {
                Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PageTitle(L.t("تنظیمات", "Settings"), Modifier.padding(top = 4.dp))
                    SettingsSearchField(query) { Ui.settingsCat.value = ""; Ui.settingsQuery.value = it }
                }
                Box(Modifier.weight(1f)) {
                    Column(Modifier.fillMaxSize().verticalScroll(left).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                            Column(Modifier.padding(vertical = 4.dp)) {
                                SETTINGS_CATS.filter { it.parent == null }.forEach { c ->
                                    Box(if (!searching && (c.id == cat.id || c.id == cat.parent)) Modifier.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)) else Modifier) {
                                        CategoryRow(c) { Ui.settingsQuery.value = ""; Ui.openSettings(c.id) }
                                    }
                                }
                            }
                        }
                        cards.filter { it.cat == MAIN }.forEach { c -> key(c.id) { Box(Modifier.cardTarget(c.id)) { c.content() } } }
                    }
                    PageBar(rememberScrollbarAdapter(left))
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 12.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        // A page inside a page, or one reached from a search, has somewhere to go back to
                        if (!searching && (cat.parent != null || (picked != null && query.isNotBlank()))) TipButton(NIcons.ArrowBack, L.t("بازگشت", "Back"), { Ui.settingsBack() })
                        Text(if (searching) L.t("نتیجه‌های جستجو", "Search results") else cat.title(), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp),
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                    }
                    if (!searching && cat.id == "log") LogScreen(onMessage)
                    else Box(Modifier.weight(1f)) {
                        Column(Modifier.fillMaxSize().verticalScroll(right).padding(start = 12.dp, end = 16.dp, top = 4.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (searching) SettingsResults(query)
                            else cards.filter { it.cat == cat.id }.forEach { c -> key(c.id) { Box(Modifier.cardTarget(c.id)) { c.content() } } }
                        }
                        PageBar(rememberScrollbarAdapter(right))
                    }
                }
            }
        }
    }
}

/** Where the cards under the list of pages are. */
internal const val MAIN = "main"

/** One card (or row) on a page. [id]: which entries of [SETTINGS_INDEX] are on it. */
internal class SettingCard(val id: String, val cat: String, val content: @Composable () -> Unit)

internal fun settingCards(onMessage: (String) -> Unit): List<SettingCard> = listOf(
    SettingCard("look", "general") { LookCard() },
    SettingCard("system", "connection") { WindowsCard(onMessage) },
    SettingCard("smart", "connection") { SmartCard() },
    SettingCard("anti", "anti") { AntiCard(onMessage) },
    SettingCard("route", "routing") { RoutingCard(onMessage) },
    SettingCard("splitrow", "routing") { PageRow("split") },
    SettingCard("split", "split") { Card(null) { DirectSettings(onMessage) } },
    SettingCard("schedule", "auto") {
        SectionCard(L.t("روشن و خاموش خودکار", "On and off by itself")) { AutoNetworks(); HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant); QuietHours() }
    },
    SettingCard("autoappsrow", "auto") { PageRow("autoapps") },
    SettingCard("autoapps", "autoapps") { Card(null) { AutoApps() } },
    SettingCard("privacy", "privacy") { PrivacyCard(onMessage) },
    SettingCard("dnsleak", "privacy") { DnsLeakCard() },
    SettingCard("backup", "backup") { Card(L.t("پشتیبان‌گیری", "Backup")) { Backup(onMessage) } },
    SettingCard("national", "national") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Card(L.t("اینترنت ملی", "National internet")) { NationalNow(onMessage) }
            Card(L.t("آماده شدن تا اینترنت هست", "Get ready while the internet works")) { NationalReady(onMessage) }
            Card(L.t("بستهٔ سرور", "Server pack")) { ServerPack(onMessage) }
        }
    },
    SettingCard("offline", "national") { Card(L.t("دادن نتینو بدون اینترنت", "Give Netino without internet")) { OfflineShareCard(onMessage) } },
    SettingCard("log", "log") { LogScreen(onMessage) },
    SettingCard("more", MAIN) { MoreCard() },
    SettingCard("about", MAIN) { AboutFooter(onMessage) },
)

@Composable
private fun PageRow(id: String) {
    val c = SETTINGS_CATS.first { it.id == id }
    NavRow(c.icon, c.title(), c.desc()) { Ui.openSettings(id) }
}

// ---------------------------------------------------------------- the main page's second card and footer

@Composable
private fun MoreCard() {
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(vertical = 4.dp)) {
            PlainRow(NIcons.HelpOutline, L.t("راهنما", "Guide"), onClick = { Ui.guideOpen.value = true }, trailing = {
                // The guide is inside the app: it opens without internet
                Surface(shape = CircleShape, color = MaterialTheme.status.goodContainer, contentColor = MaterialTheme.status.goodText) {
                    Row(Modifier.height(26.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(NIcons.OfflinePin, null, Modifier.size(16.dp))
                        Text(L.t("بدون اینترنت", "Offline"), style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), fontWeight = FontWeight.SemiBold)
                    }
                }
            })
            PlainRow(NIcons.ReceiptLong, L.t("گزارش شبکه", "Network report")) { Ui.openSettings("log") }
            PlainRow(NIcons.DeleteForever, L.t("پاک کردن همه اطلاعات", "Erase all data"), tint = MaterialTheme.colorScheme.error) { Ui.eraseAsk.value = true }
        }
    }
}

@Composable
private fun AboutFooter(onMessage: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Image(painterResource("netino.png"), L.t("لوگوی نتینو", "Netino logo"), Modifier.size(48.dp))
        Text(L.t("نتینو", "Netino") + " · " + L.t("نسخهٔ ", "version ") + localDigits(Updater.version.takeIf { it != "0" } ?: "dev") + if (Win.isAdmin) L.t(" · ادمین", " · administrator") else "",
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), color = cs.onSurfaceVariant)
        Text("Xray ${XrayCore.version} + WireGuard", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
        UpdateRow(onMessage)
    }
}

// ---------------------------------------------------------------- the pages' cards

@Composable
private fun LookCard() {
    val s by Repository.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val theme by Prefs.theme.collectAsState()
    val scale by Prefs.textScaleFlow.collectAsState()
    val reduce by Prefs.reduceMotionFlow.collectAsState()
    SectionCard(L.t("ظاهر", "Appearance")) {
        Spacer(Modifier.size(6.dp))
        Choice(L.t("زبان", "Language"), listOf("fa" to "فارسی", "en" to "English"), if (Prefs.fa) "fa" else "en") { Prefs.setLanguage(it == "fa") }
        Spacer(Modifier.size(12.dp))
        Choice(L.t("تم", "Theme"), listOf("system" to L.t("خودکار", "Auto"), "light" to L.t("روز", "Light"), "dark" to L.t("شب", "Dark")), theme) { Prefs.setThemeMode(it) }
        Spacer(Modifier.size(12.dp))
        Choice(L.t("اندازهٔ متن", "Text size"), listOf("1.0" to L.t("عادی", "Normal"), "1.15" to L.t("بزرگ", "Large"), "1.3" to L.t("خیلی بزرگ", "Extra large")),
            when { scale >= 1.25f -> "1.3"; scale >= 1.1f -> "1.15"; else -> "1.0" }) { Prefs.setTextScale(it.toFloat()) }
        Spacer(Modifier.size(6.dp))
        ToggleRow(L.t("کاهش حرکت", "Reduce motion"), reduce, desc = L.t("هاله‌ها و انیمیشن‌های همیشگی خاموش و تغییرها فوری می‌شوند", "Halos and looping animations stop, and changes are instant")) { Prefs.setReduceMotion(it) }
        ToggleRow(L.t("نسخه‌های آزمایشی", "Test versions"), s.betaUpdates,
            desc = L.t("نسخه‌های تازه زودتر از بقیه پیشنهاد می‌شوند؛ ممکن است ایراد داشته باشند", "New versions are offered before everyone else gets them; they may have problems")) { v ->
            Repository.updateSettings { it.copy(betaUpdates = v) }
            scope.launch { Updater.check(force = true) }
        }
    }
}

@Composable
private fun SmartCard() {
    val s by Repository.settings.collectAsState()
    SectionCard(L.t("اتصال هوشمند", "Smart connection")) {
        ToggleRow(L.t("صرفه‌جویی باتری", "Battery saver"), s.batterySaver,
            desc = L.t("وقتی لپ‌تاپ روی باتری است، بررسی‌های پس‌زمینه خیلی کمتر می‌شود", "While a laptop runs on its battery, far fewer background checks")) { v -> Repository.updateSettings { it.copy(batterySaver = v) } }
        ToggleRow(L.t("تعویض خودکار سرور", "Switch servers automatically"), s.autoSwitch,
            desc = L.t("کیفیت اتصال مدام سنجیده می‌شود؛ اگر افت کند به سرور بهتری که از قبل سنجیده شده می‌رود",
                "The connection's quality is measured all the time; if it drops, Netino moves to a better server measured ahead of time")) { v -> Repository.updateSettings { it.copy(autoSwitch = v) } }
        if (s.autoSwitch) {
            var mode by remember { mutableStateOf(Prefs.failoverMode) }
            Choice(L.t("واکنش تعویض خودکار", "How readily it switches"), listOf(
                "calm" to L.t("محافظه‌کار", "Calm"), "balanced" to L.t("متعادل", "Balanced"), "quick" to L.t("سریع", "Quick"),
            ), mode) { mode = it; Controller.setFailoverMode(it) }
            Spacer(Modifier.size(6.dp))
        }
        var reconnect by remember { mutableStateOf(Prefs.autoReconnect) }
        ToggleRow(L.t("اتصال دوباره پس از قطعی", "Reconnect after a drop"), reconnect,
            desc = L.t("تا ۵ بار با فاصلهٔ بیشتر، اول همان سرورها و بعد سریع‌ترین. بعد از نصب نسخهٔ تازه هم دوباره وصل می‌شود.",
                "Up to 5 tries with growing waits: the same servers first, then the fastest. Also connects again after an update.")) { reconnect = it; Prefs.autoReconnect = it }
        ToggleRow(L.t("تست سرورها بعد از به‌روزرسانی", "Test servers after an update"), s.autoTestSubs,
            desc = L.t("وقتی اشتراکی به‌روز می‌شود، سرورهایش در پس‌زمینه تست و بر اساس تأخیر واقعی مرتب می‌شوند",
                "When a subscription updates, its servers are tested in the background and sorted by real delay")) { v -> Repository.updateSettings { it.copy(autoTestSubs = v) } }
        ToggleRow(L.t("اتصال دوباره هنگام تغییر شبکه", "Reconnect on network change"), s.reconnectOnNetworkChange,
            desc = L.t("هنگام جابه‌جایی بین وای‌فای، کابل و هات‌اسپات", "When moving between Wi-Fi, cable and a hotspot")) { v -> Repository.updateSettings { it.copy(reconnectOnNetworkChange = v) } }
        ToggleRow(L.t("دور زدن شبکه محلی", "Bypass local network"), s.bypassLan, desc = L.t("چاپگر، مودم، پخش روی تلویزیون", "Printers, router, casting")) { v -> change { it.copy(bypassLan = v) } }
        ToggleRow(L.t("ترکیب اتصال‌ها (Mux)", "Multiplexing (Mux)"), s.mux,
            desc = L.t("فقط اگر باز شدن صفحه‌ها کند است امتحان کنید؛ همهٔ سرورها پشتیبانی نمی‌کنند", "Try it only if pages open slowly; not every server supports it")) { v -> change { it.copy(mux = v) } }
        Spacer(Modifier.size(6.dp))
        Choice(L.t("MTU وایرگارد", "WireGuard MTU"), listOf("0" to L.t("خودکار", "Auto"), "1280" to "1280", "1380" to "1380", "1420" to "1420"), s.wgMtu.toString()) { v -> change { it.copy(wgMtu = v.toInt()) } }
        Hint(L.t("حالت خودکار از MTU خود کانفیگ استفاده می‌کند و اگر نداشت ۱۲۸۰. اگر وایرگارد وصل می‌شود ولی صفحه‌ها باز نمی‌شوند، عدد کمتری انتخاب کنید.",
            "Auto uses the config's MTU, or 1280 if it has none. Lower it if WireGuard connects but pages don't load."))
        Spacer(Modifier.size(6.dp))
        Choice(L.t("آدرس تست تأخیر", "Latency test URL"), TEST_URLS, s.testUrl) { v -> change { it.copy(testUrl = v) } }
        Spacer(Modifier.size(8.dp))
    }
}

@Composable
private fun AntiCard(onMessage: (String) -> Unit) {
    val s by Repository.settings.collectAsState()
    var sheet by remember { mutableStateOf("") }
    // A search for something inside one of the sheets opens it
    val focus = LocalSearchFocus.current
    LaunchedEffect(focus) {
        when (focus?.row) {
            L.t("کلید WARP+ (اختیاری)", "WARP+ license key (optional)") -> { sheet = "warp"; focus.onShown() }
        }
    }
    val warp = L.t("WARP کلودفلر (داخلی)", "Cloudflare WARP (built-in)")
    val path = L.t("مسیر کلودفلر (CDN / ورکر)", "Cloudflare path (CDN / Worker)")
    val clean = L.t("IP تمیز کلودفلر", "Clean Cloudflare IP")
    SectionCard(L.t("ضد فیلترینگ", "Anti-censorship")) {
        SheetRow(warp, L.t("حساب رایگان WARP خودش را می‌سازد و endpointهای سالم این شبکه را پیدا می‌کند", "Makes its own free WARP account and finds endpoints that work on this network"), NIcons.Shield) { sheet = "warp" }
        SheetRow(path, cdnSummary(s.cdnForced, s.cdnByNet[NetKey.current]), NIcons.Cloud) { sheet = "cdn" }
        Choice(L.t("تکه‌تکه کردن TLS", "TLS fragment"), listOf(FragmentMode.OFF.name to L.t("خاموش", "Off"), FragmentMode.AUTO.name to L.t("خودکار", "Auto"), FragmentMode.ALWAYS.name to L.t("همیشه", "Always")),
            s.fragmentMode.name) { v -> change { it.copy(fragmentMode = FragmentMode.valueOf(v)) } }
        Hint(L.t("بستهٔ اول TLS تکه‌تکه فرستاده می‌شود تا فیلترینگ نام سایت را نخواند. خودکار: سرور TLS/Reality که وصل نشود با تکه‌تکه کردن دوباره امتحان می‌شود و اگر کار کرد به خاطر سپرده می‌شود.",
            "Splits the first TLS packet so filtering can't read the site name. Auto: a TLS/Reality server that fails is retried with fragmentation, and remembered if that works."))
        ToggleRow(L.t("نویز وایرگارد", "WireGuard noise"), s.wgNoise,
            desc = L.t("چند بستهٔ تصادفی قبل از هندشیک تا وایرگارد شناسایی نشود", "Random packets before the handshake so WireGuard isn't recognised")) { v -> change { it.copy(wgNoise = v) } }
        SheetRow(clean, if (s.cleanIp.isBlank() && s.cleanIp6.isBlank()) L.t("استفاده نمی‌شود؛ برای اسکن بزنید", "Not used; click to scan")
            else L.t("استفاده از ", "Using ") + listOf(s.cleanIp, s.cleanIp6).filter { it.isNotBlank() }.joinToString(" • "), NIcons.Radar) { sheet = "clean" }
    }
    when (sheet) {
        "warp" -> Sheet(warp, onDismiss = { sheet = "" }) { WarpTools(onMessage) }
        "cdn" -> Sheet(path, onDismiss = { sheet = "" }) { CdnPath(onMessage) }
        "clean" -> Sheet(clean, onDismiss = { sheet = "" }) { CleanIp(onMessage) }
    }
}

@Composable
private fun RoutingCard(onMessage: (String) -> Unit) {
    val s by Repository.settings.collectAsState()
    val servers by Repository.servers.collectAsState()
    val hasWarp = servers.any { it.subscriptionId == Warp.SUB }
    SectionCard(L.t("مسیریابی و اشتراک‌گذاری", "Routing and sharing")) {
        ToggleRow(L.t("سایت‌های ایرانی مستقیم", "Iranian sites direct"), s.iranDirect,
            desc = L.t("سایت‌های .ir و سرویس‌های پرکاربرد ایرانی (آپارات، دیجی‌کالا، اسنپ، بانک‌ها…) بدون VPN باز می‌شوند: سریع‌تر، بدون مصرف حجم کانفیگ، و سایت‌هایی که IP خارجی را قبول نمی‌کنند هم کار می‌کنند.",
                ".ir sites and popular Iranian services (Aparat, Digikala, Snapp, banks…) open without the VPN: faster, they don't use the config's traffic, and sites that refuse foreign IPs work.")) { v -> change { it.copy(iranDirect = v) } }
        GeoRows(onMessage)
        Spacer(Modifier.size(10.dp))
        Choice(L.t("خروج از راه WARP", "Exit through WARP"), listOf(
            WarpExit.OFF.name to L.t("خاموش", "Off"), WarpExit.SITES.name to L.t("بعضی سایت‌ها", "Some sites"), WarpExit.ALL.name to L.t("همه", "Everything"),
        ), s.warpExit.name) { v -> change { it.copy(warpExit = WarpExit.valueOf(v)) } }
        if (s.warpExit != WarpExit.OFF && !hasWarp) Hint(L.t("هنوز سرور WARP ذخیره‌شده‌ای ندارید: اول در بخش WARP (ضدفیلتر) یکی بسازید.", "There is no saved WARP server yet: make one in the WARP section (Anti-censorship) first."),
            MaterialTheme.colorScheme.error)
        else Hint(L.t("ترافیک از کانفیگ شما رد می‌شود و بعد با IP کلودفلر WARP بیرون می‌رود. کپچای گوگل و سایت‌هایی که IP سرورها را می‌بندند (ChatGPT، Claude، Gemini، Spotify، Netflix…) درست می‌شوند. «بعضی سایت‌ها» فقط همین‌ها را از WARP می‌فرستد.",
            "Traffic goes through your config and then leaves with a Cloudflare WARP IP. Fixes Google captchas and sites that block server IPs (ChatGPT, Claude, Gemini, Spotify, Netflix…). \"Some sites\" sends only those through WARP."))
        LanSettings()
        Spacer(Modifier.size(4.dp))
    }
}

@Composable
private fun PrivacyCard(onMessage: (String) -> Unit) {
    val s by Repository.settings.collectAsState()
    SectionCard(L.t("حریم خصوصی و امنیت", "Privacy & security")) {
        ToggleRow(L.t("جلوگیری از نشت IPv6", "Block IPv6 leaks"), s.blockIpv6Leak) { v -> change { it.copy(blockIpv6Leak = v) } }
        // Needs the ads list from the geo files (geoUpdatedAt changes with them)
        val ads = s.geoUpdatedAt >= 0 && "category-ads-all" in XrayCore.geoSiteTags
        ToggleRow(L.t("مسدودسازی تبلیغات و ردیاب‌ها", "Block ads & trackers"), s.blockAds && ads, enabled = ads,
            desc = if (ads) null else L.t("فهرست ایران و تبلیغات لازم است: در «مسیریابی و اشتراک‌گذاری» دانلودش کنید.", "Needs the Iran and ads lists: download them in Routing and sharing.")) { v -> change { it.copy(blockAds = v) } }
        LockSettings(onMessage)
        Spacer(Modifier.size(6.dp))
        Choice(L.t("DNS رمزنگاری‌شده (DoH داخل تونل)", "Encrypted DNS (DoH inside tunnel)"), DNS, s.dns) { v -> change { it.copy(dns = v) } }
        Spacer(Modifier.size(10.dp))
        Privacy()
        val kill = Prefs.killSwitch
        NavRow(NIcons.Shield, L.t("قطع امن (Kill Switch)", "Kill switch"), if (kill) L.t("روشن است؛ در صفحهٔ اتصال هوشمند تغییرش دهید", "On; change it on the Smart connection page")
            else L.t("خاموش: برای روشن کردنش بزنید", "Off: click to turn it on"), flat = true) { Ui.openSetting(SETTINGS_INDEX.first { it.en == "Kill switch" }) }
    }
}

/** Connection type (proxy or full tunnel) and how Netino behaves on Windows / Linux. The phone has no such card: it only has the tunnel. */
@Composable
private fun WindowsCard(onMessage: (String) -> Unit) {
    val tun by Prefs.tunFlow.collectAsState()
    SectionCard(Platform.name()) {
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Linux: the system proxy only in this first version
            if (Platform.isWindows) {
                Text(L.t("نوع اتصال", "Connection type"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val pair = maxWidth >= 480.dp
                    val cards: @Composable (Modifier) -> Unit = { m ->
                        ModeCard(!tun, L.t("پراکسی سیستم", "System proxy"), L.t("مرورگرها و بیشتر برنامه‌ها. ساده و بدون دسترسی ادمین.",
                                "Browsers and most programs. Simple, no administrator rights."), admin = false, m) { Controller.setTunnel(false) }
                        ModeCard(tun, L.t("تونل کامل (TUN)", "Full tunnel (TUN)"), L.t("همهٔ برنامه‌ها، حتی بازی‌ها و تلگرام دسکتاپ.",
                                "Every program, games and desktop apps too."), admin = !Win.isAdmin, m) { Controller.setTunnel(true) }
                    }
                    if (pair) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { cards(Modifier.weight(1f)) }
                    else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { cards(Modifier.fillMaxWidth()) }
                }
            } else {
                Text(
                    if (SystemProxy.supported) L.t("نوع اتصال: پراکسی سیستم (GNOME و KDE). مرورگرها و بیشتر برنامه‌ها از آن استفاده می‌کنند.",
                        "Connection type: system proxy (GNOME and KDE). Browsers and most programs use it.")
                    else L.t("تنظیم پراکسی این میزکار پیدا نشد. برنامه‌ها را دستی روی 127.0.0.1:${Controller.LOCAL_HTTP} (HTTP) یا ${Controller.LOCAL_SOCKS} (SOCKS5) بگذارید.",
                        "This desktop's proxy setting wasn't found. Set programs by hand to 127.0.0.1:${Controller.LOCAL_HTTP} (HTTP) or ${Controller.LOCAL_SOCKS} (SOCKS5)."),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (tun && Platform.isWindows && !Win.isAdmin) {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.status.warnContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(NIcons.Security, null, tint = MaterialTheme.status.warnText)
                        Text(L.t("نتینو بدون دسترسی ادمین اجرا شده است.", "Netino is running without administrator rights."),
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = {
                                if (!Controller.restartAsAdmin()) onMessage(L.t("اجرا با دسترسی ادمین انجام نشد (اجازهٔ ویندوز داده نشد)", "Couldn't restart as administrator (Windows' prompt was declined)"))
                            }) { Text(L.t("اجرای دوباره به‌عنوان ادمین", "Restart as administrator")) }
                    }
                }
            }
        }
        if (tun || SystemProxy.supported) {
            var kill by remember { mutableStateOf(Prefs.killSwitch) }
            Toggle(L.t("قطع امن (Kill Switch)", "Kill switch"),
                if (tun) L.t("اگر تونل قطع شود، اینترنت تا اتصال دوباره یا زدن «قطع» بسته می‌ماند؛ چیزی بیرون از VPN نمی‌رود. اگر خود نتینو بسته یا حذف شود، ویندوز حداکثر تا ۵ دقیقه بعد اینترنت را باز می‌کند.",
                    "If the tunnel drops, the internet stays blocked until it reconnects or you disconnect: nothing leaves outside the VPN. If Netino itself crashes or is removed, Windows lifts the block within 5 minutes.")
                // Linux has no guard that lifts the proxy after a crash: the next start puts the old setting back
                else if (Platform.isLinux) L.t("اگر اتصال قطع شود، مرورگرها و برنامه‌هایی که از پراکسی استفاده می‌کنند منتظر می‌مانند و مستقیم وصل نمی‌شوند. اگر خود نتینو ناگهان بسته شود، تنظیم قبلی پراکسی در اجرای بعدی نتینو برمی‌گردد.",
                    "If the connection drops, browsers and programs that use the proxy wait instead of connecting directly. If Netino itself crashes, the earlier proxy setting comes back the next time Netino starts.")
                else L.t("اگر اتصال قطع شود، مرورگرها و برنامه‌هایی که از پراکسی استفاده می‌کنند منتظر می‌مانند و مستقیم وصل نمی‌شوند. اگر خود نتینو بسته یا حذف شود، پراکسی خودبه‌خود خاموش می‌شود. برای همهٔ برنامه‌ها، تونل کامل را انتخاب کنید.",
                    "If the connection drops, browsers and programs that use the proxy wait instead of connecting directly. If Netino itself crashes or is removed, the proxy is turned off by itself. To cover every program, use the full tunnel."),
                kill) { kill = it; Prefs.killSwitch = it; Controller.reapply() }
        }
        if (!tun && SystemProxy.supported) {
            var proxy by remember { mutableStateOf(Prefs.systemProxy) }
            Toggle(L.t("تنظیم پراکسی ${Platform.nameFa}", "Set the ${Platform.nameEn} proxy"),
                L.t("خاموش: فقط برنامه‌هایی که دستی روی پراکسی ${Controller.LOCAL_HTTP} (HTTP) یا ${Controller.LOCAL_SOCKS} (SOCKS5) تنظیم شده‌اند.",
                    "Off: only programs set by hand to ${Controller.LOCAL_HTTP} (HTTP) or ${Controller.LOCAL_SOCKS} (SOCKS5)."),
                proxy) { proxy = it; Prefs.systemProxy = it; Controller.reapply() }
        }
        if (Autostart.available) {
            var auto by remember { mutableStateOf(Autostart.enabled) }
            Toggle(L.t("اجرا با روشن شدن ${Platform.nameFa}", "Start with ${Platform.nameEn}"), L.t("در سینی سیستم (کنار ساعت) باز می‌شود", "Opens in the system tray"), auto) {
                Autostart.enabled = it; auto = Autostart.enabled
            }
        }
        var stay by remember { mutableStateOf(Prefs.stayConnected) }
        Toggle(L.t("همیشه وصل بماند", "Stay connected"),
            L.t("با اجرای نتینو وصل می‌شود و بعد از هر قطعی، تا وقتی خودتان قطع نکنید، دوباره تلاش می‌کند", "Connects when Netino starts, and after a drop keeps trying until you disconnect"),
            stay) { stay = it; Prefs.stayConnected = it }
        var onStart by remember { mutableStateOf(Prefs.connectOnStart) }
        Toggle(L.t("اتصال خودکار هنگام اجرا", "Connect when Netino starts"), null, onStart) { onStart = it; Prefs.connectOnStart = it }
        if (Platform.hasTray) {
            var tray by remember { mutableStateOf(Prefs.closeToTray) }
            Toggle(L.t("بستن پنجره = رفتن به سینی سیستم", "Closing the window keeps Netino in the tray"),
                L.t("خاموش: بستن پنجره اتصال را قطع می‌کند و برنامه بسته می‌شود", "Off: closing the window disconnects and exits"), tray) { tray = it; Prefs.closeToTray = it }
        }
    }
}

/** The Iran lists (geo files): when they were fetched, fetching them again, removing them. */
@Composable
private fun GeoRows(onMessage: (String) -> Unit) {
    val s by Repository.settings.collectAsState()
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().searchTarget(L.t("فهرست ایران و تبلیغات", "Iran and ads lists")), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(L.t("فهرست ایران و تبلیغات", "Iran and ads lists"), style = MaterialTheme.typography.bodyLarge)
        var progress by remember { mutableStateOf<Float?>(null) }
        Text(
            if (s.geoUpdatedAt > 0) L.t("آخرین به‌روزرسانی: ", "Last updated: ") + localDigits(SimpleDateFormat("yyyy/MM/dd HH:mm", java.util.Locale.US).format(Date(s.geoUpdatedAt)))
            else L.t("هنوز دانلود نشده‌اند (در اولین اجرا خودکار دانلود می‌شوند). برای «سایت‌های ایرانی مستقیم» و حالت اینترنت ملی لازم‌اند.",
                "Not downloaded yet (fetched automatically on first start). Needed for \"Iranian sites direct\" and national internet mode."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val p = progress
        if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
        else OutlinedButton(onClick = {
            progress = 0f
            scope.launch {
                GeoFiles.update { f -> progress = f }
                    .onSuccess { Repository.updateSettings { it.copy(geoUpdatedAt = System.currentTimeMillis()) }; onMessage(L.t("فهرست‌ها به‌روز شد", "Lists updated")) }
                    .onFailure { onMessage(L.t("دانلود نشد: ${Problems.text(it)}", "Download failed: ${Problems.text(it)}")) }
                progress = null
            }
        }) { Text(L.t("دانلود / به‌روزرسانی", "Download / update")) }
        if (p == null && XrayCore.hasGeoFiles) TextButton(onClick = {
            GeoFiles.remove()
            Repository.updateSettings { it.copy(geoUpdatedAt = -1, blockAds = false) }   // -1: removed on purpose, not fetched again at the next start
            Controller.reapply()
        }) { Text(L.t("حذف فهرست‌ها", "Remove the lists"), color = MaterialTheme.colorScheme.error) }
    }
}

/** Update status with the one button that fits it. */
@Composable
fun UpdateRow(onMessage: (String) -> Unit) {
    val st by Updater.state.collectAsState()
    val scope = rememberCoroutineScope()
    when (val u = st) {
        is Updater.State.Available -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (u.release.beta) L.t("نسخهٔ آزمایشی ${u.release.version} آماده است", "Test version ${u.release.version} is available")
                else L.t("نسخهٔ ${u.release.version} آماده است", "Version ${u.release.version} is available"), modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { scope.launch { Updater.download(u.release) } }) { Text(L.t("دانلود و نصب", "Download and install")) }
        }
        is Updater.State.Downloading -> Column {
            Text(L.t("دانلود نسخهٔ ${u.release.version}… ${(u.progress * 100).toInt()}٪", "Downloading ${u.release.version}… ${(u.progress * 100).toInt()}%"))
            LinearProgressIndicator(progress = { u.progress }, modifier = Modifier.fillMaxWidth())
        }
        is Updater.State.Ready -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (Updater.portable) L.t("فایل جدید کنار پوشهٔ برنامه ذخیره شد: ${u.file.name}", "Saved next to the app's folder: ${u.file.name}")
                else L.t("نسخهٔ ${u.release.version} دانلود و بررسی شد", "Version ${u.release.version} downloaded and verified"),
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = { installUpdate(u.file) }) { Text(if (Updater.portable) L.t("نمایش فایل", "Show file") else L.t("نصب و اجرای دوباره", "Install and restart")) }
        }
        else -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(when (u) {
                Updater.State.Checking -> L.t("در حال بررسی…", "Checking…")
                Updater.State.UpToDate -> L.t("آخرین نسخه را دارید", "You have the latest version")
                is Updater.State.Failed -> L.t("بررسی نشد: ${u.message}", "Check failed: ${u.message}")
                else -> ""
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { scope.launch { Updater.check(force = true) } }, enabled = u != Updater.State.Checking) {
                Text(L.t("بررسی به‌روزرسانی", "Check for updates"))
            }
        }
    }
}

/** Starts the installer and closes Netino for it (a portable copy only shows the new file). */
internal fun installUpdate(file: File) { if (Updater.install(file)) { Controller.shutdown(); kotlin.system.exitProcess(0) } }

/** Changes a setting that lives in the core's config: applied at once by reconnecting. */
internal fun change(block: (AppSettings) -> AppSettings) { Repository.updateSettings(block); Controller.reapply() }

private val DNS = listOf("https://1.1.1.1/dns-query" to "Cloudflare", "https://dns.quad9.net/dns-query" to "Quad9", "https://dns.google/dns-query" to "Google")
private val TEST_URLS = listOf("https://www.gstatic.com/generate_204" to "Google", "https://cp.cloudflare.com/generate_204" to "Cloudflare")

/** A connection type: radio, name, what it covers, and whether it needs administrator rights. */
@Composable
private fun ModeCard(on: Boolean, title: String, hint: String, admin: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(18.dp), border = androidx.compose.foundation.BorderStroke(2.dp, if (on) cs.primary else cs.outline),
        color = if (on) (if (isDarkSurface()) cs.surfaceContainerHigh else cs.surfaceContainerLowest) else Color.Transparent,
        modifier = modifier.selectable(on, role = Role.RadioButton, onClick = onClick)) {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            androidx.compose.material3.RadioButton(on, onClick = null)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp), fontWeight = FontWeight.SemiBold)
                Text(hint, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                if (admin) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(NIcons.Security, null, Modifier.size(18.dp), tint = MaterialTheme.status.warnText)
                    Text(L.t("نیاز به دسترسی ادمین", "Needs administrator rights"), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.status.warnText)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- the pieces settings are made of

/** A card with room between its parts, for the ones that aren't just rows. */
@Composable
internal fun Card(title: String?, content: @Composable () -> Unit) =
    SectionCard(title) { Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() } }

@Composable
internal fun Toggle(title: String, desc: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) = ToggleRow(title, checked, desc, enabled, onChange)

/** A label, then the options as one segmented button. */
@Composable
internal fun Choice(title: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) = Column(Modifier.fillMaxWidth()) {
    if (title.isNotEmpty()) Text(title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 6.dp).searchTarget(title))
    Segmented(options, selected, onSelect = onSelect)
}

/** What a setting does, under it. */
@Composable
internal fun Hint(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp))

/** A row that opens a sheet: name, how it is set now, and its icon at the end. */
@Composable
private fun SheetRow(title: String, desc: String, icon: ImageVector, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().searchTarget(title).heightIn(min = 56.dp).clip(MaterialTheme.shapes.small).clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
        Icon(icon, null, tint = cs.primary)
    }
}

/** A settings sheet: its title and parts, scrolling when the window is shorter than they are. */
@Composable
internal fun Sheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) = NetinoSheet(onDismiss) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        content()
    }
}

@Composable
internal fun NavRow(icon: ImageVector, title: String, desc: String, flat: Boolean = false, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = if (flat) MaterialTheme.shapes.small else RoundedCornerShape(24.dp),
        color = if (flat) Color.Transparent else cs.surfaceContainer, modifier = Modifier.fillMaxWidth().searchTarget(title)) {
        Row(Modifier.heightIn(min = 72.dp).padding(horizontal = if (flat) 0.dp else 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(icon, null, tint = cs.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp), fontWeight = FontWeight.Medium)
                Text(desc, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), color = cs.onSurfaceVariant)
            }
            Icon(NIcons.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
        }
    }
}

/** A category on the main settings page: tinted icon tile, title, what's inside. */
@Composable
private fun CategoryRow(pg: SettingsCat, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val (bg, fg) = pg.tint.colors(isDarkSurface())
    Surface(onClick = onClick, color = Color.Transparent, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = 68.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(bg), contentAlignment = Alignment.Center) {
                Icon(pg.icon, null, Modifier.size(28.dp), tint = fg)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(pg.title(), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp), fontWeight = FontWeight.SemiBold)
                Text(pg.desc(), style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), color = cs.onSurfaceVariant)
            }
            Icon(NIcons.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun PlainRow(icon: ImageVector, title: String, tint: Color? = null, trailing: @Composable () -> Unit = {}, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, color = Color.Transparent, contentColor = tint ?: cs.onSurface, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(icon, null, tint = tint ?: cs.onSurfaceVariant)
            Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp), fontWeight = if (tint != null) FontWeight.Medium else FontWeight.Normal,
                modifier = Modifier.weight(1f))
            trailing()
        }
    }
}

/** Icon tile colors (light / dark), the same family as the protocol avatars. */
internal enum class Tint(val light: Pair<Long, Long>, val dark: Pair<Long, Long>) {
    BLUE(0xFFD6E7FF to 0xFF0A3A73, 0xFF0D3F78 to 0xFFD6E7FF),
    TEAL(0xFFCCF0EE to 0xFF0B5550, 0xFF0B3A37 to 0xFFB5EFEA),
    GREEN(0xFFDDF3C8 to 0xFF2C5A08, 0xFF22420A to 0xFFC8F09E),
    PURPLE(0xFFEBDDFF to 0xFF4A2A8A, 0xFF3A2A66 to 0xFFE3D4FF),
    ROSE(0xFFFDE2EE to 0xFF8A1F4C, 0xFF4A1530 to 0xFFFFC9DF),
    AMBER(0xFFFEF3DC to 0xFF5C3700, 0xFF3A2A06 to 0xFFFBBF24);

    fun colors(dark: Boolean): Pair<Color, Color> = (if (dark) this.dark else light).let { Color(it.first) to Color(it.second) }
}

