package com.carlife.mirror.mirror

import android.content.AttributionSource
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.view.Display
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import androidx.annotation.Keep
import com.carlife.mirror.dex.IMirrorHost
import com.carlife.mirror.input.DisplayRotationMath
import java.io.File
import java.lang.reflect.Method
import kotlin.system.exitProcess

/**
 * Root-side mirror producer, launched by [MirrorLauncher] as
 * `app_process / com.carlife.mirror.mirror.MirrorHostMain --package <pkg> --pid <pid>`.
 *
 * Why a separate root process instead of the app:
 * - Android 14-16 removed `SurfaceControl.createDisplay`; mirroring display 0 without a
 *   MediaProjection prompt uses `DisplayManager.createVirtualDisplay(VirtualDisplayConfig)` with
 *   `VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR` (requiring `CAPTURE_VIDEO_OUTPUT` / uid 0), falling back to
 *   `SurfaceControl.createDisplay` only on older Android 13 builds.
 * - Input is injected from here as well: uid 0 may call `InputManagerGlobal.injectInputEvent` for
 *   display 0 at any time, including while the panel is off or the app is in the background.
 *
 * Nothing in this file is reachable from the app's own process; it only talks through [IMirrorHost].
 */
@Keep
class MirrorHostMain private constructor(private val args: Args) {

    private val lock = Any()
    private var virtualDisplay: VirtualDisplay? = null
    private var displayToken: IBinder? = null
    private var surface: Surface? = null
    private var frameW = 0
    private var frameH = 0
    private var frameDensity = 240
    private var logicalW = 0
    private var logicalH = 0
    private var rotation = DisplayRotationMath.ROTATION_90
    private var lastError = ""
    private var mirrorMode = "none"
    private var injectedTouch = 0L
    private var injectedKey = 0L

    private val binder = object : IMirrorHost.Stub() {

        override fun start(surface: Surface?, width: Int, height: Int, density: Int, rotation: Int): Int =
            synchronized(lock) { startLocked(surface, width, height, density, rotation) }

        override fun resize(width: Int, height: Int, density: Int, rotation: Int) =
            synchronized(lock) { resizeLocked(width, height, density, rotation) }

        override fun stop() = synchronized(lock) { releaseLocked() }

        override fun status(): String = synchronized(lock) { statusLocked() }

        override fun injectTouch(action: Int, actionIndex: Int, ids: IntArray?, xs: FloatArray?, ys: FloatArray?) {
            if (ids == null || xs == null || ys == null) return
            injectTouchInternal(action, actionIndex, ids, xs, ys)
        }

        override fun injectKey(action: Int, keycode: Int) = injectKeyInternal(action, keycode)
    }

    // --- lifecycle ---

    private fun run() {
        val uid = Process.myUid()
        note("start uid=$uid sdk=${Build.VERSION.SDK_INT} pkg=${args.packageName} appPid=${args.appPid}")
        check(uid == 0 || uid == SHELL_UID) { "mirror host needs uid 0 or $SHELL_UID, got $uid" }
        if (Looper.getMainLooper() == null) {
            @Suppress("DEPRECATION")
            Looper.prepareMainLooper()
        }
        if (!deliver()) exitProcess(2)
        Looper.loop()
    }

    /**
     * Hand the binder to the app through its ContentProvider, exactly like a shell user service does:
     * getContentProviderExternal -> IContentProvider.call -> remove. Going through the provider (rather
     * than a plain bindService) keeps the app from being started just to publish a binder.
     */
    private fun deliver(): Boolean {
        return try {
            val reply = providerCall(Bundle().apply {
                putBinder(MirrorHostProvider.EXTRA_HOST, binder.asBinder())
                putString(MirrorHostProvider.EXTRA_STATUS, "宿主已就绪 uid=$uidLabel")
                putInt(MirrorHostProvider.EXTRA_PID, Process.myPid())
            })
            if (reply?.getBoolean(MirrorHostProvider.EXTRA_ACCEPTED) != true) {
                note("app refused the binder")
                return false
            }
            note("binder delivered to ${args.packageName}")
            true
        } catch (e: Throwable) {
            note("delivery failed: ${describe(e)}")
            false
        }
    }

