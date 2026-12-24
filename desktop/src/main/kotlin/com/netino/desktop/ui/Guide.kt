package com.netino.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.netino.desktop.L
import com.netino.desktop.ui.NIcons
import com.netino.vpn.data.Repository
import kotlinx.coroutines.flow.first

/** The phone's guide, for the computer: how to connect, what to do when it doesn't, and every feature in short. */
internal fun guide(): List<Pair<String, String>> = listOf(
    L.t("از کجا شروع کنم؟", "How do I start?") to L.t(
        "در صفحهٔ خانه دکمهٔ «WARP» را بزنید: کانفیگ لازم ندارد. یا «سریع‌ترین» را بزنید تا از لیست رایگان نتینو استفاده شود. اگر کانفیگ یا اشتراک خودتان را دارید، با + در صفحهٔ سرورها اضافه‌اش کنید.",
        "On the home page press WARP: it needs no config. Or press Fastest to use Netino's free list. If you have your own config or subscription, add it with + on the Servers page."),
    L.t("پراکسی سیستم یا تونل کامل؟", "System proxy or full tunnel?") to L.t(
        "در تنظیمات ← اتصال هوشمند انتخاب می‌شود. پراکسی سیستم ساده است و برای مرورگرها و بیشتر برنامه‌ها کافی است. تونل کامل (ویندوز) همهٔ برنامه‌ها را از VPN رد می‌کند، حتی بازی‌ها و تلگرام دسکتاپ. نتینو برای همین با دسترسی ادمین باز می‌شود؛ در پنجرهٔ اجازهٔ ویندوز «Yes» را بزنید.",
        "Chosen in Settings → Smart connection. The system proxy is simple and enough for browsers and most programs. The full tunnel (Windows) takes every program through the VPN, games and desktop apps too. That is why Netino opens as administrator: press \"Yes\" in Windows' prompt."),
    L.t("کدام دکمه را بزنم؟", "Which button should I use?") to L.t(
        "• دکمهٔ گرد به سروری وصل می‌شود که در کارت زیرش نوشته شده (برای انتخاب سرور دیگر روی کارت بزنید).\n• «سریع‌ترین» سرورهای محدودهٔ انتخابی را تست می‌کند و در حالت خودکار به بهترین‌ها وصل می‌شود.\n• «WARP» کانفیگ نمی‌خواهد و روی بیشتر شبکه‌ها کار می‌کند.\n• Ctrl+K جست‌وجو در همهٔ کارها و تنظیمات است.",
        "• The round button connects to the server on the card below it (click the card to pick another).\n• Fastest tests the servers of the chosen scope and connects to the best ones in auto mode.\n• WARP needs no config and works on most networks.\n• Ctrl+K searches every action and setting."),
    L.t("چطور کانفیگ یا اشتراک اضافه کنم؟", "How do I add a config or subscription?") to L.t(
        "در صفحهٔ سرورها + را بزنید (Ctrl+N):\n• لینک‌ها (vless، vmess، trojan، ss، hysteria2، wireguard)، چند تا با هم، لیست base64 یا JSON.\n• لینک اشتراک.\n• QR از روی صفحه یا از یک تصویر.\n• فایل‌های وایرگارد و کانفیگ (.conf، .zip، .txt).",
        "Press + on the Servers page (Ctrl+N):\n• Links (vless, vmess, trojan, ss, hysteria2, wireguard), several at once, a base64 list or JSON.\n• A subscription link.\n• A QR code from the screen or a picture.\n• WireGuard and config files (.conf, .zip, .txt)."),
    L.t("وصل نمی‌شود. چه کنم؟", "It doesn't connect. What should I do?") to L.t(
        "به همین ترتیب:\n۱. «سریع‌ترین» را بزنید.\n۲. «WARP» را امتحان کنید.\n۳. تنظیمات ← ضد فیلترینگ ← مسیر کلودفلر: «تشخیص الان».\n۴. تکه‌تکه کردن TLS را روی خودکار یا همیشه بگذارید و آی‌پی تمیز جست‌وجو کنید.\n۵. در صفحهٔ خانه «همهٔ راه‌ها را امتحان کن» را بزنید.\n۶. اینترنت دیگری (مثلاً هات‌اسپات گوشی) را امتحان کنید: فایروال‌ها فرق دارند.",
        "In this order:\n1. Press Fastest.\n2. Try WARP.\n3. Settings → Anti-censorship → Cloudflare path: Detect now.\n4. Set fragmentation to Auto or Always, and scan for a clean IP.\n5. Press Try every way on the home page.\n6. Try another connection (your phone's hotspot): firewalls differ."),
    L.t("WARP و WARP در WARP چیست؟", "What are WARP and WARP in WARP?") to L.t(
        "WARP، VPN رایگان کلودفلر است؛ نتینو خودش حساب را می‌سازد و آدرس‌هایی را که روی شبکهٔ شما کار می‌کنند پیدا می‌کند. WARP در WARP یک WARP دوم را داخل اولی اجرا می‌کند: از شبکه‌های سخت‌گیرتر رد می‌شود.",
        "WARP is Cloudflare's free VPN; Netino makes the account and finds addresses that work on your network. WARP in WARP runs a second WARP inside the first: it gets through stricter networks."),
    L.t("یک سایت باز نمی‌شود یا کپچا می‌دهد", "A site doesn't open or shows a captcha") to L.t(
        "• سایت‌های ایرانی (بانک، فروشگاه): تنظیمات ← مسیریابی و اشتراک‌گذاری ← سایت‌های ایرانی مستقیم.\n• کپچای گوگل، ChatGPT، Claude، Spotify، Netflix: تنظیمات ← مسیریابی و اشتراک‌گذاری ← خروج از راه WARP را روی «بعضی سایت‌ها» بگذارید (یک سرور WARP ذخیره‌شده لازم است).",
        "• Iranian sites (banks, shops): Settings → Routing and sharing → Iranian sites direct.\n• Google captchas, ChatGPT, Claude, Spotify, Netflix: Settings → Routing and sharing → set Exit through WARP to Some sites (needs one saved WARP server)."),
    L.t("فقط بعضی برنامه‌ها از VPN رد شوند", "Only some programs through the VPN") to L.t(
        "تنظیمات ← مسیریابی و اشتراک‌گذاری ← تونل جداگانه: «این‌ها مستقیم» برنامه‌های فهرست را از VPN بیرون می‌گذارد، و «فقط این‌ها با VPN» برعکس، فقط همان‌ها را از VPN رد می‌کند.",
        "Settings → Routing and sharing → Split tunneling: These direct keeps the listed programs out of the VPN; Only these via VPN does the opposite."),
    L.t("چطور VPN را روی گوشی یا تلویزیون استفاده کنم؟", "How do I use the VPN on my phone or TV?") to L.t(
        "تنظیمات ← مسیریابی و اشتراک‌گذاری ← اشتراک با دستگاه‌های دیگر را روشن کنید و وصل شوید. گوشی را به همان وای‌فای وصل کنید و QR را در نتینو اسکن کنید، یا آدرس و پورت نوشته‌شده را به‌عنوان پراکسی وارد کنید.",
        "Turn on Settings → Routing and sharing → Share with other devices and connect. Join the same Wi-Fi with the phone and scan the QR code in Netino, or enter the address and port shown there as the proxy."),
    L.t("کند است یا مدام قطع می‌شود", "It's slow or keeps dropping") to L.t(
        "«سریع‌ترین» را بزنید: حالت خودکار ترافیک را بین چند سرور برتر پخش می‌کند و خودش از سرور کند دور می‌شود. «سایت‌های ایرانی مستقیم» را روشن کنید. روی وایرگارد و WARP اگر صفحه‌ها نیمه باز می‌شوند، MTU را روی ۱۲۸۰ بگذارید (تنظیمات ← اتصال هوشمند).",
        "Press Fastest: auto mode spreads traffic over the best few servers and moves away from a slow one by itself. Turn on Iranian sites direct. On WireGuard / WARP, if pages load half-way, set the MTU to 1280 (Settings → Smart connection)."),
    L.t("چطور همیشه وصل بماند و چیزی بیرون نرود؟", "How do I keep it on, with nothing leaking?") to L.t(
        "تنظیمات ← اتصال هوشمند:\n• «همیشه وصل بماند» بعد از هر قطعی تا هر وقت لازم باشد دوباره تلاش می‌کند. «اجرا با روشن شدن سیستم» را هم روشن کنید.\n• «قطع امن» اگر اتصال قطع شود نمی‌گذارد چیزی بیرون از VPN برود. در تونل کامل همهٔ برنامه‌ها را می‌بندد؛ در پراکسی سیستم فقط برنامه‌هایی را که از پراکسی استفاده می‌کنند.\nبا زدن «قطع» اینترنت عادی برمی‌گردد.",
        "Settings → Smart connection:\n• Stay connected keeps trying after a drop for as long as it takes. Turn on Start with the system too.\n• The kill switch lets nothing out around the VPN if the connection drops. In the full tunnel it covers every program; with the system proxy only those that use the proxy.\nPressing Disconnect brings the normal internet back."),
    L.t("حریم خصوصی و پاک‌سازی فوری", "Privacy and the quick wipe") to L.t(
        "سرورها و تنظیمات شما فقط روی همین کامپیوتر و رمزنگاری‌شده ذخیره می‌شوند؛ نتینو حساب کاربری و سروری که ترافیکتان را ببیند ندارد. در تنظیمات ← حریم خصوصی می‌توانید برای برنامه رمز بگذارید، پنجره را از اسکرین‌شات پنهان کنید ؛ «پاک کردن همه اطلاعات» در پایین صفحهٔ تنظیمات همه‌چیز را یک‌جا پاک می‌کند.",
        "Your servers and settings are stored encrypted on this computer only; Netino has no account and no servers that see your traffic. In Settings → Privacy you can set a password, and hide the window from screenshots; Erase all data at the bottom of Settings clears everything at once."),
    L.t("چطور برای کمک گزارش بفرستم؟", "How do I send a report for help?") to L.t(
        "تنظیمات ← گزارش شبکه (یا صفحهٔ مصرف): گزارش را کپی کنید یا بفرستید. کانفیگ و کلید شما در آن نیست.",
        "Settings → Network report (or the Usage page): copy or send the report. It doesn't contain your configs or keys."),
)

