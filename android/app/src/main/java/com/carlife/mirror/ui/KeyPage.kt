package com.carlife.mirror.ui

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.view.View
import com.carlife.mirror.root.MirrorPrefs

/** 页 3：旋钮与按键。NAVI/MUSIC 绑定、HOME 双击、双指调音量、焦点框。 */
class KeyPage(host: com.carlife.mirror.MainActivity) : Screen(host) {
    override val view: View by lazy {
        val prefs = MirrorPrefs(ctx)
        val page = Kit.page(ctx)
        page.addView(Kit.title(ctx, "旋钮与按键"))

        page.addView(Kit.section(ctx, "车机功能键"))
        page.addView(Kit.row(ctx, "NAVI 键", prefs.navPackage ?: "未绑定"))
        page.addView(Kit.button(ctx, "选择导航 App") { pick(prefs, isNav = true) })
        page.addView(Kit.row(ctx, "MUSIC 键", prefs.musicPackage ?: "未绑定"))
        page.addView(Kit.button(ctx, "选择音乐 App") { pick(prefs, isNav = false) })

        page.addView(Kit.section(ctx, "HOME 键"))
        page.addView(Kit.toggle(ctx, "700 ms 内双击回退车机原厂菜单", prefs.doubleHomeToCarMenu) {
            prefs.doubleHomeToCarMenu = it
        })

        page.addView(Kit.section(ctx, "触控手势"))
        page.addView(Kit.toggle(ctx, "右缘双指上下滑调音量", prefs.volumeSwipe) { prefs.volumeSwipe = it })

        page.addView(Kit.section(ctx, "无障碍旋钮焦点框"))
        page.addView(Kit.toggle(ctx, "启用焦点框", prefs.knobEnabled) { prefs.knobEnabled = it })
        page.addView(Kit.row(ctx, "闲置隐藏", "${prefs.knobHideMs} ms"))
        page.addView(Kit.actions(ctx,
            Kit.button(ctx, "4 秒") { prefs.knobHideMs = 4000 },
            Kit.button(ctx, "8 秒") { prefs.knobHideMs = 8000 },
            Kit.button(ctx, "15 秒") { prefs.knobHideMs = 15000 },
        ))
        Kit.scroll(ctx, page)
    }

    private fun pick(prefs: MirrorPrefs, isNav: Boolean) {
        val apps = launcherApps(ctx)
        if (apps.isEmpty()) {
            AlertDialog.Builder(ctx).setMessage("没有可启动的应用").setPositiveButton("好", null).show()
            return
        }
        val names = apps.map { it.second }.toTypedArray()
        AlertDialog.Builder(ctx)
            .setTitle(if (isNav) "选择导航 App" else "选择音乐 App")
            .setItems(names) { _, index ->
                val pkg = apps[index].first
                if (isNav) prefs.navPackage = pkg else prefs.musicPackage = pkg
                host.showKeys()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun launcherApps(context: Context): List<Pair<String, String>> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
        return resolved.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            pkg to runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg)
        }.distinctBy { it.first }.sortedBy { it.second }
    }

    override fun onBack(): Boolean { host.showHome(); return true }
}