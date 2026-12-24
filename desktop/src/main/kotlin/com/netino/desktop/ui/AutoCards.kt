package com.netino.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import com.netino.desktop.AppRules
import com.netino.desktop.L
import com.netino.desktop.Platform
import com.netino.desktop.Prefs
import com.netino.vpn.data.NetKey
import com.netino.vpn.data.Repository
import kotlinx.coroutines.delay

/** Turning on and off by itself (see Automation): by program, by network, by the clock. */

/** A list of programs: remove with a click, add by name or from the running ones. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProgramList(apps: List<String>, onChange: (List<String>) -> Unit) {
    if (apps.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        apps.forEach { a ->
            InputChip(selected = false, onClick = { onChange(apps - a) }, label = { Text(a) },
                trailingIcon = { Icon(NIcons.Close, L.t("حذف $a", "Remove $a"), Modifier.size(16.dp)) })
        }
    }
    // The name box and "add" share a line; "from running programs" wraps below when the column is narrow
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var typed by remember { mutableStateOf("") }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(typed, { typed = it }, singleLine = true, placeholder = { Text(if (Platform.isWindows) "game.exe" else "firefox") },
                modifier = Modifier.widthIn(min = 140.dp, max = 220.dp))
            OutlinedButton(onClick = {
                val name = AppRules.name(typed)
                if (name.isNotEmpty() && apps.none { it.equals(name, true) }) onChange(apps + name)
                typed = ""
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text(L.t("افزودن", "Add"), maxLines = 1) }
        }
        var menu by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { menu = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(NIcons.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp))
                Text(L.t("از برنامه‌های در حال اجرا", "From running programs"), maxLines = 1)
            }
            if (menu) {
                val running = remember { runningPrograms() }
                DropdownMenu(true, { menu = false }, Modifier.heightIn(max = 400.dp)) {
                    running.filter { r -> apps.none { it.equals(r, true) } }.forEach { p ->
                        DropdownMenuItem(text = { Text(p) }, onClick = { menu = false; onChange(apps + p) })
                    }
                }
            }
        }
    }
}

@Composable
internal fun AutoApps() {
    var apps by remember { mutableStateOf(Prefs.autoApps) }
    Note(L.t("با باز شدن یکی از این برنامه‌ها VPN روشن می‌شود و ۲ دقیقه بعد از بستن آن‌ها خاموش می‌شود (اگر خودکار روشن شده باشد). نتینو باید باز باشد؛ در سینی سیستم کافی است.",
        "The VPN turns on when one of these programs opens and off 2 minutes after they close (if it was turned on automatically). Netino has to be running; in the tray is enough."))
    ProgramList(apps) { apps = it; Prefs.autoApps = it }
}

/** "pc:Intel Wi-Fi 6:192.168.1" → "Intel Wi-Fi 6 (192.168.1.x)". */
internal fun networkName(key: String): String {
    val p = key.split(':')
    return if (p.size < 3) L.t("شبکه‌ای نیست", "no network") else p.drop(1).dropLast(1).joinToString(":") + " (${p.last()}.x)"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AutoNetworks() {
    var trusted by remember { mutableStateOf(Prefs.trustedNets) }
    var on by remember { mutableStateOf(Prefs.autoOnUntrusted) }
    var off by remember { mutableStateOf(Prefs.autoOffTrusted) }
    var net by remember { mutableStateOf(NetKey.current) }
    LaunchedEffect(Unit) { while (true) { net = NetKey.current; delay(2_000) } }
    fun save(l: List<String>) { trusted = l; Prefs.trustedNets = l }
    Note(L.t("شبکهٔ خانه یا محل کارتان را «مورد اعتماد» کنید؛ بقیهٔ شبکه‌ها (کافه، دانشگاه، هات‌اسپات) غیرمطمئن حساب می‌شوند.",
        "Mark your home or work network as trusted; every other network (a café, a hotspot) counts as untrusted."))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(L.t("شبکهٔ فعلی: ", "Network now: ") + networkName(net), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (net.count { it == ':' } >= 2 && net !in trusted) OutlinedButton(onClick = { save(trusted + net) }) { Text(L.t("مورد اعتماد است", "Trust it")) }
    }
    if (trusted.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        trusted.forEach { t ->
            InputChip(selected = t == net, onClick = { save(trusted - t) }, label = { Text(networkName(t)) },
                trailingIcon = { Icon(NIcons.Close, L.t("حذف", "Remove"), Modifier.size(16.dp)) })
        }
    }
    Toggle(L.t("روی شبکه‌های دیگر وصل شو", "Connect on other networks"), L.t("وقتی به شبکه‌ای وصل می‌شوید که مورد اعتماد نیست", "When the computer joins a network that isn't trusted"),
        on) { on = it; Prefs.autoOnUntrusted = it }
    Toggle(L.t("روی شبکهٔ مورد اعتماد قطع شو", "Disconnect on trusted networks"), null, off) { off = it; Prefs.autoOffTrusted = it }
}

private fun hhmm(m: Int) = localDigits("%02d:%02d".format(java.util.Locale.US, m / 60, m % 60))

@Composable
private fun TimeButton(minute: Int, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text(hhmm(minute)) }
        DropdownMenu(open, { open = false }, Modifier.heightIn(max = 320.dp)) {
            for (m in 0 until 24 * 60 step 30) DropdownMenuItem(text = { Text(hhmm(m)) }, onClick = { open = false; onPick(m) })
        }
    }
}

@Composable
internal fun QuietHours() {
    val s by Repository.settings.collectAsState()
    Toggle(L.t("ساعت خاموشی", "Quiet hours"), L.t("بین ساعت‌های زیر خاموش می‌ماند و بعد، اگر روشن بود، دوباره وصل می‌شود.", "Off between the times below, and back on afterwards if it was on."),
        s.quietEnabled) { v -> Repository.updateSettings { it.copy(quietEnabled = v) } }
    if (s.quietEnabled) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(L.t("از", "From"))
        TimeButton(s.quietFrom) { m -> Repository.updateSettings { it.copy(quietFrom = m) } }
        Text(L.t("تا", "to"))
        TimeButton(s.quietTo) { m -> Repository.updateSettings { it.copy(quietTo = m) } }
    }
}
