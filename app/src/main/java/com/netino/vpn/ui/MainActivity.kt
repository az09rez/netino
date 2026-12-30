package com.netino.vpn.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import com.netino.vpn.data.BackupCrypto
import com.netino.vpn.service.AppWatchService
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VpnKey
import kotlinx.coroutines.flow.map
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.netino.vpn.Locales
import com.netino.vpn.R
import com.netino.vpn.data.Repository
import com.netino.vpn.data.Server
import com.netino.vpn.service.VpnController
import kotlinx.coroutines.launch

/** FragmentActivity (a ComponentActivity) because the biometric prompt needs fragments. */
class MainActivity : FragmentActivity() {

    companion object {
        private const val PANIC_ACTION = "com.netino.vpn.PANIC_WIPE"
        /** When the app was last left while unlocked (0 = not unlocked since the process started). */
        private var leftAt = 0L
        /** Back within this long (e.g. a quick look at another app) = still unlocked. */
        private const val GRACE_MS = 15_000L
    }

    /** The prompt is showing; its own screen-lock activity stops and restarts this one, which must not re-lock. */
    private var authShowing = false
    /** One of our own pickers / permission screens is open: coming back from it isn't "leaving the app". */
    private var ownScreen = false

    private var locked by mutableStateOf(false)
    private var panicAsk by mutableStateOf(false)

