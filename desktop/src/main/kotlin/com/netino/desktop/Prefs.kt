package com.netino.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Properties
import java.io.File

/** Desktop-only preferences (Windows and Linux) (the shared AppSettings hold everything else). */
object Prefs {
    private val file = File(Store.dir, "desktop.properties")
    private val p = Properties().apply { runCatching { file.inputStream().use { load(it) } } }

    private fun save() = runCatching { file.outputStream().use { p.store(it, null) } }
    private fun bool(key: String, def: Boolean) = p.getProperty(key)?.toBooleanStrictOrNull() ?: def
    private fun list(key: String) = p.getProperty(key, "").split('|').map { it.trim() }.filter { it.isNotEmpty() }
    private fun set(key: String, v: Any) { p.setProperty(key, v.toString()); save() }

    /** Persian or English; until the user picks one, Windows' display language decides. The UI recomposes on change. */
    private val _fa = MutableStateFlow((p.getProperty("lang") ?: systemLanguage()) == "fa")
    val faFlow: StateFlow<Boolean> = _fa
    val fa get() = _fa.value
    fun setLanguage(fa: Boolean) { _fa.value = fa; set("lang", if (fa) "fa" else "en") }

    /** Point Windows' proxy setting at Netino while connected (off: only programs set up by hand use it). */
    var systemProxy: Boolean
        get() = bool("systemProxy", true)
        set(v) = set("systemProxy", v)

    /** Full tunnel (every program, through a network adapter; needs administrator rights) instead of the system proxy. */
    private val _tun = MutableStateFlow(bool("tunMode", false) && Platform.isWindows)
    /** The same, for the screens showing it (home and settings stay in step). */
    val tunFlow: StateFlow<Boolean> = _tun
    var tunMode: Boolean
        get() = _tun.value
        set(v) { _tun.value = v; set("tunMode", v) }

    /**
     * If the connection drops, nothing goes out around it. Full tunnel: Windows Firewall blocks everything. System proxy:
     * the proxy setting stays on Netino, so browsers and programs that follow it wait instead of going out directly.
     */
    var killSwitch: Boolean
        get() = bool("killSwitch", false)
        set(v) = set("killSwitch", v)

    /** Share the connection with other devices on the local network (HTTP / SOCKS on every interface). */
    var shareLan: Boolean
        get() = bool("shareLan", false)
        set(v) = set("shareLan", v)

    /** After the connection drops on its own, try again (with growing waits) instead of staying disconnected. */
    var autoReconnect: Boolean
        get() = bool("autoReconnect", true)
        set(v) = set("autoReconnect", v)

    /** How readily automatic switching moves to another server: "calm", "balanced" or "quick". */
    var failoverMode: String
        get() = p.getProperty("failoverMode", "balanced")
        set(v) = set("failoverMode", v)

    /** Text size for easier reading: 1, 1.15 or 1.3, applied to every text through the font scale. */
    private val _textScale = MutableStateFlow(p.getProperty("textScale")?.toFloatOrNull()?.coerceIn(1f, 1.5f) ?: 1f)
    val textScaleFlow: StateFlow<Float> = _textScale
    fun setTextScale(v: Float) { _textScale.value = v; set("textScale", v) }

    /** No looping animations (the button's halo, shimmers) and instant changes. */
    private val _reduceMotion = MutableStateFlow(bool("reduceMotion", false))
    val reduceMotionFlow: StateFlow<Boolean> = _reduceMotion
    fun setReduceMotion(v: Boolean) { _reduceMotion.value = v; set("reduceMotion", v) }

    /** The folder backups are saved to (and listed from); Documents\Netino until the user picks another. */
    private val _backupDir = MutableStateFlow(p.getProperty("backupDir")?.takeIf { it.isNotBlank() } ?: defaultBackupDir())
    val backupDirFlow: StateFlow<String> = _backupDir
    fun setBackupDir(v: String) { _backupDir.value = v; set("backupDir", v) }

    /** The last server that connected and when ("id|millis"), for the home page's "last connection". */
    var lastConnection: String
        get() = p.getProperty("lastConnection", "")
        set(v) = set("lastConnection", v)

    /** The window's last place and size ("x,y,width,height,maximized", in window units); empty the first time. */
    var windowBounds: String
        get() = p.getProperty("window", "")
        set(v) = set("window", v)

    /** Programs (exe names) that don't go through Netino. */
    var directApps: List<String>
        get() = p.getProperty("directApps", "").split('|').map { it.trim() }.filter { it.isNotEmpty() }
        set(v) = set("directApps", v.distinct().joinToString("|"))

