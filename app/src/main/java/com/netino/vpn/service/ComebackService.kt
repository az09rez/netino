package com.netino.vpn.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * Brings the VPN back after Android kills the app. [XrayVpnService] is sticky, but that isn't enough: when the
 * process dies, its TUN goes first, Android's VPN code unbinds the dead service, and the service then no longer
 * counts among those to restart. This one does nothing but exist while the tunnel is up; Android restarts it
 * (with a null intent), and it connects again.
 */
class ComebackService : Service() {

    companion object {
        /** The tunnel is up: be there in case the app gets killed. */
        fun arm(context: Context) = runCatching { context.startService(Intent(context, ComebackService::class.java)) }
        fun disarm(context: Context) = runCatching { context.stopService(Intent(context, ComebackService::class.java)) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) return START_STICKY
        // The VPN service itself may be coming back too: only act if it doesn't
        Handler(Looper.getMainLooper()).postDelayed({
            if (!XrayVpnService.isRunning && !(XrayVpnService.mayRestart(this) && VpnController.comeBack())) stopSelf()
        }, 1_500)
        return START_STICKY
    }
}
