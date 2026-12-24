package com.netino.desktop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.ui.unit.dp
import com.netino.desktop.Autostart
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.desktop.Platform
import com.netino.desktop.SystemProxy
import com.netino.desktop.Prefs
import com.netino.desktop.Updater
import com.netino.desktop.Win
import com.netino.vpn.core.GeoFiles
import com.netino.vpn.core.XrayCore
import com.netino.vpn.data.FragmentMode
import com.netino.vpn.data.Repository
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** A settings category: its place in the list, and the words that find it (both languages) from search everywhere. */
internal class SettingsCat(val id: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val title: () -> String, val desc: () -> String, val keys: String)

internal val SETTINGS_CATS = listOf(
    SettingsCat("look", NIcons.Desktop, { L.t("ظاهر و دسترس‌پذیری", "Appearance and accessibility") }, { L.t("زبان، پوسته، اندازهٔ متن و حرکت", "Language, theme, text size and motion") },
        both("ظاهر زبان فارسی انگلیسی پوسته تیره روشن اندازه متن بزرگ خوانایی حرکت انیمیشن دسترس‌پذیری", "appearance language Persian English theme dark light text size larger reading motion animation accessibility")),
    SettingsCat("conn", NIcons.Lan, { L.t("اتصال", "Connection") }, { L.t("نوع اتصال، رفتار در ویندوز و اتصال هوشمند", "Connection type, how it behaves on Windows, smart connection") },
        both("اتصال نوع پراکسی سیستم تونل کامل ادمین قطع امن اجرا با ویندوز اتصال خودکار سینی اتصال دوباره تعویض خودکار سرور سایت‌های ایرانی تبلیغات",
            "connection type system proxy full tunnel TUN administrator kill switch start with windows connect on start tray reconnect switch servers automatically Iranian sites ads")),
    SettingsCat("net", NIcons.Public, { L.t("DNS و شبکه", "DNS and network") }, { L.t("DNS، نشت IPv6، شبکهٔ محلی و وایرگارد", "DNS, IPv6 leaks, the local network and WireGuard") },
        both("DNS دی ان اس شبکه نشت IPv6 محلی Mux وایرگارد MTU نویز آدرس تست", "DNS DoH network leak IPv6 local LAN Mux WireGuard MTU noise test address")),
    SettingsCat("anti", NIcons.ShieldPerson, { L.t("ضد فیلترینگ و WARP", "Anti-filtering and WARP") }, { L.t("وقتی اتصال سخت است اینجا را ببینید", "Look here when connecting is hard") },
        both("ضد فیلترینگ فرگمنت تکه آی‌پی تمیز کلودفلر WARP پلاس کلید ساختن", "anti-filtering fragment TLS clean IP Cloudflare WARP plus key create")),
    SettingsCat("route", NIcons.AltRoute, { L.t("مسیریابی", "Routing") }, { L.t("چه برنامه‌ها و سایت‌هایی با VPN یا بدون آن باز شوند", "Which programs and sites use the VPN or skip it") },
        both("مسیریابی روتینگ مسیر مستقیم برنامه‌ها سایت‌ها دامنه آی‌پی بدون VPN فهرست ایران geo", "routing direct route programs apps sites domains IPs outside the VPN split Iran lists geo ads")),
    SettingsCat("auto", NIcons.History, { L.t("روشن و خاموش خودکار", "Automatic on / off") }, { L.t("با برنامه‌ها، شبکه‌ها و ساعت", "By program, by network, by the clock") },
        both("روشن خاموش خودکار برنامه شبکه مورد اعتماد وای‌فای ساعت خاموشی سکوت زمان‌بندی", "automatic on off program network trusted Wi-Fi quiet hours schedule")),
    SettingsCat("national", NIcons.PublicOff, { L.t("اینترنت ملی", "National internet") }, { L.t("آماده شدن برای قطعی، و اتصال هنگام آن", "Getting ready for a shutdown, and connecting during one") },
        both("اینترنت ملی قطعی پل بستهٔ سرور", "national internet shutdown bridge server pack")),
    SettingsCat("share", NIcons.Share, { L.t("اشتراک با دستگاه‌ها", "Share with devices") }, { L.t("اتصال یا خود نتینو را به دستگاه‌های دیگر بدهید", "Give the connection, or Netino itself, to other devices") },
        both("اشتراک گوشی دستگاه شبکه محلی وای‌فای QR رمز HTTP SOCKS ${Controller.LAN_HTTP} ${Controller.LAN_SOCKS}", "share phone devices local network Wi-Fi QR password HTTP SOCKS ${Controller.LAN_HTTP} ${Controller.LAN_SOCKS}")),
    SettingsCat("privacy", NIcons.Lock, { L.t("حریم خصوصی و اعلان‌ها", "Privacy and notifications") }, { L.t("قفل برنامه، پاک‌سازی و اعلان‌ها", "App lock, erasing and notifications") },
        both("حریم خصوصی لیست رایگان کمک اعلان ویندوز کلید میانبر قفل رمز پاک کردن اسکرین‌شات", "privacy free list help notifications windows shortcut hotkey lock password erase wipe screenshot")),
    SettingsCat("backup", NIcons.Folder, { L.t("پشتیبان‌گیری", "Backup") }, { L.t("سرورها و تنظیمات در یک فایل رمزدار", "Servers and settings in one encrypted file") },
        both("پشتیبان بازگردانی فایل رمز nbk پوشه محل ذخیره", "backup restore file password nbk folder location save")),
    SettingsCat("debug", NIcons.ReceiptLong, { L.t("عیب‌یابی و گزارش", "Troubleshooting and log") }, { L.t("وقتی چیزی کار نمی‌کند", "When something doesn't work") },
        both("عیب‌یابی گزارش لاگ خطا کپی ارسال سازنده", "troubleshooting log errors copy report send developer")),
    SettingsCat("about", NIcons.SystemUpdate, { L.t("درباره و به‌روزرسانی", "About and updates") }, { L.t("نسخه و به‌روزرسانی", "Version and updates") },
        both("به‌روزرسانی درباره نسخه Xray", "updates about version Xray")),
    SettingsCat("help", NIcons.Search, { L.t("راهنما", "Guide") }, { L.t("چطور وصل شویم، و اگر وصل نشد چه کنیم", "How to connect, and what to do when it doesn't") },
        both("راهنما کمک آموزش چطور سؤال معرفی", "guide help how questions introduction")),
)

