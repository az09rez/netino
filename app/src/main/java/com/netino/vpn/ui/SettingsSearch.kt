package com.netino.vpn.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netino.vpn.R
import com.netino.vpn.core.XrayCore
import com.netino.vpn.data.AppSettings
import com.netino.vpn.data.CapPeriod
import com.netino.vpn.data.FragmentMode
import com.netino.vpn.data.SplitMode
import com.netino.vpn.data.ThemeMode
import com.netino.vpn.data.TunEngine
import com.netino.vpn.data.WarpExit
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.util.Locale

/** Where a search result leads. */
sealed interface SettingsDest {
    /** A settings page (its key), scrolled to the row named [row] (a string resource; 0 = just the page). */
    data class Page(val key: String, val row: Int = 0) : SettingsDest
    /** The split tunnel screen: its apps (0) or sites (1) tab. */
    data class Split(val tab: Int) : SettingsDest
    data object AutoConnect : SettingsDest
    data object NetReport : SettingsDest
    data object Wipe : SettingsDest
    data object CheckUpdates : SettingsDest
    /** The usage tab, with its live report open or not. */
    data class Usage(val log: Boolean) : SettingsDest
    data object Servers : SettingsDest
    /** The guide with one of its answers open. */
    data class Guide(val topic: Int) : SettingsDest
}

/**
 * One thing the search can find. [path]: the names of the pages it's in. [keywords]: other names people use, in both
 * languages, separated by commas. [value]: how it's set now, when that fits in a word or two. [dest] depends on the
 * settings because some rows only show while another one is on.
 */
private class Entry(
    val title: Int, val desc: Int, val path: List<Int>, val keywords: String,
    val value: (Context, AppSettings) -> String? = { _, _ -> null }, val dest: (AppSettings) -> SettingsDest,
)

private fun onOff(get: (AppSettings) -> Boolean): (Context, AppSettings) -> String? =
    { c, s -> c.getString(if (get(s)) R.string.state_on else R.string.state_off) }

private fun choice(get: (AppSettings) -> Int): (Context, AppSettings) -> String? = { c, s -> c.getString(get(s)) }

private fun row(
    page: String, pageTitle: Int, title: Int, desc: Int, keywords: String, value: (Context, AppSettings) -> String? = { _, _ -> null },
    under: Int? = null, at: (AppSettings) -> Int = { under ?: title },
) = Entry(title, desc, listOfNotNull(pageTitle, under), keywords, value) { SettingsDest.Page(page, at(it)) }

