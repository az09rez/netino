package com.netino.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.desktop.Lan
import com.netino.desktop.OfflineShare
import com.netino.desktop.Platform
import com.netino.desktop.Problems
import com.netino.desktop.ui.NIcons
import com.netino.vpn.core.GeoFiles
import com.netino.vpn.core.NationalNet
import com.netino.vpn.core.Warp
import com.netino.vpn.data.Repository
import com.netino.vpn.data.Server
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The national-internet page, as on the phone: what the network is like now, one button that tries everything (servers
 * inside Iran first), and what to get ready while the international internet still works.
 */
@Composable
internal fun NationalNow(onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val st = MaterialTheme.status
    var state by remember { mutableStateOf<NationalNet.State?>(null) }
    var checking by remember { mutableStateOf(false) }
    val search by Controller.search.collectAsState()
    fun check() = scope.launch { checking = true; state = NationalNet.check(); checking = false }
    LaunchedEffect(Unit) { check() }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(when {
            checking || state == null -> L.t("در حال بررسی شبکه…", "Checking the network…")
            state == NationalNet.State.NATIONAL -> L.t("اینترنت ملی تشخیص داده شد", "National internet detected")
            state == NationalNet.State.OFFLINE -> L.t("شبکهٔ فعلی: اینترنت وصل نیست", "Network now: no internet")
            else -> L.t("شبکهٔ فعلی: اینترنت بین‌الملل وصل است", "Network now: international internet works")
        }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            color = if (state == NationalNet.State.NATIONAL && !checking) st.warnText else MaterialTheme.colorScheme.onSurface)
        if (checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else IconButton(onClick = { check() }) { Icon(NIcons.Refresh, L.t("بررسی", "Check")) }
    }
    if (state != null && !checking) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Reach(state != NationalNet.State.OFFLINE, L.t("سایت‌های ایرانی", "Iranian sites"), Modifier.weight(1f))
        Reach(state == NationalNet.State.NORMAL, L.t("سایت‌های خارجی", "Foreign sites"), Modifier.weight(1f))
    }
    Button(enabled = search == null, onClick = {
        Controller.connectNational { if (!it) onMessage(L.t("هیچ راهی جواب نداد. هنگام قطعی معمولاً فقط سرورهای داخل ایران کار می‌کنند.", "Nothing got through. During a shutdown usually only servers inside Iran work.")) }
        Ui.open(0)
    }, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Icon(NIcons.PowerSettingsNew, null); Spacer(Modifier.width(8.dp)); Text(L.t("اتصال در حالت اینترنت ملی", "Connect in national internet mode"), fontWeight = FontWeight.SemiBold)
    }
    Note(L.t("وقتی اینترنت بین‌الملل قطع می‌شود و فقط سایت‌های ایرانی باز می‌شوند، بیشتر کانفیگ‌ها از کار می‌افتند. این حالت همهٔ راه‌ها را امتحان می‌کند: اول سرورهای داخل ایران (پل‌هایی که ارتباط خودشان را با خارج دارند)، بعد همهٔ سرورها با هر روش ضدفیلتر، و بعد WARP.",
        "When the international internet is cut and only Iranian sites open, most configs stop. This mode tries every way: servers inside Iran first (bridges that keep their own link abroad), then every server with each anti-filtering method, then WARP."))
}

@Composable
private fun Reach(ok: Boolean, label: String, modifier: Modifier) {
    val st = MaterialTheme.status
    Row(modifier.clip(RoundedCornerShape(14.dp)).background(if (ok) st.goodContainer else st.badContainer).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(if (ok) NIcons.CheckCircle else NIcons.ErrorOutline, if (ok) L.t("باز است", "works") else L.t("بسته است", "blocked"), Modifier.size(20.dp), tint = if (ok) st.goodText else st.badText)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = if (ok) st.goodText else st.badText)
    }
}