/** For the self-test, which draws them all. */
fun settingsCategories(): List<String> = SETTINGS_CATS.map { it.id }

@Composable
fun SettingsScreen(onMessage: (String) -> Unit) {
    val cat by Ui.settingsCat.collectAsState()
    val query by Ui.settingsQuery.collectAsState()
    val cs = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PageTitle(L.t("تنظیمات", "Settings"), Modifier.weight(1f))
                // Finds a setting by any word on it (titles, descriptions, port numbers), in either language and spelling
                SearchField(query, { Ui.settingsQuery.value = it }, L.t("جست‌وجو در تنظیمات", "Search settings"), Modifier.widthIn(max = 300.dp).weight(1f, fill = false))
            }
            if (wide) Row(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.width(248.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    SETTINGS_CATS.forEach { c -> CategoryItem(c, on = query.isBlank() && c.id == cat, wide = true) { Ui.openSettings(c.id) } }
                }
                androidx.compose.material3.VerticalDivider(color = cs.outlineVariant)
                CategoryContent(cat, query, onMessage, Modifier.weight(1f).fillMaxHeight())
            } else Column(Modifier.weight(1f).fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SETTINGS_CATS.forEach { c -> CategoryItem(c, on = query.isBlank() && c.id == cat, wide = false) { Ui.openSettings(c.id) } }
                }
                CategoryContent(cat, query, onMessage, Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

/** A category in the list (wide window) or as a chip in a row that scrolls (narrow). */
@Composable
private fun CategoryItem(c: SettingsCat, on: Boolean, wide: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val fg = if (on) cs.onPrimaryContainer else cs.onSurface
    if (wide) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) cs.primaryContainer else Color.Transparent)
        .selectable(on, role = Role.Tab, onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(c.icon, null, Modifier.size(22.dp), tint = if (on) cs.onPrimaryContainer else cs.onSurfaceVariant)
        Text(c.title(), style = MaterialTheme.typography.bodyMedium, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = fg,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    } else Surface(shape = RoundedCornerShape(18.dp), color = if (on) cs.primaryContainer else Color.Transparent,
        border = if (on) null else androidx.compose.foundation.BorderStroke(1.dp, cs.outline),
        modifier = Modifier.selectable(on, role = Role.Tab, onClick = onClick)) {
        Text(c.title(), style = MaterialTheme.typography.bodyMedium, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = fg,
            maxLines = 1, modifier = Modifier.heightIn(min = 36.dp).padding(horizontal = 14.dp, vertical = 8.dp))
    }
}

