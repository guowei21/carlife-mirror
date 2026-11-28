package com.carlife.mirror.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.carlife.mirror.BridgeService
import com.carlife.mirror.MainActivity
import com.carlife.mirror.R
import com.carlife.mirror.protocol.CarLifeState

/** 前台服务通知 + 其中的"停止"按钮。 */
object MirrorNotification {
    fun channel(ctx: Context, id: String, title: String) {
        ctx.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(id, title, NotificationManager.IMPORTANCE_LOW))
    }

    fun build(ctx: Context, channelId: String, notifId: Int): Notification {
        val open = PendingIntent.getActivity(
            ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getBroadcast(
            ctx, 2, Intent(ctx, StopReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = CarLifeState.status.ifEmpty { ctx.getString(R.string.mirror_notif_idle) }
        return Notification.Builder(ctx, channelId)
            .setSmallIcon(R.drawable.ic_stat_headswap)
            .setContentTitle(ctx.getString(R.string.app_name))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, ctx.getString(R.string.mirror_notif_stop), stop).build())
            .setOngoing(true)
            .build()
    }
}

class StopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Actions.stopBridge(context)
    }
}