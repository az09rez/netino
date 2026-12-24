package com.netino.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netino.desktop.ConfigFiles
import com.netino.desktop.L
import com.netino.vpn.core.LocalRoutes
import com.netino.vpn.data.LinkParser
import com.netino.vpn.data.Repository
import com.netino.vpn.data.SubscriptionError
import java.awt.FileDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Imports links / JSON / WireGuard text and tells the user how many servers were added. */
private fun importConfigText(text: String, onMessage: (String) -> Unit): Int {
    val n = Repository.addServers(LinkParser.parseMany(text))
    // Shown at once, also when "My servers" was closed
    if (n > 0 && "manual" in Repository.settings.value.collapsed) Repository.toggleCollapsed("manual")
    onMessage(if (n > 0) L.t("%1\$s سرور اضافه شد", "%1\$s servers added").format(localDigits("$n")) else L.t("کانفیگ معتبری پیدا نشد", "No valid config found"))
    return n
}

/**
 * One entry point for anything pasted, typed, scanned or dropped: subscription URL(s), share links,
 * base64 lists, Xray / sing-box JSON and WireGuard configs are told apart automatically.
 * Returns false only when nothing usable was found (subscriptions are fetched asynchronously).
 */
fun smartImport(text: String, onMessage: (String) -> Unit): Boolean {
    val lines = text.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }
    if (clipKind(text)?.first != ClipKind.SUBSCRIPTION) return importConfigText(text, onMessage) > 0
    onMessage(L.t("در حال دریافت اشتراک…", "Getting the subscription…"))
    importScope.launch {
        var servers = 0
        var ok = 0
        var failure: Throwable? = null
        for (url in lines) Repository.addSubscription("", url).onSuccess { servers += it; ok++ }.onFailure { failure = failure ?: it }
        onMessage(if (ok > 0) L.t("%1\$s سرور دریافت شد", "%1\$s servers received").format(localDigits("$servers")) else subscriptionMessage(failure))
    }
    return true
}

/** Outlives the add sheet, so a subscription keeps loading after it closes. */
private val importScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

private class AddAction(val icon: ImageVector, val label: String, val onClick: () -> Unit)

/** The clipboard's text, or what a copied picture of a QR code says. */
private fun clipboardText(): String = runCatching {
    java.awt.Toolkit.getDefaultToolkit().systemClipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor) as String
}.getOrDefault("").ifBlank { Qr.fromClipboard().joinToString("\n") }

private fun openFiles(title: String, several: Boolean, accept: ((String) -> Boolean)? = null): List<java.io.File> =
    java.awt.FileDialog(null as java.awt.Frame?, title, java.awt.FileDialog.LOAD).run {
        isMultipleMode = several
        accept?.let { ok -> setFilenameFilter { _, n -> ok(n.lowercase()) } }
        isVisible = true
        files.toList()
    }

private val CONFIG_SCHEMES = listOf("vless://", "vmess://", "trojan://", "ss://", "ssr://", "hy2://", "hysteria2://", "hysteria://", "tuic://", "wireguard://", "wg://")

/** What's on the clipboard, judged by its look only (cheap enough to run when the sheet opens). */
private enum class ClipKind { SUBSCRIPTION, CONFIG }

