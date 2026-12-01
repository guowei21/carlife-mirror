package com.carlife.mirror.root

import android.content.Context
import android.content.pm.PackageManager
import com.carlife.mirror.mirror.MirrorHostLink
import com.carlife.mirror.protocol.AppLog

/**
 * 全局准入闸门：
 * 1. `core_granted`：主进程真实持有的系统权限数（通过 `am instrument` adopt 或 system priv-app 获得），
 *    不再用 `ksuModuleActive`/`activatedViaRoot` 伪装成已有音频权限（实机曾导致 KSU 脚本误判 ready=true
 *    从而跳过激活，4 项音频权限全为 0）。
 * 2. `hostConnected`：uid 0 宿主 [MirrorHostLink] 已连接（抓屏 + uinput 触摸 + 显示控制都靠它）。
 */
object DelegatedDesktopAccess {
    const val PROTOCOL = 1
    const val LOG_TAG = "CarLifeMirror"

    const val CAPTURE_AUDIO_OUTPUT = "android.permission.CAPTURE_AUDIO_OUTPUT"
    const val MODIFY_AUDIO_ROUTING = "android.permission.MODIFY_AUDIO_ROUTING"
    const val MEDIA_CONTENT_CONTROL = "android.permission.MEDIA_CONTENT_CONTROL"
    const val INJECT_EVENTS = "android.permission.INJECT_EVENTS"

    val CORE = listOf(CAPTURE_AUDIO_OUTPUT, MODIFY_AUDIO_ROUTING, MEDIA_CONTENT_CONTROL, INJECT_EVENTS)

    enum class Status { READY, NOT_ACTIVATED, PERMISSIONS_MISSING }

    class Verification(
        val status: Status,
        val viaRoot: Boolean,
        val ksuModule: Boolean,
        val grantedCore: Int,
        val hostConnected: Boolean,
    )

    @Volatile var ksuModuleActive = false
    @Volatile var activatedViaRoot = false
    @Volatile private var adopted = false

    fun markAdopted() { adopted = true }

    fun verify(ctx: Context): Verification {
        val granted = CORE.count { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        val hostOk = MirrorHostLink.connected
        val viaRoot = activatedViaRoot || hostOk || RootShell.lastKnownAvailable()
        // 真正的就绪 = 核心权限已拿到（4/4，或者关闭了音频只缺音频时至少拿了 2/4）且宿主或 root 链路存在
        val audioWanted = runCatching { DexPrefs(ctx).usbPlaybackAudio }.getOrDefault(true)
        val permsOk = if (audioWanted) granted == CORE.size else granted >= 2 || adopted
        val ready = permsOk && (hostOk || viaRoot)
        val status = when {
            ready -> Status.READY
            granted > 0 || hostOk -> Status.PERMISSIONS_MISSING
            else -> Status.NOT_ACTIVATED
        }
        return Verification(status, viaRoot, ksuModuleActive, granted, hostOk)
    }

    /** 音频/元数据/启动前检查：KSU 宿主接通 或 权限就绪（即使缺音频也能投屏，只影响音频）。 */
    fun isReady(ctx: Context): Boolean {
        val v = verify(ctx)
        return v.status == Status.READY || v.hostConnected || v.viaRoot
    }

    fun status(ctx: Context): String {
        val v = verify(ctx)
        return when (v.status) {
            Status.READY -> "就绪（权限 ${v.grantedCore}/${CORE.size}，宿主${if (v.hostConnected) "已连接" else "待拉起"}）"
            Status.PERMISSIONS_MISSING -> "部分就绪（权限 ${v.grantedCore}/${CORE.size}，宿主${if (v.hostConnected) "已连接" else "未连接"}）"
            Status.NOT_ACTIVATED -> "未激活：需要 KSU 模块或 root"
        }
    }

    fun log(ctx: Context) {
        val v = verify(ctx)
        AppLog.i("ACCESS status=${v.status} root=${v.viaRoot} ksu=${v.ksuModule} core=${v.grantedCore}/${CORE.size} host=${v.hostConnected}", false)
    }
}
