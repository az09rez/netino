package com.netino.vpn.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.netino.vpn.R
import com.netino.vpn.ui.MainActivity

/** Short notifications about what Netino did by itself: dropped, reconnected, switched server, data cap reached. */
object Alerts {
    private const val CHANNEL = "alerts"
    /** One notification per subject: a newer one replaces the last. */
    const val CONNECTION = 30
    const val CAP = 31

    fun show(ctx: Context, id: Int, title: String, text: String) {
        val context = ctx.applicationContext
        runCatching {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_DEFAULT).apply {
                // Server names stay off the lock screen; no sound for something that may happen at night
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                setSound(null, null)
            })
            val open = PendingIntent.getActivity(context, id, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            nm.notify(id, Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_netino)
                .setColor(0xFF1A73D9.toInt())
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .build())
        }
    }
}
