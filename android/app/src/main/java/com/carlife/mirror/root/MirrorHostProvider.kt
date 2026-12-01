package com.carlife.mirror.root

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import com.carlife.mirror.mirror.MirrorHostLink

/**
 * root 宿主把 binder 交回主进程的通道，同时回应 KSU 模块的存活巡检 (`ksu_status`)。
 *
 * 注意：绝不能在 `ksu_status` 里伪造 `ready=true` —— 必须真实回报 `host_connected` 和 `core_granted`，
 * KSU 模块才能知道什么时候该跑 `ManualAccessLauncher` 补权限和拉宿主。
 */
class MirrorHostProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != RootHostPolicy.METHOD && method != METHOD_STATUS) return null
        val caller = Binder.getCallingUid()
        if (caller != RootHostPolicy.SHELL_UID && caller != 0) throw SecurityException("只允许 shell/root 宿主")
        val ctx = checkNotNull(context)
        if (method == METHOD_STATUS) {
            if ("ksu" == arg) {
                DelegatedDesktopAccess.ksuModuleActive = true
                if (DelegatedDesktopAccess.isReady(ctx) && DexPrefs(ctx).backgroundKeepalive) {
                    runCatching { KeepaliveService.sync(ctx) }
                }
            }
            val v = DelegatedDesktopAccess.verify(ctx)
            // 给 KSU watchdog 看的严格 ready：必须同时满足权限就绪 + root 宿主在线
            val strictReady = v.status == DelegatedDesktopAccess.Status.READY && v.hostConnected
            return Bundle().apply {
                putBoolean("ready", strictReady)
                putBoolean("via_root", v.viaRoot)
                putBoolean("ksu_active", v.ksuModule)
                putInt("core_granted", v.grantedCore)
                putBoolean("host_connected", v.hostConnected)
                putBoolean("bridge_running", com.carlife.mirror.protocol.CarLifeState.running)
            }
        }
        return MirrorHostLink.accept(extras)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val METHOD_STATUS = "ksu_status"
    }
}
