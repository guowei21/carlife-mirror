package com.carlife.mirror.root

import android.content.Context
import android.content.pm.PackageManager
import com.carlife.mirror.mirror.MirrorHostLink
import com.carlife.mirror.protocol.AppLog

/**
 * 全局准入闸门：主屏镜像需要"主进程执行了权限 adoption"或"root 可用"。
 *
 * 与原 `DelegatedDesktopAccess` 的区别：不再有 VirtualDevice / uinput 宿主 / 副屏权限这些概念，
 * 只剩四项 adoption 权限 + 一个 root 标记 + 宿主是否接上。
 */
object DelegatedDesktopAccess {
    const val PROTOCOL = 1
    const val LOG_TAG = "CarLifeMirror"

    const val CAPTURE_AUDIO_OUTPUT = "android.permission.CAPTURE_AUDIO_OUTPUT"
    const val MODIFY_AUDIO_ROUTING = "android.permission.MODIFY_AUDIO_ROUTING"
    const val MEDIA_CONTENT_CONTROL = "android.permission.MEDIA_CONTENT_CONTROL"
    const val INJECT_EVENTS = "android.permission.INJECT_EVENTS"

    /** 主进程必须长期持有的四项（adoption 或 root 二选一）。 */
    val CORE = listOf(CAPTURE_AUDIO_OUTPUT, MODIFY_AUDIO_ROUTING, MEDIA_CONTENT_CONTROL, INJECT_EVENTS)

    enum class Status { READY, NOT_ACTIVATED, PERMISSIONS_MISSING }

    class Verification(
        val status: Status,
        val viaRoot: Boolean,
        val ksuModule: Boolean,
        val grantedCore: Int,
        val hostConnected: Boolean,
    )

    /** KSU 模块通过 `content call --arg ksu` 置位；进程内状态，重启后由模块重新写。 */
    @Volatile var ksuModuleActive = false
    /** 由 root 路径（su）激活过：权限靠 uid 0，而不是 adoption。 */
    @Volatile var activatedViaRoot = false
    /** 本进程已经跑过 `am instrument` 的 adoption。 */
    @Volatile private var adopted = false

    fun markAdopted() { adopted = true }

    fun verify(ctx: Context): Verification {
        val granted = CORE.count { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        val viaRoot = activatedViaRoot || RootShell.available()
        val ready = viaRoot || adopted || granted == CORE.size
        val status = when {
            ready && granted == CORE.size -> Status.READY
            ready -> Status.READY
            granted > 0 -> Status.PERMISSIONS_MISSING
            else -> Status.NOT_ACTIVATED
        }
        return Verification(status, viaRoot, ksuModuleActive, granted, MirrorHostLink.connected)
    }

    fun isReady(ctx: Context): Boolean = verify(ctx).status == Status.READY

    fun status(ctx: Context): String {
        val v = verify(ctx)
        return when (v.status) {
            Status.READY -> "就绪（${if (v.viaRoot) "root" else "adoption"}，权限 ${v.grantedCore}/${CORE.size}，宿主${if (v.hostConnected) "已连接" else "未连接"}）"
            Status.PERMISSIONS_MISSING -> "权限不足（${v.grantedCore}/${CORE.size}），请在设置里重新激活"
            Status.NOT_ACTIVATED -> "未激活：需要 root 或执行一次激活"
        }
    }

    fun log(ctx: Context) {
        val v = verify(ctx)
        AppLog.i("ACCESS status=${v.status} root=${v.viaRoot} ksu=${v.ksuModule} core=${v.grantedCore}/${CORE.size} host=${v.hostConnected}", false)
    }
}