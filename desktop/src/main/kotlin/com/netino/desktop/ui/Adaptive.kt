package com.netino.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netino.desktop.ConnState
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.desktop.ui.NIcons
import com.netino.vpn.data.Server

/*
 * The window's layout by its width (in dp, so Windows' display scaling counts too):
 *   under 640    the phone's: one column, the four sections along the bottom
 *   640 to 1100  the sections in a rail at the side
 *   from 1100    a side menu with the names beside the icons, search and the connection's state
 * A page that has [TWO_PANES] or more for itself shows its two parts side by side.
 */

enum class NavKind { BAR, RAIL, MENU }

fun navKind(window: Dp): NavKind = when {
    window < 640.dp -> NavKind.BAR
    window < 1100.dp -> NavKind.RAIL
    else -> NavKind.MENU
}

/** What a page needs, beside the navigation, to put its two parts next to each other. */
private val TWO_PANES = 780.dp

/** Room for two parts side by side? Larger text needs more of it, or names would be cut to a few letters. */
@Composable
@ReadOnlyComposable
internal fun twoPanes(page: Dp): Boolean = page >= TWO_PANES * LocalDensity.current.fontScale.coerceAtLeast(1f)

/** Never wider than this: beyond it lines of text get too long and buttons too far apart. */
val PAGE_WIDE = 1400.dp

/** Where the sections are now; a page leaves out what the side menu already shows. */
val LocalNavKind = staticCompositionLocalOf { NavKind.BAR }

/** The four sections at the side: icon over name, or in a wide window the menu. */
@Composable
internal fun SideNav(kind: NavKind, items: List<NavEntry>, selected: Int, onSelect: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val d = LocalDensity.current
    val menu = kind == NavKind.MENU
    CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.3f))) {
        Column(
            Modifier.fillMaxHeight().width(if (menu) 236.dp else 92.dp).background(cs.surfaceContainer).verticalScroll(rememberScrollState())
                .padding(horizontal = if (menu) 12.dp else 8.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (menu) 4.dp else 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (menu) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Image(painterResource("netino.png"), null, Modifier.size(36.dp))
                    Text(L.t("نتینو", "Netino"), style = MaterialTheme.typography.titleLarge)
                }
                Surface(onClick = { Ui.paletteOpen.value = true }, shape = CircleShape, color = cs.surfaceContainerLowest,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp)) {
                    Row(Modifier.height(44.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(NIcons.Search, null, Modifier.size(20.dp), tint = cs.onSurfaceVariant)
                        Text(L.t("جستجو", "Search"), Modifier.weight(1f), color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        Kbd("Ctrl+K")
                    }
                }
            } else Image(painterResource("netino.png"), L.t("نتینو", "Netino"), Modifier.padding(bottom = 8.dp).size(40.dp))
            items.forEachIndexed { i, item ->
                val on = i == selected
                val fg = if (on) cs.onPrimaryContainer else cs.onSurfaceVariant
                val icon = if (on) item.selectedIcon else item.icon
                if (menu) Row(
                    Modifier.fillMaxWidth().clip(CircleShape).background(if (on) cs.primaryContainer else cs.surfaceContainer)
                        .selectable(on, role = Role.Tab, onClick = { onSelect(i) }).height(52.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(icon, null, Modifier.size(26.dp), tint = fg)
                    Text(item.label, style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp), fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (on) cs.onPrimaryContainer else cs.onSurface, maxLines = 1)
                } else Column(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).selectable(on, role = Role.Tab, onClick = { onSelect(i) }).padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.size(64.dp, 36.dp).clip(CircleShape).background(if (on) cs.primaryContainer else cs.surfaceContainer), contentAlignment = Alignment.Center) {
                        Icon(icon, null, Modifier.size(28.dp), tint = fg)
                    }
                    Text(item.label, style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp), fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (on) cs.onSurface else cs.onSurfaceVariant, maxLines = 1)
                }
            }
            if (menu) { Spacer(Modifier.height(10.dp)); NavStatus() }
        }
    }
}

/** The connection, in sight from every section: its state and server; a click goes home. */
@Composable
private fun NavStatus() {
    val state by Controller.state.collectAsState()
    val cs = MaterialTheme.colorScheme
    val st = MaterialTheme.status
    val silent by Controller.silent.collectAsState()
    val (dot, title) = when (state) {
        is ConnState.Connected -> if (silent) st.warn to L.t("سرور جواب نمی‌دهد", "Server not answering") else st.good to L.t("متصل و امن", "Protected")
        is ConnState.Connecting -> st.warn to L.t("در حال اتصال…", "Connecting…")
        is ConnState.Error -> cs.error to L.t("اتصال برقرار نشد", "Connection failed")
        else -> cs.outline to L.t("متصل نیست", "Not connected")
    }
    Surface(onClick = { Ui.open(0) }, shape = RoundedCornerShape(18.dp), color = cs.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                (state as? ConnState.Connected)?.let { NameText(it.server.name, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
            }
        }
    }
}

/** Two halves of a page side by side, each scrolling by itself, centered in a very wide window. */
@Composable
internal fun Panes(start: @Composable () -> Unit, end: @Composable () -> Unit, startWeight: Float = 1f, endWeight: Float = 1f) =
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Row(Modifier.widthIn(max = PAGE_WIDE).fillMaxSize()) {
            Box(Modifier.weight(startWeight).fillMaxHeight()) { start() }
            Box(Modifier.weight(endWeight).fillMaxHeight()) { end() }
        }
    }

/** A small button with only an icon: its name shows while the mouse is on it. */
@Composable
internal fun TipButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                       colors: IconButtonColors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) =
    Tip(label) { IconButton(onClick, modifier.size(48.dp), enabled = enabled, colors = colors) { Icon(icon, label) } }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Tip(label: String, content: @Composable () -> Unit) = TooltipArea(
    tooltip = {
        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface) {
            Text(label, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall)
        }
    },
    content = content,
)

/**
 * A server's or category's name. In the Persian layout a Latin name keeps its own direction (else "…" would stand
 * before its beginning) and still starts at the right edge.
 */
@Composable
internal fun NameText(text: String, modifier: Modifier = Modifier, style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyLarge,
                      color: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified, fontWeight: FontWeight? = null, maxLines: Int = 1) {
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    Text(text, modifier, color = color, fontWeight = fontWeight, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        textAlign = if (rtl) TextAlign.Right else TextAlign.Left, style = style.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content))
}
