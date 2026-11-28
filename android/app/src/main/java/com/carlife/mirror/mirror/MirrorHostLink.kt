package com.carlife.mirror.mirror

import android.content.Context
import com.carlife.mirror.AppLog
import com.carlife.mirror.CarLifeStateWire
import com.carlife.mirror.dex.IMirrorHost

/**
 * App-side handle on the root mirror host.
 *
 * The host is a separate `app_process` running as uid 0; it hands its binder to [MirrorHostProvider],
 * which stores it here. Every call is guarded: the host may be restarting after an LMK sweep, and a dead
 * binder must never take the relay down with it.
 */
internal object MirrorHostLink {

    @Volatile
    private var host: IMirrorHost? = null

    @Volatile
    private var hostGeneration: Long = 0

    val connected: Boolean
        get() = runCatching { host?.asBinder()?.isBinderAlive == true }.getOrDefault(false)

    /** Called from [MirrorHostProvider] once the root process published its binder. */
    fun accept(link: IMirrorHost, status: String, appPid: Int) {
        host = link
        hostGeneration++
        CarLifeStateWire.mirrorStatus = status
        AppLog.i("MIRROR host connected pid=$appPid gen=$hostGeneration status=$status")
    }

    fun drop(reason: String) {
        if (host != null) AppLog.i("MIRROR host lost: $reason")
        host = null
        CarLifeStateWire.mirrorStatus = "宿主已断开"
    }

    /** Start mirroring into the encoder surface. Returns 0 on success or the host's error code. */
    fun start(context: Context, surface: android.view.Surface, width: Int, height: Int, density: Int, rotation: Int): Int {
        val h = host ?: run {
            AppLog.i("MIRROR start skipped: host not connected")
            return -1
        }
        return runCatching { h.start(surface, width, height, density, rotation) }
            .onFailure { AppLog.i("MIRROR start failed: ${it.javaClass.simpleName}: ${it.message}"); drop(it.message ?: "start") }
            .getOrDefault(-1)
    }

    fun resize(width: Int, height: Int, density: Int, rotation: Int) {
        val h = host ?: return
        runCatching { h.resize(width, height, density, rotation) }
            .onFailure { AppLog.i("MIRROR resize failed: ${it.javaClass.simpleName}") }
    }

    fun stop() {
        val h = host ?: return
        runCatching { h.stop() }.onFailure { AppLog.i("MIRROR stop failed: ${it.javaClass.simpleName}") }
    }

    fun status(): String = runCatching { host?.status() }.getOrNull() ?: "未连接"

    fun injectTouch(action: Int, actionIndex: Int, ids: IntArray, xs: FloatArray, ys: FloatArray) {
        val h = host ?: return
        runCatching { h.injectTouch(action, actionIndex, ids, xs, ys) }
            .onFailure { AppLog.i("MIRROR touch rejected: ${it.javaClass.simpleName}") }
    }

    fun injectKey(action: Int, keycode: Int) {
        val h = host ?: return
        runCatching { h.injectKey(action, keycode) }
            .onFailure { AppLog.i("MIRROR key rejected: ${it.javaClass.simpleName}") }
    }
}
