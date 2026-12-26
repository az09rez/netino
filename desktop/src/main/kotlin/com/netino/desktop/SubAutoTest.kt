package com.netino.desktop

import com.netino.vpn.core.Pinger
import com.netino.vpn.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * As on Android: after a subscription is updated, its servers are tested for real delay in the background
 * ([com.netino.vpn.data.AppSettings.autoTestSubs]), so the list (sorted by delay) and "fastest" start from fresh
 * results. Not Netino's own list: it comes tested and ordered for the network already.
 */
object SubAutoTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

    /** Set as [Repository.onSubscriptionUpdated]. A newer update of the same subscription replaces a test still running. */
    fun onUpdated(subId: String) {
        if (!Repository.settings.value.autoTestSubs) return
        val sub = Repository.subscriptions.value.firstOrNull { it.id == subId } ?: return
        if (sub.builtIn) return
        jobs.remove(subId)?.cancel()
        jobs[subId] = scope.launch {
            // While a connection is being looked for (or the user's own test runs), those tests come first
            withTimeoutOrNull(120_000) { while (Controller.isSearching) delay(1_000) }
            val list = Repository.servers.value.filter { it.subscriptionId == subId }
            if (list.isEmpty()) return@launch
            Controller.log(L.t("اشتراک «${sub.name}» به‌روز شد: تست ${list.size} سرور", "Subscription \"${sub.name}\" updated: testing its ${list.size} servers"))
            try {
                Pinger.measureAll(list, Repository.settings.value, real = true) { Repository.setPing(it.server.id, it.ms, it.kind) }
            } finally {
                Repository.saveServers()
            }
        }.also { j -> j.invokeOnCompletion { jobs.remove(subId, j) } }
    }
}
