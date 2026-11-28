package com.carlife.mirror.mirror

import android.content.Context
import com.carlife.mirror.protocol.AppLog
import com.carlife.mirror.root.MirrorPrefs
import com.carlife.mirror.root.RootShell

/**
 * 主屏分辨率/横屏/防休眠的开关（方案 §3.3.B）。
 *
 * 全部走一次 `su -c`（一条脚本）：su 管理器只在第一次问权限，逐条调用会反复弹窗。
 * 断线还原与拆分开关都在 [MirrorPrefs]；`wm size reset` 是唯一可靠的还原方式。
 *
 * 尺寸约定：内容帧是横屏 [outW] × [outH]；`wm size` 用的是**自然方向**的尺寸，
 * 所以传长边×短边，再由 `user_rotation` 把逻辑方向摆成横屏。
 */
internal object DisplayTweaker {
    /** 连上车机后套用车机分辨率 + 横屏 + 防休眠。返回 false 表示 root 不可用。 */
    fun applyForCar(context: Context, outW: Int, outH: Int, density: Int, userRotation: Int, keepAwake: Boolean): Boolean {
        if (outW < 320 || outH < 240) {
            AppLog.i("DISPLAY 目标几何异常 ${outW}x$outH，跳过切换", true)
            return false
        }
        val longSide = maxOf(outW, outH)
        val shortSide = minOf(outW, outH)
        val dpi = density.coerceIn(120, 640)
        val rot = if (userRotation == 3) 3 else 1
        val script = buildString {
            append("wm size ${longSide}x${shortSide}; ")
            append("wm density $dpi; ")
            append("settings put system accelerometer_rotation 0; ")
            append("settings put system user_rotation $rot; ")
            if (keepAwake) {
                append("svc power stayon usb; ")
                append("settings put system screen_off_timeout 2147483647; ")
                append("dumpsys deviceidle whitelist +").append(context.packageName).append("; ")
                append("am set-standby-bucket ").append(context.packageName).append(" active")
            }
        }
        val r = RootShell.run(script, 20_000)
        val ok = r.exitCode == 0
        AppLog.i(
            "DISPLAY 切换 ${longSide}x${shortSide}@${dpi}dpi rot=$rot keepAwake=$keepAwake: " +
                "${RootShell.describe(r)}" + if (ok) "" else "（失败，保持原状）",
            true,
        )
        if (ok) MirrorPrefs(context).lastGeometry = "${outW}x${outH}@$dpi rot=$rot"
        return ok
    }

    /** 断开后还原：分辨率、密度、自动旋转。 */
    fun restore(context: Context): Boolean {
        val r = RootShell.run("wm size reset; wm density reset; settings put system accelerometer_rotation 1", 15_000)
        val ok = r.exitCode == 0
        AppLog.i("DISPLAY 还原手机原始分辨率/密度/自动旋转: ${RootShell.describe(r)}", true)
        if (ok) MirrorPrefs(context).lastGeometry = null
        return ok
    }

    /** 车机握手要求唤醒时调用：熄屏状态下逻辑屏被叫醒，镜像才有内容。 */
    fun wake(context: Context) {
        runCatching { RootShell.run("input keyevent 224", 8_000) } // KEYCODE_WAKEUP
    }
}
