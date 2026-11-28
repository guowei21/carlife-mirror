package com.carlife.mirror.ui

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.carlife.mirror.mirror.MirrorHostLink
import com.carlife.mirror.protocol.CarLifeState
import com.carlife.mirror.root.DelegatedDesktopAccess
import com.carlife.mirror.root.DexState
import com.carlife.mirror.root.MirrorPrefs

/** 页 1：状态与连接。就绪灯 + 连接状态 + 启停 + 去其它页的入口。 */
class HomeScreen(host: com.carlife.mirror.MainActivity) : Screen(host) {
    private val rows = LinkedHashMap<String, TextView>()
    private val lights = LinkedHashMap<String, TextView>()

    override val view: View by lazy {
        val page = Kit.page(ctx)
        page.addView(Kit.title(ctx, "状态与连接"))

        page.addView(Kit.section(ctx, "就绪灯"))
        for (name in listOf("激活", "root 宿主", "音频回环", "旋钮焦点框")) {
            val row = Kit.row(ctx, name, "…")
            lights[name] = row
            page.addView(row)
        }

        page.addView(Kit.section(ctx, "连接"))
        for (name in listOf("配件", "状态", "无线", "协议", "视频", "触摸", "镜像源")) {
            val row = Kit.row(ctx, name, "-")
            rows[name] = row
            page.addView(row)
        }

        page.addView(Kit.section(ctx, "操作"))
        page.addView(Kit.actions(ctx,
            Kit.button(ctx, "扫描 USB") { Actions.scan(ctx, "界面") },
            Kit.button(ctx, "启动") { Actions.startBridge(ctx) },
            Kit.button(ctx, "停止") { Actions.stopBridge(ctx) },
        ))
        page.addView(Kit.actions(ctx,
            Kit.button(ctx, "拉起宿主") { Actions.startHost(ctx) },
            Kit.button(ctx, "唤醒主屏") { Actions.wake(ctx) },
        ))
        page.addView(Kit.section(ctx, "设置"))
        page.addView(Kit.button(ctx, "屏幕与车机") { host.showScreen() })
        page.addView(Kit.button(ctx, "旋钮与按键") { host.showKeys() })
        page.addView(Kit.button(ctx, "日志与模块") { host.showLog() })
        Kit.scroll(ctx, page)
    }

    override fun tick() {
        val access = runCatching { DelegatedDesktopAccess.isReady(ctx) }.getOrDefault(false)
        lights["激活"]?.text = "激活：${if (access) "就绪" else runCatching { DelegatedDesktopAccess.status(ctx) }.getOrDefault("未知")}"
        lights["root 宿主"]?.text = "root 宿主：${if (MirrorHostLink.connected) "已连接" else "未连接"}"
        val audio = runCatching { com.carlife.mirror.audio.DesktopAudioState.running }.getOrDefault(false)
        lights["音频回环"]?.text = "音频回环：${if (audio) "采集中" else "空闲"}"
        lights["旋钮焦点框"]?.text = "旋钮焦点框：${if (MirrorPrefs(ctx).knobEnabled) "已启用" else "关闭"}"

        rows["配件"]?.text = "配件：${CarLifeState.accessory}"
        rows["状态"]?.text = "状态：${CarLifeState.status}"
        rows["无线"]?.text = "无线：${CarLifeState.wireless ?: "未启用"}"
        rows["协议"]?.text = "协议：${CarLifeState.protocol}"
        rows["视频"]?.text = "视频：${CarLifeState.video}"
        rows["触摸"]?.text = "触摸：${CarLifeState.touch}"
        rows["镜像源"]?.text = "镜像源：${DexState.status}${DexState.error?.let { " · 错误 $it" } ?: ""}"
    }

    override fun onShow() = tick()
}