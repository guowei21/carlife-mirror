package com.carlife.mirror.root

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import com.carlife.mirror.protocol.AppLog

/**
 * Автозапуск Root-активации и фонового удержания после разблокировки телефона ([Intent.ACTION_BOOT_COMPLETED])
 * или обновления приложения ([Intent.ACTION_MY_PACKAGE_REPLACED]).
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
                RootAutoActivator.onBoot(context)
            } catch (e: Exception) {
                AppLog.i("BOOT receiver failed: ${e.javaClass.simpleName}: ${e.message}", false)
            } finally {
                pending.finish()
            }
        }, "headswap-boot").apply { isDaemon = true; start() }
    }
}