    private fun providerCall(extras: Bundle): Bundle? {
        val authority = MirrorHostProvider.authority(args.packageName)
        val am = Class.forName("android.app.IActivityManager\$Stub")
            .getMethod("asInterface", IBinder::class.java)
            .invoke(null, service("activity"))
        try {
            val holder = am.javaClass.getMethod(
                "getContentProviderExternal",
                String::class.java,
                Int::class.javaPrimitiveType,
                IBinder::class.java,
                String::class.java,
            ).invoke(am, authority, user, null, TAG)
                ?: error("provider $authority not found")
            val info = holder.javaClass.getField("info").get(holder) as android.content.pm.ProviderInfo
            check(info.packageName == args.packageName) { "provider belongs to ${info.packageName}" }
            check(args.appUid < 0 || info.applicationInfo.uid == args.appUid) { "app uid changed" }
            val provider = checkNotNull(holder.javaClass.getField("provider").get(holder)) { "provider silent" }
            val call = Class.forName("android.content.IContentProvider").getMethod(
                "call",
                AttributionSource::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                Bundle::class.java,
            )
            val source = AttributionSource.Builder(Process.myUid()).setPackageName(args.packageName).build()
            return call.invoke(provider, source, authority, MirrorHostProvider.METHOD_HOST, null, extras) as Bundle?
        } finally {
            runCatching {
                am.javaClass.getMethod(
                    "removeContentProviderExternalAsUser",
                    String::class.java,
                    IBinder::class.java,
                    Int::class.javaPrimitiveType,
                ).invoke(am, authority, null, user)
            }
        }
    }

    // --- mirroring ---

    private fun effectiveDensity(width: Int, height: Int, density: Int): Int {
        if (density > 0) return density.coerceIn(120, 640)
        val short = minOf(width, height)
        return if (short > 0) (160.0 * short / 576.0).toInt().coerceIn(120, 640) else 240
    }

    private fun startLocked(input: Surface?, width: Int, height: Int, density: Int, rotationValue: Int): Int {
        if (input == null || !input.isValid) { lastError = "surface invalid"; return 3 }
        releaseLocked()
        surface = input
        frameW = width
        frameH = height
        frameDensity = effectiveDensity(width, height, density)
        rotation = rotationValue
        readLogicalSize()
        val code = createMirrorDisplay()
        note("start ${width}x$height dpi=$frameDensity rot=$rotation logical=${logicalW}x$logicalH mode=$mirrorMode -> code=$code ${lastErrorOrOk()}")
        return code
    }

    private fun createMirrorDisplay(): Int {
        val out = surface ?: return 3
        lastError = ""
        // Primary path for Android 14-16: VirtualDisplay with AUTO_MIRROR (+ setDisplayIdToMirror(0)).
        val vdCode = createVirtualDisplayMirror(out)
        if (vdCode == 0) return 0
        // Legacy fallback for Android 13 ROMs where SurfaceControl.createDisplay still exists.
        val scCode = createSurfaceControlMirror(out)
        if (scCode == 0) return 0
        return vdCode
    }

