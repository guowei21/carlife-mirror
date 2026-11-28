package com.carlife.mirror.ui

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import com.carlife.mirror.BridgeService
import com.carlife.mirror.MainActivity
import com.carlife.mirror.aa.TranscodeSelfCheck
import com.carlife.mirror.mirror.DisplayTweaker
import com.carlife.mirror.mirror.MirrorHostLauncher
import com.carlife.mirror.mirror.MirrorHostLink
import com.carlife.mirror.protocol.AppLog
import com.carlife.mirror.protocol.CarLifeState

/** UI → 服务/宿主的动作封装，界面里只调这里。 */
object Actions {
    /** 扫描 USB 配件：有就申请权限（没权限时）或直接起服务。 */
    fun scan(ctx: Context, reason: String) {
        val usb = ctx.getSystemService(UsbManager::class.java)
        AppLog.i("扫描（$reason）")
        val list = usb.accessoryList
        if (list.isNullOrEmpty()) {
            CarLifeState.accessory = "未连接"
            CarLifeState.status = "等待配件"
            AppLog.i("没有配件（list=${if (list == null) "null" else "空"}）")
            return
        }
        val acc = list[0]
        CarLifeState.accessory = MainActivity.describe(acc)
        if (usb.hasPermission(acc)) startBridge(ctx) else requestPermission(ctx, usb, acc)
    }

    private fun requestPermission(ctx: Context, usb: UsbManager, acc: android.hardware.usb.UsbAccessory) {
        AppLog.i("申请配件权限")
        val pi = PendingIntent.getBroadcast(
            ctx, 0, Intent(MainActivity.ACTION_PERMISSION).setPackage(ctx.packageName),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        usb.requestPermission(acc, pi)
    }

    fun startBridge(ctx: Context) {
        AppLog.i("启动服务")
        ctx.startForegroundService(Intent(ctx, BridgeService::class.java))
    }

    fun resumeAttachedUsbIfPermitted(ctx: Context) {
        if (CarLifeState.running) return
        val usb = ctx.getSystemService(UsbManager::class.java)
        val acc = usb.accessoryList?.firstOrNull() ?: return
        if (!usb.hasPermission(acc)) return
        AppLog.i("USB 已授权且已连接，激活后自动起服务")
        startBridge(ctx)
    }

    fun stopBridge(ctx: Context) {
        AppLog.i("停止")
        ctx.startForegroundService(Intent(ctx, BridgeService::class.java).setAction(BridgeService.ACTION_STOP))
    }

    fun transcodeTest(ctx: Context, opts: String) = TranscodeSelfCheck.run(ctx, opts)

    /** 手动拉起 root 宿主（诊断用）。 */
    fun startHost(ctx: Context) {
        Thread({ MirrorHostLauncher.ensureStarted(ctx, 15_000) }, "ui-host-start").start()
    }

    /** 手动唤醒主屏（拆屏专机熄屏后叫醒）。 */
    fun wake(ctx: Context) {
        Thread({ DisplayTweaker.wake(ctx) }, "ui-wake").start()
    }

    /** 一次自检：宿主状态 + 当前几何 + 触摸设备，写进日志页。 */
    fun selfCheck(ctx: Context) {
        AppLog.i("自检 宿主连接=${MirrorHostLink.connected}", true)
        MirrorHostLink.logStatus()
        AppLog.i("自检 宿主错误=${MirrorHostLink.lastError().ifEmpty { "无" }}", true)
    }
}