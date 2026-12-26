package com.netino.desktop.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.type
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.desktop.Platform
import com.netino.desktop.Prefs
import com.netino.desktop.Updater
import com.netino.vpn.data.AppSettings
import com.netino.vpn.data.FragmentMode
import com.netino.vpn.data.Server
import com.netino.vpn.data.WarpExit
import com.netino.vpn.data.firewall
import kotlinx.coroutines.flow.update

/**
 * Every single setting, for search: the settings page's own field and search everywhere (Ctrl+K) both use it, so a
 * new setting is found in both by one line here. [card]: the settings card it is on; [words]: what else people call it;
 * [value]: how it is set now, when that fits in a word or two. The names are the ones on the page itself: a search
 * leads to the row with that name, or to the whole card when there is none.
 */
internal class SettingEntry(
    val card: String, val cat: String, val fa: String, val en: String, val words: String = "", val shown: () -> Boolean = { true },
    val desc: () -> String = { "" }, val value: (AppSettings) -> String? = { null },
) {
    val title get() = L.t(fa, en)
    val keys get() = "$fa $en $words"
}

private val windows = { Platform.isWindows }
private fun onOff(get: (AppSettings) -> Boolean): (AppSettings) -> String? = { if (get(it)) L.t("روشن", "On") else L.t("خاموش", "Off") }