/** Every setting, on every page. A new setting needs a line here to be found (and [searchTarget] on its row, unless it's a ToggleRow). */
private val ENTRIES: List<Entry> = buildList {
    // The pages themselves
    SETTINGS_PAGES.forEach { p -> add(Entry(p.title, p.desc, emptyList(), PAGE_KEYWORDS[p.key].orEmpty()) { SettingsDest.Page(p.key) }) }

    // ---- general ----
    val general = R.string.settings_general
    add(row("general", general, R.string.language, R.string.sd_language, "زبان,فارسی,انگلیسی,language,persian,farsi,english", { c, _ ->
        when (com.netino.vpn.Locales.current(c)) { "fa" -> "فارسی"; "en" -> "English"; else -> c.getString(R.string.lang_system) }
    }))
    add(row("general", general, R.string.theme, R.string.sd_theme, "پوسته,ظاهر,تم,رنگ,حالت شب,حالت تاریک,دارک مود,تیره,روشن,dark mode,light,night,appearance", choice {
        when (it.theme) { ThemeMode.SYSTEM -> R.string.theme_system; ThemeMode.LIGHT -> R.string.theme_light; ThemeMode.DARK -> R.string.theme_dark }
    }))
    add(row("general", general, R.string.beta_updates, R.string.beta_updates_desc, "بتا,آزمایشی,تست,beta,pre-release,update,آپدیت,به‌روزرسانی", onOff { it.betaUpdates }))

    // ---- smart connection ----
    val conn = R.string.smart_connection
    add(row("connection", conn, R.string.battery_saver, R.string.battery_saver_desc, "باتری,شارژ,مصرف باتری,گرما,داغ شدن,battery,power,heat", onOff { it.batterySaver }))
    add(row("connection", conn, R.string.auto_switch, R.string.sd_auto_switch, "تغییر سرور,تعویض سرور,جابه‌جایی سرور,failover,auto switch,change server", onOff { it.autoSwitch }))
    add(row("connection", conn, R.string.failover_mode, R.string.sd_failover_mode, "محافظه‌کار,متعادل,سریع,حساسیت,failover,calm,balanced,quick,sensitivity", { c, s ->
        if (!s.autoSwitch) c.getString(R.string.state_off) else c.getString(when (s.failoverMode) {
            "calm" -> R.string.failover_calm; "quick" -> R.string.failover_quick; else -> R.string.failover_balanced
        })
    }, at = { if (it.autoSwitch) R.string.failover_mode else R.string.auto_switch }))
    add(row("connection", conn, R.string.auto_test_subs, R.string.auto_test_subs_desc, "تست خودکار,تست بعد از آپدیت,مرتب سازی,پینگ,اشتراک,auto test,sort,ping,subscription", onOff { it.autoTestSubs }))
    add(row("connection", conn, R.string.auto_reconnect, R.string.auto_reconnect_desc, "قطع شدن,قطعی,جلوگیری از قطع شدن,وصل شدن دوباره,پایداری,reconnect,drop,disconnect,keep alive", onOff { it.autoReconnect }))
    add(row("connection", conn, R.string.reconnect_network, R.string.reconnect_network_desc, "تغییر شبکه,وای‌فای,دیتا,اینترنت همراه,wifi,mobile data,network change", onOff { it.reconnectOnNetworkChange }))
    add(row("connection", conn, R.string.bypass_lan, R.string.bypass_lan_desc, "لن,شبکه داخلی,پرینتر,چاپگر,مودم,روتر,کروم‌کست,lan,local network,printer,router,chromecast", onOff { it.bypassLan }))
    add(row("connection", conn, R.string.mux, R.string.sd_mux, "ماکس,مالتی‌پلکس,mux,multiplex", onOff { it.mux }))
    add(row("connection", conn, R.string.tun_engine, R.string.tun_engine_desc, "موتور,هسته,تونل,تان,hev,xray,ایکس‌ری,tun,core,engine", choice {
        if (it.tunEngine == TunEngine.HEV) R.string.tun_engine_hev else R.string.tun_engine_xray
    }))
    add(row("connection", conn, R.string.wg_mtu, R.string.wg_mtu_desc, "ام تی یو,وایرگارد,وایر گارد,اندازه بسته,mtu,wireguard,packet size,1280,1380,1420", { c, s ->
        if (s.wgMtu == 0) c.getString(R.string.wg_mtu_auto) else "${s.wgMtu}"
    }))
    add(row("connection", conn, R.string.test_url, R.string.sd_test_url, "پینگ,تاخیر,تست,لینک تست,ping,latency,delay,test url,generate_204", { _, s -> TEST_URLS.firstOrNull { it.second == s.testUrl }?.first }))

    // ---- anti-censorship ----
    val anti = R.string.anti_censorship
    add(row("anti", anti, R.string.warp, R.string.warp_row_desc, "وارپ,کلودفلر,وارپ در وارپ,رایگان,1.1.1.1,warp,warp in warp,cloudflare,free"))
    add(row("anti", anti, R.string.warp_license, R.string.warp_license_desc, "وارپ پلاس,لایسنس,کلید,warp+,warp plus,license,key", under = R.string.warp))
    add(row("anti", anti, R.string.cdn_path, R.string.cdn_path_desc, "سی دی ان,ورکر,کلودفلر,فایروال,همراه اول,ایرانسل,ای سی اچ,cdn,worker,cloudflare,ech,ipv6,firewall,mci,irancell", choice {
        if (it.cdnForced == null) R.string.fragment_auto else cdnLabelRes(it.cdnForced)
    }))
    add(row("anti", anti, R.string.fragment, R.string.fragment_desc, "فرگمنت,فرگمنتیشن,تکه‌تکه,اس ان آی,fragment,fragmentation,tls,sni,reality,dpi", choice {
        when (it.fragmentMode) { FragmentMode.OFF -> R.string.mode_off; FragmentMode.AUTO -> R.string.fragment_auto; FragmentMode.ALWAYS -> R.string.fragment_always }
    }))
    add(row("anti", anti, R.string.wg_noise, R.string.wg_noise_desc, "نویز,وایرگارد,وایر گارد,noise,wireguard,handshake,هندشیک", onOff { it.wgNoise }))
    add(row("anti", anti, R.string.clean_ip, R.string.clean_ip_desc, "آی پی تمیز,ایپی تمیز,اسکنر,اسکن,کلودفلر,clean ip,scanner,scan,cloudflare", { _, s -> s.cleanIp.ifBlank { null } }))

    // ---- routing & sharing ----
    val routing = R.string.routing_sharing
    add(row("routing", routing, R.string.iran_direct, R.string.iran_direct_desc, "سایت ایرانی,سایت داخلی,بانک,مستقیم,مسیریابی,روتینگ,direct,iran,bypass iran,routing,bank", onOff { it.iranDirect }))
    add(row("routing", routing, R.string.geo_title, R.string.geo_desc, "جئو,دانلود فهرست,تبلیغات,geoip,geosite,geo files,rules,ads list", { c, s ->
        if (s.geoUpdatedAt > 0 && XrayCore.hasGeoFiles) c.getString(R.string.sd_downloaded) else null
    }))
    add(row("routing", routing, R.string.warp_exit, R.string.warp_exit_desc, "وارپ,کپچا,چت جی پی تی,هوش مصنوعی,اسپاتیفای,نتفلیکس,warp,captcha,chatgpt,claude,gemini,spotify,netflix,chain", choice {
        when (it.warpExit) { WarpExit.OFF -> R.string.mode_off; WarpExit.SITES -> R.string.warp_exit_sites; WarpExit.ALL -> R.string.warp_exit_all }
    }))
    add(row("routing", routing, R.string.lan_share, R.string.lan_share_desc, "هات‌اسپات,پراکسی,پروکسی,لپ‌تاپ,تلویزیون,کامپیوتر,اشتراک اینترنت,hotspot,proxy,socks5,http,laptop,tv,tether,10808,10809", onOff { it.lanShare }))
    add(row("routing", routing, R.string.lan_auth, R.string.lan_auth_desc, "رمز پراکسی,نام کاربری,پسورد,proxy password,username,auth", onOff { it.lanAuth },
        under = R.string.lan_share, at = { if (it.lanShare) R.string.lan_auth else R.string.lan_share }))
    add(Entry(R.string.split_tunnel, R.string.split_tunnel_desc, listOf(routing), "اسپلیت تانل,تونل جداگانه,برنامه‌ها بدون vpn,استثنا,split tunnel,per app,apps,exclude,bypass apps",
        choice { splitLabel(it.split.appMode) }) { SettingsDest.Split(0) })
    add(Entry(R.string.sites_ips, R.string.sd_sites_ips, listOf(routing, R.string.split_tunnel), "دامنه,آی پی,سایت بدون vpn,مسیریابی,روتینگ,domain,ip,cidr,geoip,route,routing,exclude site",
        choice { splitLabel(it.split.routeMode) }) { SettingsDest.Split(1) })

    // ---- automatic ----
    val auto = R.string.settings_auto
    add(row("auto", auto, R.string.auto_on_mobile, R.string.auto_on_mobile_desc, "دیتا,اینترنت همراه,سیم‌کارت,روشن شدن خودکار,mobile data,cellular,auto connect", onOff { it.autoOnMobile }))
    add(row("auto", auto, R.string.auto_off_wifi, R.string.auto_off_wifi_desc, "وای‌فای,خانه,خاموش شدن خودکار,wifi,home,auto disconnect", onOff { it.autoOffWifi }))
    add(row("auto", auto, R.string.quiet_hours, R.string.quiet_hours_desc, "زمان‌بندی,ساعت,شب,برنامه زمانی,schedule,timer,quiet hours,night", onOff { it.quietEnabled }))
    add(Entry(R.string.auto_connect_apps, R.string.auto_connect_desc, listOf(auto), "باز شدن برنامه,اینستاگرام,تلگرام,دسترسی به استفاده,auto connect,app,usage access,instagram,telegram",
        { _, s -> s.autoConnectApps.size.takeIf { it > 0 }?.toString() }) { SettingsDest.AutoConnect })

    // ---- privacy ----
    val privacy = R.string.privacy_security
    add(row("privacy", privacy, R.string.ipv6_leak, R.string.sd_ipv6_leak, "نشت,نشتی,لیک,آی پی ۶,leak,ipv6", onOff { it.blockIpv6Leak }))
    add(row("privacy", privacy, R.string.block_ads, R.string.sd_block_ads, "تبلیغ,تبلیغات,ردیاب,ادبلاک,ad block,adblock,ads,tracker", onOff { it.blockAds }))
    add(row("privacy", privacy, R.string.hide_screen, R.string.sd_hide_screen, "اسکرین‌شات,برنامه‌های اخیر,مخفی,screenshot,recents,hide", onOff { it.hideInRecents }))
    add(row("privacy", privacy, R.string.app_lock, R.string.app_lock_desc, "قفل,رمز,پسورد,اثر انگشت,پین,lock,password,fingerprint,biometric,pin", onOff { it.appLock }))
    add(row("privacy", privacy, R.string.secure_dns, R.string.sd_secure_dns, "دی ان اس,دی‌ان‌اس امن,dns,doh,dns over https,cloudflare,quad9,google,1.1.1.1", { _, s -> DNS_OPTIONS.firstOrNull { it.second == s.dns }?.first }))
    add(row("privacy", privacy, R.string.share_results, R.string.share_results_desc, "ارسال نتایج,ناشناس,آمار,anonymous,statistics,telemetry", onOff { it.shareResults == true }))
    add(row("privacy", privacy, R.string.dns_leak_test, R.string.dns_leak_desc, "نشت دی ان اس,نشتی dns,لیک,تست dns,dns leak,leak test,resolver", at = { R.string.dns_leak_test }))
    add(row("privacy", privacy, R.string.exit_check, R.string.exit_check_desc, "آی پی من,ایپی,موقعیت,کشور,my ip,exit ip,location,country,ipwho", onOff { it.exitCheck }))
    add(row("privacy", privacy, R.string.kill_switch, R.string.kill_switch_desc, "کیل سوییچ,کیل سوئیچ,کلید قطع,قطع امن,قطع شدن,همیشه روشن,kill switch,always on,lockdown,block without vpn"))

    // ---- backup ----
    val backup = R.string.settings_backup
    add(row("backup", backup, R.string.backup_export, R.string.backup_desc, "بکاپ,پشتیبان,خروجی گرفتن,انتقال به گوشی جدید,backup,export,save", at = { R.string.backup }))
    add(row("backup", backup, R.string.backup_import, R.string.sd_backup_import, "بکاپ,ریستور,برگرداندن,بازگردانی,restore,import,nbk", at = { R.string.backup }))

    // ---- national internet ----
    val national = R.string.national_title
    add(row("national", national, R.string.national_connect, R.string.national_desc, "قطعی اینترنت,نت ملی,اینترانت,پل,shutdown,intranet,bridge"))
    add(row("national", national, R.string.national_ready, R.string.national_ready_desc, "آماده شدن,قطعی,فهرست ایران,prepare,ready,checklist"))
    add(row("national", national, R.string.national_pack, R.string.national_pack_desc, "ارسال سرورها,اشتراک کانفیگ,کیو آر,بله,ایتا,server pack,share servers,export configs,qr"))
    add(row("national", national, R.string.offline_share, R.string.offline_share_desc, "ارسال برنامه,فرستادن نتینو,بدون اینترنت,آفلاین,offline,بلوتوث,هات‌اسپات,نصب,quick share,nearby,bluetooth,apk,send app,hotspot"))

    // ---- on the main settings page ----
    val main = R.string.settings
    add(Entry(R.string.net_report, R.string.sd_net_report, listOf(main), "گزارش,عیب‌یابی,پشتیبانی,ارسال گزارش,مشکل,report,diagnostics,support,problem") { SettingsDest.NetReport })
    add(Entry(R.string.check_updates, R.string.sd_check_updates, listOf(main), "آپدیت,به‌روزرسانی,نسخه جدید,نسخه,درباره,update,version,about,new version",
        { _, _ -> com.netino.vpn.BuildConfig.VERSION_NAME }) { SettingsDest.CheckUpdates })
    add(Entry(R.string.wipe_all, R.string.wipe_q, listOf(main), "حذف همه,پاک‌سازی,ریست,بازنشانی,wipe,erase,delete all,reset,clear data") { SettingsDest.Wipe })

    // ---- settings kept on other tabs ----
    add(Entry(R.string.cap_title, R.string.sd_cap, listOf(R.string.usage_page), "حجم,محدودیت حجم,مصرف,گیگ,ترافیک,data cap,limit,traffic,quota,gb", choice {
        when (it.capPeriod) { CapPeriod.OFF -> R.string.cap_off; CapPeriod.DAY -> R.string.cap_day; CapPeriod.MONTH -> R.string.cap_month }
    }) { SettingsDest.Usage(false) })
    add(Entry(R.string.cap_disconnect, R.string.cap_disconnect_desc, listOf(R.string.usage_page, R.string.cap_title), "قطع خودکار,پر شدن حجم,data cap,auto disconnect", { c, s ->
        c.getString(if (s.capPeriod != CapPeriod.OFF && s.capDisconnect) R.string.state_on else R.string.state_off)
    }) { SettingsDest.Usage(false) })
    add(Entry(R.string.live_log, R.string.sd_live_log, listOf(R.string.usage_page), "لاگ,رویدادها,کپی گزارش,log,events") { SettingsDest.Usage(true) })
    add(Entry(R.string.auto_update, R.string.sd_auto_update, listOf(R.string.tab_servers, R.string.subscriptions), "آپدیت اشتراک,به‌روزرسانی اشتراک,ساب,سابسکریپشن,subscription,update,refresh") { SettingsDest.Servers })

    // ---- the guide's questions ----
    GUIDE_TOPICS.forEachIndexed { i, (q, a) -> add(Entry(q, a, listOf(R.string.guide), "") { SettingsDest.Guide(i) }) }
}