/** Four things to do before a shutdown, each with the button that does it. */
@Composable
internal fun NationalReady(onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val s by Repository.settings.collectAsState()
    val servers by Repository.servers.collectAsState()
    val subs by Repository.subscriptions.collectAsState()
    val search by Controller.search.collectAsState()
    var bridges by remember { mutableStateOf<Int?>(null) }
    var geoProgress by remember { mutableStateOf<Float?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    // How many saved servers sit inside Iran (resolved once; again when the lists or servers change)
    LaunchedEffect(servers.size, s.geoUpdatedAt) { bridges = if (NationalNet.canClassify()) NationalNet.bridges().size else null }
    val geo = NationalNet.canClassify()
    val b = bridges
    val fresh = System.currentTimeMillis() - (subs.maxOfOrNull { it.lastUpdated } ?: 0L) < 2 * 86_400_000L
    val warp = servers.count { it.subscriptionId == Warp.SUB }
    val done = listOf(geo, (b ?: 0) > 0, fresh, warp > 0).count { it }
    Note(L.t("هنگام قطعی، چیزی از خارج دانلود نمی‌شود. این‌ها را از الان آماده کنید (${localDigits("$done")} از ${localDigits("4")}):",
        "During a shutdown nothing can be downloaded from abroad. Do these now ($done of 4):"))
    Ready(geo, L.t("فهرست ایران", "Iran lists"), if (geo) L.t("دانلود شده: سرورهای داخل ایران شناخته می‌شوند", "Downloaded: servers inside Iran are recognised")
        else L.t("برای شناختن سرورهای داخل ایران لازم است", "Needed to recognise servers inside Iran")) {
        val p = geoProgress
        if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.width(72.dp))
        else if (!geo) FilledTonalButton(onClick = {
            geoProgress = 0f
            scope.launch {
                GeoFiles.update { f -> geoProgress = f }
                    .onSuccess { Repository.updateSettings { it.copy(geoUpdatedAt = System.currentTimeMillis()) } }
                    .onFailure { onMessage(L.t("دانلود نشد: ${Problems.text(it)}", "Download failed: ${Problems.text(it)}")) }
                geoProgress = null
            }
        }) { Text(L.t("دانلود", "Download")) }
    }
    Ready((b ?: 0) > 0, L.t("سرورهای داخل ایران", "Servers inside Iran"), when {
        b == null -> L.t("برای شمردنشان فهرست ایران را دانلود کنید", "Download the Iran lists to count them")
        b == 0 -> L.t("سروری ذخیره نشده. از فروشنده کانفیگی روی سرور ایرانی (پل / تانل) بخواهید؛ این‌ها معمولاً کار می‌کنند.",
            "None saved. Ask your provider for a config on an Iranian server (bridge / tunnel); those usually keep working.")
        else -> L.t("${localDigits("$b")} سرور ذخیره شده: هنگام قطعی اول امتحان می‌شوند", "$b saved: tried first during a shutdown")
    }) {}
    val count = servers.count { it.subscriptionId != Warp.SUB }
    Ready(fresh, L.t("${localDigits("$count")} سرور ذخیره شده", "$count servers saved"),
        if (fresh) L.t("لیست‌ها در دو روز اخیر به‌روز شده‌اند", "Lists updated in the last two days") else L.t("لیست‌ها اخیراً به‌روز نشده‌اند: الان به‌روزشان کنید", "Lists not updated recently: refresh them now")) {
        if (!fresh) FilledTonalButton(enabled = !refreshing, onClick = { refreshing = true; scope.launch { Repository.refreshAllSubscriptions(); refreshing = false } }) { Text(L.t("به‌روزرسانی", "Refresh")) }
    }
    Ready(warp > 0, L.t("سرورهای WARP", "WARP servers"),
        if (warp > 0) L.t("از قبل ساخته شده‌اند (ساختن سرور جدید به کلودفلر نیاز دارد که هنگام قطعی بسته است)", "Made in advance (making new ones needs Cloudflare, which a shutdown blocks)")
        else L.t("هنوز ندارید: الان بسازید", "None yet: make some now")) {
        if (warp == 0) FilledTonalButton(enabled = search == null, onClick = { Ui.openSettings("anti") }) { Text(L.t("ساختن", "Make")) }
    }
}

