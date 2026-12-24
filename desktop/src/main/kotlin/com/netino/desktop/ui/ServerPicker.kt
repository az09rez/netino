package com.netino.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netino.desktop.ConnState
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.vpn.data.Repository
import com.netino.vpn.data.Server

/** Choose a server: filter by where it comes from, search, and star the ones to keep at the top. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerPickerSheet(scope: String, selectedId: String?, onPick: (Server) -> Unit, onDismiss: () -> Unit) {
    val all by Repository.servers.collectAsState()
    val subs by Repository.subscriptions.collectAsState()
    val groups by Repository.groups.collectAsState()
    val settings by Repository.settings.collectAsState()
    val state by Controller.state.collectAsState()
    val connectedId = (state as? ConnState.Connected)?.server?.id
    val cs = MaterialTheme.colorScheme
    val options = scopeOptions()
    // Starts on the scope chosen next to "connect to fastest"
    var picked by remember { mutableStateOf(options.firstOrNull { it.first == scope }?.first ?: "all") }
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(0) } // 0 best, 1 delay, 2 name
    var sortMenu by remember { mutableStateOf(false) }
    val sortNames = listOf(L.t("بهترین", "Best"), L.t("سریع‌ترین", "Fastest"), L.t("نام", "Name"))
    val manual = L.t("سرورهای من", "My servers")
    val builtin = L.t("نتینو (رایگان، تست خودکار)", "Netino (free, auto-tested)")
    val warp = L.t("WARP", "WARP")
    fun source(s: Server): String = when (val id = s.subscriptionId) {
        null -> manual
        com.netino.vpn.core.Warp.SUB -> warp
        else -> subs.firstOrNull { it.id == id }?.let { subTitle(it) } ?: ""
    }
    NetinoSheet(onDismiss) {
        Column(Modifier) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(L.t("انتخاب سرور", "Choose a server"), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp),
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                Box {
                    val name = sortNames[sort]
                    val sortCd = L.t("مرتب‌سازی: %1\$s", "Sort: %1\$s").format(name)
                    TextButton(onClick = { sortMenu = true }, colors = ButtonDefaults.textButtonColors(contentColor = cs.onSurfaceVariant),
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = sortCd }) {
                        Icon(NIcons.Sort, null, Modifier.size(20.dp)); Spacer(Modifier.width(4.dp)); Text(name)
                    }
                    DropdownMenu(sortMenu, onDismissRequest = { sortMenu = false }, shape = MaterialTheme.shapes.medium) {
                        sortNames.forEachIndexed { i, r ->
                            DropdownMenuItem({ Text(r) }, { sort = i; sortMenu = false }, leadingIcon = { RadioButton(i == sort, null) })
                        }
                    }
                }
            }
            ChipRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                items(options, key = { it.first }) { (key, label) ->
                    FilterChip(picked == key, onClick = { picked = key }, elevation = null, label = { Text(label, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp)) },
                        leadingIcon = if (picked == key) { { Icon(NIcons.Check, null, Modifier.size(18.dp)) } } else null,
                        shape = RoundedCornerShape(12.dp), modifier = Modifier.height(36.dp))
                }
            }
            val scopeName = options.firstOrNull { it.first == picked }?.second.orEmpty()
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().height(52.dp).clip(RoundedCornerShape(26.dp))
                .background(cs.surfaceContainerHigh).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(NIcons.Search, null, tint = cs.onSurfaceVariant)
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(L.t("جست‌وجو در %1\$s", "Search in %1\$s").format(scopeName), color = cs.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicTextField(query, { query = it }, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                        cursorBrush = SolidColor(cs.primary), modifier = Modifier.fillMaxWidth()
                            .semantics { contentDescription = scopeName })
                }
                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(NIcons.Close, L.t("پاک کردن", "Clear")) }
            }
            val favs = settings.favorites
            val list = remember(all, picked, query, sort, favs) {
                Repository.fastestCandidates(picked).filter { query.isBlank() || it.name.contains(query, true) || it.address.contains(query, true) }
                    .let { l ->
                        when (sort) {
                            1 -> l.sortedWith(compareBy<Server>({ if (it.lastPingMs > 0) 0 else 1 }, { it.lastPingMs }))
                            2 -> l.sortedBy { it.name.lowercase() }
                            else -> l.sortedWith(compareBy<Server>({ it.score ?: Long.MAX_VALUE }, { if (it.lastPingMs > 0) it.lastPingMs else Long.MAX_VALUE }))
                        }
                    }
                    .sortedBy { if (it.id in favs) 0 else 1 }
            }
            LazyColumn(contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)) {
                items(list, key = { it.id }) { s ->
                    val starred = s.id in favs
                    ServerItem(
                        s, selected = s.id == selectedId, connected = s.id == connectedId, onClick = { onPick(s) },
                        shape = RectangleShape, container = Color.Transparent,
                        subtitle = "${s.protocol.label.lowercase()} · ${source(s)}",
                        modifier = Modifier,
                        trailing = {
                            val label = (if (starred) L.t("برداشتن ستاره از %1\$s", "Unstar %1\$s") else L.t("ستاره‌دار کردن %1\$s", "Star %1\$s")).format(s.name)
                            IconButton(onClick = { Repository.toggleFavorite(s.id) }, modifier = Modifier.semantics { this.selected = starred }) {
                                Icon(if (starred) NIcons.StarFilled else NIcons.StarOutline, label,
                                    tint = if (starred) (if (isDarkSurface()) Color(0xFFFBBF24) else Color(0xFFB7791F)) else cs.onSurfaceVariant)
                            }
                        },
                    )
                }
            }
        }
    }
}
