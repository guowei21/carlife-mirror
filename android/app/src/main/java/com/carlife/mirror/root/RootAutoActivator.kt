package com.carlife.mirror.root

import com.carlife.mirror.root.ManualAccessPolicy

import android.content.Context
import com.carlife.mirror.protocol.AppLog

/**
 * root 自动激活：开机、应用启动、以及桥接需要权限时，用一次 `su -c` 把主进程拉起来并 adopt 权限。
 *
 * 原来这里还要管手机端无线调试配对、VDM 宿主重启等待等一堆分支；主屏镜像方案只走 root + KSU，
 * 所以收敛成"一条命令、一个去重标记、一个 USB 续跑标记"。
 */
object RootAutoActivator {
    @Volatile private var dispatching = false
    @Volatile private var doneThisProcess = false

    /** 应用启动后延迟跑一次；[isForeground] 为 true 时说明用户正开着界面，避免抢 su 提示。 */
    fun scheduleAppStart(ctx: Context, isForeground: () -> Boolean = { false }) {
        if (doneThisProcess) return
        Thread({
            Thread.sleep(if (isForeground()) 8_000 else 2_000)
            dispatch(ctx, "app-start")
        }, "root-auto-start").start()
    }

    fun onBoot(ctx: Context) {
        Thread({
            Thread.sleep(5_000)
            dispatch(ctx, "boot")
        }, "root-auto-boot").start()
    }

    /** 只刷后台白名单，不跑激活。KeepaliveService 启动时用。 */
    fun applyWhitelistAsync(ctx: Context) {
        Thread({
            runCatching {
                val pkg = ctx.packageName
                val cmd = "dumpsys deviceidle whitelist +$pkg >/dev/null 2>&1 || true; " +
                    "cmd appops set $pkg RUN_IN_BACKGROUND allow >/dev/null 2>&1 || true; " +
                    "cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 || true; " +
                    "cmd appops set $pkg START_FOREGROUND allow >/dev/null 2>&1 || true; " +
                    "am set-standby-bucket $pkg active >/dev/null 2>&1 || true"
                RootShell.run(cmd, 15_000)
            }
        }, "root-auto-whitelist").start()
    }

    /** 立即激活一次，跳过去重标记（服务被系统粘性重启时用）。 */
    fun dispatchDirectlyAsync(ctx: Context, why: String) {
        Thread({
            doneThisProcess = false
            dispatch(ctx, why)
        }, "root-auto-direct").start()
    }

    /** 桥接发现权限不在了：立刻补一次（用户刚插上车机，宁可多一次 su）。 */
    fun onBridgeNeedsActivation(ctx: Context) {
        Thread({ dispatch(ctx, "bridge") }, "root-auto-bridge").start()
    }

    private fun dispatch(ctx: Context, why: String) {
        if (dispatching) return
        dispatching = true
        try {
            if (DelegatedDesktopAccess.isReady(ctx) && com.carlife.mirror.mirror.MirrorHostLink.connected) {
                AppLog.i("ROOT 自动激活($why): 已就绪，跳过", false)
                return
            }
            val apk = ctx.applicationInfo.sourceDir
            val pkg = ctx.packageName
            val cmd = buildString {
                // 一次性脚本：白名单 + 启动宿主 + am instrument 提权
                append("dumpsys deviceidle whitelist +$pkg >/dev/null 2>&1 || true; ")
                append("cmd appops set $pkg RUN_IN_BACKGROUND allow >/dev/null 2>&1 || true; ")
                append(RootHostPolicy.rootStartCommand(apk, pkg, android.os.Process.myPid()))
                append("; ")
                val options = ManualAccessPolicy.Options(true, false, pkg, ActivationToken(ctx).current(), false, true)
                append(ManualAccessPolicy.launchCommand(options))
            }
            val r = RootShell.run(cmd, RootShell.ACTIVATE_TIMEOUT_MS)
            AppLog.i("ROOT 自动激活($why): ${RootShell.describe(r)}", true)
            if (r.exitCode == 0) doneThisProcess = true
        } catch (e: Exception) {
            AppLog.e("ROOT 自动激活($why) 失败", e)
        } finally {
            dispatching = false
        }
    }

    // --- USB 续跑标记：激活期间拔插过的车机，激活完成后自动重连一次 ---

    fun markPendingUsbResume(ctx: Context) {
        ctx.getSharedPreferences("mirror", Context.MODE_PRIVATE).edit().putBoolean("usb_resume", true).apply()
    }

    fun consumePendingUsbResume(ctx: Context): Boolean {
        val sp = ctx.getSharedPreferences("mirror", Context.MODE_PRIVATE)
        val pending = sp.getBoolean("usb_resume", false)
        if (pending) sp.edit().putBoolean("usb_resume", false).apply()
        return pending
    }
}