package com.netino.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netino.desktop.L
import com.netino.vpn.data.Repository
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Folds the spellings people mix (Arabic ي ك, Persian or Latin digits, case) so a search finds either. */
internal fun foldSearch(s: String): String = buildString(s.length) {
    s.lowercase().forEach { c ->
        append(when (c) {
            'ي', 'ى' -> 'ی'; 'ك' -> 'ک'; 'ة' -> 'ه'; '\u200c' -> ' '
            in '۰'..'۹' -> '0' + (c - '۰'); in '٠'..'٩' -> '0' + (c - '٠')
            else -> c
        })
    }
}

/** A card's words in both languages: a search finds it whichever language the user types in. */
internal fun both(fa: String, en: String) = "$fa $en"

/** Whether every word of [query] appears in [keywords] (an empty query matches everything). */
internal fun matches(query: String, keywords: String): Boolean {
    if (query.isBlank()) return true
    val k = foldSearch(keywords)
    return foldSearch(query).split(' ').filter { it.isNotBlank() }.all { it in k }
}

/** The search box at the top of the main settings page. */
@Composable
fun SettingsSearchField(query: String, onQuery: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val cs = MaterialTheme.colorScheme
    OutlinedTextField(
        query, onQuery, singleLine = true, shape = CircleShape, modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(L.t("جستجو در همهٔ تنظیمات", "Search all settings"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(NIcons.Search, null, tint = cs.onSurfaceVariant) },
        trailingIcon = if (query.isEmpty()) null else ({
            IconButton(onClick = { onQuery("") }) { Icon(NIcons.Close, L.t("پاک کردن", "Clear")) }
        }),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
}

/** The results: settings first, then the guide's answers. */
@Composable
internal fun SettingsResults(query: String) {
    val s by Repository.settings.collectAsState()
    val pages = SETTINGS_CATS.filter { matches(query, it.title() + " " + it.desc() + " " + it.keys) }
    // What the name itself says comes before what only another word for it says
    val hits = SETTINGS_INDEX.filter { it.shown() && matches(query, it.keys) }.sortedBy { if (matches(query, "${it.fa} ${it.en}")) 0 else 1 }
    val guide = guide().withIndex().filter { (_, g) -> matches(query, g.first + " " + g.second) }
    if (pages.isEmpty() && hits.isEmpty() && guide.isEmpty()) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = 40.dp, start = 16.dp, end = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(NIcons.SearchOff, null, Modifier.size(40.dp), tint = cs.onSurfaceVariant)
        Text(L.t("چیزی برای «%1\$s» پیدا نشد", "Nothing found for “%1\$s”").format(query.trim()), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Text(L.t("کلمهٔ کوتاه‌تر یا نام دیگری را امتحان کنید؛ مثلاً DNS، وایرگارد، قفل یا هات‌اسپات.", "Try a shorter word or another name, like DNS, WireGuard, lock or hotspot."), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
    }
        return
    }
    // With only a few results there is room for everything they say
    val lines = if (pages.size + hits.size + guide.size <= 3) Int.MAX_VALUE else 3
    val root = L.t("تنظیمات", "Settings")
    pages.forEach { p -> ResultRow(p.title(), null, p.desc(), (listOf(root) + listOfNotNull(p.parent?.let(::catTitle))).joinToString(" › "), lines) { Ui.openSettings(p.id) } }
    hits.forEach { h ->
        val c = SETTINGS_CATS.firstOrNull { it.id == h.cat }
        ResultRow(h.title, h.value(s), h.desc(), (listOf(root) + listOfNotNull(c?.parent?.let(::catTitle), c?.title?.invoke())).joinToString(" › "), lines) { Ui.openSetting(h) }
    }
    if (guide.isNotEmpty()) Text(L.t("از راهنما", "From the guide"), style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp), fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp).semantics { heading() })
    guide.forEach { (i, g) -> ResultRow(g.first, null, g.second, L.t("راهنما", "Guide"), lines) { Ui.openGuide(i) } }
}

private fun catTitle(id: String) = SETTINGS_CATS.firstOrNull { it.id == id }?.title?.invoke()

/** Name and current value, what it does, where it is. */
@Composable
private fun ResultRow(title: String, value: String?, desc: String, path: String, lines: Int, onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onOpen, shape = RoundedCornerShape(20.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp), fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f, fill = false))
                    value?.let {
                        Surface(shape = CircleShape, color = cs.primaryContainer, contentColor = cs.onPrimaryContainer) {
                            Text(localDigits(it), style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp), maxLines = 1,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
                        }
                    }
                }
                if (desc.isNotEmpty()) Text(desc, style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp), color = cs.onSurfaceVariant,
                    maxLines = lines, overflow = TextOverflow.Ellipsis)
                Text(path, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = cs.primary)
            }
            Icon(NIcons.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
        }
    }
}

/** The row a search result leads to, by its shown name; [onShown] once it has been pointed out. */
class SearchFocus(val row: String, val card: String, val onShown: () -> Unit) {
    /** The row itself is on the page: its card needn't stand in for it. */
    var found = false
}

val LocalSearchFocus = compositionLocalOf<SearchFocus?> { null }

/** Scrolled into view and tinted for a moment when the settings search leads to [name]. */
fun Modifier.searchTarget(name: String): Modifier = focusTarget { it.takeIf { f -> f.row == name }?.also { f -> f.found = true } }

/** A whole card, pointed out when what was searched for has no row with its own name on it. */
internal fun Modifier.cardTarget(id: String): Modifier = focusTarget(wait = 100) { it.takeIf { f -> f.card == id } }

private fun Modifier.focusTarget(wait: Long = 0, pick: (SearchFocus) -> SearchFocus?): Modifier = composed {
    val target = LocalSearchFocus.current?.let(pick)
    val requester = remember { BringIntoViewRequester() }
    val tint = remember { Animatable(0f) }
    LaunchedEffect(target) {
        if (target == null) { tint.snapTo(0f); return@LaunchedEffect }   // left before the mark had faded
        if (wait > 0) { delay(wait); if (target.found) return@LaunchedEffect }
        tint.snapTo(1f)
        // The page is still being laid out and the keyboard closing, which can cut the scroll short: once more after that
        repeat(2) {
            delay(350)
            runCatching { requester.bringIntoView() }
            ensureActive()   // cut short is fine, but the page being closed ends it
        }
        delay(900)
        tint.animateTo(0f, tween(900))
        target.onShown()
    }
    bringIntoViewRequester(requester)
        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f * tint.value), RoundedCornerShape(12.dp))
}
