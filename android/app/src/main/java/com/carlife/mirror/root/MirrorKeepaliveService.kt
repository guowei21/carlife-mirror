package com.carlife.mirror.root

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.carlife.mirror.AppLog
import com.carlife.mirror.BridgeService
import com.carlife.mirror.CarLifeStateWire
import com.carlife.mirror.R

/**
 * Quiet foreground service whose only job is to keep the process that owns the mirror host alive
 * between trips.
 *
 * It never touches the CarLife transport itself; [BridgeService] owns sessions. If BridgeService is
 * already in the foreground there is nothing to do and this service stops itself.
 */
class MirrorKeepaliveService : Service() {

    private val main = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            if (BridgeService.alive) {
                stopSelf()
                return
            }
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(CarLifeStateWire.status))
            main.postDelayed(this, REFRESH_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, buildNotification(CarLifeStateWire.status), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        main.removeCallbacks(tick)
        main.postDelayed(tick, REFRESH_MS)
        return START_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        super.onDestroy()
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 61,
            Intent().setClassName(packageName, "com.carlife.mirror.ui.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = Notification.Builder(this, CHANNEL)
            // Framework glyph for the same reason as BridgeService: SystemUI loads it, not us.
            .setSmallIcon(com.carlife.mirror.NotifIcon.framework())
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentIntent(open)
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return b.build()
    }

    companion object {
        const val ACTION_STOP = "com.carlife.mirror.KEEPALIVE_STOP"
        private const val CHANNEL = "keepalive"
        private const val NOTIF_ID = 51
        private const val REFRESH_MS = 15_000L

        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, MirrorKeepaliveService::class.java)) }
                .onFailure { AppLog.i("KEEPALIVE start refused: ${it.javaClass.simpleName}") }
        }

        fun stop(context: Context) {
            runCatching { context.startService(Intent(context, MirrorKeepaliveService::class.java).setAction(ACTION_STOP)) }
        }
    }
}