internal val SETTINGS_INDEX: List<SettingEntry> = listOf(
    SettingEntry("look", "general", "زبان", "Language", "فارسی انگلیسی Persian English", value = { if (Prefs.fa) "فارسی" else "English" }),
    SettingEntry("look", "general", "تم", "Theme", "پوسته ظاهر تیره روشن شب روز دارک dark light night appearance", desc = { L.t("ظاهر روشن، تیره یا مثل خود سیستم", "Light, dark or the same as the system") }),
    SettingEntry("look", "general", "اندازهٔ متن", "Text size", "بزرگ خوانایی فونت larger font"),
    SettingEntry("look", "general", "کاهش حرکت", "Reduce motion", "انیمیشن animation"),
    SettingEntry("look", "general", "نسخه‌های آزمایشی", "Test versions", "بتا beta", value = onOff { it.betaUpdates }),
    SettingEntry("system", "connection", "نوع اتصال", "Connection type", "پراکسی یا تونل کامل proxy or full tunnel TUN ادمین administrator system proxy همهٔ برنامه‌ها", windows,
        value = { if (Prefs.tunMode) L.t("تونل کامل", "Full tunnel") else L.t("پراکسی سیستم", "System proxy") }),
    SettingEntry("system", "connection", "قطع امن (Kill Switch)", "Kill switch", "نشت قطع شدن بسته ماندن اینترنت leak block always-on lockdown", value = onOff { Prefs.killSwitch }),
    SettingEntry("system", "connection", "همیشه وصل بماند", "Stay connected", "قطع نشدن همیشه روشن always on", value = onOff { Prefs.stayConnected }),
    SettingEntry("system", "connection", "اجرا با روشن شدن سیستم", "Start with the system", "ویندوز لینوکس startup autostart Windows Linux"),
    SettingEntry("system", "connection", "اتصال خودکار هنگام اجرا", "Connect when Netino starts", "startup", value = onOff { Prefs.connectOnStart }),
    SettingEntry("system", "connection", "بستن پنجره = رفتن به سینی سیستم", "Closing the window keeps Netino in the tray", "tray", { Platform.hasTray }, value = onOff { Prefs.closeToTray }),
    SettingEntry("smart", "connection", "صرفه‌جویی باتری", "Battery saver", "لپ‌تاپ شارژ laptop battery", value = onOff { it.batterySaver }),
    SettingEntry("smart", "connection", "تعویض خودکار سرور", "Switch servers automatically", "کیفیت تغییر سرور failover auto switch", value = onOff { it.autoSwitch }),
    SettingEntry("smart", "connection", "اتصال دوباره پس از قطعی", "Reconnect after a drop", "قطع شدن ناگهانی وصل شدن بعد از آپدیت drop update", value = onOff { Prefs.autoReconnect }),
    SettingEntry("smart", "connection", "تست سرورها بعد از به‌روزرسانی", "Test servers after an update", "تست خودکار مرتب سازی پینگ اشتراک auto test sort ping subscription", value = onOff { it.autoTestSubs }),
    SettingEntry("smart", "connection", "اتصال دوباره هنگام تغییر شبکه", "Reconnect on network change", "وای‌فای کابل Wi-Fi cable", value = onOff { it.reconnectOnNetworkChange }),
    SettingEntry("smart", "connection", "دور زدن شبکه محلی", "Bypass local network", "چاپگر مودم LAN printer router", value = onOff { it.bypassLan }),
    SettingEntry("smart", "connection", "ترکیب اتصال‌ها (Mux)", "Multiplexing (Mux)", "مالتی‌پلکس", value = onOff { it.mux }),
    SettingEntry("smart", "connection", "MTU وایرگارد", "WireGuard MTU", "وایرگارد 1280 1380 1420 صفحه‌ها باز نمی‌شوند", value = { if (it.wgMtu == 0) L.t("خودکار", "Auto") else "${it.wgMtu}" }),
    SettingEntry("smart", "connection", "آدرس تست تأخیر", "Latency test URL", "پینگ ping gstatic"),
    SettingEntry("anti", "anti", "WARP کلودفلر (داخلی)", "Cloudflare WARP (built-in)", "ساختن و بررسی سرورهای WARP در WARP in WARP make check IPv6"),
    SettingEntry("anti", "anti", "کلید WARP+ (اختیاری)", "WARP+ license key (optional)", "لایسنس license plus پلاس"),
    SettingEntry("anti", "anti", "مسیر کلودفلر (CDN / ورکر)", "Cloudflare path (CDN / Worker)", "ECH F&F همراه اول ایرانسل MCI Irancell firewall فایروال", value = { it.cdnForced?.let(::cdnLabel) ?: L.t("خودکار", "Auto") }),
    SettingEntry("anti", "anti", "تکه‌تکه کردن TLS", "TLS fragment", "فرگمنت fragmentation فیلترینگ filtering",
        value = { when (it.fragmentMode) { FragmentMode.OFF -> L.t("خاموش", "Off"); FragmentMode.AUTO -> L.t("خودکار", "Auto"); FragmentMode.ALWAYS -> L.t("همیشه", "Always") } }),
    SettingEntry("anti", "anti", "نویز وایرگارد", "WireGuard noise", "هندشیک handshake junk", value = onOff { it.wgNoise }),
    SettingEntry("anti", "anti", "IP تمیز کلودفلر", "Clean Cloudflare IP", "آی‌پی اسکن scan"),
    SettingEntry("route", "routing", "سایت‌های ایرانی مستقیم", "Iranian sites direct", "ایران بانک دیجی‌کالا Iran bank ir", value = onOff { it.iranDirect }),
    SettingEntry("route", "routing", "فهرست ایران و تبلیغات", "Iran and ads lists", "geo geoip geosite دانلود حذف download remove"),
    SettingEntry("route", "routing", "خروج از راه WARP", "Exit through WARP", "کپچا گوگل ChatGPT Spotify Netflix captcha",
        value = { when (it.warpExit) { WarpExit.OFF -> L.t("خاموش", "Off"); WarpExit.SITES -> L.t("بعضی سایت‌ها", "Some sites"); WarpExit.ALL -> L.t("همه", "Everything") } }),
    SettingEntry("route", "routing", "اشتراک با دستگاه‌های دیگر", "Share with other devices", "گوشی هات‌اسپات LAN phone hotspot HTTP SOCKS QR ${Controller.LAN_HTTP} ${Controller.LAN_SOCKS}", value = onOff { Prefs.shareLan }),
    SettingEntry("split", "split", "برنامه‌ها", "Programs", "با VPN یا بدون VPN روتینگ تقسیم تونل split tunnel exe فقط این برنامه‌ها with or without the VPN only these bank بانک بازی"),
    SettingEntry("split", "split", "سایت‌ها و IPها", "Sites and IPs", "با VPN یا بدون VPN روتینگ مسیریابی routing domain دامنه split with or without the VPN"),
    SettingEntry("schedule", "auto", "روی شبکه‌های دیگر وصل شو", "Connect on other networks", "شبکه‌های مورد اعتماد وای‌فای خانه محل کار عمومی trusted networks Wi-Fi home work public", value = onOff { Prefs.autoOnUntrusted }),
    SettingEntry("schedule", "auto", "روی شبکهٔ مورد اعتماد قطع شو", "Disconnect on trusted networks", "وای‌فای خانه Wi-Fi home", value = onOff { Prefs.autoOffTrusted }),
    SettingEntry("schedule", "auto", "ساعت خاموشی", "Quiet hours", "زمان‌بندی ساعت schedule time", value = onOff { it.quietEnabled }),
    SettingEntry("autoappsrow", "auto", "اتصال خودکار برای برنامه‌ها", "Auto-connect for apps", "باز شدن برنامه‌ها programs open تلگرام Telegram"),
    SettingEntry("autoapps", "autoapps", "برنامه‌هایی که VPN را روشن می‌کنند", "Programs that turn the VPN on", "اتصال خودکار auto connect"),
    SettingEntry("splitrow", "routing", "تونل جداگانه (Split Tunnel)", "Split tunneling", "روتینگ routing"),
    SettingEntry("privacy", "privacy", "جلوگیری از نشت IPv6", "Block IPv6 leaks", "leak آی‌پی ۶", value = onOff { it.blockIpv6Leak }),
    SettingEntry("privacy", "privacy", "مسدودسازی تبلیغات و ردیاب‌ها", "Block ads & trackers", "تبلیغ مسدود کردن adblock", value = onOff { it.blockAds }),
    SettingEntry("privacy", "privacy", "قفل برنامه", "App lock", "رمز پسورد password PIN"),
    SettingEntry("privacy", "privacy", "پنهان از اسکرین‌شات و اشتراک صفحه", "Hide from screenshots and screen sharing", "ضبط صفحه recording capture", windows),
    SettingEntry("privacy", "privacy", "DNS رمزنگاری‌شده (DoH داخل تونل)", "Encrypted DNS (DoH inside tunnel)", "دی ان اس دی‌ان‌اس کلودفلر گوگل Cloudflare Google Quad9 1.1.1.1 8.8.8.8"),
    SettingEntry("privacy", "privacy", "کمک به بهتر شدن لیست رایگان", "Help improve the free list", "ناشناس anonymous", value = onOff { it.shareResults == true }),
    SettingEntry("dnsleak", "privacy", "تست نشت DNS", "DNS leak test", "نشت دی ان اس نشتی لیک تست dns leak resolver bash.ws"),
    SettingEntry("privacy", "privacy", "نمایش آی‌پی خروجی", "Show the exit address", "کشور ip country ipwho.is", value = onOff { it.exitCheck }),
    SettingEntry("privacy", "privacy", "اعلان‌ها", "Notifications", "notification خبر", value = onOff { Prefs.notifications }),
    SettingEntry("privacy", "privacy", "کلید میانبر", "Keyboard shortcut", "hotkey Ctrl Alt N", windows, value = onOff { Prefs.hotkey }),
    SettingEntry("backup", "backup", "پشتیبان‌گیری و بازگردانی", "Backup and restore", "nbk پوشه folder"),
    SettingEntry("national", "national", "اتصال در حالت اینترنت ملی", "Connect in national internet mode", "قطعی قطع اینترنت بین‌الملل پل shutdown bridge"),
    SettingEntry("national", "national", "بستهٔ سرور", "Server pack", "ارسال سرورها send pack"),
    SettingEntry("offline", "national", "دادن نتینو بدون اینترنت", "Give Netino without internet", "به دیگران صفحهٔ دانلود آفلاین offline share APK QR"),
    SettingEntry("log", "log", "گزارش شبکه", "Network report", "عیب‌یابی لاگ خطا error log troubleshooting"),
    SettingEntry("more", MAIN, "پاک کردن همه اطلاعات", "Erase all data", "پاک‌سازی فوری حذف panic wipe reset"),
    SettingEntry("about", MAIN, "بررسی آپدیت", "Check for updates", "به‌روزرسانی نسخه درباره version update about", value = { Updater.version.takeIf { v -> v != "0" } }),
)

/** The words a card is found by. */
internal fun indexKeys(card: String) = SETTINGS_INDEX.filter { it.card == card && it.shown() }.joinToString(" ") { it.keys }