    // ---- encrypted backup ----
    private var backupPassword: String? = null
    private val backupSaver = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pw = backupPassword.also { backupPassword = null }
        if (uri == null || pw == null) return@registerForActivityResult
        lifecycleScope.launch {
            val ok = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val data = BackupCrypto.encrypt(Repository.exportBackup(), pw)
                    contentResolver.openOutputStream(uri)!!.use { it.write(data) }
                }
            }.isSuccess
            Toast.makeText(this@MainActivity, if (ok) R.string.backup_saved else R.string.backup_failed, Toast.LENGTH_SHORT).show()
        }
    }
    private val backupOpener = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pw = backupPassword.also { backupPassword = null }
        if (uri == null || pw == null) return@registerForActivityResult
        lifecycleScope.launch {
            val n = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val data = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    Repository.importBackup(BackupCrypto.decrypt(data, pw))
                }
            }.getOrNull()
            Toast.makeText(this@MainActivity, if (n != null) getString(R.string.backup_restored, n) else getString(R.string.backup_wrong),
                Toast.LENGTH_LONG).show()
        }
    }

    private var afterPermission: (() -> Unit)? = null
    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) afterPermission?.invoke()
        afterPermission = null
    }
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private val qrScanner = registerForActivityResult(ScanContract()) { r ->
        r.contents?.let { importScanned(it) }
    }
    private val qrImagePicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { QrImage.decode(this@MainActivity, uri) }
            if (text == null) Toast.makeText(this@MainActivity, R.string.qr_not_found, Toast.LENGTH_SHORT).show()
            else importScanned(text)
        }
    }

    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) importFiles(uris)
    }

    /** WireGuard .conf / .zip / text files: picked (multi-select) or shared into the app. */
    private fun importFiles(uris: List<android.net.Uri>) = lifecycleScope.launch {
        val outcome = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ConfigFiles.import(this@MainActivity, uris) }
        Toast.makeText(this@MainActivity, ConfigFiles.message(this@MainActivity, outcome), Toast.LENGTH_LONG).show()
    }

    /** A QR may hold config links, JSON, a WireGuard config or a subscription URL. */
    private fun importScanned(text: String) { smartImport(this, text) }

    /** Waiting for the user to read why Android is about to ask for the VPN permission. */
    private var vpnAsk by mutableStateOf<(() -> Unit)?>(null)

    /** Ask for VPN permission once (after saying what Android's dialog is about), then run [action]. */
    private fun withVpnPermission(action: () -> Unit) {
        if (VpnService.prepare(this) == null) action() else vpnAsk = action
    }

    private fun launchVpnPermission(action: () -> Unit) {
        val intent = VpnService.prepare(this) ?: return action()
        afterPermission = action; ownScreen = true
        // Some TVs and boxes leave out Android's "allow VPN" screen: say how to allow it instead of crashing
        try { vpnPermission.launch(intent) } catch (_: android.content.ActivityNotFoundException) {
            afterPermission = null; ownScreen = false; vpnMissing = true
        }
    }

    /** Android's "allow VPN" screen isn't on this device (some TVs): how to allow Netino another way. */
    private var vpnMissing by mutableStateOf(false)

    /** Opens one of our own pickers; a TV may have no app for it (no file manager, no gallery), which is said instead. */
    private fun launchOwn(launch: () -> Unit) {
        ownScreen = true
        try { launch() } catch (_: android.content.ActivityNotFoundException) {
            ownScreen = false
            Toast.makeText(this, R.string.no_app_for_this, Toast.LENGTH_LONG).show()
        }
    }

    private fun needsNotifications() = Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun askNotifications() { if (needsNotifications()) { ownScreen = true; notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) } }

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(Locales.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // Notifications are asked for in the introduction, where it says why (existing users were asked before)
        // Not again after rotation / theme change, or the shared file would be imported twice
        if (savedInstanceState == null) handleShare(intent)
        refreshDueSubscriptions()
        lifecycleScope.launch { com.netino.vpn.service.Updater.check(this@MainActivity) }

        setContent {
            val settings by Repository.settings.collectAsStateWithLifecycle()
            val dark = isDark(settings.theme)
            LaunchedEffect(dark) {
                // Full-screen: transparent bars, icon colour follows the active theme
                val style = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(style, style)
            }
            LaunchedEffect(settings.hideInRecents, settings.appLock) {
                // A locked app must not show its servers in the recent-apps preview either
                if (settings.hideInRecents || settings.appLock) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            AppTheme(settings.theme, settings.batterySaver) {
                // TV: every screen keeps clear of the edges that older TVs crop
                val tvRoot = if (LocalTv.current) Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(Tv.Overscan) else Modifier
                androidx.compose.foundation.layout.Box(tvRoot) {
                    if (locked) LockScreen(onUnlock = { authenticate() }) else AppRoot()
                }
                vpnAsk?.let { action ->
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = { vpnAsk = null },
                        icon = { Icon(Icons.Outlined.VpnKey, null) },
                        title = { Text(stringResource(R.string.vpn_ask_title)) },
                        text = { Text(stringResource(R.string.vpn_ask_body)) },
                        confirmButton = {
                            androidx.compose.material3.TextButton(onClick = { vpnAsk = null; launchVpnPermission(action) }) {
                                Text(stringResource(R.string.vpn_ask_ok))
                            }
                        },
                        dismissButton = { androidx.compose.material3.TextButton(onClick = { vpnAsk = null }) { Text(stringResource(R.string.cancel)) } },
                    )
                }
                if (vpnMissing) androidx.compose.material3.AlertDialog(
                    onDismissRequest = { vpnMissing = false },
                    icon = { Icon(Icons.Outlined.VpnKey, null) },
                    title = { Text(stringResource(R.string.vpn_missing_title)) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.vpn_missing_body))
                            // A command: reads left to right in both languages
                            androidx.compose.runtime.CompositionLocalProvider(
                                androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr,
                            ) {
                                androidx.compose.foundation.text.selection.SelectionContainer {
                                    Text("adb shell appops set $packageName ACTIVATE_VPN allow",
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    },
                    confirmButton = { androidx.compose.material3.TextButton(onClick = { vpnMissing = false }) { Text(stringResource(R.string.close)) } },
                )
                if (panicAsk) androidx.compose.material3.AlertDialog(
                    onDismissRequest = { panicAsk = false },
                    title = { Text(stringResource(R.string.panic_wipe)) },
                    text = { Text(stringResource(R.string.wipe_q)) },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            VpnController.disconnect(); Repository.wipeEverything(); panicAsk = false
                        }) { Text(stringResource(R.string.erase), color = Bad) }
                    },
                    dismissButton = { androidx.compose.material3.TextButton(onClick = { panicAsk = false }) { Text(stringResource(R.string.cancel)) } },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val away = leftAt == 0L || (!ownScreen && System.currentTimeMillis() - leftAt > GRACE_MS)
        ownScreen = false
        if (Repository.settings.value.appLock && canAuthenticate() && !authShowing && (locked || away)) {
            locked = true
            authenticate()
        }
        AppWatchService.sync(this)
    }

    override fun onStop() {
        super.onStop()
        if (!locked && !authShowing) leftAt = System.currentTimeMillis()
    }

    /** Settings switch: turning the lock on or off needs the fingerprint / screen lock itself, so it is
     *  known to work (and nobody else can switch it off). Without a phone screen lock it explains why not. */
    fun setAppLock(on: Boolean) {
        if (!canAuthenticate()) {
            Toast.makeText(this, R.string.app_lock_unavailable, Toast.LENGTH_LONG).show()
            runCatching { startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) }
            return
        }
        authenticate {
            Repository.updateSettings { it.copy(appLock = on) }
            Toast.makeText(this, if (on) R.string.app_lock_on else R.string.app_lock_off, Toast.LENGTH_SHORT).show()
        }
    }

    private val authenticators get() = if (Build.VERSION.SDK_INT >= 30)
        BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    else BiometricManager.Authenticators.BIOMETRIC_WEAK

    /** Never lock someone out: without a usable fingerprint / screen lock the app stays open. */
    private fun canAuthenticate() = BiometricManager.from(this).canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS

    private fun authenticate(onSuccess: () -> Unit = {}) {
        if (authShowing) return
        authShowing = true
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                authShowing = false
                locked = false
                leftAt = System.currentTimeMillis()
                onSuccess()
            }
            // Cancelled / too many tries: the lock screen stays, with its button to try again
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { authShowing = false }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.app_lock_title))
            .setAllowedAuthenticators(authenticators)
            .apply { if (Build.VERSION.SDK_INT < 30) setNegativeButtonText(getString(R.string.cancel)) }
            .build()
        prompt.authenticate(info)
    }

    @Composable
    private fun LockScreen(onUnlock: () -> Unit) {
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Image(painterResource(R.drawable.logo), null, Modifier.padding(16.dp).size(120.dp))
            Text(stringResource(R.string.app_lock_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.app_lock_hint), style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, bottom = 24.dp))
            Button(onClick = onUnlock, modifier = Modifier.padding(horizontal = 32.dp).fillMaxWidth().heightIn(min = 60.dp)) {
                Text(stringResource(R.string.app_unlock), style = MaterialTheme.typography.titleMedium)
            }
        }
    }

    @Composable
    private fun AppRoot() {
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var splitOpen by rememberSaveable { mutableStateOf(false) }
        var autoOpen by rememberSaveable { mutableStateOf(false) }
        var addOpen by rememberSaveable { mutableStateOf(false) }
        var guideOpen by rememberSaveable { mutableStateOf(false) }
        // Where a settings search result leads inside those screens
        var splitTab by rememberSaveable { mutableIntStateOf(0) }
        var guideTopic by rememberSaveable { mutableIntStateOf(0) }
        // Kept here so coming back from a result finds the search as it was
        var settingsQuery by rememberSaveable { mutableStateOf("") }
        var showLog by rememberSaveable { mutableStateOf(false) }
        var introOpen by rememberSaveable { mutableStateOf(false) }
        val introDone by remember { Repository.settings.map { it.introDone } }.collectAsStateWithLifecycle(Repository.settings.value.introDone)
        if (!introDone || introOpen) {
            IntroScreen(needsNotifications = needsNotifications(), onNotifications = ::askNotifications, reopened = introDone, onDone = {
                if (!introDone) { Repository.updateSettings { it.copy(introDone = true) }; askNotifications() }
                introOpen = false
            })
            return
        }
        if (guideOpen) {
            GuideScreen(onBack = { guideOpen = false }, onIntro = { introOpen = true }, topic = guideTopic)
            return
        }

        val connect: (Server?) -> Unit = { s -> withVpnPermission { if (s == null) VpnController.toggle() else VpnController.connect(s) } }
        val fastest = {
            withVpnPermission {
                VpnController.connectFastest(onNone = {
                    runOnUiThread { Toast.makeText(this, R.string.fastest_none, Toast.LENGTH_SHORT).show() }
                })
            }
        }

        AnimatedContent(splitOpen, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "root") { split ->
            if (split) {
                SplitTunnelScreen(onBack = { splitOpen = false }, startTab = splitTab)
                return@AnimatedContent
            }
            if (autoOpen) {
                AutoConnectScreen(onBack = { autoOpen = false })
                return@AnimatedContent
            }
            val navItems = listOf(
                NavEntry(stringResource(R.string.tab_home), Icons.Outlined.Shield, Icons.Filled.Shield),
                NavEntry(stringResource(R.string.tab_servers), Icons.Outlined.Dns, Icons.Filled.Dns),
                NavEntry(stringResource(R.string.tab_usage), Icons.Outlined.DataUsage, Icons.Filled.DataUsage),
                NavEntry(stringResource(R.string.tab_settings), Icons.Outlined.Settings, Icons.Filled.Settings),
            )
            val selectTab: (Int) -> Unit = { tab = it; showLog = false; settingsQuery = "" }
            // Back from another tab goes home first (on a TV the remote's Back is the only way around)
            androidx.activity.compose.BackHandler(enabled = tab != 0) { selectTab(0) }
            val tabs: @Composable (Modifier, androidx.compose.foundation.layout.PaddingValues) -> Unit = { m, pad ->
                AnimatedContent(tab, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tab") { t ->
                    when (t) {
                        0 -> HomeScreen(m, onToggle = { connect(null) }, onPick = { connect(it) }, onFastest = fastest,
                            onAddServer = { addOpen = true }, onWarp = { withVpnPermission { VpnController.connectWarp(onDone = ::warpResult) } },
                            onGuide = { guideTopic = 0; guideOpen = true },
                            onNational = ::national,
                            onEmergency = {
                                withVpnPermission {
                                    VpnController.connectEmergency { ok ->
                                        if (!ok) runOnUiThread { Toast.makeText(this@MainActivity, R.string.emergency_none, Toast.LENGTH_LONG).show() }
                                    }
                                }
                            })
                        1 -> ServersScreen(m, onConnect = { connect(it) }, onPick = { s -> if (VpnController.isActive) connect(s) else Repository.select(s.id) },
                            onAdd = { addOpen = true })
                        2 -> StatsScreen(m, showLog)
                        else -> SettingsScreen(
                            m.consumeWindowInsets(pad), openSplit = { splitTab = it; splitOpen = true }, openAutoConnect = { autoOpen = true },
                            openGuide = { guideTopic = it; guideOpen = true }, openUsage = { log -> showLog = log; tab = 2 }, openServers = { tab = 1 },
                            query = settingsQuery, onQuery = { settingsQuery = it },
                            // its progress is shown on the home screen
                            onNational = { tab = 0; national() },
                            onExport = { pw -> backupPassword = pw; launchOwn { backupSaver.launch("netino-backup.nbk") } },
                            onImport = { pw -> backupPassword = pw; launchOwn { backupOpener.launch(arrayOf("*/*")) } },
                            onAppLock = ::setAppLock,
                        )
                    }
                }
            }
            if (isWideLayout()) {
                // TV / tablet on its side: the tabs on a rail at the start, the content beside it
                val tv = LocalTv.current
                androidx.compose.foundation.layout.Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    NetinoNavRail(navItems, tab, if (tv) Modifier.clip(MaterialTheme.shapes.large) else Modifier.statusBarsPadding(), onSelect = selectTab)
                    tabs(Modifier.weight(1f).fillMaxSize().then(if (tv) Modifier.padding(start = 8.dp) else Modifier.navigationBarsPadding()),
                        androidx.compose.foundation.layout.PaddingValues(0.dp))
                }
            } else Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
                bottomBar = { NetinoNavBar(navItems, tab, selectTab) },
            ) { pad -> tabs(Modifier.fillMaxSize().padding(pad), pad) }
        }
        if (addOpen) AddServerSheet(onDismiss = { addOpen = false }, onScanQr = { scanQr() }, onQrImage = { pickQrImage() },
            onFiles = { launchOwn { filePicker.launch(arrayOf("*/*")) } })
    }

    /** National-internet mode: every way, servers inside Iran first (its progress shows on the home screen). */
    private fun national() = withVpnPermission {
        VpnController.connectNational { ok ->
            if (!ok) runOnUiThread { Toast.makeText(this@MainActivity, R.string.national_none, Toast.LENGTH_LONG).show() }
        }
    }

    /** Plain-language outcome of a WARP connect (success shows as "connected", nothing to say). */
    fun warpResult(f: VpnController.WarpFailure?) = runOnUiThread {
        val msg = when (f) {
            null -> return@runOnUiThread
            VpnController.WarpFailure.NoEndpoint -> getString(R.string.warp_none)
            VpnController.WarpFailure.Connect -> getString(R.string.warp_connect_failed)
            VpnController.WarpFailure.PlainOnly -> getString(R.string.warp_plain_only)
            is VpnController.WarpFailure.Account -> getString(R.string.warp_failed, f.message)
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    private fun scanQr() = launchOwn {
        qrScanner.launch(
            ScanOptions().setPrompt(getString(R.string.scan_prompt)).setBeepEnabled(false)
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setCaptureActivity(PortraitCaptureActivity::class.java)
                .setOrientationLocked(true),
        )
    }

    private fun pickQrImage() = launchOwn {
        qrImagePicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    /** Subscriptions whose auto-update period has elapsed are refreshed quietly on start. */
    private fun refreshDueSubscriptions() = lifecycleScope.launch {
        Repository.refreshDueSubscriptions()
        com.netino.vpn.service.SubscriptionAlerts.check(this@MainActivity)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /** Links and files shared into the app (e.g. from Telegram or a file manager) are imported directly. */
    private fun handleShare(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            PANIC_ACTION -> panicAsk = true
            Intent.ACTION_SEND -> {
                val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, android.net.Uri::class.java)
                if (stream != null) importFiles(listOf(stream))
                else intent.getStringExtra(Intent.EXTRA_TEXT)?.let { smartImport(this, it) }
            }
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, android.net.Uri::class.java)
                    ?.takeIf { it.isNotEmpty() }?.let { importFiles(it) }
            Intent.ACTION_VIEW -> intent.data?.let { importFiles(listOf(it)) }
        }
    }
}
