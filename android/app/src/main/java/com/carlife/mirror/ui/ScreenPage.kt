package com.carlife.mirror.ui

import android.view.View
import com.carlife.mirror.aa.AaPrefs
import com.carlife.mirror.mirror.DisplayTweaker
import com.carlife.mirror.root.MirrorPrefs

/** 页 2：屏幕与车机。分辨率/DPI/方向/防休眠 + 当前视频几何（只读展示）。 */
class ScreenPage(host: com.carlife.mirror.MainActivity) : Screen(host) {
    override val view: View by lazy {
        val prefs = MirrorPrefs(ctx)
        val aa = AaPrefs(ctx)
        val page = Kit.page(ctx)
        page.addView(Kit.title(ctx, "屏幕与车机"))

        page.addView(Kit.section(ctx, "当前视频几何"))
        page.addView(Kit.row(ctx, "车型预设", aa.carPreset?.toString() ?: "未选"))
        page.addView(Kit.row(ctx, "转码", aa.transcode.toString()))
        page.addView(Kit.row(ctx, "上次镜像", prefs.lastGeometry ?: "从未成功镜像"))

        page.addView(Kit.section(ctx, "锁定主屏"))
        page.addView(Kit.toggle(ctx, "连车自动改分辨率 + 锁横屏", prefs.autoResize) { prefs.autoResize = it })
        page.addView(Kit.toggle(ctx, "断开后还原手机分辨率/方向", prefs.restoreOnDisconnect) { prefs.restoreOnDisconnect = it })
        page.addView(Kit.toggle(ctx, "拆屏专机：防休眠", prefs.keepAwake) { prefs.keepAwake = it })

        page.addView(Kit.section(ctx, "横屏方向"))
        page.addView(Kit.chooser(ctx, "音量键朝上的方向", listOf(
            "90°（默认）" to { prefs.userRotation = 1 },
            "270°（反向）" to { prefs.userRotation = 3 },
        )))
        page.addView(Kit.button(ctx, "立即套用（1920x1080 / 240dpi）") {
            Thread({ DisplayTweaker.applyForCar(ctx, 1920, 1080, 240, prefs.userRotation, prefs.keepAwake) }, "ui-apply-display").start()
        })
        page.addView(Kit.button(ctx, "还原手机原始显示") {
            Thread({ DisplayTweaker.restore(ctx) }, "ui-restore-display").start()
        })
        Kit.scroll(ctx, page)
    }

    override fun onBack(): Boolean { host.showHome(); return true }
}