    private fun createVirtualDisplayMirror(out: Surface): Int {
        val dm = systemContext().getSystemService(DisplayManager::class.java)
            ?: return 1.also { lastError = "DisplayManager null" }
        // Android 14+ mirrors through WindowManager content recording: the config must both carry
        // VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR and name the source display, and DisplayContent only
        // engages the mirror when window-manager mirroring is enabled. Try the strict combination
        // first, then the legacy flag-only ones, and keep whichever the ROM accepts.
        val attempts = listOf(
            Triple(DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, true, true),
            Triple(DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, false, true),
            Triple(
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                true,
                true,
            ),
            Triple(DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, false, false),
        )
        for ((flags, wmMirroring, idToMirror) in attempts) {
            val tag = "flags=0x${Integer.toHexString(flags)} wmMirror=$wmMirroring idToMirror=$idToMirror"
            try {
                val builder = VirtualDisplayConfig.Builder("carlife-mirror", frameW, frameH, frameDensity)
                    .setSurface(out)
                    .setFlags(flags)
                if (idToMirror) {
                    runCatching {
                        builder.javaClass.getMethod("setDisplayIdToMirror", Int::class.javaPrimitiveType)
                            .invoke(builder, Display.DEFAULT_DISPLAY)
                    }.onFailure { note("setDisplayIdToMirror rejected: ${describe(it)}") }
                }
                if (wmMirroring) {
                    runCatching {
                        builder.javaClass.getMethod(
                            "setWindowManagerMirroringEnabled",
                            Boolean::class.javaPrimitiveType,
                        ).invoke(builder, true)
                    }.onFailure { note("setWindowManagerMirroringEnabled rejected: ${describe(it)}") }
                }
                val vd = dm.createVirtualDisplay(builder.build())
                if (vd != null) {
                    virtualDisplay = vd
                    mirrorMode = "vd:${vd.display.displayId}($tag)"
                    lastError = ""
                    note("virtual display created id=${vd.display.displayId} $tag")
                    return 0
                }
                note("createVirtualDisplay returned null for $tag")
            } catch (e: Throwable) {
                lastError = "vd($tag):${describe(e)}"
                note(lastError)
            }
        }
        return 2
    }

    private fun createSurfaceControlMirror(out: Surface): Int {
        return try {
            val sc = Class.forName("android.view.SurfaceControl")
            val token = sc.getMethod("createDisplay", String::class.java, Boolean::class.javaPrimitiveType)
                .invoke(null, "carlife-mirror", false) as IBinder
            displayToken = token
            val tx = sc.getMethod("openTransaction").invoke(null)
            val txClass = tx.javaClass
            txClass.getMethod("setDisplaySurface", IBinder::class.java, Surface::class.java).invoke(tx, token, out)
            txClass.getMethod("setDisplayLayerStack", IBinder::class.java, Int::class.javaPrimitiveType).invoke(tx, token, 0)
            val (pw, ph) = naturalSizeFromLogical()
            val src = Rect(0, 0, pw, ph)
            val dst = Rect(0, 0, frameW, frameH)
            runCatching {
                txClass.getMethod(
                    "setDisplayProjection",
                    IBinder::class.java,
                    Int::class.javaPrimitiveType,
                    Rect::class.java,
                    Rect::class.java,
                ).invoke(tx, token, surfaceRotationDegrees(), src, dst)
            }.onFailure { note("setDisplayProjection rejected: ${describe(it)}") }
            txClass.getMethod("apply").invoke(tx)
            mirrorMode = "surfacecontrol"
            lastError = ""
            0
        } catch (e: Throwable) {
            val err = "sc:${describe(e)}"
            if (lastError.isEmpty()) lastError = err else lastError = "$lastError | $err"
            displayToken = null
            1
        }
    }

    private fun resizeLocked(width: Int, height: Int, density: Int, rotationValue: Int) {
        frameW = width
        frameH = height
        frameDensity = effectiveDensity(width, height, density)
        rotation = rotationValue
        readLogicalSize()
        val vd = virtualDisplay
        if (vd != null) {
            runCatching { vd.resize(width, height, frameDensity) }
                .onFailure { note("vd resize failed: ${describe(it)}") }
            note("resize vd ${width}x$height dpi=$frameDensity rot=$rotation logical=${logicalW}x$logicalH")
            return
        }
        if (displayToken != null) {
            val out = surface ?: return
            releaseSurfaceControlOnly()
            createSurfaceControlMirror(out)
            note("resize sc ${width}x$height rot=$rotation logical=${logicalW}x$logicalH")
        }
    }

    private fun releaseLocked() {
        virtualDisplay?.let { vd ->
            runCatching { vd.setSurface(null) }
            runCatching { vd.release() }.onFailure { note("vd release failed: ${describe(it)}") }
        }
        virtualDisplay = null
        releaseSurfaceControlOnly()
        mirrorMode = "none"
        surface = null
    }

