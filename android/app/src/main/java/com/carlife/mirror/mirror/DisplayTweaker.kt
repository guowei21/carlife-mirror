package com.carlife.mirror.mirror

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import com.carlife.mirror.input.DisplayRotationMath
import com.carlife.mirror.protocol.AppLog
import com.carlife.mirror.root.MirrorPrefs
import com.carlife.mirror.root.RootShell

/**
 * 主屏分辨率/横屏/防休眠的开关（方案 §3.3.B）。
 *
 * 优先走 uid 0 宿主 [MirrorHostLink] 执行（这样 App 本身在 KSU 里未授 root 照样稳稳生效）；
 * 仅当宿主未连接时才回退 `RootShell.run`。
 *
 * 尺寸约定：`wm size` 用物理面板自然方向（如小米 12X 竖屏 1080×2400，1280×720 横屏时必须传
 * `720×1280`，再设 `user_rotation=1/3` 才能变真横屏 1280×720）。
 */
internal object DisplayTweaker {
    fun applyForCar(context: Context, outW: Int, outH: Int, density: Int, userRotation: Int, keepAwake: Boolean): Boolean {
        if (outW < 320 || outH < 240) {
            AppLog.i("DISPLAY 目标几何异常 ${outW}x$outH，跳过切换", true)
            return false
        }
        val rot = if (userRotation == 3) 3 else 1
        val dpi = density.coerceIn(120, 640)
        val viaHost = MirrorHostLink.applyDisplay(outW, outH, dpi, rot, keepAwake, context.packageName)
        if (viaHost != null) {
            AppLog.i("DISPLAY 切换(宿主) ${outW}x${outH}@${dpi}dpi rot=$rot keepAwake=$keepAwake ok=$viaHost", true)
            if (viaHost) MirrorPrefs(context).lastGeometry = "${outW}x${outH}@$dpi rot=$rot"
            return viaHost
        }

        val (pw, ph) = physicalPanelSize(context)
        val (wmW, wmH) = DisplayRotationMath.wmSizeForNaturalPanel(pw, ph, outW, outH)
        val script = buildString {
            append("wm size ${wmW}x${wmH}; ")
            append("wm density $dpi; ")
            append("settings put system accelerometer_rotation 0; ")
            append("settings put system user_rotation $rot")
            if (keepAwake) {
                append("; svc power stayon true")
                append("; settings put system screen_off_timeout 2147483647")
                append("; dumpsys deviceidle whitelist +").append(context.packageName)
                append("; am set-standby-bucket ").append(context.packageName).append(" active")
            }
        }
        val r = RootShell.run(script, 20_000)
        val ok = r.exitCode == 0
        AppLog.i(
            "DISPLAY 切换(su) ${wmW}x${wmH}@${dpi}dpi rot=$rot (panel=${pw}x${ph}): " +
                "${RootShell.describe(r)}" + if (ok) "" else "（失败，保持原状）",
            true,
        )
        if (ok) MirrorPrefs(context).lastGeometry = "${outW}x${outH}@$dpi rot=$rot"
        return ok
    }

    fun restore(context: Context): Boolean {
        val viaHost = MirrorHostLink.restoreDisplay()
        if (viaHost != null) {
            AppLog.i("DISPLAY 还原(宿主) ok=$viaHost", true)
            if (viaHost) MirrorPrefs(context).lastGeometry = null
            return viaHost
        }
        val r = RootShell.run(
            "wm size reset; wm density reset; settings put system user_rotation 0; settings put system accelerometer_rotation 1",
            15_000,
        )
        val ok = r.exitCode == 0
        AppLog.i("DISPLAY 还原(su): ${RootShell.describe(r)}", true)
        if (ok) MirrorPrefs(context).lastGeometry = null
        return ok
    }

    fun wake(context: Context) {
        if (!MirrorHostLink.wakeDisplay()) {
            runCatching { RootShell.run("input keyevent 224", 8_000) }
        }
    }

    private fun physicalPanelSize(context: Context): Pair<Int, Int> = runCatching {
        val dm = context.getSystemService(DisplayManager::class.java)
        val mode = dm.getDisplay(Display.DEFAULT_DISPLAY).mode
        mode.physicalWidth to mode.physicalHeight
    }.getOrDefault(1080 to 2400)
}
