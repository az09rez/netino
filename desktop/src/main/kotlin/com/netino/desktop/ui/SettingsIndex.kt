package com.netino.desktop.ui

import com.netino.desktop.L
import com.netino.desktop.Platform

/**
 * Every single setting, for search: the settings page's own field and search everywhere (Ctrl+K) both use it, so a
 * new setting is found in both by one line here. [card]: the settings card it is on; [words]: what else people call it.
 */
internal class SettingEntry(val card: String, val cat: String, val fa: String, val en: String, val words: String = "", val shown: () -> Boolean = { true }) {
    val title get() = L.t(fa, en)
    val keys get() = "$fa $en $words"
}

private val windows = { Platform.isWindows }

internal val SETTINGS_INDEX: List<SettingEntry> = listOf(
    SettingEntry("look", "look", "زبان", "Language", "فارسی انگلیسی Persian English"),
    SettingEntry("look", "look", "پوسته", "Theme", "تیره روشن شب dark light night"),
    SettingEntry("look", "look", "اندازهٔ متن", "Text size", "بزرگ خوانایی فونت larger font"),
    SettingEntry("look", "look", "کاهش حرکت", "Reduce motion", "انیمیشن animation"),
    SettingEntry("system", "conn", "نوع اتصال: پراکسی یا تونل کامل", "Connection type: proxy or full tunnel", "TUN ادمین administrator system proxy همهٔ برنامه‌ها", windows),
    SettingEntry("system", "conn", "قطع امن (Kill Switch)", "Kill switch", "نشت قطع شدن بسته ماندن اینترنت leak block always-on lockdown"),
    SettingEntry("system", "conn", "همیشه وصل بماند", "Stay connected", "قطع نشدن همیشه روشن always on"),
    SettingEntry("system", "conn", "اتصال دوباره بعد از قطع ناگهانی", "Reconnect after a drop", "قطع شدن drop"),
    SettingEntry("system", "conn", "اتصال دوباره هنگام تغییر شبکه", "Reconnect on network change", "وای‌فای کابل Wi-Fi cable"),
    SettingEntry("system", "conn", "اجرا با روشن شدن سیستم", "Start with the system", "ویندوز لینوکس startup autostart Windows Linux"),
    SettingEntry("system", "conn", "اتصال خودکار هنگام اجرا", "Connect when Netino starts", "startup"),
    SettingEntry("system", "conn", "بستن پنجره و سینی سیستم", "Closing the window and the tray", "tray"),
    SettingEntry("smart", "conn", "تعویض خودکار سرور", "Switch servers automatically", "کیفیت failover auto switch"),
    SettingEntry("smart", "conn", "صرفه‌جویی باتری", "Battery saver", "لپ‌تاپ laptop battery"),
    SettingEntry("dns", "net", "DNS رمزنگاری‌شده", "Encrypted DNS", "دی ان اس دی‌ان‌اس DoH کلودفلر گوگل Cloudflare Google Quad9 1.1.1.1 8.8.8.8"),
    SettingEntry("dns", "net", "جلوگیری از نشت IPv6", "Block IPv6 leaks", "leak آی‌پی ۶"),
    SettingEntry("dns", "net", "دور زدن شبکهٔ محلی", "Bypass the local network", "چاپگر مودم LAN printer router"),
    SettingEntry("tune", "net", "ترکیب اتصال‌ها (Mux)", "Multiplexing (Mux)", "مالتی‌پلکس"),
    SettingEntry("tune", "net", "آدرس تست تأخیر", "Latency test address", "پینگ ping URL gstatic"),
    SettingEntry("tune", "net", "بررسی آی‌پی خروجی", "Check the exit address", "کشور ip country ipwho.is"),
    SettingEntry("wg", "net", "MTU وایرگارد", "WireGuard MTU", "وایرگارد 1280 1380 1420 صفحه‌ها باز نمی‌شوند"),
    SettingEntry("wg", "net", "نویز وایرگارد", "WireGuard noise", "هندشیک handshake junk"),
    SettingEntry("fragment", "anti", "فرگمنت (تکه‌تکه کردن TLS)", "TLS fragmentation", "fragment فیلترینگ filtering"),
    SettingEntry("cdn", "anti", "مسیر کلودفلر (CDN / ورکر)", "Cloudflare path (CDN / Worker)", "ECH F&F همراه اول ایرانسل MCI Irancell firewall فایروال"),
    SettingEntry("cleanip", "anti", "آی‌پی تمیز کلودفلر", "Clean Cloudflare IP", "اسکن scan"),
    SettingEntry("warp", "anti", "ساختن و بررسی سرورهای WARP", "Make and check WARP servers", "WARP در WARP in WARP کلودفلر IPv6"),
    SettingEntry("warp", "anti", "خروج از راه WARP", "Exit through WARP", "کپچا گوگل ChatGPT Spotify Netflix captcha"),
    SettingEntry("warp", "anti", "کلید WARP+", "WARP+ key", "لایسنس license plus"),
    SettingEntry("route", "route", "برنامه‌ها با VPN یا بدون VPN", "Programs with or without the VPN", "روتینگ تقسیم تونل split tunnel exe فقط این برنامه‌ها only these bank بانک بازی"),
    SettingEntry("route", "route", "سایت‌ها و IPها با VPN یا بدون VPN", "Sites and IPs with or without the VPN", "روتینگ مسیریابی routing domain دامنه split"),
    SettingEntry("iran", "route", "سایت‌های ایرانی مستقیم", "Iranian sites direct", "ایران بانک دیجی‌کالا Iran bank ir"),
    SettingEntry("iran", "route", "مسدود کردن تبلیغات و ردیاب‌ها", "Block ads and trackers", "تبلیغ ads adblock"),
    SettingEntry("geo", "route", "فهرست‌های ایران (geo)", "Iran lists (geo)", "geoip geosite دانلود حذف download remove"),
    SettingEntry("autoapps", "auto", "اتصال با باز شدن برنامه‌ها", "Connect when programs open", "اتصال خودکار تلگرام auto connect Telegram"),
    SettingEntry("autonet", "auto", "شبکه‌های مورد اعتماد", "Trusted networks", "وای‌فای خانه محل کار عمومی Wi-Fi home work public"),
    SettingEntry("quiet", "auto", "ساعت خاموشی", "Quiet hours", "زمان‌بندی ساعت schedule time"),
    SettingEntry("share", "share", "اشتراک اتصال با گوشی و دستگاه‌های دیگر", "Share the connection with your phone and other devices", "هات‌اسپات LAN hotspot HTTP SOCKS"),
    SettingEntry("offline", "share", "دادن نتینو به دیگران بدون اینترنت", "Give Netino to others without internet", "صفحهٔ دانلود آفلاین offline share APK QR"),
    SettingEntry("national", "national", "اینترنت ملی", "National internet", "قطعی قطع اینترنت بین‌الملل پل shutdown bridge"),
    SettingEntry("national", "national", "بستهٔ سرور", "Server pack", "ارسال سرورها send pack"),
    SettingEntry("privacy", "privacy", "کمک به لیست رایگان", "Help the free list", "ناشناس anonymous"),
    SettingEntry("privacy", "privacy", "اعلان‌ها", "Notifications", "notification خبر"),
    SettingEntry("privacy", "privacy", "کلید میانبر", "Keyboard shortcut", "hotkey Ctrl Alt N", windows),
    SettingEntry("lock", "privacy", "قفل برنامه", "App lock", "رمز پسورد password PIN"),
    SettingEntry("lock", "privacy", "پنهان از اسکرین‌شات و اشتراک صفحه", "Hide from screenshots and screen sharing", "ضبط صفحه recording capture", windows),
    SettingEntry("wipe", "privacy", "پاک کردن همهٔ اطلاعات", "Erase all data", "پاک‌سازی فوری حذف panic wipe reset"),
    SettingEntry("backup", "backup", "پشتیبان‌گیری و بازگردانی", "Backup and restore", "nbk پوشه folder"),
    SettingEntry("debug", "debug", "گزارش و عیب‌یابی", "Log and troubleshooting", "لاگ خطا error report"),
    SettingEntry("about", "about", "به‌روزرسانی", "Updates", "آپدیت نسخه version update"),
    SettingEntry("about", "about", "نسخه‌های آزمایشی", "Test versions", "بتا beta"),
    SettingEntry("guide", "help", "راهنمای نتینو", "Netino guide", "آموزش کمک چطور سؤال help how FAQ"),
)

/** The words a card is found by, beside its own. */
internal fun indexKeys(card: String) = SETTINGS_INDEX.filter { it.card == card && it.shown() }.joinToString(" ") { it.keys }
