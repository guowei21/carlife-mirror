package com.carlife.mirror.root

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Process
import androidx.annotation.Keep
import com.carlife.mirror.protocol.AppLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * `am instrument` 长期提权入口（按原版 `DelegatedDesktopInstrumentation` 的租约协议，砍掉副屏/桌面依赖）。
 *
 * 关键规则（实机验证过，绝不能改）：
 * 1. `token` 必须在建立 `UiAutomation` 之前以常量时间核对。
 * 2. 不能在 `onStart()` 里调 `finish()` 退出 —— `am instrument` 一旦收到 `finish()` 会立刻
 *    `force-stop` 目标应用，adopted 的四项系统权限瞬间清零！必须用 [CountDownLatch] 阻塞，
 *    让 `ManualAccessLauncher` 读完 `sendStatus(0)` 后强杀 `am` CLI 进程（只杀 CLI，不杀 App）。
 * 3. `getUiAutomation(...)` 必须带上 `FLAG_DONT_USE_ACCESSIBILITY or FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES`，
 *    否则会压制我们自己的 `KnobAccessibilityService`。
 */
@Keep
class AccessInstrumentation : Instrumentation() {
    private var requestAudio = false
    private var token: String? = null

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        requestAudio = "true".equals(arguments?.getString(ActivationToken.AUDIO_ARGUMENT), ignoreCase = true)
        token = arguments?.getString(ActivationToken.TOKEN_ARGUMENT)
        start()
    }

    override fun onStart() {
        val ctx = targetContext
        if (!ActivationToken(ctx).matches(token)) {
            reject("激活令牌不匹配")
            return
        }
        token = null
        activate()
    }

    private fun reject(reason: String) {
        val result = Bundle().apply {
            putString("headswap_access", "failed")
            putString("headswap_access_error", reason)
        }
        try {
            finish(Activity.RESULT_CANCELED, result)
        } catch (_: Throwable) {
            Process.killProcess(Process.myPid())
        }
    }

    @SuppressLint("WrongConstant")
    private fun activate() {
        val context = targetContext
        val stop = CountDownLatch(1)
        activeLatch.getAndSet(stop)?.countDown()

        var automation: UiAutomation? = null
        var adoptedHere = false
        var ready = false
        var failureReason: String? = null
        try {
            check(Application.getProcessName() == context.packageName) { "必须在主进程激活" }
            automation = checkNotNull(
                getUiAutomation(
                    UiAutomation.FLAG_DONT_USE_ACCESSIBILITY or
                        UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES,
                ),
            )
            automation.adoptShellPermissionIdentity(*PERMISSIONS.toTypedArray())
            adoptedHere = true
            DelegatedDesktopAccess.markAdopted()
            AppLog.init(context)

            val mediaOk = context.checkSelfPermission(DelegatedDesktopAccess.MEDIA_CONTENT_CONTROL) == PackageManager.PERMISSION_GRANTED
            val audioOk = context.checkSelfPermission(DelegatedDesktopAccess.CAPTURE_AUDIO_OUTPUT) == PackageManager.PERMISSION_GRANTED &&
                context.checkSelfPermission(DelegatedDesktopAccess.MODIFY_AUDIO_ROUTING) == PackageManager.PERMISSION_GRANTED
            check(mediaOk) { "系统未授予 MEDIA_CONTENT_CONTROL" }
            check(!requestAudio || audioOk) { "系统未授予音频采集权限" }

            ready = true
            AppLog.i("ACTIVATE adopt ${PERMISSIONS.size} 项权限，长驻持有中 uid=${Process.myUid()} pid=${Process.myPid()}", true)

            android.os.Handler(android.os.Looper.getMainLooper()).post {
                runCatching { KeepaliveService.sync(context) }
                if (RootAutoActivator.consumePendingUsbResume(context)) {
                    runCatching { com.carlife.mirror.ui.Actions.resumeAttachedUsbIfPermitted(context) }
                }
            }

            // 按 ManualAccessPolicy.ReadyOutput 协议回传 status code=0
            runCatching {
                sendStatus(
                    0,
                    Bundle().apply {
                        putString("headswap_access", "ready")
                        putString("headswap_pid", Process.myPid().toString())
                        putString("headswap_media_control", mediaOk.toString())
                        putString("headswap_playback_audio", (requestAudio && audioOk).toString())
                    },
                )
            }

            // 阻塞保活，绝不提前 finish()
            while (!stop.await(5, TimeUnit.SECONDS)) {
                val stillMedia = context.checkSelfPermission(DelegatedDesktopAccess.MEDIA_CONTENT_CONTROL) == PackageManager.PERMISSION_GRANTED
                if (!stillMedia) break
            }
        } catch (error: Throwable) {
            if (error is InterruptedException) Thread.currentThread().interrupt()
            failureReason = "${error.javaClass.simpleName}: ${error.message}".take(300)
            AppLog.e("ACTIVATE 提权中断", error)
        } finally {
            activeLatch.compareAndSet(stop, null)
            if (adoptedHere) runCatching { automation?.dropShellPermissionIdentity() }
            val result = Bundle().apply {
                failureReason?.let {
                    putString("headswap_access", "failed")
                    putString("headswap_access_error", it)
                }
            }
            try {
                finish(if (ready && failureReason == null) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
            } catch (_: Throwable) {
                Process.killProcess(Process.myPid())
            }
        }
    }

    companion object {
        private val activeLatch = AtomicReference<CountDownLatch?>(null)

        val PERMISSIONS = listOf(
            DelegatedDesktopAccess.CAPTURE_AUDIO_OUTPUT,
            DelegatedDesktopAccess.MODIFY_AUDIO_ROUTING,
            DelegatedDesktopAccess.MEDIA_CONTENT_CONTROL,
            DelegatedDesktopAccess.INJECT_EVENTS,
        )

        fun stopLease() {
            activeLatch.getAndSet(null)?.countDown()
        }
    }
}