private val PAGE_KEYWORDS get() = mapOf(
    "general" to "general",
    "connection" to "اتصال,پایداری,connection",
    "anti" to "فیلتر,فیلترینگ,ضدفیلتر,دور زدن فیلتر,filter,censorship,bypass",
    "routing" to "روتینگ,مسیر,روت,routing,route,rules,sharing",
    "auto" to "زمان‌بندی,اتوماتیک,automatic,schedule",
    "privacy" to "امنیت,حریم شخصی,security,privacy",
    "backup" to "بکاپ,backup,restore",
    "national" to "نت ملی,اینترنت داخلی,قطعی اینترنت,national,intranet,shutdown",
)

private fun splitLabel(m: SplitMode) = when (m) { SplitMode.OFF -> R.string.mode_off; SplitMode.BYPASS -> R.string.mode_bypass; SplitMode.ONLY -> R.string.mode_only }

/** A search result, ready to show. */
class SettingsHit internal constructor(
    val title: String, val desc: String, val path: String, val value: String?, val dest: SettingsDest,
)

/**
 * The searchable texts of [ENTRIES] in both languages (people type "DNS" in the Persian app and the other way round);
 * results are shown in the app's own language.
 */
class SettingsIndex(private val ctx: Context) {
    private val docs = run {
        val langs = listOf("fa", "en").map { l ->
            ctx.createConfigurationContext(Configuration(ctx.resources.configuration).apply { setLocale(Locale.forLanguageTag(l)) }).resources
        }
        ENTRIES.map { e ->
            fun field(ids: List<Int>) = SearchText.Field(ids.flatMap { id -> langs.map { it.getString(id) } })
            SearchText.Doc(field(listOf(e.title)), SearchText.Field(e.keywords.split(',')), field(e.path), field(listOf(e.desc)))
        }
    }