    /** Programs the VPN is for: all, all but [directApps], or only [vpnApps]. */
    var appMode: AppMode
        get() = p.getProperty("appMode")?.let { m -> AppMode.entries.firstOrNull { it.name == m } } ?: AppMode.BYPASS
        set(v) = set("appMode", v.name)
    /** Programs (exe names) that are the only ones going through Netino, in [AppMode.ONLY]. */
    var vpnApps: List<String>
        get() = list("vpnApps")
        set(v) = set("vpnApps", v.distinct().joinToString("|"))

    /** Connect while one of these programs (exe names) runs. */
    var autoApps: List<String>
        get() = list("autoApps")
        set(v) = set("autoApps", v.distinct().joinToString("|"))
    /** Networks the user trusts (home, work), as [com.netino.vpn.data.NetKey] names them. */
    var trustedNets: List<String>
        get() = list("trustedNets")
        set(v) = set("trustedNets", v.distinct().joinToString("|"))
    var autoOnUntrusted: Boolean
        get() = bool("autoOnUntrusted", false)
        set(v) = set("autoOnUntrusted", v)
    var autoOffTrusted: Boolean
        get() = bool("autoOffTrusted", false)
        set(v) = set("autoOffTrusted", v)

    /** Always-on: never give up reconnecting, and connect when Netino starts. */
    var stayConnected: Boolean
        get() = bool("stayConnected", false)
        set(v) = set("stayConnected", v)

    /** The app lock's password, as a salted hash ([AppLock]); empty = no lock. */
    var lockHash: String
        get() = p.getProperty("lockHash", "")
        set(v) = set("lockHash", v)

    /** Netino's window is left out of screenshots, recordings and screen sharing. */
    private val _hideScreen = MutableStateFlow(bool("hideScreen", false))
    val hideScreenFlow: StateFlow<Boolean> = _hideScreen
    fun setHideScreen(v: Boolean) { _hideScreen.value = v; set("hideScreen", v) }

    /** Erase all data: back to a fresh install, except the language. */
    fun wipe() {
        val lang = p.getProperty("lang")
        p.clear(); lang?.let { p.setProperty("lang", it) }; save()
        _tun.value = false; _hideScreen.value = false; _backupDir.value = defaultBackupDir()
        _textScale.value = 1f; _reduceMotion.value = false; _theme.value = "system"
    }

    /** Windows notifications: connection dropped, server switched, subscription running out, update. */
    var notifications: Boolean
        get() = bool("notifications", true)
        set(v) = set("notifications", v)

    /** Ctrl+Alt+N connects / disconnects from anywhere. */
    var hotkey: Boolean
        get() = bool("hotkey", true)
        set(v) = set("hotkey", v)

    /** The WARP button makes WARP in WARP (two layers: harder to block) or plain WARP (faster). */
    var warpInWarp: Boolean
        get() = bool("warpInWarp", true)
        set(v) = set("warpInWarp", v)

    var connectOnStart: Boolean
        get() = bool("connectOnStart", false)
        set(v) = set("connectOnStart", v)

    /** Closing the window keeps Netino running in the tray (first time a tip says so). */
    var closeToTray: Boolean
        get() = bool("closeToTray", true)
        set(v) = set("closeToTray", v)

    /** Theme: "system", "light", "dark". */
    private val _theme = MutableStateFlow(p.getProperty("theme", "system"))
    val theme: StateFlow<String> = _theme
    fun setThemeMode(v: String) { _theme.value = v; set("theme", v) }

    /** Whether the window is on screen (the live speed updates less often while hidden). */
    @Volatile var windowVisible = true
}

/** Documents\Netino (Windows' Documents folder, even when it has been moved, e.g. to OneDrive). */
private fun defaultBackupDir(): String {
    val docs = runCatching { javax.swing.filechooser.FileSystemView.getFileSystemView().defaultDirectory }.getOrNull()
        ?: File(System.getProperty("user.home"), "Documents")
    return File(docs, "Netino").path
}

/**
 * "fa" when Windows is set to Persian: its display language, or its region format (Persian or Iran, which many
 * keep with an English Windows); otherwise "en".
 */
private fun systemLanguage(): String {
    val locales = listOf(java.util.Locale.getDefault(java.util.Locale.Category.DISPLAY), java.util.Locale.getDefault(java.util.Locale.Category.FORMAT))
    return if (locales.any { it.language == "fa" || it.country == "IR" }) "fa" else "en"
}

/** Persian / English text. */
object L {
    fun t(fa: String, en: String) = if (Prefs.fa) fa else en
}
