package com.netino.vpn.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import com.netino.vpn.core.LocalRoutes
import com.netino.vpn.core.NetinoApi
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Single source of truth. All persistence goes through [SecureStore] (encrypted). */
object Repository {

    private lateinit var store: SecureStore
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _servers = MutableStateFlow<List<Server>>(emptyList())
    val servers: StateFlow<List<Server>> = _servers.asStateFlow()

    private val _subs = MutableStateFlow<List<Subscription>>(emptyList())
    val subscriptions: StateFlow<List<Subscription>> = _subs.asStateFlow()

    private val _groups = MutableStateFlow<List<ServerGroup>>(emptyList())
    val groups: StateFlow<List<ServerGroup>> = _groups.asStateFlow()

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _usage = MutableStateFlow<List<DailyUsage>>(emptyList())
    val usage: StateFlow<List<DailyUsage>> = _usage.asStateFlow()

    /** Receives non-fatal storage errors (shown in the live report). */
    var onStorageError: (String) -> Unit = {}
    /** A subscription was fetched and its servers replaced (id). The Android app tests them; see SubAutoTest. */
    var onSubscriptionUpdated: (String) -> Unit = {}

    fun init(context: Context) {
        store = SecureStore(context.applicationContext).also { it.onError = { msg -> onStorageError(msg) } }
        store.read("servers")?.let { _servers.value = runCatching { json.decodeFromString<List<Server>>(it) }.getOrDefault(emptyList()) }
        store.read("subs")?.let { _subs.value = runCatching { json.decodeFromString<List<Subscription>>(it) }.getOrDefault(emptyList()) }
        store.read("settings")?.let { raw ->
            _settings.value = runCatching { json.decodeFromString<AppSettings>(raw) }.getOrDefault(AppSettings())
            // Settings saved before 2.6.0: someone already using the app, who needs no introduction
            if ("introDone" !in raw) _settings.update { it.copy(introDone = true) }
        }
        store.read("usage")?.let { _usage.value = runCatching { json.decodeFromString<List<DailyUsage>>(it) }.getOrDefault(emptyList()) }
        store.read("groups")?.let { _groups.value = runCatching { json.decodeFromString<List<ServerGroup>>(it) }.getOrDefault(emptyList()) }
        ensureBuiltIn()
        // 2.2.0 added WARP servers to "my servers"; they have their own section now
        if (_servers.value.any { it.subscriptionId == null && it.isWarp }) {
            _servers.update { l -> l.map { if (it.subscriptionId == null && it.isWarp) it.copy(subscriptionId = "warp") else it } }
            saveServers()
        }
    }

    private val Server.isWarp get() = protocol == Protocol.WIREGUARD && (name.startsWith("WARP • ") || name.startsWith("WARP in WARP • "))

    // ---------- servers ----------
    fun selectedServer(): Server? = _servers.value.firstOrNull { it.id == _settings.value.selectedServerId }
        ?: _servers.value.firstOrNull()

    fun addServers(list: List<Server>): Int {
        if (list.isEmpty()) return 0
        _servers.update { it + list }
        if (_settings.value.selectedServerId == null) select(list.first().id)
        saveServers()
        return list.size
    }

    /** Called with the servers just deleted and the ones left (e.g. to unregister WARP accounts nothing uses any more). */
    var onServersRemoved: (removed: List<Server>, left: List<Server>) -> Unit = { _, _ -> }

    fun deleteServers(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val set = ids.toSet()
        val removed = _servers.value.filter { it.id in set }
        _servers.update { l -> l.filterNot { it.id in set } }
        saveServers()
        if (removed.isNotEmpty()) onServersRemoved(removed, _servers.value)
        if (_groups.value.any { g -> g.serverIds.any { it in set } }) {
            _groups.update { gs -> gs.map { it.copy(serverIds = it.serverIds - set) } }
            saveGroups()
        }
    }

    fun deleteServer(id: String) {
        val removed = _servers.value.filter { it.id == id }
        _servers.update { l -> l.filterNot { it.id == id } }
        saveServers()
        if (removed.isNotEmpty()) onServersRemoved(removed, _servers.value)
        if (_groups.value.any { id in it.serverIds }) {
            _groups.update { gs -> gs.map { it.copy(serverIds = it.serverIds - id) } }
            saveGroups()
        }
    }