    /** Best first. When nothing has every word of a longer question, what has most of them. */
    fun search(query: String, s: AppSettings): List<SettingsHit> {
        fun ranked(loose: Boolean) = ENTRIES.indices.map { it to SearchText.score(query, docs[it], loose) }.filter { it.second > 0 }.sortedByDescending { it.second }
        return ranked(false).ifEmpty { ranked(true) }.map { (i, _) ->
            val e = ENTRIES[i]
            SettingsHit(ctx.getString(e.title), ctx.getString(e.desc),
                (if (e.path.firstOrNull() in OWN_PLACE) e.path else (listOf(R.string.settings) + e.path).distinct()).joinToString(" › ") { ctx.getString(it) },
                e.value(ctx, s), e.dest(s))
        }
    }

    private companion object {
        /** Not inside Settings: their path starts with their own name. */
        val OWN_PLACE = setOf(R.string.usage_page, R.string.tab_servers, R.string.guide)
    }
}

/** The search box at the top of the main settings page. */
@Composable
fun SettingsSearchField(query: String, onQuery: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val cs = MaterialTheme.colorScheme
    OutlinedTextField(
        query, onQuery, singleLine = true, shape = CircleShape, modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.settings_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Outlined.Search, null, tint = cs.onSurfaceVariant) },
        trailingIcon = if (query.isEmpty()) null else ({
            IconButton(onClick = { onQuery("") }) { Icon(Icons.Outlined.Close, stringResource(R.string.clear)) }
        }),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
}

