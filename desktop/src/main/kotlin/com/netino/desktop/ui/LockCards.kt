package com.netino.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.netino.desktop.AppLock
import com.netino.desktop.Controller
import com.netino.desktop.L
import com.netino.desktop.Platform
import com.netino.desktop.Prefs
import com.netino.vpn.data.Repository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** App lock, hiding the window from capture, and erasing everything. */

@Composable
private fun PasswordField(value: String, label: String, modifier: Modifier = Modifier, error: Boolean = false, onEnter: () -> Unit = {}, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, singleLine = true, label = { Text(label) }, isError = error, visualTransformation = PasswordVisualTransformation(),
        modifier = modifier.onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { onEnter(); true } else false })

@Composable
internal fun LockSettings(onMessage: (String) -> Unit) {
    val on by AppLock.enabled.collectAsState()
    val hidden by Prefs.hideScreenFlow.collectAsState()
    var ask by remember { mutableStateOf(false) }
    Toggle(L.t("قفل برنامه", "App lock"),
        L.t("نتینو و سرورهایتان پشت یک رمز می‌مانند. هنگام باز شدن برنامه، و بعد از ۱۵ ثانیه پنهان یا کوچک بودن پنجره، رمز پرسیده می‌شود. اتصال قطع نمی‌شود.",
            "Netino and your servers stay behind a password, asked when the app opens and after its window was hidden or minimised for 15 seconds. The connection stays up."),
        on) { ask = true }
    if (Platform.isWindows) Toggle(L.t("پنهان از اسکرین‌شات و اشتراک صفحه", "Hide from screenshots and screen sharing"),
        L.t("پنجرهٔ نتینو در عکس، ضبط و اشتراک صفحه دیده نمی‌شود", "Netino's window doesn't appear in screenshots, recordings or shared screens"), hidden) { Prefs.setHideScreen(it) }
    if (ask) {
        val scope = rememberCoroutineScope()
        var pw by remember { mutableStateOf("") }
        var pw2 by remember { mutableStateOf("") }
        var wrong by remember { mutableStateOf(false) }
        val turnOn = !on
        val ok = pw.length >= AppLock.MIN_LENGTH && (!turnOn || pw == pw2)
        fun submit() {
            if (!ok) return
            scope.launch {
                if (turnOn) { withContext(Dispatchers.IO) { AppLock.set(pw) }; ask = false; onMessage(L.t("قفل برنامه روشن شد", "App lock is on")) }
                else if (withContext(Dispatchers.IO) { AppLock.verify(pw) }) { AppLock.clear(); ask = false; onMessage(L.t("قفل برنامه خاموش شد", "App lock is off")) }
                else { wrong = true; pw = "" }
            }
        }
        AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text(if (turnOn) L.t("رمز نتینو", "A password for Netino") else L.t("خاموش کردن قفل", "Turn the lock off")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (turnOn) Note(L.t("حداقل ۴ حرف یا عدد. اگر فراموشش کنید، تنها راه پاک کردن همهٔ اطلاعات نتینو است.",
                        "At least 4 characters. If you forget it, the only way back in is erasing all of Netino's data."))
                    PasswordField(pw, L.t("رمز", "Password"), error = wrong, onEnter = { if (!turnOn) submit() }) { pw = it; wrong = false }
                    if (turnOn) PasswordField(pw2, L.t("تکرار رمز", "Password again"), onEnter = ::submit) { pw2 = it }
                    if (wrong) Text(wrongText(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(enabled = ok, onClick = ::submit) { Text(if (turnOn) L.t("روشن کردن", "Turn on") else L.t("خاموش کردن", "Turn off")) } },
            dismissButton = { TextButton(onClick = { ask = false }) { Text(L.t("انصراف", "Cancel")) } },
        )
    }
}

private fun wrongText() = AppLock.waitSeconds().let { w ->
    if (w > 0) L.t("رمز اشتباه است؛ ${localDigits("$w")} ثانیه صبر کنید", "Wrong password; wait $w seconds") else L.t("رمز اشتباه است", "Wrong password")
}

/** Instead of the whole app while it is locked. */
@Composable
fun LockScreen() {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var pw by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var erase by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun submit() {
        if (busy || pw.isEmpty()) return
        busy = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) { AppLock.verify(pw) }
            if (!ok) wrong = wrongText()
            pw = ""; busy = false
        }
    }
    Surface(Modifier.fillMaxSize(), color = cs.background) {
        Box(contentAlignment = Alignment.Center) {
            Column(Modifier.width(300.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(NIcons.Lock, null, Modifier.size(48.dp), tint = cs.primary)
                Text(L.t("نتینو قفل است", "Netino is locked"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                PasswordField(pw, L.t("رمز", "Password"), Modifier.width(300.dp).focusRequester(focus), error = wrong.isNotEmpty(), onEnter = ::submit) { pw = it; wrong = "" }
                if (wrong.isNotEmpty()) Text(wrong, color = cs.error, style = MaterialTheme.typography.bodySmall)
                Button(onClick = ::submit, enabled = pw.isNotEmpty() && !busy, modifier = Modifier.width(300.dp)) { Text(L.t("باز کردن", "Unlock")) }
                TextButton(onClick = { erase = true }) { Text(L.t("رمز را فراموش کرده‌ام", "I forgot the password")) }
            }
        }
    }
    if (erase) EraseDialog(L.t("رمز قابل بازیابی نیست. برای باز کردن نتینو باید همهٔ اطلاعات آن پاک شود.", "The password can't be recovered. To open Netino, all of its data has to be erased."),
        onDismiss = { erase = false }) { erase = false }
}

@Composable
internal fun Wipe(onMessage: (String) -> Unit) {
    var ask by remember { mutableStateOf(false) }
    Note(L.t("همهٔ سرورها، اشتراک‌ها، کلیدها، تنظیمات و آمار برای همیشه حذف می‌شوند و اتصال قطع می‌شود. فایل‌های پشتیبانی که ساخته‌اید سر جایشان می‌مانند.",
        "All servers, subscriptions, keys, settings and statistics are deleted for good, and the connection ends. Backup files you made stay where they are."))
    OutlinedButton(onClick = { ask = true }, colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
        Text(L.t("پاک کردن همهٔ اطلاعات", "Erase all data"))
    }
    if (ask) EraseDialog(null, onDismiss = { ask = false }) { ask = false; onMessage(L.t("همهٔ اطلاعات پاک شد", "Everything was erased")) }
}

@Composable
private fun EraseDialog(why: String?, onDismiss: () -> Unit, onDone: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(L.t("پاک کردن همهٔ اطلاعات؟", "Erase all data?")) },
    text = { Text((why?.let { "$it\n\n" } ?: "") + L.t("همهٔ سرورها، اشتراک‌ها، کلیدها و آمار برای همیشه حذف می‌شوند.", "All servers, subscriptions, keys and statistics will be permanently deleted.")) },
    confirmButton = { TextButton(onClick = { eraseEverything(); onDone() }) { Text(L.t("پاک کن", "Erase"), color = MaterialTheme.colorScheme.error) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(L.t("انصراف", "Cancel")) } },
)

private fun eraseEverything() {
    Controller.disconnect()
    Repository.wipeEverything()
    Prefs.wipe()
    AppLock.clear()
}
