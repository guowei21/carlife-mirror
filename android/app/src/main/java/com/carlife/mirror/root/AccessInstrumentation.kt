package com.carlife.mirror.root

import com.carlife.mirror.root.ManualAccessPolicy

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.Context
import android.os.Build
import android.os.Bundle

import android.os.SystemClock
import com.carlife.mirror.protocol.AppLog

/**
 * `am instrument` 一次性提权入口（保留自原 `DelegatedDesktopInstrumentation`，砍到只做必要的事）。
 *
 * 为什么还需要它：主屏镜像里的"抓屏 + 触摸"在 root 宿主里做，但**音频回录与媒体元数据**必须是主进程的
 * 权限（`CAPTURE_AUDIO_OUTPUT`、`MODIFY_AUDIO_ROUTING`、`MEDIA_CONTENT_CONTROL`、`INJECT_EVENTS`），
 * 只有 `UiAutomation` 的 adoption 能在不改系统的情况下给到。
 *
 * 判定：token 必须与磁盘上的激活 token 一致，核对在 adopt 之前 —— 不做这一步等于把 adopt 开放给任何
 * 能调 `am instrument` 的进程。
 */
class AccessInstrumentation : Instrumentation() {
    private var args: Bundle = Bundle()

    override fun onCreate(arguments: Bundle?) {
        args = arguments ?: Bundle()
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val token = args.getString(ManualAccessPolicy.TOKEN_ARGUMENT)
        val ctx = targetContext
        val expected = runCatching { ActivationToken(ctx).current() }.getOrNull()
        if (expected == null || token == null || token != expected) {
            super.sendStatus(2, Bundle().apply { putString(REPORT_KEY, "token 不匹配，拒绝提权") })
            super.finish(2, Bundle())
            return
        }
        val result = Bundle()
        try {
            adoptPermissions(ctx)
            DelegatedDesktopAccess.activatedViaRoot = false
            DelegatedDesktopAccess.markAdopted()
            result.putString(REPORT_KEY, "ready uid=${android.os.Process.myUid()} sdk=${Build.VERSION.SDK_INT}")
            AppLog.init(ctx)
            AppLog.i("ACTIVATE 提权完成，主进程保持常驻", true)
            // 激活后立刻尝试把 root 宿主拉起来，会话就不必等第一次镜像请求。
            com.carlife.mirror.mirror.MirrorHostLauncher.ensureStarted(ctx, 12_000)
            KeepaliveService.sync(ctx)
            super.sendStatus(1, result)
        } catch (e: Exception) {
            result.putString(REPORT_KEY, "提权失败: ${e.javaClass.simpleName}: ${e.message}")
            AppLog.e("ACTIVATE 提权失败", e)
            super.sendStatus(2, result)
        }
        super.finish(Activity.RESULT_OK, result)
    }

    /** 只 adopt 主进程真正需要的四项；不碰显示、不碰任务管理。 */
    private fun adoptPermissions(ctx: Context) {
        val automation: UiAutomation = uiAutomation
        for (permission in PERMISSIONS) {
            runCatching { automation.adoptShellPermissionIdentity(permission) }
                .onFailure { AppLog.i("ACTIVATE adopt $permission 失败: ${it.javaClass.simpleName}", false) }
        }
        // adopt 是"就近身份"式：一次 adopt 多个后必须整批归还，这里不归还 —— 主进程要长期持有。
        AppLog.i("ACTIVATE adopt ${PERMISSIONS.size} 项权限", false)
        ctx.getExternalFilesDir(null) // 触发存储目录创建，日志要写这里
    }


    override fun onDestroy() {
        AppLog.i("ACTIVATE instrumentation 结束（主进程继续运行）", false)
        super.onDestroy()
    }

    companion object {
        const val REPORT_KEY = "carlife_mirror_activation"
        /** 主进程要长期持有的四项隐藏权限。 */
        val PERMISSIONS = listOf(
            "android.permission.CAPTURE_AUDIO_OUTPUT",
            "android.permission.MODIFY_AUDIO_ROUTING",
            "android.permission.MEDIA_CONTENT_CONTROL",
            "android.permission.INJECT_EVENTS",
        )

        /** 兼容旧调用点：`long` 意义上的"激活是否就绪"报告。 */
        fun describe(): String = "sdk=${Build.VERSION.SDK_INT} uptime=${SystemClock.elapsedRealtime()}"
    }
}