/** The results: settings first, then the guide's answers. */
fun LazyListScope.settingsResults(query: String, hits: List<SettingsHit>, onOpen: (SettingsDest) -> Unit) {
    if (hits.isEmpty()) {
        item {
            val cs = MaterialTheme.colorScheme
            Column(Modifier.fillMaxWidth().padding(top = 40.dp, start = 16.dp, end = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.SearchOff, null, Modifier.size(40.dp), tint = cs.onSurfaceVariant)
                Text(stringResource(R.string.settings_search_none, query.trim()), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(stringResource(R.string.settings_search_none_hint), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
        }
        return
    }
    val (guide, settings) = hits.partition { it.dest is SettingsDest.Guide }
    // With only a few results there is room for everything they say
    val lines = if (hits.size <= 3) Int.MAX_VALUE else 3
    items(settings) { ResultRow(it, lines, onOpen) }
    if (guide.isNotEmpty()) item {
        Text(stringResource(R.string.settings_search_guide), style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp), fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp).semantics { heading() })
    }
    items(guide) { ResultRow(it, lines, onOpen) }
}

/** Name and current value, what it does, where it is. */
@Composable
private fun ResultRow(hit: SettingsHit, lines: Int, onOpen: (SettingsDest) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = { onOpen(hit.dest) }, shape = RoundedCornerShape(20.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(hit.title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp), fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f, fill = false))
                    hit.value?.let {
                        Surface(shape = CircleShape, color = cs.primaryContainer, contentColor = cs.onPrimaryContainer) {
                            Text(localDigits(it), style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), maxLines = 1,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
                        }
                    }
                }
                Text(hit.desc, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), color = cs.onSurfaceVariant,
                    maxLines = lines, overflow = TextOverflow.Ellipsis)
                Text(hit.path, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = cs.primary)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
        }
    }
}

/** The row a search result leads to, by its shown name; [onShown] once it has been pointed out. */
class SearchFocus(val row: String, val onShown: () -> Unit)

val LocalSearchFocus = compositionLocalOf<SearchFocus?> { null }

/** Scrolled into view and tinted for a moment when the settings search leads to [name]. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.searchTarget(name: String): Modifier = composed {
    val target = LocalSearchFocus.current?.takeIf { it.row == name }
    val requester = remember { BringIntoViewRequester() }
    val tint = remember { Animatable(0f) }
    LaunchedEffect(target) {
        if (target == null) return@LaunchedEffect
        tint.snapTo(1f)
        // The page is still being laid out and the keyboard closing, which can cut the scroll short: once more after that
        repeat(2) {
            delay(350)
            runCatching { requester.bringIntoView() }
            ensureActive()   // cut short is fine, but the page being closed ends it
        }
        delay(900)
        tint.animateTo(0f, tween(900))
        target.onShown()
    }
    bringIntoViewRequester(requester)
        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f * tint.value), RoundedCornerShape(12.dp))
}
