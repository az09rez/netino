package com.netino.vpn.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Netino was updated while connected: Android stops the old app without a word, so nothing else brings the VPN back.
 * [ComebackService] notes when the tunnel is up; if it still says so when the new version starts, connect again
 * (with "reconnect by itself" on, the same as after Android kills the app).
 */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val wasUp = ComebackService.wasUp(context)
        ComebackService.forget(context)
        if (!wasUp || XrayVpnService.isRunning) return
        if (!XrayVpnService.mayRestart(context)) return
        VpnController.logText("Updated to a new version while connected: connecting again")
        VpnController.comeBack()
    }
}