    fun select(id: String) = updateSettings { it.copy(selectedServerId = id) }

    /** In-memory only (called many times in parallel during a test); call [saveServers] once afterwards. */
    fun setPing(id: String, ms: Long, kind: PingKind) {
        _servers.value.firstOrNull { it.id == id }?.let { runCatching { NetinoApi.record(it, ms, kind) } }
        _servers.update { l ->
            l.map {
                if (it.id != id) it
                else if (kind != PingKind.REAL) it.copy(lastPingMs = ms, pingKind = kind)
                else {
                    val v = if (ms > 0) ms.toInt() else -1
                    val net = NetKey.current
                    it.copy(
                        lastPingMs = ms, pingKind = kind,
                        history = (it.history + v).takeLast(HISTORY),
                        historyByNet = it.historyByNet + (net to ((it.historyByNet[net].orEmpty()) + v).takeLast(HISTORY)),
                    )
                }
            }
        }
    }

    private const val HISTORY = 10

    /** The auto fragment test's answer for [id], on the current network (and as the default for others). */
    fun setFragment(id: String, on: Boolean) {
        val net = NetKey.current
        _servers.update { l ->
            l.map { if (it.id == id && (it.fragment != on || it.fragmentByNet[net] != on)) it.copy(fragment = on, fragmentByNet = it.fragmentByNet + (net to on)) else it }
        }
    }

    /** Marks [ids] as behind Cloudflare (keeps the existing marks). */
    fun markCloudflare(ids: Set<String>) {
        _servers.update { l -> l.map { if (it.id in ids && !it.useCleanIp) it.copy(useCleanIp = true) else it } }
        saveServers()
    }

    // ---------- backup ----------
    @kotlinx.serialization.Serializable
    data class Backup(
        val version: Int = 1, val servers: List<Server>, val subscriptions: List<Subscription>,
        val groups: List<ServerGroup>, val settings: AppSettings,
    )

    fun exportBackup(): String = json.encodeToString(Backup(servers = _servers.value, subscriptions = _subs.value, groups = _groups.value, settings = _settings.value))

    /** Replaces everything with the backup's content; returns the number of servers. */
    fun importBackup(text: String): Int {
        val b = json.decodeFromString<Backup>(text)
        _servers.value = b.servers; _subs.value = b.subscriptions; _groups.value = b.groups
        _settings.value = b.settings
        saveServers(); saveSubs(); saveGroups(); store.write("settings", json.encodeToString(_settings.value))
        ensureBuiltIn()
        return b.servers.size
    }

    fun serverLink(s: Server): String = s.link.ifBlank { s.wgConf.orEmpty() }

    fun saveServers() = store.write("servers", json.encodeToString(_servers.value))

    /** Small extra records (e.g. the network report), stored encrypted like everything else. */
    fun readExtra(key: String): String? = store.read(key)
    fun writeExtra(key: String, value: String) = store.write(key, value)

