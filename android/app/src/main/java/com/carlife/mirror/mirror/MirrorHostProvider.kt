package com.carlife.mirror.mirror

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import com.carlife.mirror.AppLog
import com.carlife.mirror.dex.IMirrorHost

/**
 * Receiving end of the root mirror host.
 *
 * Only uid 0 (su-launched `app_process`) and uid 2000 (adb shell, useful for diagnostics) may publish a
 * binder here. The host is started by [MirrorLauncher] as root, and it proves nothing about the caller
 * beyond that check - which is exactly the trust level we need: creating a display on layer stack 0
 * already requires root.
 */
class MirrorHostProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != METHOD_HOST) return null
        val caller = Binder.getCallingUid()
        if (caller != 0 && caller != SHELL_UID) throw SecurityException("only the root mirror host may publish")
        val binder = extras?.getBinder(EXTRA_HOST)
        if (binder == null) {
            AppLog.i("MIRROR provider: host published no binder")
            return Bundle()
        }
        val host = IMirrorHost.Stub.asInterface(binder)
        val status = extras.getString(EXTRA_STATUS) ?: "connected"
        val pid = extras.getInt(EXTRA_PID, -1)
        MirrorHostLink.accept(host, status, pid)
        return Bundle().apply { putBoolean(EXTRA_ACCEPTED, true) }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val METHOD_HOST = "mirror_host"
        const val EXTRA_HOST = "host"
        const val EXTRA_STATUS = "status"
        const val EXTRA_PID = "pid"
        const val EXTRA_ACCEPTED = "accepted"
        private const val SHELL_UID = 2000

        fun authority(packageName: String): String = "$packageName.mirrorhost"
    }
}
