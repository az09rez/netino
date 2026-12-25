package com.netino.vpn.service

import com.netino.vpn.core.Pinger
import com.netino.vpn.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * After a subscription is updated, its servers are tested for real delay in the background ([AppSettings.autoTestSubs]),
 * so the list (sorted by delay by default) and "fastest" start from fresh results instead of the previous ones.
 * Not Netino's own list: it comes tested and ordered for the network already, and updates every hour.
 */
object SubAutoTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

    /** Set as [Repository.onSubscriptionUpdated]. A newer update of the same subscription replaces a test still running. */
    fun onUpdated(subId: String) {
        val s = Repository.settings.value
        if (!s.autoTestSubs) return
        val sub = Repository.subscriptions.value.firstOrNull { it.id == subId } ?: return
        if (sub.builtIn) return
        jobs.remove(subId)?.cancel()
        jobs[subId] = scope.launch {
            // While a connection is being looked for, its own tests come first
            withTimeoutOrNull(120_000) { while (VpnController.isSearching) delay(1_000) }
            val list = Repository.servers.value.filter { it.subscriptionId == subId }
            if (list.isEmpty()) return@launch
            VpnController.logText("Subscription \"${sub.name}\" updated: testing its ${list.size} servers")
            try {
                Pinger.measureAll(list, Repository.settings.value, real = true) {
                    Repository.setPing(it.server.id, it.ms, it.kind); VpnController.reportTestError(it)
                }
            } finally {
                Repository.saveServers()
            }
        }.also { j -> j.invokeOnCompletion { jobs.remove(subId, j) } }
    }

    /** The background worker waits for the tests it started, so Android doesn't end them halfway. */
    suspend fun join() = jobs.values.toList().joinAll()
}