    // ---------- subscriptions ----------
    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followSslRedirects(true)
            .followRedirects(true)
            .build()
    }

    /**
     * Netino's own list, produced by .github/workflows/configs.yml (re-tested every 2 h, new configs daily).
     * Mirrors are tried in order in case one host is filtered.
     */
    const val BUILTIN_SUB_ID = "netino-builtin"
    private val BUILTIN_URLS = listOf(
        "https://raw.githubusercontent.com/az09rez/netino/configs/sub.txt",
        "https://cdn.jsdelivr.net/gh/az09rez/netino@configs/sub.txt",
    )

    private fun ensureBuiltIn() {
        if (_subs.value.any { it.id == BUILTIN_SUB_ID }) return
        _subs.update { listOf(Subscription(id = BUILTIN_SUB_ID, name = "Netino", url = BUILTIN_URLS.first(), updateHours = 1, builtIn = true)) + it }
        saveSubs()
    }

    private fun saveSubs() = store.write("subs", json.encodeToString(_subs.value))

    suspend fun addSubscription(name: String, link: String): Result<Int> {
        // Panels often serve plain http (e.g. on port 2096 / 8000): accepted like other clients do
        val url = link.trim()
        if (url.toHttpUrlOrNull() == null) return Result.failure(SubscriptionError(SubscriptionError.Reason.BAD_URL, url))
        val sub = Subscription(name = name.ifBlank { url.substringAfter("://").substringBefore('/') }, url = url)
        _subs.update { it + sub }
        saveSubs()
        return refreshSubscription(sub.id).onFailure { deleteSubscription(sub.id) }
    }

    /** What a subscription answered: its body and the panel's headers Netino reads. */
    private class Fetched(
        val body: String, val userInfo: String?, val title: String?,
        val supportUrl: String? = null, val webPageUrl: String? = null, val announce: String? = null,
    )

    /**
     * Generic client User-Agents, so panels return the standard link list (some answer an unknown client with
     * an HTML page or another format). No device info is sent.
     */
    private val USER_AGENTS = listOf("v2rayNG/1.10", "v2rayN/7.4", "clash.meta")

    private fun fetch(client: OkHttpClient, url: String, ua: String, hwid: String?): Fetched {
        val req = Request.Builder().url(url).header("User-Agent", ua)
            // Panels that limit devices (Remnawave, Marzban forks) refuse a client without it; only the random id is sent
            .apply { if (hwid != null) header("x-hwid", hwid) }
            .build()
        return client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw SubscriptionError(SubscriptionError.Reason.HTTP, "HTTP ${r.code}", r.code)
            Fetched(r.body?.string().orEmpty(), r.header("subscription-userinfo"), r.header("profile-title"),
                r.header("support-url"), r.header("profile-web-page-url"), r.header("announce"))
        }
    }

    /**
     * Fetches [url] directly, then (if that fails) through the running VPN, then with the TLS ClientHello
     * fragmented: a subscription domain is often filtered while its configs still work. The first answer
     * with configs in it wins; with none, the most telling error is reported.
     */
    private fun fetchAnyRoute(url: String, hwid: String? = null): Fetched {
        var error: SubscriptionError? = null
        var empty: Fetched? = null
        fun attempt(client: OkHttpClient): Fetched? {
            for (ua in USER_AGENTS) {
                val f = try { fetch(client, url, ua, hwid) } catch (e: Exception) {
                    // A specific reason (DNS, certificate, HTTP code) says more than "no answer" from another route
                    val se = SubscriptionError.from(e)
                    if (error?.reason.let { it == null || it == SubscriptionError.Reason.BLOCKED }) error = se
                    return null
                }
                if (LinkParser.parseMany(f.body).isNotEmpty()) return f
                if (empty == null) empty = f
            }
            return null
        }
        attempt(http)?.let { return it }
        LocalRoutes.tunnel()?.let { ep -> attempt(LocalRoutes.via(http, ep)) }?.let { return it }
        if (url.startsWith("https://", ignoreCase = true)) LocalRoutes.withFragmentCore { ep -> attempt(LocalRoutes.via(http, ep)) }?.let { return it }
        empty?.let { return it }
        throw SubscriptionError.from(error)
    }

    /** `upload=1; download=2; total=3; expire=4` -> map. */
    private fun parseUserInfo(h: String): Map<String, Long> = h.split(';').mapNotNull { part ->
        val k = part.substringBefore('=').trim().lowercase()
        part.substringAfter('=', "").trim().toDoubleOrNull()?.let { k to it.toLong() }
    }.toMap()

    private fun profileTitle(h: String?): String? {
        val t = h?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (t.startsWith("base64:")) LinkParser.decodeBase64(t.removePrefix("base64:"))?.trim() else t
    }


    suspend fun refreshSubscription(id: String): Result<Int> = withContext(Dispatchers.IO) {
        val sub = _subs.value.firstOrNull { it.id == id } ?: return@withContext Result.failure(NoSuchElementException())
        runCatching {
            // The free list: Netino's own domain first (ordered for this ISP), then GitHub and its mirror
            val urls = if (sub.builtIn) { NetinoApi.discover(); listOfNotNull(NetinoApi.subUrl()) + BUILTIN_URLS } else listOf(sub.url)
            // Netino's own list needs no device id; any other gets its random one, kept from now on
            val hwid = if (sub.builtIn) null else sub.hwid.ifBlank { java.util.UUID.randomUUID().toString().replace("-", "") }
            if (hwid != null && hwid != sub.hwid) { _subs.update { l -> l.map { if (it.id == id) it.copy(hwid = hwid) else it } }; saveSubs() }
            var error: Throwable? = null
            var fetched: Fetched? = null
            for (u in urls) {
                fetched = runCatching { fetchAnyRoute(u, hwid) }.onFailure { error = it }.getOrNull()
                if (fetched != null) break
            }
            val f = fetched ?: throw (error ?: SubscriptionError(SubscriptionError.Reason.OTHER, "fetch failed"))
            val parsed = LinkParser.parseMany(f.body, sub.id)
            if (parsed.isEmpty()) throw SubscriptionError(SubscriptionError.Reason.EMPTY, f.body.take(80))
            // Same link as before keeps its id and last ping, so sorting and the selection survive an update
            val old = _servers.value.filter { it.subscriptionId == sub.id }.groupBy { serverLink(it) }
                .mapValues { it.value.toMutableList() }.toMutableMap()
            val merged = parsed.map { p ->
                old[serverLink(p)]?.removeFirstOrNull()?.let { o -> p.copy(id = o.id, lastPingMs = o.lastPingMs, pingKind = o.pingKind, history = o.history,
                    historyByNet = o.historyByNet, fragment = o.fragment, fragmentByNet = o.fragmentByNet, useCleanIp = o.useCleanIp) } ?: p
            }
            _servers.update { l -> l.filterNot { it.subscriptionId == sub.id } + merged }
            saveServers()
            val info = f.userInfo?.let(::parseUserInfo).orEmpty()
            _subs.update { l ->
                l.map {
                    if (it.id != id) it
                    else it.copy(
                        lastUpdated = System.currentTimeMillis(),
                        upload = info["upload"] ?: 0, download = info["download"] ?: 0,
                        total = info["total"] ?: 0, expire = info["expire"] ?: 0,
                        // A panel title replaces only the automatic host-name label
                        name = profileTitle(f.title)?.takeIf { _ -> !it.builtIn && it.name == it.url.substringAfter("://").substringBefore('/') } ?: it.name,
                        // Only for lists the user added: Netino's own has nothing to sell or support
                        supportUrl = if (it.builtIn) "" else PanelHeaders.link(f.supportUrl),
                        webPageUrl = if (it.builtIn) "" else PanelHeaders.link(f.webPageUrl),
                        announce = if (it.builtIn) "" else PanelHeaders.announce(f.announce),
                    )
                }
            }
            saveSubs()
            if (_servers.value.none { it.id == _settings.value.selectedServerId }) select(merged.first().id)
            runCatching { onSubscriptionUpdated(id) }
            merged.size
        }
    }

    suspend fun refreshAllSubscriptions() = _subs.value.forEach { refreshSubscription(it.id) }

    /** Subscriptions whose auto-update period has elapsed (used by the background worker and app start). */
    suspend fun refreshDueSubscriptions() = _subs.value.filter { it.isDue() }.forEach { refreshSubscription(it.id) }

    fun setSubscriptionInterval(id: String, hours: Int) {
        _subs.update { l -> l.map { if (it.id == id) it.copy(updateHours = hours) else it } }
        saveSubs()
    }

    fun deleteSubscription(id: String) {
        if (_subs.value.any { it.id == id && it.builtIn }) return
        _subs.update { l -> l.filterNot { it.id == id } }
        _servers.update { l -> l.filterNot { it.subscriptionId == id } }
        saveSubs()
        saveServers()
    }

    // ---------- custom groups ----------
    private fun saveGroups() = store.write("groups", json.encodeToString(_groups.value))

    fun createGroup(name: String, serverIds: List<String> = emptyList()): ServerGroup {
        val g = ServerGroup(name = name.trim(), serverIds = serverIds.distinct())
        _groups.update { it + g }
        saveGroups()
        return g
    }

    fun renameGroup(id: String, name: String) {
        _groups.update { gs -> gs.map { if (it.id == id) it.copy(name = name.trim()) else it } }
        saveGroups()
    }

    fun deleteGroup(id: String) {
        _groups.update { gs -> gs.filterNot { it.id == id } }
        saveGroups()
    }

    fun setInGroup(groupId: String, serverId: String, member: Boolean) {
        _groups.update { gs ->
            gs.map { g ->
                if (g.id != groupId) g
                else g.copy(serverIds = if (member) (g.serverIds + serverId).distinct() else g.serverIds - serverId)
            }
        }
        saveGroups()
    }

    /** Servers of a group, in the group's order (ids of deleted servers are skipped). */
    fun groupServers(g: ServerGroup, all: List<Server> = _servers.value): List<Server> {
        val byId = all.associateBy { it.id }
        return g.serverIds.mapNotNull { byId[it] }
    }

    /** Display name of a scope key ("all", "manual", "sub:<id>", "group:<id>"), or null for the built-in labels. */
    fun scopeName(scope: String): String? = when {
        scope.startsWith("sub:") -> _subs.value.firstOrNull { it.id == scope.removePrefix("sub:") }?.takeIf { !it.builtIn }?.name
        scope.startsWith("group:") -> _groups.value.firstOrNull { it.id == scope.removePrefix("group:") }?.name
        else -> null
    }

    /** Candidates for "connect to fastest" according to [AppSettings.fastestScope]. */
    fun fastestCandidates(scope: String = _settings.value.fastestScope): List<Server> {
        val all = _servers.value
        return when {
            scope == "manual" -> all.filter { it.subscriptionId == null }
            scope.startsWith("sub:") -> all.filter { it.subscriptionId == scope.removePrefix("sub:") }
            scope.startsWith("group:") -> _groups.value.firstOrNull { it.id == scope.removePrefix("group:") }?.let { groupServers(it, all) }
            else -> null
        }?.takeIf { it.isNotEmpty() } ?: all
    }

    fun toggleCollapsed(key: String) = updateSettings {
        it.copy(collapsed = if (key in it.collapsed) it.collapsed - key else it.collapsed + key)
    }

    fun toggleFavorite(id: String) = updateSettings {
        it.copy(favorites = if (id in it.favorites) it.favorites - id else it.favorites + id)
    }

    // ---------- settings ----------
    fun updateSettings(block: (AppSettings) -> AppSettings) {
        _settings.update(block)
        store.write("settings", json.encodeToString(_settings.value))
    }

    // ---------- usage ----------
    fun addUsage(day: String, rx: Long, tx: Long) {
        _usage.update { list ->
            val existing = list.firstOrNull { it.day == day }
            val updated = if (existing == null) list + DailyUsage(day, rx, tx)
            else list.map { if (it.day == day) it.copy(rx = it.rx + rx, tx = it.tx + tx) else it }
            updated.takeLast(31)
        }
    }

    fun persistUsage() = store.write("usage", json.encodeToString(_usage.value))

    /** Panic button: delete every config, key and statistic. */
    fun wipeEverything() {
        store.wipeAll()
        _servers.value = emptyList(); _subs.value = emptyList(); _groups.value = emptyList()
        _settings.value = AppSettings(); _usage.value = emptyList()
        ensureBuiltIn()
    }
}