/** The chosen category's cards; while searching, every card that matches, from all categories. */
@Composable
private fun CategoryContent(cat: String, query: String, onMessage: (String) -> Unit, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    // The log fills the pane (it scrolls by itself)
    if (query.isBlank() && cat == "debug") { Box(modifier) { LogScreen(onMessage) }; return }
    val cards = settingCards(onMessage)
    val shown = if (query.isBlank()) cards.filter { it.cat == cat } else cards.filter { matches(query, it.keys + " " + indexKeys(it.id)) }
    val c = SETTINGS_CATS.first { it.id == cat }
    Column(modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (query.isBlank()) c.title() else L.t("نتیجه‌های جست‌وجو", "Search results"), style = MaterialTheme.typography.titleMedium.copy(fontSize = 19.sp),
                fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            Text(if (query.isBlank()) c.desc() else L.t("همین‌جا تغییرشان دهید", "Change them right here"), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        }
        if (shown.isEmpty()) Text(L.t("تنظیمی پیدا نشد", "No setting found"), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        shown.forEach { Box(Modifier.widthIn(max = 760.dp).fillMaxWidth()) { it.content() } }
    }
}

/** [id]: which entries of [SETTINGS_INDEX] are on it. */
internal class SettingCard(val id: String, val cat: String, val keys: String, val content: @Composable () -> Unit)

internal fun settingCards(onMessage: (String) -> Unit): List<SettingCard> = listOf(
    SettingCard("look", "look", both("ظاهر زبان فارسی انگلیسی پوسته تیره روشن اندازه متن بزرگ خوانایی حرکت انیمیشن", "appearance language Persian English theme dark light text size larger reading motion animation")) {
        Card(L.t("ظاهر و دسترس‌پذیری", "Appearance and accessibility"), NIcons.Desktop) {
            val theme by Prefs.theme.collectAsState()
            val scale by Prefs.textScaleFlow.collectAsState()
            val reduce by Prefs.reduceMotionFlow.collectAsState()
            Choice(L.t("زبان", "Language"), listOf("fa" to "فارسی", "en" to "English"), if (Prefs.fa) "fa" else "en") { Prefs.setLanguage(it == "fa") }
            Choice(L.t("پوسته", "Theme"), listOf("system" to L.t("سیستم", "System"), "light" to L.t("روشن", "Light"), "dark" to L.t("تیره", "Dark")), theme) { Prefs.setThemeMode(it) }
            Choice(L.t("اندازهٔ متن", "Text size"), listOf("1.0" to L.t("عادی", "Normal"), "1.15" to L.t("بزرگ", "Large"), "1.3" to L.t("خیلی بزرگ", "Extra large")),
                when { scale >= 1.25f -> "1.3"; scale >= 1.1f -> "1.15"; else -> "1.0" }) { Prefs.setTextScale(it.toFloat()) }
            Toggle(L.t("کاهش حرکت", "Reduce motion"), L.t("هاله‌ها و انیمیشن‌های همیشگی خاموش و تغییرها فوری می‌شوند", "Halos and looping animations stop, and changes are instant"),
                reduce) { Prefs.setReduceMotion(it) }
        }
    },
    SettingCard("system", "conn", both("ویندوز نوع اتصال پراکسی سیستم تونل کامل ادمین قطع امن kill switch اجرا با روشن شدن ویندوز اتصال خودکار سینی اتصال دوباره", "Windows connection type system proxy full tunnel TUN administrator kill switch start with windows connect on start tray reconnect")) {
        WindowsCard(onMessage)
    },
    SettingCard("smart", "conn", both("اتصال هوشمند تعویض خودکار سرور واکنش باتری", "smart connection switch servers automatically failover battery")) {
        val s by Repository.settings.collectAsState()
        Card(L.t("اتصال هوشمند", "Smart connection"), NIcons.Bolt) {
            Toggle(L.t("تعویض خودکار سرور", "Switch servers automatically"),
                L.t("کیفیت اتصال (تأخیر، لرزش، بستهٔ گم‌شده) مدام سنجیده می‌شود؛ اگر افت کند به سرور بهتری که از قبل سنجیده شده می‌رود",
                    "The connection's quality (delay, jitter, loss) is measured all the time; if it drops, Netino moves to a better server measured ahead of time"), s.autoSwitch) { v ->
                Repository.updateSettings { it.copy(autoSwitch = v) }
            }
            if (s.autoSwitch) {
                var mode by remember { mutableStateOf(Prefs.failoverMode) }
                Choice(L.t("واکنش تعویض خودکار", "How readily it switches"), listOf(
                    "calm" to L.t("محافظه‌کار", "Calm"), "balanced" to L.t("متعادل", "Balanced"), "quick" to L.t("سریع", "Quick"),
                ), mode) { mode = it; Controller.setFailoverMode(it) }
            }
            Toggle(L.t("صرفه‌جویی باتری", "Battery saver"), L.t("وقتی لپ‌تاپ روی باتری است، بررسی‌های پس‌زمینه خیلی کمتر می‌شود", "While a laptop runs on its battery, far fewer background checks"),
                s.batterySaver) { v -> Repository.updateSettings { it.copy(batterySaver = v) } }
        }
    },
    SettingCard("dns", "net", "") { Card("DNS", NIcons.Dns) { DnsSettings() } },
    SettingCard("wg", "net", both("وایرگارد", "WireGuard")) { Card(L.t("وایرگارد", "WireGuard"), NIcons.Shield) { WireGuardSettings() } },
    SettingCard("tune", "net", "") { Card(L.t("تنظیمات پیشرفتهٔ اتصال", "Advanced connection settings"), NIcons.Settings) { TuneSettings() } },
    SettingCard("fragment", "anti", both("فرگمنت تکه‌تکه TLS فیلترینگ", "fragment fragmentation TLS filtering")) {
        val s by Repository.settings.collectAsState()
        Card(L.t("فرگمنت (تکه‌تکه کردن TLS)", "TLS fragmentation"), NIcons.ShieldPerson) {
            Text(L.t("بستهٔ اول تکه‌تکه فرستاده می‌شود تا فیلتر آن را نشناسد. «خودکار» فقط روی شبکه‌هایی که لازم دارند روشن می‌شود.",
                "The first packet goes out in pieces so the filter can't recognize it. \"Auto\" turns it on only on networks that need it."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Choice("", listOf(FragmentMode.OFF.name to L.t("خاموش", "Off"), FragmentMode.AUTO.name to L.t("خودکار", "Auto"), FragmentMode.ALWAYS.name to L.t("همیشه", "Always")),
                s.fragmentMode.name) { v -> Repository.updateSettings { it.copy(fragmentMode = FragmentMode.valueOf(v)) }; Controller.reapply() }
        }
    },
    SettingCard("cdn", "anti", "") { Card(L.t("مسیر کلودفلر (CDN / ورکر)", "Cloudflare path (CDN / Worker)"), NIcons.AltRoute) { CdnPath(onMessage) } },
    SettingCard("cleanip", "anti", both("آی‌پی تمیز کلودفلر جست‌وجو اسکن", "clean IP Cloudflare scan")) { Card(L.t("آی‌پی تمیز کلودفلر", "Clean Cloudflare IP"), NIcons.Cloud) { CleanIp(onMessage) } },
    SettingCard("warp", "anti", both("WARP پلاس کلید ساختن خروج", "WARP plus key create exit")) { Card("WARP", NIcons.Bolt) { WarpTools(onMessage) } },
    SettingCard("route", "route", both("مسیر مستقیم برنامه‌ها سایت‌ها دامنه آی‌پی بدون VPN", "direct programs apps sites domains IPs outside the VPN split")) {
        Card(L.t("با VPN یا بدون VPN", "With or without the VPN"), NIcons.AltRoute) { DirectSettings(onMessage) }
    },
    SettingCard("iran", "route", both("سایت‌های ایرانی مستقیم تبلیغات ردیاب", "Iranian sites direct ads trackers")) {
        val s by Repository.settings.collectAsState()
        Card(L.t("سایت‌های ایرانی و تبلیغات", "Iranian sites and ads"), NIcons.Public) {
            Toggle(L.t("سایت‌های ایرانی مستقیم", "Iranian sites direct"), L.t("سایت‌های .ir و ایرانی بدون VPN باز می‌شوند", ".ir and Iranian sites open without the VPN"), s.iranDirect) { v ->
                Repository.updateSettings { it.copy(iranDirect = v) }; Controller.reapply()
            }
            // Needs the ads list from the geo files (geoUpdatedAt changes with them)
            val ads = s.geoUpdatedAt >= 0 && "category-ads-all" in XrayCore.geoSiteTags
            Toggle(L.t("مسدود کردن تبلیغات و ردیاب‌ها", "Block ads and trackers"),
                if (ads) null else L.t("فهرست ایران و تبلیغات لازم است: از کارت پایین دانلودش کنید.", "Needs the Iran and ads lists: download them in the card below."),
                s.blockAds && ads, enabled = ads) { v -> Repository.updateSettings { it.copy(blockAds = v) }; Controller.reapply() }
        }
    },
    SettingCard("geo", "route", both("فهرست ایران geo دانلود به‌روزرسانی", "Iran lists geo download update")) { GeoCard(onMessage) },
    SettingCard("autoapps", "auto", "") { Card(L.t("اتصال با باز شدن برنامه‌ها", "Connect when programs open"), NIcons.Bolt) { AutoApps() } },
    SettingCard("autonet", "auto", "") { Card(L.t("بر اساس شبکه", "By network"), NIcons.Lan) { AutoNetworks() } },
    SettingCard("quiet", "auto", "") { Card(L.t("بر اساس ساعت", "By the clock"), NIcons.History) { QuietHours() } },
    SettingCard("national", "national", both("اینترنت ملی قطعی", "national internet shutdown")) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Card(L.t("اینترنت ملی", "National internet"), NIcons.PublicOff) { NationalNow(onMessage) }
            Card(L.t("آماده شدن تا اینترنت هست", "Get ready while the internet works"), NIcons.CheckCircle) { NationalReady(onMessage) }
            Card(L.t("بستهٔ سرور", "Server pack"), NIcons.Folder) { ServerPack(onMessage) }
        }
    },
    SettingCard("share", "share", both("اشتراک گوشی دستگاه شبکه محلی وای‌فای QR رمز HTTP SOCKS ${Controller.LAN_HTTP} ${Controller.LAN_SOCKS}", "share phone devices local network Wi-Fi QR password HTTP SOCKS ${Controller.LAN_HTTP} ${Controller.LAN_SOCKS}")) {
        Card(L.t("اشتراک با گوشی و دستگاه‌های دیگر", "Share with your phone and other devices"), NIcons.Lan) { LanSettings() }
    },
    SettingCard("offline", "share", "") { Card(L.t("دادن نتینو بدون اینترنت", "Give Netino without internet"), NIcons.PublicOff) { OfflineShareCard(onMessage) } },
    SettingCard("lock", "privacy", "") { Card(L.t("قفل برنامه", "App lock"), NIcons.Lock) { LockSettings(onMessage) } },
    SettingCard("privacy", "privacy", both("حریم خصوصی لیست رایگان کمک اعلان ویندوز کلید میانبر", "privacy free list help notifications windows shortcut hotkey")) {
        Card(L.t("حریم خصوصی و اعلان‌ها", "Privacy and notifications"), NIcons.Notifications) { Privacy() }
    },
    SettingCard("wipe", "privacy", "") { Card(L.t("پاک‌سازی فوری", "Quick wipe"), NIcons.Delete) { Wipe(onMessage) } },
    SettingCard("backup", "backup", both("پشتیبان بازگردانی فایل رمز nbk پوشه محل ذخیره", "backup restore file password nbk folder location save")) { Card(L.t("پشتیبان‌گیری", "Backup"), NIcons.Folder) { Backup(onMessage) } },
    SettingCard("debug", "debug", both("عیب‌یابی گزارش لاگ خطا کپی ارسال سازنده", "troubleshooting log errors copy report send developer")) {
        Card(L.t("عیب‌یابی و گزارش", "Troubleshooting and log"), NIcons.ReceiptLong) {
            Text(L.t("رویدادهای اتصال، کپی گزارش شبکه و ارسال برای سازنده.", "Connection events, copy the network report, send it to the developer."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { Ui.openSettings("debug") }) { Text(L.t("باز کردن گزارش", "Open the log")) }
        }
    },
    SettingCard("guide", "help", both(guide().joinToString(" ") { it.first }, "guide help how")) { Card(L.t("راهنمای نتینو", "Netino guide"), NIcons.Search) { GuideCards() } },
    SettingCard("about", "about", both("به‌روزرسانی درباره نسخه Xray آزمایشی بتا", "updates about version Xray test beta")) {
        Card(L.t("به‌روزرسانی و درباره", "Updates and about"), NIcons.SystemUpdate) {
            Text("Netino ${Updater.version.takeIf { it != "0" } ?: "dev"} • Xray ${XrayCore.version}" + if (Win.isAdmin) " • admin" else "",
                style = MaterialTheme.typography.bodyMedium)
            UpdateRow(onMessage)
            val s by Repository.settings.collectAsState()
            val scope = rememberCoroutineScope()
            Toggle(L.t("نسخه‌های آزمایشی", "Test versions"),
                L.t("نسخه‌های تازه زودتر از بقیه پیشنهاد می‌شوند؛ ممکن است ایراد داشته باشند. با خاموش کردنش، نسخهٔ فعلی تا نسخهٔ عادی بعدی می‌ماند",
                    "New versions are offered before everyone else gets them; they may have problems. Turned off, this version stays until the next normal one"), s.betaUpdates) { v ->
                Repository.updateSettings { it.copy(betaUpdates = v) }
                scope.launch { Updater.check(force = true) }
            }
        }
    },
)

/** Connection type (proxy or full tunnel) and how Netino behaves on Windows / Linux. */
@Composable
private fun WindowsCard(onMessage: (String) -> Unit) {
    Card(Platform.name(), NIcons.Desktop) {
            val tun by Prefs.tunFlow.collectAsState()
            // Linux: the system proxy only in this first version
            if (Platform.isWindows) {
            Text(L.t("نوع اتصال", "Connection type"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val pair = maxWidth >= 480.dp
                val cards: @Composable (Modifier) -> Unit = { m ->
                    ModeCard(!tun, L.t("پراکسی سیستم", "System proxy"), L.t("مرورگرها و بیشتر برنامه‌ها. ساده و بدون دسترسی ادمین.",
                        "Browsers and most programs. Simple, no administrator rights."), admin = false, m) { Controller.setTunnel(false) }
                    ModeCard(tun, L.t("تونل کامل (TUN)", "Full tunnel (TUN)"), L.t("همهٔ برنامه‌ها، حتی بازی‌ها و تلگرام دسکتاپ.",
                        "Every program, games and desktop apps too."), admin = true, m) { Controller.setTunnel(true) }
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
                        Icon(NIcons.ShieldPerson, null, tint = MaterialTheme.status.warnText)
                        Text(L.t("نتینو بدون دسترسی ادمین اجرا شده است.", "Netino is running without administrator rights."),
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = {
                            if (!Controller.restartAsAdmin()) onMessage(L.t("اجرا با دسترسی ادمین انجام نشد (اجازهٔ ویندوز داده نشد)", "Couldn't restart as administrator (Windows' prompt was declined)"))
                        }) { Text(L.t("اجرای دوباره به‌عنوان ادمین", "Restart as administrator")) }
                    }
                }
            }
            Surface(shape = RoundedCornerShape(16.dp), color = if (isDarkSurface()) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLowest) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    if (tun || SystemProxy.supported) {
                        var kill by remember { mutableStateOf(Prefs.killSwitch) }
                        Toggle(L.t("قطع امن (Kill Switch)", "Kill switch"),
                            if (tun) L.t("اگر تونل قطع شود، اینترنت تا اتصال دوباره یا زدن «قطع» بسته می‌ماند؛ چیزی بیرون از VPN نمی‌رود. اگر خود نتینو بسته یا حذف شود، ویندوز حداکثر تا ۵ دقیقه بعد اینترنت را باز می‌کند.",
                                "If the tunnel drops, the internet stays blocked until it reconnects or you disconnect: nothing leaves outside the VPN. If Netino itself crashes or is removed, Windows lifts the block within 5 minutes.")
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
                    var reconnect by remember { mutableStateOf(Prefs.autoReconnect) }
                    Toggle(L.t("اتصال دوباره بعد از قطع ناگهانی", "Reconnect after a drop"),
                        L.t("تا ۵ بار با فاصلهٔ بیشتر، اول همان سرورها و بعد سریع‌ترین", "Up to 5 tries with growing waits: the same servers first, then the fastest"),
                        reconnect) { reconnect = it; Prefs.autoReconnect = it }
                    var stay by remember { mutableStateOf(Prefs.stayConnected) }
                    Toggle(L.t("همیشه وصل بماند", "Stay connected"),
                        L.t("با اجرای نتینو وصل می‌شود و بعد از هر قطعی، تا وقتی خودتان قطع نکنید، دوباره تلاش می‌کند", "Connects when Netino starts, and after a drop keeps trying until you disconnect"),
                        stay) { stay = it; Prefs.stayConnected = it }
                    val st by Repository.settings.collectAsState()
                    Toggle(L.t("اتصال دوباره هنگام تغییر شبکه", "Reconnect on network change"), L.t("هنگام جابه‌جایی بین وای‌فای، کابل و هات‌اسپات", "When moving between Wi-Fi, cable and a hotspot"),
                        st.reconnectOnNetworkChange) { v -> Repository.updateSettings { it.copy(reconnectOnNetworkChange = v) } }
                    var onStart by remember { mutableStateOf(Prefs.connectOnStart) }
                    Toggle(L.t("اتصال خودکار هنگام اجرا", "Connect when Netino starts"), null, onStart) { onStart = it; Prefs.connectOnStart = it }
                    if (Platform.hasTray) {
                    var tray by remember { mutableStateOf(Prefs.closeToTray) }
                    Toggle(L.t("بستن پنجره = رفتن به سینی سیستم", "Closing the window keeps Netino in the tray"),
                        L.t("خاموش: بستن پنجره اتصال را قطع می‌کند و برنامه بسته می‌شود", "Off: closing the window disconnects and exits"), tray) { tray = it; Prefs.closeToTray = it }
                    }
                }
            }
    }
}

/** The Iran lists (geo files): when they were fetched, and fetching them again. */
@Composable
private fun GeoCard(onMessage: (String) -> Unit) {
    val s by Repository.settings.collectAsState()
    val scope = rememberCoroutineScope()
    Card(L.t("فهرست‌های ایران (geo)", "Iran lists (geo)"), NIcons.PublicOff) {
            var progress by remember { mutableStateOf<Float?>(null) }
            Text(
                if (s.geoUpdatedAt > 0) L.t("آخرین به‌روزرسانی: ", "Last updated: ") + DateFormat.getDateTimeInstance().format(Date(s.geoUpdatedAt))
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
                        .onFailure { onMessage(L.t("دانلود نشد: ${it.message}", "Download failed: ${it.message}")) }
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
            OutlinedButton(onClick = {
                if (Updater.install(u.file)) { com.netino.desktop.Controller.shutdown(); kotlin.system.exitProcess(0) }
            }) { Text(if (Updater.portable) L.t("نمایش فایل", "Show file") else L.t("نصب و اجرای دوباره", "Install and restart")) }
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

/** Folds the spellings people mix (Arabic ي ك, Persian or Latin digits, case) so a search finds either. */
internal fun foldSearch(s: String): String = buildString(s.length) {
    s.lowercase().forEach { c ->
        append(when (c) {
            'ي', 'ى' -> 'ی'; 'ك' -> 'ک'; 'ة' -> 'ه'; '\u200c' -> ' '
            in '۰'..'۹' -> '0' + (c - '۰'); in '٠'..'٩' -> '0' + (c - '٠')
            else -> c
        })
    }
}

/** A card's words in both languages: a search finds it whichever language the user types in. */
internal fun both(fa: String, en: String) = "$fa $en"

/** Whether every word of [query] appears in [keywords] (an empty query matches everything). */
internal fun matches(query: String, keywords: String): Boolean {
    if (query.isBlank()) return true
    val k = foldSearch(keywords)
    return foldSearch(query).split(' ').filter { it.isNotBlank() }.all { it in k }
}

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
                    Icon(NIcons.ShieldPerson, null, Modifier.size(18.dp), tint = MaterialTheme.status.warnText)
                    Text(L.t("نیاز به دسترسی ادمین", "Needs administrator rights"), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.status.warnText)
                }
            }
        }
    }
}

/** A settings card: 24dp corners on surfaceContainer, an icon and an 18sp title, then its rows. */
@Composable
internal fun Card(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (icon != null) Icon(icon, null, tint = cs.primary)
                Text(title, style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp), fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() })
            }
            content()
        }
    }
}

@Composable
internal fun Toggle(title: String, desc: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
        .heightIn(min = 56.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            if (desc != null) Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.size(12.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** A label, then the options as one outlined pill split in equal parts (the chosen one filled, with a check). */
@Composable
internal fun Choice(title: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title.isNotEmpty()) Text(title, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).border(1.dp, cs.outline, RoundedCornerShape(20.dp))) {
            options.forEachIndexed { i, (key, label) ->
                val on = key == selected
                if (i > 0) Box(Modifier.width(1.dp).height(40.dp).background(cs.outline))
                Box(Modifier.weight(1f).heightIn(min = 40.dp).background(if (on) cs.primaryContainer else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { onSelect(key) }, contentAlignment = Alignment.Center) {
                    Text((if (on) "✓ " else "") + label, style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) cs.onPrimaryContainer else cs.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 8.dp))
                }
            }
        }
    }
}

/** Cards in two columns when the window is wide enough, one otherwise. */
@Composable
internal fun Columns(vararg cards: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 720.dp) Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { cards.forEach { it() } }
        else Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for (col in 0..1) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                cards.forEachIndexed { i, c -> if (i % 2 == col) c() }
            }
        }
    }
}