private fun clipKind(text: String): Pair<ClipKind, Int>? {
    val lines = text.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty() || lines.size > 2000) return null
    if (lines.all { (it.startsWith("https://", true) || it.startsWith("http://", true)) && ' ' !in it }) return ClipKind.SUBSCRIPTION to lines.size
    val links = lines.count { l -> CONFIG_SCHEMES.any { l.startsWith(it, true) } }
    if (links > 0) return ClipKind.CONFIG to links
    if (text.contains("[Interface]") && text.contains("PrivateKey")) return ClipKind.CONFIG to 1
    return null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddServerSheet(onDismiss: () -> Unit, onMessage: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    fun add(text: String) { if (smartImport(text, onMessage)) onDismiss() }
    val cs = MaterialTheme.colorScheme
    var dialog by remember { mutableStateOf(0) }   // 0 none, 1 manual, 2 subscription
    val clip = remember { clipboardText() }
    val found = remember(clip) { clipKind(clip) }
    var ignored by remember { mutableStateOf(false) }

    NetinoSheet(onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(L.t("افزودن سرور", "Add server"), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp),
                fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp))
            AnimatedVisibility(found != null && !ignored) {
                val (kind, n) = found ?: return@AnimatedVisibility
                Surface(shape = RoundedCornerShape(24.dp), color = cs.primaryContainer, contentColor = cs.onPrimaryContainer) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(NIcons.AutoAwesome, null)
                            Text(
                                if (kind == ClipKind.SUBSCRIPTION) L.t("در کلیپ‌بورد پیدا شد: لینک اشتراک", "Found on the clipboard: subscription link")
                                else L.t("در کلیپ‌بورد پیدا شد: %1\$s کانفیگ", "Found on the clipboard: %1\$s configs").format(localDigits("$n")),
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp), fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                        // Links read left to right in both languages
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(clip.trim().lineSequence().first().take(200), fontFamily = FontFamily.Monospace, fontSize = 13.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(if (isDarkSurface()) Color.Black.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.6f))
                                    .padding(horizontal = 10.dp, vertical = 8.dp))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                            TextButton(onClick = { ignored = true }, colors = ButtonDefaults.textButtonColors(contentColor = cs.onPrimaryContainer),
                                modifier = Modifier.heightIn(min = 48.dp)) { Text(L.t("نادیده گرفتن", "Ignore")) }
                            Button(onClick = { add(clip) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Icon(NIcons.Add, null, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
                                Text((if (kind == ClipKind.SUBSCRIPTION) L.t("افزودن اشتراک", "Add subscription") else L.t("افزودن", "Add")), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            val tiles = listOf(
                AddAction(NIcons.ContentPaste, L.t("چسباندن از کلیپ‌بورد", "Paste from clipboard")) { add(clipboardText()) },
                AddAction(NIcons.QrCodeScanner, L.t("اسکن QR از صفحهٔ نمایش", "Scan a QR code on the screen")) {
                    val found = Qr.scanScreen()
                    if (found.isEmpty()) onMessage(L.t("QR روی صفحه پیدا نشد", "No QR code on the screen")) else add(found.joinToString("\n"))
                },
                AddAction(NIcons.Image, L.t("کد QR از تصویر", "QR code from an image")) {
                    openFiles(L.t("تصویر QR", "QR image"), several = false) { n -> listOf(".png", ".jpg", ".jpeg", ".bmp", ".gif").any(n::endsWith) }.firstOrNull()?.let { f ->
                        val found = Qr.fromFile(f)
                        if (found.isEmpty()) onMessage(L.t("QR در تصویر پیدا نشد", "No QR code in the image")) else add(found.joinToString("\n"))
                    }
                },
                AddAction(NIcons.Description, L.t("فایل وایرگارد / کانفیگ", "WireGuard / config files")) {
                    val files = openFiles(L.t("فایل کانفیگ (.conf، .zip، .txt، .json)", "Config files (.conf, .zip, .txt, .json)"), several = true)
                    if (files.isNotEmpty()) scope.launch {
                        val (n, message) = withContext(Dispatchers.IO) { ConfigFiles.import(files) }
                        onMessage(message)
                        if (n > 0) onDismiss()
                    }
                },
                AddAction(NIcons.EditNote, L.t("وارد کردن دستی کانفیگ", "Enter config manually")) { dialog = 1 },
                AddAction(NIcons.Link, L.t("افزودن لینک اشتراک", "Add subscription link")) { dialog = 2 },
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Large text in a narrow window: two in a row, so that no label is cut
                val narrow = LocalWindowInfo.current.containerSize.width / (LocalDensity.current.density * LocalDensity.current.fontScale) < 380
                tiles.chunked(if (narrow) 2 else 3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { a -> Tile(a.icon, a.label, Modifier.weight(1f), a.onClick) }
                    }
                }
            }
            Text(L.t("پشتیبانی: vless، vmess، trojan، shadowsocks، hysteria2، WireGuard و لینک اشتراک. نوع متن چسبانده‌شده خودکار تشخیص داده می‌شود.", "Supported: vless, vmess, trojan, shadowsocks, hysteria2, WireGuard and subscription links. Pasted text is recognised automatically."), style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
        }
    }
    when (dialog) {
        1 -> ManualDialog(onMessage, onDismiss = { dialog = 0 }, onDone = onDismiss)
        2 -> SubscriptionDialog(initialUrl = clipboardText().trim().takeIf { it.startsWith("https://") }.orEmpty(),
            onMessage, onDismiss = { dialog = 0 }, onDone = onDismiss)
    }
}

@Composable
private fun Tile(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(18.dp), color = cs.surfaceContainer, modifier = modifier.heightIn(min = 104.dp)) {
        Column(Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerLowest), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = cs.primary)
            }
            Text(label, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center, maxLines = 2)
        }
    }
}

