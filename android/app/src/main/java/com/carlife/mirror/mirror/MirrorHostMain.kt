// 宿主/绑定交付套路移植自 SadykovIV/headswap_desk (GPL-3.0), author Ildar Sadykov
// （app_process 起进程、系统 Context、经 ContentProvider 把 binder 交给应用、按应用 death 收尾）。
package com.carlife.mirror.mirror

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.SparseArray
import android.view.Display
import android.graphics.Point
import android.view.Surface
import androidx.annotation.Keep
import com.carlife.mirror.input.DisplayRotationMath
import com.carlife.mirror.input.Uinput
import com.carlife.mirror.input.UinputTouchEvents
import com.carlife.mirror.root.RootHostPolicy
import java.io.File
import kotlin.system.exitProcess

/**
 * 主屏镜像 root 宿主（`app_process` 起，uid 0 或 2000，脱离应用 cgroup）。
 *
 * 职责三件，全部与"主屏"有关，不建副屏、不跑桌面：
 * 1. **抓屏**：`SurfaceControl.createDisplay` + `setDisplayLayerStack(token, 0)` +
 *    `setDisplaySurface(token, 编码器输入面)`，直接镜像主屏合成层 —— 不产生第二个逻辑 Display，
 *    不影响输入法与弹窗，安全页面照抓。系统一旦移除该隐藏 API，自动退到
 *    `DisplayManager.createVirtualDisplay(AUTO_MIRROR)`。
 * 2. **触摸**：`/dev/uinput` 建一块 `BUS_VIRTUAL` 多点触摸屏（系统命令 uinput 的 `Device` 类），
 *    按面板尺寸开绝对轴，注入前用 [DisplayRotationMath] 把内容帧坐标反变换回面板坐标。
 * 3. **按键**：`input keyevent` 打到 display 0。
 *
 * 应用进程死了宿主自己收尾（[lifetime] 的 DeathRecipient）；应用还活着时宿主常驻，重连秒恢复。
 */
@Keep
class MirrorHostMain private constructor(private val args: RootHostPolicy.Args) {
    private val user get() = Process.myUid() / 100000
    private val notes = ArrayList<String>()
    private var appUid = -1
    private lateinit var context: Context
    @Volatile private var lastError = ""
    private val mirrors = HashMap<Int, Mir>()
    private var seq = 0
    private var touch: TouchDevice? = null

    private class Mir(
        val id: Int,
        val surface: Surface,
        /** SurfaceControl 显示 token（主路径）。 */
        val scToken: IBinder?,
        /** AUTO_MIRROR 虚拟屏（回退路径）。 */
        val vd: VirtualDisplay?,
        val lifetime: IBinder,
        val death: IBinder.DeathRecipient,
        val contentW: Int,
        val contentH: Int,
    )

    @Synchronized
    private fun note(text: String) {
        if (notes.size < 80) notes += text
        println("MIRRORHOST $text")
    }

    private fun run() {
        val uid = Process.myUid()
        check(uid == 0 || uid == ROOT_HOST_UID) { "需要 uid 0 或 2000，而不是 $uid" }
        if (Looper.getMainLooper() == null) @Suppress("DEPRECATION") Looper.prepareMainLooper()
        note(
            "sdk=${Build.VERSION.SDK_INT} uid=$uid pid=${Process.myPid()} " +
                "uinput=${File(Uinput.DEV_UINPUT).let { "${it.exists()}/${it.canWrite()}" }}",
        )
        context = runCatching { ShellContext(systemContext()) }
            .onFailure { note("系统 Context 不可用: ${it.describe()}") }
            .getOrThrow()
        runCatching { note("面板=${panelSize()} 逻辑屏=${logicalSize()} 密度=${density()}") }
        if (!deliver()) exitProcess(2)
        Looper.loop()
    }

    // ---------- 系统 Context（同 Shizuku 的 UserService 套路：ActivityThread.systemMain） ----------