@Composable
private fun Ready(ok: Boolean, title: String, detail: String, action: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(if (ok) NIcons.CheckCircle else NIcons.ErrorOutline, if (ok) L.t("انجام شده", "Done") else L.t("انجام نشده", "Not done"), Modifier.size(24.dp),
            tint = if (ok) MaterialTheme.status.goodText else MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Note(detail)
        }
        action()
    }
}

/** Every saved config as one file or QR, for people whose subscriptions can't be reached. */
@Composable
internal fun ServerPack(onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var qr by remember { mutableStateOf<String?>(null) }
    val empty = L.t("هنوز کانفیگی برای اشتراک نیست", "No configs to share yet")
    Note(L.t("همهٔ کانفیگ‌های ذخیره‌شده در یک فایل. وقتی اشتراک‌ها در دسترس نیستند، با بله، ایتا یا فلش برای دوستانتان بفرستید؛ در نتینو، v2rayNG و بیشتر برنامه‌ها باز می‌شود. هر کسی این فایل را داشته باشد می‌تواند از این کانفیگ‌ها استفاده کند.",
        "All your saved configs as one file. Send it to friends by Bale, Eitaa or a USB stick when subscriptions can't be reached; it opens in Netino, v2rayNG and most clients. Anyone with the file can use these configs."))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilledTonalButton(onClick = {
            val pack = NationalNet.pack()
            if (pack.isBlank()) { onMessage(empty); return@FilledTonalButton }
            val d = FileDialog(null as Frame?, L.t("ذخیرهٔ بستهٔ سرور", "Save the server pack"), FileDialog.SAVE)
            d.file = "netino-servers.txt"
            d.isVisible = true
            val f = d.files.firstOrNull() ?: return@FilledTonalButton
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { f.writeText(pack + "\n") } }
                if (r.isSuccess) { onMessage(L.t("بستهٔ سرور ذخیره شد", "Server pack saved")); Platform.reveal(f) } else onMessage(L.t("ذخیره نشد: ${r.exceptionOrNull()?.message}", "Couldn't save: ${r.exceptionOrNull()?.message}"))
            }
        }) { Icon(NIcons.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(L.t("ذخیرهٔ بسته", "Save the pack")) }
        OutlinedButton(onClick = {
            val best = Repository.servers.value.sortedBy { it.score ?: Long.MAX_VALUE }
            qr = packForQr(NationalNet.pack(best).lines().filter { it.isNotBlank() }).ifBlank { onMessage(empty); null }
        }) { Icon(NIcons.QrCode2, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("QR") }
    }
    qr?.let { QrDialog(L.t("بهترین سرورها", "The best servers"), it, L.t("با Netino یا v2rayNG روی گوشی اسکن کنید.", "Scan it with Netino or v2rayNG on the phone.")) { qr = null } }
}

/** As many links as a QR code that phones still read easily can hold. */
internal fun packForQr(links: List<String>, limit: Int = 1200): String {
    val out = StringBuilder()
    for (l in links) if (out.length + l.length + 1 <= limit) { if (out.isNotEmpty()) out.append('\n'); out.append(l) }
    return out.toString()
}

