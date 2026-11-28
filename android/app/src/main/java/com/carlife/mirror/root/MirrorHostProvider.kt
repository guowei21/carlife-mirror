package com.carlife.mirror.root

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import com.carlife.mirror.mirror.MirrorHostLink

/**
 * root 宿主把 binder 交回主进程的通道（仿 Shizuku 的 ShizukuProvider）。
 *
 * 只放行 uid 2000（shell / adbd）与 uid 0（su）；宿主本身已经用 `/proc/<pid>/cmdline`
 * 核对过我们的进程身份，所以这里不再重复验证 token。
 * `authority = <applicationId>.mirrorhost`，与 [RootHostPolicy.AUTHORITY_SUFFIX] 一致。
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
                DelegatedDesktopAccess.activatedViaRoot = true
                if (DelegatedDesktopAccess.isReady(ctx) && DexPrefs(ctx).backgroundKeepalive) {
                    runCatching { KeepaliveService.sync(ctx) }
                }
            }
            val v = DelegatedDesktopAccess.verify(ctx)
            return Bundle().apply {
                putBoolean("ready", v.status == DelegatedDesktopAccess.Status.READY)
                putBoolean("via_root", v.viaRoot)
                putBoolean("ksu_active", v.ksuModule)
                putInt("core_granted", v.grantedCore)
                putBoolean("host_connected", com.carlife.mirror.mirror.MirrorHostLink.connected)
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
        /** `content call --method ksu_status --arg ksu`：ksu 模块的存活查询。 */
        const val METHOD_STATUS = "ksu_status"
    }
}
