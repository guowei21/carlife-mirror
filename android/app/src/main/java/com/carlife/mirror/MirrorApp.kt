package com.carlife.mirror

import android.app.Application
import com.carlife.mirror.protocol.AppLog
import com.carlife.mirror.root.ActivationToken
import com.carlife.mirror.root.RootAutoActivator

/**
 * 进程启动：激活 token 必须先于任何 ManualAccessLauncher 命令存在（激活入口只凭 token 放行）。
 * onCreate 在每个进程都会被调用，token 创建用同步 commit()，所以放到后台线程。
 */
class MirrorApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Thread({
            try {
                ActivationToken(this).current()
            } catch (e: Exception) {
                AppLog.e("激活 token 创建失败", e)
            }
        }, "activation-token").start()
        if (Application.getProcessName() == packageName) {
            AppLog.init(this)
            RootAutoActivator.scheduleAppStart(this) { MainActivity.isForeground }
        }
    }
}