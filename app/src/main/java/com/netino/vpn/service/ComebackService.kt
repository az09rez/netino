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
        fun arm(context: Context) = runCatching {
            mark(context, true)
            context.startService(Intent(context, ComebackService::class.java))
        }
        fun disarm(context: Context) = runCatching {
            mark(context, false)
            context.stopService(Intent(context, ComebackService::class.java))
        }

        // An app update stops the process with no callback, so this note outlives it: UpdateReceiver reads it
        private fun prefs(context: Context) = context.getSharedPreferences("comeback", Context.MODE_PRIVATE)
        private fun mark(context: Context, up: Boolean) { prefs(context).edit().putBoolean("up", up).commit() }
        /** The tunnel was up (with reconnect on) when the app last stopped. */
        fun wasUp(context: Context) = prefs(context).getBoolean("up", false)
        fun forget(context: Context) = mark(context, false)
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
