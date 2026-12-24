package com.netino.desktop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.desktop.Platform
import com.netino.vpn.data.Repository

/** The phone's guide, for the computer: how to connect, what to do when it doesn't, and every feature in short. */
internal fun guide(): List<Pair<String, String>> = listOf(
    L.t("از کجا شروع کنم؟", "How do I start?") to L.t(
        "در صفحهٔ خانه دکمهٔ «WARP» را بزنید: کانفیگ لازم ندارد. یا «سریع‌ترین» را بزنید تا از لیست رایگان نتینو استفاده شود. اگر کانفیگ یا اشتراک خودتان را دارید، با «افزودن» در صفحهٔ سرورها اضافه‌اش کنید.",
        "On the home page press WARP: it needs no config. Or press Fastest to use Netino's free list. If you have your own config or subscription, add it with Add on the Servers page."),
    L.t("پراکسی سیستم یا تونل کامل؟", "System proxy or full tunnel?") to L.t(
        "پراکسی سیستم ساده است و برای مرورگرها و بیشتر برنامه‌ها کافی است. تونل کامل (ویندوز) همهٔ برنامه‌ها را از VPN رد می‌کند، حتی بازی‌ها و تلگرام دسکتاپ، ولی دسترسی ادمین می‌خواهد.",
        "The system proxy is simple and enough for browsers and most programs. The full tunnel (Windows) takes every program through the VPN, games and desktop apps too, but needs administrator rights."),
    L.t("کدام دکمه را بزنم؟", "Which button should I use?") to L.t(
        "• دکمهٔ گرد به سروری وصل می‌شود که در کارت زیرش نوشته شده (برای انتخاب سرور دیگر روی کارت بزنید).\n• «سریع‌ترین» سرورهای محدودهٔ انتخابی را تست می‌کند و در حالت خودکار به بهترین‌ها وصل می‌شود.\n• «WARP» کانفیگ نمی‌خواهد و روی بیشتر شبکه‌ها کار می‌کند.\n• Ctrl+K جست‌وجو در همهٔ کارها و تنظیمات است.",
        "• The round button connects to the server on the card below it (click the card to pick another).\n• Fastest tests the servers of the chosen scope and connects to the best ones in auto mode.\n• WARP needs no config and works on most networks.\n• Ctrl+K searches every action and setting."),
    L.t("چطور کانفیگ یا اشتراک اضافه کنم؟", "How do I add a config or subscription?") to L.t(
        "در صفحهٔ سرورها «افزودن» را بزنید (Ctrl+N):\n• لینک‌ها (vless، vmess، trojan، ss، hysteria2، wireguard)، چند تا با هم، لیست base64 یا JSON.\n• لینک اشتراک.\n• QR از روی صفحه یا از یک تصویر.\n• فایل‌های وایرگارد و کانفیگ (.conf، .zip، .txt).",
        "Press Add on the Servers page (Ctrl+N):\n• Links (vless, vmess, trojan, ss, hysteria2, wireguard), several at once, a base64 list or JSON.\n• A subscription link.\n• A QR code from the screen or a picture.\n• WireGuard and config files (.conf, .zip, .txt)."),
    L.t("وصل نمی‌شود. چه کنم؟", "It doesn't connect. What should I do?") to L.t(
        "به همین ترتیب:\n۱. «سریع‌ترین» را بزنید.\n۲. «WARP» را امتحان کنید.\n۳. تنظیمات ← ضد فیلترینگ ← مسیر کلودفلر: «تشخیص الان».\n۴. فرگمنت را روی خودکار یا همیشه بگذارید و آی‌پی تمیز جست‌وجو کنید.\n۵. در صفحهٔ خانه «همهٔ راه‌ها را امتحان کن» را بزنید.\n۶. اینترنت دیگری (مثلاً هات‌اسپات گوشی) را امتحان کنید: فایروال‌ها فرق دارند.",
        "In this order:\n1. Press Fastest.\n2. Try WARP.\n3. Settings → Anti-filtering → Cloudflare path: Detect now.\n4. Set fragmentation to Auto or Always, and scan for a clean IP.\n5. Press Try every way on the home page.\n6. Try another connection (your phone's hotspot): firewalls differ."),
    L.t("WARP و WARP در WARP چیست؟", "What are WARP and WARP in WARP?") to L.t(
        "WARP، VPN رایگان کلودفلر است؛ نتینو خودش حساب را می‌سازد و آدرس‌هایی را که روی شبکهٔ شما کار می‌کنند پیدا می‌کند. WARP در WARP یک WARP دوم را داخل اولی اجرا می‌کند: از شبکه‌های سخت‌گیرتر رد می‌شود.",
        "WARP is Cloudflare's free VPN; Netino makes the account and finds addresses that work on your network. WARP in WARP runs a second WARP inside the first: it gets through stricter networks."),
    L.t("یک سایت باز نمی‌شود یا کپچا می‌دهد", "A site doesn't open or shows a captcha") to L.t(
        "• سایت‌های ایرانی (بانک، فروشگاه): تنظیمات ← مسیریابی ← سایت‌های ایرانی مستقیم.\n• کپچای گوگل، ChatGPT، Claude، Spotify، Netflix: تنظیمات ← ضد فیلترینگ ← خروج از WARP را روی «بعضی سایت‌ها» بگذارید (یک سرور WARP ذخیره‌شده لازم است).",
        "• Iranian sites (banks, shops): Settings → Routing → Iranian sites direct.\n• Google captchas, ChatGPT, Claude, Spotify, Netflix: Settings → Anti-filtering → set Exit through WARP to Some sites (needs one saved WARP server)."),
    L.t("فقط بعضی برنامه‌ها از VPN رد شوند", "Only some programs through the VPN") to L.t(
        "تنظیمات ← مسیریابی ← برنامه‌ها: «این‌ها مستقیم» برنامه‌های فهرست را از VPN بیرون می‌گذارد، و «فقط این‌ها با VPN» برعکس، فقط همان‌ها را از VPN رد می‌کند.",
        "Settings → Routing → Programs: These direct keeps the listed programs out of the VPN; Only these via VPN does the opposite."),
    L.t("چطور VPN را روی گوشی یا تلویزیون استفاده کنم؟", "How do I use the VPN on my phone or TV?") to L.t(
        "تنظیمات ← اشتراک با دستگاه‌ها را روشن کنید و وصل شوید. گوشی را به همان وای‌فای وصل کنید و QR را در نتینو اسکن کنید، یا آدرس و پورت نوشته‌شده را به‌عنوان پراکسی وارد کنید.",
        "Turn on Settings → Share with devices and connect. Join the same Wi-Fi with the phone and scan the QR code in Netino, or enter the address and port shown there as the proxy."),
    L.t("کند است یا مدام قطع می‌شود", "It's slow or keeps dropping") to L.t(
        "«سریع‌ترین» را بزنید: حالت خودکار ترافیک را بین چند سرور برتر پخش می‌کند و خودش از سرور کند دور می‌شود. «سایت‌های ایرانی مستقیم» را روشن کنید. روی وایرگارد و WARP اگر صفحه‌ها نیمه باز می‌شوند، MTU را روی ۱۲۸۰ بگذارید (تنظیمات ← DNS و شبکه).",
        "Press Fastest: auto mode spreads traffic over the best few servers and moves away from a slow one by itself. Turn on Iranian sites direct. On WireGuard / WARP, if pages load half-way, set the MTU to 1280 (Settings → DNS and network)."),
    L.t("چطور همیشه وصل بماند و چیزی بیرون نرود؟", "How do I keep it on, with nothing leaking?") to L.t(
        "تنظیمات ← اتصال:\n• «همیشه وصل بماند» بعد از هر قطعی تا هر وقت لازم باشد دوباره تلاش می‌کند. «اجرا با روشن شدن سیستم» را هم روشن کنید.\n• «قطع امن» اگر اتصال قطع شود نمی‌گذارد چیزی بیرون از VPN برود. در تونل کامل همهٔ برنامه‌ها را می‌بندد؛ در پراکسی سیستم فقط برنامه‌هایی را که از پراکسی استفاده می‌کنند.\nبا زدن «قطع» اینترنت عادی برمی‌گردد.",
        "Settings → Connection:\n• Stay connected keeps trying after a drop for as long as it takes. Turn on Start with the system too.\n• The kill switch lets nothing out around the VPN if the connection drops. In the full tunnel it covers every program; with the system proxy only those that use the proxy.\nPressing Disconnect brings the normal internet back."),
    L.t("حریم خصوصی و پاک‌سازی فوری", "Privacy and the quick wipe") to L.t(
        "سرورها و تنظیمات شما فقط روی همین کامپیوتر و رمزنگاری‌شده ذخیره می‌شوند؛ نتینو حساب کاربری و سروری که ترافیکتان را ببیند ندارد. در تنظیمات ← حریم خصوصی می‌توانید برای برنامه رمز بگذارید، پنجره را از اسکرین‌شات پنهان کنید و همه‌چیز را یک‌جا پاک کنید.",
        "Your servers and settings are stored encrypted on this computer only; Netino has no account and no servers that see your traffic. In Settings → Privacy you can set a password, hide the window from screenshots, and erase everything at once."),
    L.t("چطور برای کمک گزارش بفرستم؟", "How do I send a report for help?") to L.t(
        "تنظیمات ← عیب‌یابی و گزارش: گزارش را کپی کنید یا بفرستید. کانفیگ و کلید شما در آن نیست.",
        "Settings → Troubleshooting and log: copy or send the report. It doesn't contain your configs or keys."),
)