/** Why a subscription couldn't be fetched, so the message can say what to do about it. */
class SubscriptionError(val reason: Reason, detail: String, val code: Int = 0, cause: Throwable? = null) : Exception(detail, cause) {
    enum class Reason {
        BAD_URL,   // not an http(s) link
        DNS,       // the name isn't found (mistyped, or filtered by DNS)
        BLOCKED,   // no answer / connection reset (down, or filtered)
        TLS,       // certificate not trusted (self-signed, expired, incomplete chain)
        HTTP,      // the server answered with an error code
        EMPTY,     // answered, but no configs in it (expired, out of traffic, wrong link)
        OTHER,
    }

    companion object {
        fun from(e: Throwable?): SubscriptionError = when {
            e is SubscriptionError -> e
            e == null -> SubscriptionError(Reason.OTHER, "fetch failed")
            e.chain().any { it is java.net.UnknownHostException } -> SubscriptionError(Reason.DNS, e.message.orEmpty(), cause = e)
            e.chain().any { it is javax.net.ssl.SSLPeerUnverifiedException || it is java.security.cert.CertificateException ||
                it is java.security.cert.CertPathValidatorException } ->
                SubscriptionError(Reason.TLS, e.message.orEmpty(), cause = e)
            e is java.io.IOException -> SubscriptionError(Reason.BLOCKED, e.message.orEmpty(), cause = e)
            else -> SubscriptionError(Reason.OTHER, e.message ?: e.javaClass.simpleName, cause = e)
        }

        private fun Throwable.chain() = generateSequence(this) { it.cause }.take(8)
    }
}
