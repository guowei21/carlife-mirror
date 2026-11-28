package com.carlife.mirror.ui

import android.content.Intent
import android.view.View
import android.widget.TextView
import com.carlife.mirror.mirror.MirrorHostLink
import com.carlife.mirror.protocol.AppLog
import com.carlife.mirror.root.DelegatedDesktopAccess

/** 页 4：日志与模块。最近日志、宿主/模块自检、分享。 */
class LogPage(host: com.carlife.mirror.MainActivity) : Screen(host) {
    private var body: TextView? = null
    private var head: TextView? = null

    override val view: View by lazy {
        val page = Kit.page(ctx)
        page.addView(Kit.title(ctx, "日志与模块"))

        page.addView(Kit.section(ctx, "模块 / 宿主"))
        val status = Kit.row(ctx, "模块", "…")
        head = status
        page.addView(status)

        page.addView(Kit.section(ctx, "操作"))
        page.addView(Kit.actions(ctx,
            Kit.button(ctx, "刷新") { refresh() },
            Kit.button(ctx, "自检") { Actions.selfCheck(ctx); refresh() },
        ))
        page.addView(Kit.actions(ctx,
            Kit.button(ctx, "拉起宿主") { Actions.startHost(ctx) },
            Kit.button(ctx, "分享日志") { share() },
            Kit.button(ctx, "清屏") { AppLog.clearRing(); refresh() },
        ))

        page.addView(Kit.section(ctx, "最近 200 行"))
        val text = Kit.text(ctx, "", 12f)
        text.setTextIsSelectable(true)
        body = text
        page.addView(text)
        Kit.scroll(ctx, page)
    }

    override fun onShow() = refresh()

    private fun refresh() {
        val ready = runCatching { DelegatedDesktopAccess.isReady(ctx) }.getOrDefault(false)
        head?.text = "模块：${runCatching { DelegatedDesktopAccess.status(ctx) }.getOrDefault("未知")}\n" +
            "宿主：${if (MirrorHostLink.connected) "已连接" else "未连接"}\n" +
            "日志文件：${AppLog.file?.absolutePath ?: "未初始化"}\n" +
            "isReady=$ready"
        body?.text = AppLog.lastLines().takeLast(200).joinToString("\n").ifEmpty { "（暂无日志）" }
    }

    private fun share() {
        val file = AppLog.file
        val text = AppLog.lastLines().takeLast(400).joinToString("\n")
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
        if (file != null && file.exists()) {
            intent.putExtra(Intent.EXTRA_STREAM, android.net.Uri.fromFile(file))
            intent.setType("text/plain")
        }
        intent.putExtra(Intent.EXTRA_TEXT, text)
        runCatching { ctx.startActivity(Intent.createChooser(intent, "分享日志")) }
    }

    override fun onBack(): Boolean { host.showHome(); return true }
}