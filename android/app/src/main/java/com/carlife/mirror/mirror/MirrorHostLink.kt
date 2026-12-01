package com.carlife.mirror.mirror

import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.view.Surface
import com.carlife.mirror.protocol.AppLog
import com.carlife.mirror.root.RootHostPolicy

/**
 * 主进程侧的宿主句柄：接 binder、等连接、建镜像、送触摸/按键、调主屏显示/唤醒。
 *
 * 宿主由 KSU 模块以 uid 0 拉起（脱离应用 cgroup）：应用进程就算本身没有 root 权限，
 * 也能通过这里的 AIDL 接口让宿主完成 `wm size` / `wm density` / `user_rotation` / `stayon`。
 */
internal object MirrorHostLink {
    private val client = Binder()
    @Volatile private var host: IMirrorHost? = null

    val connected: Boolean get() = host?.asBinder()?.isBinderAlive == true

    /** 由 [com.carlife.mirror.root.MirrorHostProvider.call] 调用；调用者已校验 uid 为 shell/root。 */
    fun accept(extras: Bundle?): Bundle {
        val binder = extras?.getBinder(RootHostPolicy.EXTRA_HOST)
        val status = extras?.getString(RootHostPolicy.EXTRA_STATUS) ?: "?"
        if (binder == null) {
            AppLog.i("MIRROR 宿主交付缺少 binder", false)
            return Bundle().apply { putBoolean(RootHostPolicy.EXTRA_ACCEPTED, false) }
        }
        val next = IMirrorHost.Stub.asInterface(binder)
        val prev: IMirrorHost?
        synchronized(this) {
            prev = host
            host = next
            runCatching { binder.linkToDeath({ onHostDied(next) }, 0) }
        }
        if (prev != null && prev.asBinder() !== next.asBinder() && prev.asBinder().isBinderAlive) {
            runCatching { prev.shutdown() }
        }
        AppLog.i("MIRROR 宿主已连接: $status", false)
        return Bundle().apply {
            putBoolean(RootHostPolicy.EXTRA_ACCEPTED, true)
            putBinder(RootHostPolicy.EXTRA_CLIENT, client)
        }
    }

    private fun onHostDied(dead: IMirrorHost) {
        synchronized(this) { if (host === dead) host = null }
        AppLog.i("MIRROR 宿主进程结束（重连时会重新拉起）", false)
    }

    /** 等宿主接上（拉起是异步的）。 */
    fun await(timeoutMs: Long): Boolean {
        if (connected) return true
        val started = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - started < timeoutMs) {
            if (connected) return true
            Thread.sleep(100)
        }
        return connected
    }

    private fun live(): IMirrorHost? = host?.takeIf { it.asBinder().isBinderAlive }

    fun status(): String = runCatching { live()?.status() ?: "宿主未连接" }.getOrElse { "宿主异常: ${it.javaClass.simpleName}" }

    fun lastError(): String = runCatching { live()?.lastError() ?: "" }.getOrDefault("")

    /** 建主屏镜像；返回 >= 0 的镜像 id，-1 = 失败（原因见 [lastError]）。 */
    fun createMirror(surface: Surface, lifetime: IBinder, width: Int, height: Int): Int {
        val h = live() ?: return -1
        return runCatching { h.createMirror(surface, lifetime, width, height) }
            .onFailure { AppLog.e("MIRROR createMirror 失败", it) }
            .getOrDefault(-1)
    }

    fun releaseMirror(id: Int) {
        if (id < 0) return
        runCatching { live()?.releaseMirror(id) }.onFailure { AppLog.i("MIRROR releaseMirror($id): ${it.javaClass.simpleName}", false) }
    }

    fun injectTouch(action: Int, actionIndex: Int, ids: IntArray, xs: FloatArray, ys: FloatArray): Boolean {
        val h = live() ?: return false
        return runCatching {
            h.injectTouch(action, actionIndex, ids, xs, ys)
            true
        }.getOrElse { false }
    }

    fun injectLogicalTap(x: Float, y: Float, screenW: Int, screenH: Int): Boolean {
        val h = live() ?: return false
        return runCatching {
            h.injectLogicalTap(x, y, screenW, screenH)
            true
        }.getOrElse { false }
    }

    fun sendKey(keycode: Int): Boolean {
        val h = live() ?: return false
        return runCatching {
            h.sendKey(keycode)
            true
        }.getOrElse { false }
    }

    fun applyDisplay(outW: Int, outH: Int, density: Int, userRotation: Int, keepAwake: Boolean, pkg: String): Boolean? {
        val h = live() ?: return null
        return runCatching { h.applyDisplay(outW, outH, density, userRotation, keepAwake, pkg) }.getOrNull()
    }

    fun restoreDisplay(): Boolean? {
        val h = live() ?: return null
        return runCatching { h.restoreDisplay() }.getOrNull()
    }

    fun wakeDisplay(): Boolean {
        val h = live() ?: return false
        return runCatching { h.wakeDisplay(); true }.getOrDefault(false)
    }

    fun logStatus() {
        if (!connected) {
            AppLog.i("MIRRORHOST| 未连接：宿主没有启动或被系统杀掉", false)
            return
        }
        for (line in status().split("; ").take(40)) AppLog.i("MIRRORHOST| ${line.take(300)}", false)
    }
}

/** 拉起宿主：root 可用时直接用 su；不可用时依赖 KSU 模块或 PC/adb 激活拉起。 */
internal object MirrorHostLauncher {
    @Volatile private var starting = false

    fun ensureStarted(context: Context, timeoutMs: Long): Boolean {
        if (MirrorHostLink.connected) return true
        if (!starting) {
            starting = true
            Thread({
                try {
                    val cmd = RootHostPolicy.rootStartCommand(
                        context.applicationInfo.sourceDir, context.packageName, android.os.Process.myPid(),
                    )
                    val r = com.carlife.mirror.root.RootShell.run(cmd, 30_000)
                    AppLog.i("MIRROR 宿主启动: ${com.carlife.mirror.root.RootShell.describe(r)}", false)
                } catch (e: Exception) {
                    AppLog.e("MIRROR 宿主启动失败", e)
                } finally {
                    starting = false
                }
            }, "mirror-host-start").start()
        }
        return MirrorHostLink.await(timeoutMs)
    }
}