@Composable
fun GuideScreen(onBack: () -> Unit) {
    val topic by Ui.guideTopic.collectAsState()
    val topics = guide()
    var open by remember(topic) { mutableIntStateOf(topic) }
    val list = rememberLazyListState()
    LaunchedEffect(topic) { list.scrollToItem(topic) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(8.dp)) {
                IconButton(onClick = onBack) { Icon(NIcons.ArrowBack, L.t("بازگشت", "Back")) }
                Text(L.t("راهنما", "Guide"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Box(Modifier.weight(1f)) {
                LazyColumn(
                    Modifier.fillMaxSize(), state = list,
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(topics) { i, (q, a) ->
                        Surface(
                            onClick = { open = if (open == i) -1 else i },
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(q, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                    Icon(if (open == i) NIcons.ExpandLess else NIcons.ExpandMore, null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                AnimatedVisibility(open == i) {
                                    Text(a, style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
                                }
                            }
                        }
                    }
                    item {
                        OutlinedButton(onClick = { Repository.updateSettings { it.copy(introDone = false) } }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 52.dp)) {
                            Text(L.t("نمایش دوبارهٔ معرفی", "Show the introduction again"))
                        }
                    }
                }
                PageBar(rememberScrollbarAdapter(list))
            }
        }
    }
}