    private fun releaseSurfaceControlOnly() {
        val token = displayToken ?: return
        displayToken = null
        runCatching {
            val sc = Class.forName("android.view.SurfaceControl")
            val tx = sc.getMethod("openTransaction").invoke(null)
            runCatching {
                tx.javaClass.getMethod("setDisplaySurface", IBinder::class.java, Surface::class.java).invoke(tx, token, null)
            }
            tx.javaClass.getMethod("apply").invoke(tx)
            sc.getMethod("destroyDisplay", IBinder::class.java).invoke(null, token)
        }.onFailure { note("release sc failed: ${describe(it)}") }
    }

    private fun statusLocked(): String = buildString {
        val active = virtualDisplay != null || displayToken != null
        append(if (active) "镜像中($mirrorMode)" else "空闲")
        append(" ${frameW}x$frameH")
        append(" rot=$rotation")
        append(" logical=${logicalW}x$logicalH")
        append(" touch=$injectedTouch key=$injectedKey")
        if (lastError.isNotEmpty()) append(" err=$lastError")
    }

    @Suppress("DEPRECATION")
    private fun readLogicalSize(): Pair<Int, Int> {
        runCatching {
            val dm = systemContext().getSystemService(DisplayManager::class.java)
            val display = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return@runCatching
            val size = Point().also { display.getRealSize(it) }
            if (size.x > 0 && size.y > 0) {
                logicalW = size.x
                logicalH = size.y
            }
        }.onFailure { note("logical size unknown: ${describe(it)}") }
        val w = if (logicalW > 0) logicalW else frameW
        val h = if (logicalH > 0) logicalH else frameH
        return w to h
    }

    private fun naturalSizeFromLogical(): Pair<Int, Int> {
        val (lw, lh) = readLogicalSize()
        return if (rotation == DisplayRotationMath.ROTATION_90 || rotation == DisplayRotationMath.ROTATION_270) {
            lh to lw
        } else {
            lw to lh
        }
    }

    private fun surfaceRotationDegrees(): Int = when (rotation) {
        DisplayRotationMath.ROTATION_90 -> 1
        DisplayRotationMath.ROTATION_180 -> 2
        DisplayRotationMath.ROTATION_270 -> 3
        else -> 0
    }

    // --- input ---