@Composable
private fun ManualDialog(onMessage: (String) -> Unit, onDismiss: () -> Unit, onDone: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(L.t("وارد کردن دستی کانفیگ", "Enter config manually")) },
        text = {
            Column {
                Text(L.t("هر چیزی را بچسبانید: لینک کانفیگ (vless، vmess، trojan، ss، hy2، wireguard)، کانفیگ JSON، متن وایرگارد یا لینک اشتراک. چند خط هم مجاز است.", "Paste anything: share links (vless, vmess, trojan, ss, hy2, wireguard), JSON configs, WireGuard text or subscription URLs. Multiple lines allowed."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(text, { text = it }, label = { Text(L.t("کانفیگ", "Config")) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = { if (smartImport(text, onMessage)) { onDismiss(); onDone() } }) {
                Text(L.t("افزودن", "Add"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(L.t("انصراف", "Cancel")) } },
    )
}

@Composable
private fun SubscriptionDialog(initialUrl: String, onMessage: (String) -> Unit, onDismiss: () -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(initialUrl) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AppDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(L.t("افزودن لینک اشتراک", "Add subscription link")) },
        text = {
            Column {
                OutlinedTextField(url, { url = it }, label = { Text(L.t("آدرس اشتراک (\u2066https://…\u2069)", "Subscription URL (https://…)")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(name, { name = it }, label = { Text(L.t("نام (اختیاری)", "Name (optional)")) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                // Why it failed stays in the dialog (a toast is gone before it can be read), with the link still there to fix
                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = url.isNotBlank() && !busy, onClick = {
                busy = true
                error = null
                scope.launch {
                    Repository.addSubscription(name, url.trim())
                        .onSuccess { onMessage(L.t("%1\$s سرور دریافت شد", "%1\$s servers received").format(localDigits("${it}"))); onDismiss(); onDone() }
                        .onFailure { error = subscriptionMessage(it) }
                    busy = false
                }
            }) { Text((if (busy) L.t("در حال دریافت…", "Fetching…") else L.t("افزودن", "Add"))) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text(L.t("انصراف", "Cancel")) } },
    )
}

/** What went wrong with a subscription, in words that say what to do about it. */
fun subscriptionMessage(e: Throwable?): String {
    val se = SubscriptionError.from(e)
    val main = when (se.reason) {
        SubscriptionError.Reason.BAD_URL -> L.t("این لینک اشتراک نیست: باید با https:// یا http:// شروع شود.", "That isn't a subscription link: it should start with https:// or http://")
        SubscriptionError.Reason.DNS -> L.t("دامنهٔ لینک پیدا نشد: لینک را از نظر غلط تایپی بررسی کنید، یا روی این شبکه فیلتر است.", "The link's domain wasn't found: check it for typos, or it is filtered on this network.")
        SubscriptionError.Reason.BLOCKED -> L.t("سرور اشتراک جواب نداد: یا خاموش است یا روی این شبکه فیلتر است.", "The subscription server didn't answer: it is down, or filtered on this network.")
        SubscriptionError.Reason.TLS -> L.t("گواهی سرور اشتراک معتبر نیست (خودامضا، منقضی یا ناقص). از فروشنده لینکی با گواهی معتبر بخواهید.", "The subscription server's certificate isn't valid (self-signed, expired or incomplete). Ask the provider for a link with a valid certificate.")
        SubscriptionError.Reason.HTTP -> L.t("سرور اشتراک خطای %1\$s برگرداند: لینک اشتباه است یا منقضی شده.", "The subscription server answered with error %1\$s: the link is wrong or has expired.").format(localDigits("${se.code}"))
        SubscriptionError.Reason.EMPTY -> L.t("لینک کار می‌کند ولی کانفیگی در آن نیست: اشتراک تمام یا منقضی شده، یا این لینک اشتراک نیست.", "The link works but holds no configs: the subscription has expired or run out, or it isn't a subscription link.")
        SubscriptionError.Reason.OTHER -> L.t("دریافت اشتراک ناموفق بود: %1\$s", "Could not fetch the subscription: %1\$s").format(se.message.orEmpty())
    }
    // Filtered: say whether the VPN route was tried too, or that connecting first lets it be
    val hint = when (se.reason) {
        SubscriptionError.Reason.DNS, SubscriptionError.Reason.BLOCKED ->
            " " + (if (LocalRoutes.tunnel() != null) L.t("از راه VPN هم امتحان شد.", "Also tried through the VPN.") else L.t("مستقیم و با تکه‌تکه کردن TLS امتحان شد. اول به یک سرور وصل شوید و دوباره اضافه کنید تا از راه VPN دریافت شود.", "Tried directly and with TLS fragmentation. Connect to any server first and add it again: it is then fetched through the VPN."))
        else -> ""
    }
    return main + hint
}