/** Netino itself for others, without internet: the Android app fetched ahead of time, and the page they download from. */
@Composable
internal fun OfflineShareCard(onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var apk by remember { mutableStateOf<File?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var page by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { apk = withContext(Dispatchers.IO) { OfflineShare.apkFile() } }
    Note(L.t("خود برنامه و سرورهایتان را به کامپیوتر یا گوشی دوستتان بدهید: یک صفحهٔ دانلود روی همین شبکه باز می‌شود. هیچ‌کدام به اینترنت نیاز ندارد.",
        "Give the app itself and your servers to a friend's computer or phone: a download page opens on this network. Neither side needs the internet."))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(apk?.let { L.t("نسخهٔ اندروید آماده است: ", "Android version ready: ") + it.name } ?: L.t("نسخهٔ اندروید را تا اینترنت هست بگیرید تا به گوشی‌ها هم بدهید", "Fetch the Android version while the internet works, to give it to phones too"),
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        val p = progress
        if (p != null) CircularProgressIndicator(progress = { p }, modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
        else OutlinedButton(onClick = {
            progress = 0f
            scope.launch {
                OfflineShare.fetchApk { progress = it }.onSuccess { apk = it }.onFailure { onMessage(L.t("دانلود نشد: ${Problems.text(it)}", "Download failed: ${Problems.text(it)}")) }
                progress = null
            }
        }) { Text(if (apk == null) L.t("دانلود", "Download") else L.t("به‌روزرسانی", "Update")) }
    }
    FilledTonalButton(onClick = { page = true }) { Icon(NIcons.Lan, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(L.t("باز کردن صفحهٔ دانلود", "Open the download page")) }
    if (page) LocalPageDialog { page = false }
}

/** The page runs while this dialog is open. */
@Composable
private fun LocalPageDialog(onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val serving by OfflineShare.serving.collectAsState()
    val addresses = remember { Lan.addresses() }
    var address by remember { mutableStateOf(addresses.firstOrNull()) }
    var withServers by remember { mutableStateOf(true) }
    var starting by remember { mutableStateOf(true) }
    LaunchedEffect(address, withServers) {
        starting = true
        address?.let { a -> withContext(Dispatchers.IO) { OfflineShare.start(a, withServers) } }
        starting = false
    }
    DisposableEffect(Unit) { onDispose { OfflineShare.stop() } }
    val url = serving?.url
    val image = remember(url) { url?.let { Qr.encode(it) } }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(L.t("صفحهٔ دانلود", "Download page")) },
        text = {
            Column(Modifier.widthIn(max = 440.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    starting -> { CircularProgressIndicator(Modifier.padding(24.dp)); Note(L.t("در حال آماده کردن فایل‌ها…", "Getting the files ready…")) }
                    url == null -> Text(L.t("این کامپیوتر به شبکهٔ محلی وصل نیست. به یک وای‌فای وصل شوید یا هات‌اسپات را روشن کنید و دوباره باز کنید.",
                        "This computer isn't on a local network. Join a Wi-Fi or turn a hotspot on, and open this again."), color = cs.error)
                    else -> {
                        Text(L.t("۱. دستگاه دیگر به همین شبکه (یا هات‌اسپات این کامپیوتر) وصل شود.\n۲. این QR را با دوربین بخواند، یا آدرس را در مرورگر بنویسد.\n۳. برنامه و فهرست سرورها را از صفحه دانلود کند.\nاگر ویندوز برای نتینو اجازهٔ شبکه خواست، «Allow» را بزنید.",
                            "1. The other device joins this same network (or this computer's hotspot).\n2. It scans this QR code, or types the address in its browser.\n3. It downloads the app and the server list from the page.\nIf Windows asks whether Netino may use the network, press \"Allow\"."),
                            style = MaterialTheme.typography.bodyMedium)
                        if (image != null) Image(image, url, Modifier.widthIn(max = 240.dp).fillMaxWidth().aspectRatio(1f).background(Color.White).padding(4.dp), filterQuality = FilterQuality.None)
                        SelectionContainer { Text(url, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold) }
                        Note(L.t("فایل‌های دانلودشده: ${localDigits("${serving?.downloads ?: 0}")}", "Files downloaded: ${serving?.downloads ?: 0}"))
                    }
                }
                if (addresses.size > 1) Choice(L.t("شبکه", "Network"), addresses.take(3).map { it to it }, address.orEmpty()) { address = it }
                Toggle(L.t("سرورهای من هم باشد", "Include my servers"), null, withServers) { withServers = it }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(L.t("توقف اشتراک", "Stop sharing")) } },
    )
}