    private fun injectTouchInternal(action: Int, actionIndex: Int, ids: IntArray, xs: FloatArray, ys: FloatArray) {
        if (virtualDisplay == null && displayToken == null) return
        if (frameW <= 0 || frameH <= 0) return
        val count = minOf(ids.size, xs.size, ys.size)
        if (count <= 0 || count > 10) return
        // Refresh logical size on DOWN so rotation / wm size settles are picked up immediately.
        val (lw, lh) = if (action == MotionEvent.ACTION_DOWN || logicalW <= 0 || logicalH <= 0) {
            readLogicalSize()
        } else {
            logicalW to logicalH
        }
        if (lw <= 0 || lh <= 0) return
        val props = Array(count) { i ->
            MotionEvent.PointerProperties().apply { id = ids[i]; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }
        val coords = Array(count) { i ->
            val (lx, ly) = DisplayRotationMath.toLogicalDisplay(xs[i], ys[i], frameW, frameH, lw, lh)
            MotionEvent.PointerCoords().apply {
                x = lx
                y = ly
                pressure = if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) 0f else 1f
                size = 1f
            }
        }
        val masked = action or (if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            actionIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        } else 0)
        val now = android.os.SystemClock.uptimeMillis()
        val downTime = if (action == MotionEvent.ACTION_DOWN) now else touchDownTime
        val event = obtainMotionEvent(downTime, now, masked, count, props, coords)
        try {
            if (action == MotionEvent.ACTION_DOWN) touchDownTime = downTime
            if (injectEvent(event)) injectedTouch++
        } finally {
            event.recycle()
        }
    }

    private fun obtainMotionEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        count: Int,
        props: Array<MotionEvent.PointerProperties>,
        coords: Array<MotionEvent.PointerCoords>,
    ): MotionEvent {
        val m15 = motionObtain15 ?: runCatching {
            MotionEvent::class.java.getMethod(
                "obtain",
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Array<MotionEvent.PointerProperties>::class.java,
                Array<MotionEvent.PointerCoords>::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
            )
        }.getOrNull()?.also { motionObtain15 = it }
        if (m15 != null) {
            val ev = runCatching {
                m15.invoke(
                    null, downTime, eventTime, action, count, props, coords,
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, Display.DEFAULT_DISPLAY, 0,
                ) as MotionEvent
            }.getOrNull()
            if (ev != null) return ev
        }
        @Suppress("DEPRECATION")
        return MotionEvent.obtain(
            downTime, eventTime, action, count, props, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
    }

    private fun injectKeyInternal(action: Int, keycode: Int) {
        if (keycode <= 0) return
        val now = android.os.SystemClock.uptimeMillis()
        val event = KeyEvent(
            now, now, action, keycode, 0, 0,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD,
        )
        if (injectEvent(event)) injectedKey++
    }

    private var touchDownTime = 0L
    private var motionObtain15: Method? = null
    private var inputInjector: Any? = null
    private var injectMethod: Method? = null

    private fun injectEvent(event: android.view.InputEvent): Boolean = runCatching {
        var target = inputInjector
        var method = injectMethod
        if (target == null || method == null) {
            val obj = runCatching {
                Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null)
            }.getOrNull() ?: runCatching {
                Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)
            }.getOrNull() ?: systemContext().getSystemService("input")
            checkNotNull(obj) { "InputManager unavailable" }
            val m = obj.javaClass.getMethod(
                "injectInputEvent",
                android.view.InputEvent::class.java,
                Int::class.javaPrimitiveType,
            )
            target = obj
            method = m
            inputInjector = obj
            injectMethod = m
        }
        val ok = method.invoke(target, event, 0) as Boolean
        if (!ok) note("inject rejected: ${event.javaClass.simpleName}")
        ok
    }.onFailure { note("inject failed: ${describe(it)}") }.getOrDefault(false)

    // --- plumbing ---

    private fun systemContext(): android.content.Context {
        val at = Class.forName("android.app.ActivityThread")
        val thread = at.getMethod("systemMain").invoke(null)
        return at.getMethod("getSystemContext").invoke(thread) as android.content.Context
    }

    private fun service(name: String): IBinder = checkNotNull(
        Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, name) as IBinder?,
    ) { "service $name not found" }

    private val user: Int get() = Process.myUid() / 100000

    private val uidLabel: String get() = Process.myUid().toString()

    private fun describe(e: Throwable): String {
        val root = generateSequence(e) { it.cause }.last()
        val msg = root.message?.take(160) ?: ""
        return "${root.javaClass.simpleName}$msg"
    }

    private fun lastErrorOrOk(): String = if (lastError.isEmpty()) "ok" else lastError

    private fun note(text: String) {
        val line = "MIRRORHOST ${android.os.SystemClock.elapsedRealtime()} $text"
        println(line)
        runCatching {
            val dir = File(LOG_DIR)
            if (!dir.isDirectory) dir.mkdirs()
            File(LOG_DIR, "host.log").appendText(line + "\n")
        }
    }

    /** Parsed `app_process` arguments. */
    class Args(val packageName: String, val appPid: Int, val appUid: Int)

    companion object {
        private const val TAG = "carlife-mirror"
        private const val SHELL_UID = 2000
        private const val LOG_DIR = "/data/adb/carlife-mirror"

        @JvmStatic
        fun main(argv: Array<String>) {
            val parsed = parse(argv)
            if (parsed == null) {
                System.err.println("usage: MirrorHostMain --package <id> --pid <pid> [--uid <uid>]")
                exitProcess(2)
            }
            MirrorHostMain(parsed).run()
        }

        private fun parse(argv: Array<String>): Args? {
            var pkg: String? = null
            var pid = -1
            var uid = -1
            var i = 0
            while (i < argv.size) {
                when (argv[i]) {
                    "--package" -> pkg = argv.getOrNull(++i)
                    "--pid" -> pid = argv.getOrNull(++i)?.toIntOrNull() ?: -1
                    "--uid" -> uid = argv.getOrNull(++i)?.toIntOrNull() ?: -1
                }
                i++
            }
            val name = pkg ?: return null
            if (pid <= 1) return null
            return Args(name, pid, uid)
        }
    }
}
