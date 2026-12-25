package com.netino.desktop.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.desktop.Platform
import com.netino.desktop.Prefs
import com.netino.vpn.data.Repository
import kotlinx.coroutines.launch

private const val PAGE_COUNT = 4

/** First-run introduction: welcome + language, how it helps, where Netino stays while it works, and "ready". */
@Composable
fun IntroScreen(onMessage: (String) -> Unit) {
    fun onDone(connect: Boolean = false) {
        Repository.updateSettings { it.copy(introDone = true) }
        Ui.guideOpen.value = false
        if (connect) Controller.connectFastest { onMessage(L.t("هیچ سروری جواب نداد", "No server answered")) }
    }
    val pager = rememberPagerState { PAGE_COUNT }
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val last = pager.currentPage == PAGE_COUNT - 1
    fun go(page: Int) { scope.launch { pager.animateScrollToPage(page) } }
    Surface(Modifier.fillMaxSize(), color = cs.background) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 32.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { onDone() }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(L.t("رد شدن", "Skip"), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp), fontWeight = FontWeight.Medium)
                }
            }
            HorizontalPager(pager, Modifier.weight(1f)) { page ->
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
                ) {
                    when (page) {
                        0 -> WelcomePage()
                        1 -> HelpPage()
                        2 -> Centered(
                            icon = { IconTile(NIcons.Notifications, cs.primaryContainer, cs.onPrimaryContainer, RoundedCornerShape(40.dp)) },
                            title = L.t("کنار ساعت می‌ماند", "Stays by the clock"),
                            body = if (Platform.hasTray) L.t("با بستن پنجره، نتینو در سینی سیستم باز می‌ماند و اگر اتصال قطع شود یا سرور عوض شود خبر می‌دهد.", "Close the window and Netino stays in the tray, and tells you if the connection drops or the server changes.")
                                else L.t("وقتی اتصال قطع شود یا سرور عوض شود، یک اعلان کوتاه می‌فرستیم.", "When the connection drops or the server changes, we send a short notification."),
                        ) {}
                        else -> Centered(
                            icon = {
                                Box(Modifier.size(120.dp).clip(CircleShape).background(BrandGradient), contentAlignment = Alignment.Center) {
                                    Icon(NIcons.PowerSettingsNewFilled, null, Modifier.size(60.dp), tint = Color.White)
                                }
                            },
                            title = L.t("همه‌چیز آماده است", "Everything’s ready"), body = L.t("لیست رایگان نتینو از قبل آماده است. «شروع» را بزنید؛ بهترین سرور را خودمان پیدا می‌کنیم.", "Netino’s free list is already here. Press Start; we’ll find the best server for you."),
                        ) {
                            Text(L.t("برای وصل شدن همهٔ برنامه‌ها، حتی بازی‌ها، «تونل کامل» را در تنظیمات ← اتصال هوشمند انتخاب کنید.", "To take every program through the VPN, games too, choose the full tunnel in Settings → Smart connection."),
                                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
            // Page dots, then the main button
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(PAGE_COUNT) { i ->
                        val on = i == pager.currentPage
                        val label = L.t("صفحهٔ %1\$s", "Page %1\$s").format(localDigits("${i + 1}"))
                        Box(Modifier.animateContentSize(LocalMotion.current.spec(Motion.Medium)).width(if (on) 28.dp else 10.dp).height(10.dp)
                            .clip(CircleShape).background(if (on) cs.primary else cs.outlineVariant)
                            .semantics { role = Role.Tab; selected = on; contentDescription = label })
                    }
                }
                Button(onClick = { if (last) onDone(connect = true) else go(pager.currentPage + 1) }, shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.heightIn(min = ActionHeight)) {
                    Text((if (last) L.t("شروع", "Start") else L.t("بعدی", "Next")),
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp), fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 12.dp))
                    Spacer(Modifier.width(6.dp))
                    Icon(NIcons.ArrowForward, null, Modifier.padding(end = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun IconTile(icon: ImageVector, bg: Color, fg: Color, shape: androidx.compose.ui.graphics.Shape) {
    Box(Modifier.size(120.dp).clip(shape).background(bg), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(60.dp), tint = fg)
    }
}

@Composable
private fun Centered(icon: @Composable () -> Unit, title: String, body: String, extra: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        icon()
        Text(title, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 26.sp), fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp), textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        extra()
    }
}

@Composable
private fun WelcomePage() {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Image(painterResource("netino.png"), L.t("لوگوی نتینو", "Netino logo"), Modifier.size(140.dp))
        Text(L.t("به نتینو خوش آمدید", "Welcome to Netino"), style = MaterialTheme.typography.headlineMedium.copy(fontSize = 30.sp), fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center)
        Text(L.t("اینترنت آزاد، رایگان و آرام؛\nفقط با یک کلیک.", "Free, open, calm internet —\njust one click away."), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp), textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        // The first thing to get right: the rest of the introduction is then read in that language
        val options = listOf("fa" to "فارسی", "en" to "English")
        Segmented(listOf(true to "فارسی", false to "English"), Prefs.fa, Modifier.padding(top = 8.dp)) { Prefs.setLanguage(it) }
    }
}

private class Tip(val icon: ImageVector, val title: String, val body: String, val light: Pair<Long, Long>, val dark: Pair<Long, Long>)

private fun tips() = listOf(
    Tip(NIcons.TouchApp, L.t("یک دکمه برای اتصال", "One button to connect"), L.t("لازم نیست چیزی بدانید؛ فقط کلیک کنید.", "Nothing to learn, just click."), 0xFFD6E7FF to 0xFF0A3A73, 0xFF0D3F78 to 0xFFD6E7FF),
    Tip(NIcons.ListAlt, L.t("لیست رایگان داخلی", "Built-in free list"), L.t("کانفیگ‌های رایگان نتینو همیشه به‌روزند.", "Netino’s free configs are always up to date."), 0xFFDDF3C8 to 0xFF2C5A08, 0xFF22420A to 0xFFC8F09E),
    Tip(NIcons.Shield, L.t("کار در شرایط فیلترینگ", "Works under filtering"), L.t("فرگمنت، آی‌پی تمیز و WARP؛ خودکار.", "Fragment, clean IP and WARP — automatically."), 0xFFFEF3DC to 0xFF5C3700, 0xFF3A2A06 to 0xFFFBBF24),
)

@Composable
private fun HelpPage() {
    val dark = isDarkSurface()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(L.t("نتینو چطور کمک می‌کند؟", "How does Netino help?"), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 26.sp), fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp))
        tips().forEach { t ->
            val (bg, fg) = (if (dark) t.dark else t.light)
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(Color(bg)), contentAlignment = Alignment.Center) {
                        Icon(t.icon, null, Modifier.size(30.dp), tint = Color(fg))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(t.title, style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp), fontWeight = FontWeight.SemiBold)
                        Text(t.body, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