    private fun systemContext(): Context {
        val at = Class.forName("android.app.ActivityThread")
        val thread = at.getMethod("systemMain").invoke(null)
        return at.getMethod("getSystemContext").invoke(thread) as Context
    }

    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName() = SHELL_PACKAGE
        override fun getOpPackageName() = SHELL_PACKAGE
        override fun getApplicationContext(): Context = this
        override fun getAttributionSource(): AttributionSource =
            AttributionSource.Builder(Process.myUid()).setPackageName(SHELL_PACKAGE).build()
    }

    // ---------- 几何 ----------

    private fun defaultDisplay(): Display? = runCatching {
        context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
    }.getOrNull()

    /** 面板原生尺寸（不受 `wm size` 覆盖影响）。 */
    private fun panelSize(): Pair<Int, Int> = runCatching {
        val d = checkNotNull(defaultDisplay()) { "没有 display 0" }
        val mode = d.mode
        mode.physicalWidth to mode.physicalHeight
    }.getOrDefault(1080 to 2400)

    /** 逻辑尺寸（`wm size` 覆盖之后）。SurfaceControl 投影的源矩形用它。 */
    @Suppress("DEPRECATION")
    private fun logicalSize(): Pair<Int, Int> = runCatching {
        val d = checkNotNull(defaultDisplay()) { "没有 display 0" }
        val point = Point()
        d.getRealSize(point)
        point.x to point.y
    }.getOrDefault(panelSize())

    private fun density(): Int = runCatching {
        val d = defaultDisplay()
        if (d != null) {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") d.getRealMetrics(dm)
            if (dm.densityDpi > 0) return@runCatching dm.densityDpi
        }
        context.resources.displayMetrics.densityDpi
    }.getOrDefault(320)

    private fun rotation(): Int = runCatching { defaultDisplay()?.rotation ?: 0 }.getOrDefault(0)

    // ---------- binder ----------

    private val binder = object : IMirrorHost.Stub() {
        private fun requireApp() {
            if (getCallingUid() != appUid) throw SecurityException("只允许本应用调用")
        }

        override fun status(): String {
            requireApp()
            return synchronized(this@MirrorHostMain) {
                (notes.joinToString("; ") + "; mirrors=${mirrors.size}").take(2000)
            }
        }

        override fun lastError(): String {
            requireApp()
            return lastError
        }

        override fun createMirror(surface: Surface, lifetime: IBinder, width: Int, height: Int): Int {
            requireApp()
            synchronized(this@MirrorHostMain) {
                if (mirrors.isNotEmpty()) {
                    // 一次只允许一个生产者：旧镜像一定是上一条会话的残留，先彻底释放。
                    note("已有镜像 ${mirrors.keys}，先释放")
                    for (id in mirrors.keys.toList()) releaseMirrorInternal(id)
                }
                return try {
                    require(surface.isValid) { "编码器 Surface 不可用" }
                    require(width > 1 && height > 1) { "内容帧尺寸非法 ${width}x$height" }
                    require(lifetime.isBinderAlive) { "应用已经停止" }
                    val id = ++seq
                    lateinit var death: IBinder.DeathRecipient
                    death = IBinder.DeathRecipient {
                        Thread({
                            runCatching { synchronized(this@MirrorHostMain) { releaseMirrorInternal(id) } }
                        }, "mirror-owner-death").apply { isDaemon = true }.start()
                    }
                    lifetime.linkToDeath(death, 0)
                    var token: IBinder? = null
                    var vd: VirtualDisplay? = null
                    try {
                        token = createSurfaceControlMirror(surface, width, height)
                        if (token == null) vd = createAutoMirrorDisplay(surface, width, height)
                        val panel = panelSize()
                        ensureTouch(panel.first, panel.second)
                    } catch (e: Throwable) {
                        token?.let { runCatching { destroySurfaceControlMirror(it) } }
                        runCatching { vd?.release() }
                        runCatching { surface.release() }
                        runCatching { lifetime.unlinkToDeath(death, 0) }
                        throw e
                    }
                    mirrors[id] = Mir(id, surface, token, vd, lifetime, death, width, height)
                    note(
                        "镜像 $id 就绪: 路径=${if (token != null) "SurfaceControl(layerStack 0)" else "AUTO_MIRROR"} " +
                            "内容=${width}x$height 旋转=${rotation()} 面板=${panelSize()}",
                    )
                    id
                } catch (e: Throwable) {
                    lastError = e.describe()
                    note("镜像未建立: $lastError")
                    -1
                }
            }
        }

        override fun releaseMirror(id: Int) {
            requireApp()
            synchronized(this@MirrorHostMain) { releaseMirrorInternal(id) }
        }

        override fun injectTouch(action: Int, actionIndex: Int, pointerIds: IntArray, xs: FloatArray, ys: FloatArray) {
            if (getCallingUid() != appUid) return
            val devices = synchronized(this@MirrorHostMain) { touch } ?: return
            if (pointerIds.isEmpty() || xs.size != pointerIds.size || ys.size != pointerIds.size) return
            if (pointerIds.size > UinputTouchEvents.MAX_SLOTS) return
            val mir = synchronized(this@MirrorHostMain) { mirrors.values.firstOrNull() } ?: return
            val rot = rotation()
            val (lw, lh) = logicalSize()
            val mappedX = FloatArray(xs.size)
            val mappedY = FloatArray(ys.size)
            for (i in xs.indices) {
                val (px, py) = DisplayRotationMath.map(
                    xs[i], ys[i], mir.contentW, mir.contentH, devices.width, devices.height, rot, lw, lh,
                )
                mappedX[i] = px
                mappedY[i] = py
            }
            val triplets = devices.events.convert(action, actionIndex, pointerIds, mappedX, mappedY, devices.width, devices.height)
            if (triplets.isEmpty()) return
            runCatching { devices.inject(triplets) }.onFailure { lastError = it.describe() }
        }

        override fun injectLogicalTap(x: Float, y: Float, screenW: Int, screenH: Int) {
            requireApp()
            val devices = synchronized(this@MirrorHostMain) { touch } ?: return
            if (screenW <= 1 || screenH <= 1) return
            val rot = rotation()
            val (lw, lh) = logicalSize()
            val (px, py) = DisplayRotationMath.map(x, y, screenW, screenH, devices.width, devices.height, rot, lw, lh)
            val ids = intArrayOf(0)
            val mxs = floatArrayOf(px)
            val mys = floatArrayOf(py)
            runCatching {
                val down = devices.events.convert(0, 0, ids, mxs, mys, devices.width, devices.height) // ACTION_DOWN=0
                if (down.isNotEmpty()) devices.inject(down)
                val up = devices.events.convert(1, 0, ids, mxs, mys, devices.width, devices.height)   // ACTION_UP=1
                if (up.isNotEmpty()) devices.inject(up)
            }.onFailure { lastError = it.describe() }
        }

        override fun sendKey(keycode: Int) {
            requireApp()
            if (keycode <= 0) return
            runCatching {
                val p = ProcessBuilder("/system/bin/input", "keyevent", keycode.toString())
                    .redirectErrorStream(true).start()
                p.waitFor()
                if (p.exitValue() != 0) lastError = "input keyevent $keycode 退出码 ${p.exitValue()}"
            }.onFailure { lastError = it.describe() }
        }

        override fun applyDisplay(outW: Int, outH: Int, density: Int, userRotation: Int, keepAwake: Boolean, pkg: String): Boolean {
            requireApp()
            if (outW < 320 || outH < 240) return false
            val (pw, ph) = panelSize()
            val (wmW, wmH) = DisplayRotationMath.wmSizeForNaturalPanel(pw, ph, outW, outH)
            val dpi = density.coerceIn(120, 640)
            val rot = if (userRotation == 3) 3 else 1
            val script = buildString {
                append("wm size ${wmW}x${wmH}; ")
                append("wm density $dpi; ")
                append("settings put system accelerometer_rotation 0; ")
                append("settings put system user_rotation $rot")
                if (keepAwake) {
                    append("; svc power stayon true")
                    append("; settings put system screen_off_timeout 2147483647")
                    if (pkg.isNotEmpty()) {
                        append("; dumpsys deviceidle whitelist +$pkg")
                        append("; am set-standby-bucket $pkg active")
                    }
                }
            }
            val ok = execShell(script)
            note("applyDisplay ${wmW}x${wmH}@${dpi}dpi rot=$rot (panel=${pw}x${ph}) ok=$ok")
            return ok
        }

        override fun restoreDisplay(): Boolean {
            requireApp()
            val ok = execShell("wm size reset; wm density reset; settings put system user_rotation 0; settings put system accelerometer_rotation 1")
            note("restoreDisplay ok=$ok")
            return ok
        }

        override fun wakeDisplay() {
            requireApp()
            execShell("input keyevent 224")
        }

        override fun shutdown() {
            requireApp()
            note("收到替代宿主退出通知，清理后退出")
            Thread({
                runCatching {
                    synchronized(this@MirrorHostMain) {
                        mirrors.keys.toList().forEach(::releaseMirrorInternal)
                        touch?.close()
                        touch = null
                    }
                }
                exitProcess(0)
            }, "mirror-host-shutdown").apply { isDaemon = true }.start()
        }
    }

    private fun execShell(cmd: String): Boolean = runCatching {
        val p = ProcessBuilder("/system/bin/sh", "-c", cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().use { it.readText() }.trim()
        p.waitFor()
        if (p.exitValue() != 0) {
            lastError = "sh exit=${p.exitValue()} $out".take(200)
            false
        } else true
    }.getOrElse {
        lastError = it.describe()
        false
    }

    // ---------- 路径 1：SurfaceControl 直接镜像主屏 ----------

    private fun createSurfaceControlMirror(surface: Surface, width: Int, height: Int): IBinder? {
        return try {
            val sc = Class.forName("android.view.SurfaceControl")
            val token = sc.getMethod("createDisplay", String::class.java, Boolean::class.javaPrimitiveType)
                .invoke(null, MIRROR_NAME, true) as? IBinder
            if (token == null) {
                note("SurfaceControl.createDisplay 返回 null")
                return null
            }
            try {
                val tx = checkNotNull(sc.getMethod("openTransaction").invoke(null)) { "openTransaction 返回 null" }
                val txc = tx.javaClass
                txc.getMethod("setDisplaySurface", IBinder::class.java, Surface::class.java).invoke(tx, token, surface)
                txc.getMethod("setDisplayLayerStack", IBinder::class.java, Int::class.javaPrimitiveType).invoke(tx, token, 0)
                val (lw, lh) = logicalSize()
                txc.getMethod(
                    "setDisplayProjection", IBinder::class.java, Int::class.javaPrimitiveType,
                    Rect::class.java, Rect::class.java,
                ).invoke(tx, token, 0, Rect(0, 0, lw, lh), Rect(0, 0, width, height))
                runCatching { txc.getMethod("close").invoke(tx) }
                    .recoverCatching { sc.getMethod("closeTransaction").invoke(null) }
                note("SurfaceControl: layerStack=0 源=${lw}x$lh -> 目标=${width}x$height")
                token
            } catch (e: Throwable) {
                runCatching { destroySurfaceControlMirror(token) }
                note("SurfaceControl 事务失败: ${e.describe()}")
                null
            }
        } catch (e: Throwable) {
            note("SurfaceControl 不可用: ${e.describe()}")
            null
        }
    }

    private fun destroySurfaceControlMirror(token: IBinder) {
        runCatching {
            Class.forName("android.view.SurfaceControl")
                .getMethod("destroyDisplay", IBinder::class.java)
                .invoke(null, token)
            note("SurfaceControl 镜像已销毁")
        }.onFailure { note("SurfaceControl 销毁失败: ${it.describe()}") }
    }

    // ---------- 路径 2：AUTO_MIRROR 虚拟屏 ----------

    private fun createAutoMirrorDisplay(surface: Surface, width: Int, height: Int): VirtualDisplay {
        val dm = checkNotNull(context.getSystemService(DisplayManager::class.java)) { "没有 DisplayManager" }
        val density = density()
        val vd = checkNotNull(
            dm.createVirtualDisplay(MIRROR_NAME, width, height, density, surface, FLAG_AUTO_MIRROR, null, null),
        ) { "createVirtualDisplay 返回 null" }
        note("AUTO_MIRROR: display=${vd.display.displayId} ${width}x$height @$density")
        return vd
    }

    // ---------- 释放 ----------

    private fun releaseMirrorInternal(id: Int) {
        val mir = mirrors.remove(id) ?: return
        mir.scToken?.let { runCatching { destroySurfaceControlMirror(it) } }
        runCatching { mir.vd?.release() }
        runCatching { mir.lifetime.unlinkToDeath(mir.death, 0) }
        // 先拆生产者再放 Surface：顺序反了会在 SurfaceFlinger 里留下悬空 buffer。
        runCatching { mir.surface.release() }
        if (mirrors.isEmpty()) {
            touch?.close()
            touch = null
        }
        note("镜像 $id 已释放，剩余=${mirrors.size}")
    }

    // ---------- uinput 触摸屏 ----------

    private fun ensureTouch(panelW: Int, panelH: Int) {
        val current = touch
        if (current != null && current.width == panelW && current.height == panelH) return
        current?.close()
        touch = TouchDevice.open(0, panelW, panelH).also { note("触摸屏就绪 ${panelW}x$panelH") }
    }

    /** 系统命令 uinput 的 `Device` 封装：multitouch 协议 B，`BUS_VIRTUAL`。 */
    private class TouchDevice private constructor(
        private val device: Any,
        private val injectMethod: java.lang.reflect.Method,
        val width: Int,
        val height: Int,
    ) {
        val events = UinputTouchEvents()

        fun inject(triplets: IntArray) {
            if (injectMethod.parameterTypes.size == 1) injectMethod.invoke(device, triplets)
            else injectMethod.invoke(device, triplets, 0L)
        }

        fun close() {
            runCatching { device.javaClass.getMethod("close").invoke(device) }
        }

        companion object {
            fun open(displayId: Int, width: Int, height: Int): TouchDevice {
                val loader = runCatching { uinputLoader() }.getOrElse { throw IllegalStateException("uinput.jar 加载器不可用: ${it.describe()}") }
                val deviceClass = Class.forName("com.android.commands.uinput.Device", true, loader)
                val absInfoClass = Class.forName("src.com.android.commands.uinput.InputAbsInfo", true, loader)
                val ctor = deviceClass.constructors.firstOrNull { it.parameterTypes.size == 9 || it.parameterTypes.size == 10 }
                    ?: error("没有已知的 Device 构造: ${deviceClass.constructors.joinToString { it.parameterTypes.size.toString() }}")
                val inject = deviceClass.methods.firstOrNull { it.name == "injectEvent" && it.parameterTypes.firstOrNull() == IntArray::class.java }
                    ?: error("没有 Device.injectEvent")

                fun absInfo(max: Int): Any = absInfoClass.getConstructor().newInstance().also { info ->
                    absInfoClass.getField("minimum").setInt(info, 0)
                    absInfoClass.getField("maximum").setInt(info, max)
                    absInfoClass.getField("resolution").setInt(info, 0)
                }

                val port = "carlife-mirror-touch"
                val name = "CarLife Mirror Touch"
                runCatching { associate(port, uniqueId(displayId)) }
                val config = SparseArray<IntArray>().apply {
                    put(Uinput.UI_SET_EVBIT, intArrayOf(Uinput.EV_SYN, Uinput.EV_KEY, Uinput.EV_ABS))
                    put(Uinput.UI_SET_KEYBIT, intArrayOf(Uinput.BTN_TOUCH))
                    put(
                        Uinput.UI_SET_ABSBIT,
                        intArrayOf(
                            Uinput.ABS_X, Uinput.ABS_Y, Uinput.ABS_MT_SLOT,
                            Uinput.ABS_MT_POSITION_X, Uinput.ABS_MT_POSITION_Y, Uinput.ABS_MT_TRACKING_ID,
                        ),
                    )
                    put(Uinput.UI_SET_PROPBIT, intArrayOf(Uinput.INPUT_PROP_DIRECT))
                }
                val abs = SparseArray<Any>().apply {
                    put(Uinput.ABS_X, absInfo(width - 1))
                    put(Uinput.ABS_Y, absInfo(height - 1))
                    put(Uinput.ABS_MT_POSITION_X, absInfo(width - 1))
                    put(Uinput.ABS_MT_POSITION_Y, absInfo(height - 1))
                    put(Uinput.ABS_MT_SLOT, absInfo(UinputTouchEvents.MAX_SLOTS - 1))
                    put(Uinput.ABS_MT_TRACKING_ID, absInfo(65535))
                }
                val device = if (ctor.parameterTypes.size == 10) {
                    ctor.newInstance(displayId, name, Uinput.VID, Uinput.PID, 1, Uinput.BUS_VIRTUAL, config, 0, abs, port)
                } else {
                    ctor.newInstance(displayId, name, Uinput.VID, Uinput.PID, Uinput.BUS_VIRTUAL, config, 0, abs, port)
                }
                return TouchDevice(device, inject, width, height)
            }

            /**
             * 系统命令 uinput 在共享 CLASSPATH 里会拿到隔离 namespace（libuinputcommand_jni 加载不上），
             * 所以单独建一个只看系统 jar、共享 library namespace 的加载器。
             */
            @Volatile private var cachedLoader: ClassLoader? = null

            private fun uinputLoader(): ClassLoader {
                cachedLoader?.let { return it }
                synchronized(this) {
                    cachedLoader?.let { return it }
                    val factory = Class.forName("com.android.internal.os.ClassLoaderFactory")
                    val create = factory.getMethod(
                        "createClassLoader", String::class.java, String::class.java, String::class.java,
                        ClassLoader::class.java, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, String::class.java,
                    )
                    val libs = System.getProperty("java.library.path").orEmpty().ifEmpty { "/system/lib64:/system/lib" }
                    val loader = create.invoke(
                        null, Uinput.UINPUT_JAR, libs, libs, ClassLoader.getSystemClassLoader().parent,
                        Build.VERSION.SDK_INT, true, null,
                    ) as ClassLoader
                    cachedLoader = loader
                    return loader
                }
            }

            private fun uniqueId(displayId: Int): String {
                val global = Class.forName("android.hardware.display.DisplayManagerGlobal")
                    .getMethod("getInstance").invoke(null)!!
                val info = global.javaClass.getMethod("getDisplayInfo", Int::class.javaPrimitiveType).invoke(global, displayId)
                    ?: error("display $displayId 不存在")
                return checkNotNull(info.javaClass.getField("uniqueId").get(info) as String?) { "display $displayId 没有 uniqueId" }
            }

            private fun inputManager(): Any = Class.forName("android.hardware.input.IInputManager\$Stub")
                .getMethod("asInterface", IBinder::class.java)
                .invoke(null, systemService("input"))!!

            private fun associate(port: String, unique: String) {
                val im = inputManager()
                val method = listOf("addUniqueIdAssociation", "addUniqueIdAssociationByPort").firstNotNullOfOrNull { n ->
                    runCatching { im.javaClass.getMethod(n, String::class.java, String::class.java) }.getOrNull()
                } ?: error("没有 addUniqueIdAssociation")
                method.invoke(im, port, unique)
            }
        }
    }

    // ---------- binder 交付（同 Shizuku / VdmHostProvider：getContentProviderExternal -> call -> remove） ----------

    private fun deliver(): Boolean {
        if (!appAlive()) {
            note("应用进程 ${args.appPid} 已结束")
            return false
        }
        return try {
            val reply = providerCall(Bundle().apply {
                putBinder(RootHostPolicy.EXTRA_HOST, binder)
                putString(RootHostPolicy.EXTRA_STATUS, notes.joinToString("; "))
            })
            val client = reply?.getBinder(RootHostPolicy.EXTRA_CLIENT)
            if (reply?.getBoolean(RootHostPolicy.EXTRA_ACCEPTED) != true || client == null) {
                note("应用拒绝了宿主")
                return false
            }
            client.linkToDeath({
                note("应用进程结束，宿主退出")
                synchronized(this) { mirrors.keys.toList().forEach(::releaseMirrorInternal) }
                exitProcess(0)
            }, 0)
            note("binder 已交给应用 uid=$appUid")
            true
        } catch (e: Throwable) {
            note("交付失败: ${e.describe()}")
            false
        }
    }

    private fun providerCall(extras: Bundle): Bundle? {
        check(appAlive()) { "应用进程 ${args.appPid} 已结束" }
        val authority = args.packageName + RootHostPolicy.AUTHORITY_SUFFIX
        val am = Class.forName("android.app.IActivityManager\$Stub").getMethod("asInterface", IBinder::class.java)
            .invoke(null, systemService("activity"))!!
        try {
            val holder = am.javaClass.getMethod(
                "getContentProviderExternal", String::class.java, Int::class.javaPrimitiveType,
                IBinder::class.java, String::class.java,
            ).invoke(am, authority, user, null, "carlife-mirror-host")
                ?: error("provider $authority 不存在")
            val info = holder.javaClass.getField("info").get(holder) as android.content.pm.ProviderInfo
            check(info.packageName == args.packageName) { "provider 属于别的包 ${info.packageName}" }
            appUid = info.applicationInfo.uid
            val provider = checkNotNull(holder.javaClass.getField("provider").get(holder)) { "provider 没有响应" }
            val call = Class.forName("android.content.IContentProvider").getMethod(
                "call", AttributionSource::class.java, String::class.java, String::class.java,
                String::class.java, Bundle::class.java,
            )
            val pkg = if (Process.myUid() == 0) "root" else SHELL_PACKAGE
            return call.invoke(
                provider,
                AttributionSource.Builder(Process.myUid()).setPackageName(pkg).build(),
                authority, RootHostPolicy.METHOD, null, extras,
            ) as Bundle?
        } finally {
            runCatching {
                am.javaClass.getMethod(
                    "removeContentProviderExternalAsUser", String::class.java, IBinder::class.java,
                    Int::class.javaPrimitiveType,
                ).invoke(am, authority, null, user)
            }
        }
    }

    private fun appAlive(): Boolean = runCatching {
        File("/proc/${args.appPid}/cmdline").readBytes().takeWhile { it != 0.toByte() }.toByteArray()
            .toString(Charsets.UTF_8) == args.packageName
    }.getOrDefault(false)


    companion object {
        private const val SHELL_PACKAGE = "com.android.shell"
        private const val ROOT_HOST_UID = 2000
        private const val MIRROR_NAME = "carlife-mirror"
        /** DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR */
        private const val FLAG_AUTO_MIRROR = 1 shl 4


        @Keep
        @JvmStatic
        fun main(argv: Array<String>) {
            try {
                MirrorHostMain(RootHostPolicy.Args.parse(argv)).run()
            } catch (e: Throwable) {
                println("MIRRORHOST 错误: ${e.javaClass.simpleName}: ${e.message}")
                exitProcess(1)
            }
        }
    }
}
/** 取系统服务 binder（ServiceManager 是隐藏类，app_process 里可用）。 */
private fun systemService(name: String): IBinder = checkNotNull(
    Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, name) as IBinder?,
) { "没有系统服务 $name" }
/** 反射异常摊平成人能看的一行（嵌套类也要用，所以放文件级）。 */
private fun Throwable.describe(): String {
    val cause = (this as? java.lang.reflect.InvocationTargetException)?.targetException ?: this
    return "${cause.javaClass.simpleName}: ${cause.message}".take(300)
}