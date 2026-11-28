package com.carlife.mirror.root

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.carlife.mirror.AppLog
import com.carlife.mirror.BridgeService
import com.carlife.mirror.RootMaintainer

/**
 * Boot / package-replaced: keep the relay identity alive without the user opening anything.
 *
 * The KSU module already applies no-sleep, the whitelist and the accessibility toggle at boot, so this
 * receiver only has to (1) re-apply the same baseline from the app side as a belt-and-braces measure and
 * (2) start the foreground service so a plugged-in head unit gets a session immediately.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val unlocked = runCatching { context.getSystemService(UserManager::class.java).isUserUnlocked }.getOrDefault(true)
        if (!unlocked) return
        val pending = goAsync()
        Thread({
            try {
                AppLog.init(context)
                AppLog.i("BOOT receiver action=$action")
                RootMaintainer.ensureBaselineSync(context)
                if (RootShell.available()) {
                    BridgeService.start(context)
                } else {
                    AppLog.i("BOOT: no root, service not started from boot")
                }
            } catch (e: Exception) {
                AppLog.i("BOOT receiver failed: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                pending.finish()
            }
        }, "mirror-boot").apply { isDaemon = true; start() }
    }
}