@Composable
internal fun GuideCards() {
    var open by remember { mutableStateOf(-1) }
    guide().forEachIndexed { i, (q, a) ->
        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = if (open == i) -1 else i }.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(q, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Icon(if (open == i) NIcons.ExpandLess else NIcons.ExpandMore, if (open == i) L.t("بستن", "Collapse") else L.t("باز کردن", "Expand"), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open == i) Text(a, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 10.dp))
        }
    }
    OutlinedButton(onClick = { Repository.updateSettings { it.copy(introDone = false) } }) { Text(L.t("نمایش دوبارهٔ معرفی", "Show the introduction again")) }
}

/** The first start: what Netino does, and the one button that is enough. */
@Composable
fun IntroDialog(onMessage: (String) -> Unit) {
    val s by Repository.settings.collectAsState()
    if (s.introDone) return
    fun done() = Repository.updateSettings { it.copy(introDone = true) }
    AlertDialog(
        onDismissRequest = ::done,
        shape = RoundedCornerShape(28.dp),
        title = { Text(L.t("به نتینو خوش آمدید", "Welcome to Netino")) },
        text = {
            Column(Modifier.widthIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                listOf(
                    Triple(NIcons.PowerSettingsNew, L.t("یک دکمه برای اتصال", "One button to connect"), L.t("لازم نیست چیزی بدانید؛ بهترین سرور را خودمان پیدا می‌کنیم.", "Nothing to learn: we find the best server for you.")),
                    Triple(NIcons.Dns, L.t("لیست رایگان داخلی", "Built-in free list"), L.t("کانفیگ‌های رایگان نتینو همیشه به‌روزند.", "Netino's free configs are always up to date.")),
                    Triple(NIcons.Shield, L.t("کار در شرایط فیلترینگ", "Works under filtering"), L.t("فرگمنت، آی‌پی تمیز و WARP؛ خودکار.", "Fragment, clean IP and WARP, automatically.")),
                    Triple(NIcons.Notifications, L.t("کنار ساعت می‌ماند", "Stays by the clock"), if (Platform.hasTray) L.t("با بستن پنجره، نتینو در سینی سیستم باز می‌ماند و خبر قطع شدن را می‌دهد.", "Close the window and Netino stays in the tray, and tells you if the connection drops.")
                        else L.t("وقتی اتصال قطع شود یا سرور عوض شود خبر می‌دهیم.", "We tell you when the connection drops or the server changes.")),
                ).forEach { (icon, title, text) ->
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary)
                        Column { Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold); Note(text) }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { done(); Controller.connectFastest { onMessage(L.t("هیچ سروری جواب نداد", "No server answered")) } }) { Text(L.t("شروع و اتصال", "Start and connect")) } },
        dismissButton = {
            Row {
                TextButton(onClick = { done(); Ui.openSettings("help") }) { Text(L.t("راهنما", "Guide")) }
                TextButton(onClick = ::done) { Text(L.t("بعداً", "Later")) }
            }
        },
    )
}
