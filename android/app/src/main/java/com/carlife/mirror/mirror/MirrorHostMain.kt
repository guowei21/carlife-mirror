package com.carlife.mirror.mirror

import android.content.AttributionSource
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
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
import kotlin.system.exitProcess

/**
 * Root-side mirror producer, launched by [MirrorLauncher] as
 * `app_process / com.carlife.mirror.mirror.MirrorHostMain --package <pkg> --pid <pid>`.
 *
 * Why a separate root process instead of the app:
 * - `SurfaceControl.createDisplay` + `setDisplayLayerStack(_, 0)` needs uid 0. Once that exists, the main
 *   display can be mirrored straight into the CarLife encoder surface with **no MediaProjection consent
 *   dialog** and no second logical display, so the real launcher, IME and permission popups behave normally.
 * - Input is injected from here as well: uid 0 may call `InputManager.injectInputEvent` for display 0 at any
 *   time, including while the panel is off or the app is in the background.
 *
 * Nothing in this file is reachable from the app's own process; it only talks through [IMirrorHost].
 */
@Keep
class MirrorHostMain private constructor(private val args: Args) {

    private val lock = Any()
    private var displayToken: Any? = null
    private var surface: Surface? = null
    private var frameW = 0
    private var frameH = 0
    private var naturalW = 0
    private var naturalH = 0
    private var rotation = DisplayRotationMath.ROTATION_90
    private var lastError = ""
    private var injectedTouch = 0L
    private var injectedKey = 0L

    private val binder = object : IMirrorHost.Stub() {

        override fun start(surface: Surface?, width: Int, height: Int, density: Int, rotation: Int): Int =
            synchronized(lock) { startLocked(surface, width, height, rotation) }

        override fun resize(width: Int, height: Int, density: Int, rotation: Int) =
            synchronized(lock) { resizeLocked(width, height, rotation) }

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
            check(info.applicationInfo.uid == args.appUid) { "app uid changed" }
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

    private fun startLocked(input: Surface?, width: Int, height: Int, rotationValue: Int): Int {
        if (input == null || !input.isValid) { lastError = "surface invalid"; return 3 }
        releaseLocked()
        surface = input
        frameW = width
        frameH = height
        rotation = rotationValue
        readPanelSize()
        val code = createDisplay()
        note("start ${width}x$height rot=$rotation panel=${naturalW}x$naturalH -> code=$code ${lastErrorOrOk()}")
        return code
    }

    private fun createDisplay(): Int {
        val out = surface ?: return 3
        return try {
            val sc = Class.forName("android.view.SurfaceControl")
            val token = sc.getMethod("createDisplay", String::class.java, Boolean::class.javaPrimitiveType)
                .invoke(null, "carlife-mirror", false)
            displayToken = token
            val tx = sc.getMethod("openTransaction").invoke(null)
            val txClass = tx.javaClass
            // setDisplaySurface(SurfaceControl, Surface)
            txClass.getMethod("setDisplaySurface", sc, Surface::class.java).invoke(tx, token, out)
            // Layer stack 0 is the main display's composite: this is the mirroring itself.
            txClass.getMethod("setDisplayLayerStack", sc, Int::class.javaPrimitiveType).invoke(tx, token, 0)
            // Same size on both sides once DisplayTweaker has fitted the panel; otherwise scale.
            val src = Rect(0, 0, if (naturalW > 0) naturalW else frameW, if (naturalH > 0) naturalH else frameH)
            val dst = Rect(0, 0, frameW, frameH)
            runCatching {
                txClass.getMethod(
                    "setDisplayProjection",
                    sc,
                    Int::class.javaPrimitiveType,
                    Rect::class.java,
                    Rect::class.java,
                ).invoke(tx, token, surfaceRotationDegrees(), src, dst)
            }.onFailure { note("setDisplayProjection rejected: ${describe(it)}") }
            txClass.getMethod("apply").invoke(tx)
            0
        } catch (e: Throwable) {
            lastError = describe(e)
            displayToken = null
            1
        }
    }

    private fun resizeLocked(width: Int, height: Int, rotationValue: Int) {
        if (displayToken == null) return
        frameW = width
        frameH = height
        rotation = rotationValue
        readPanelSize()
        // Re-applying the projection is enough; the display and its surface stay alive.
        createDisplay()
        note("resize ${width}x$height rot=$rotation")
    }

    private fun releaseLocked() {
        val token = displayToken ?: run {
            surface = null
            return
        }
        displayToken = null
        runCatching {
            val sc = Class.forName("android.view.SurfaceControl")
            val tx = sc.getMethod("openTransaction").invoke(null)
            runCatching {
                tx.javaClass.getMethod("setDisplaySurface", sc, Surface::class.java).invoke(tx, token, null)
            }
            tx.javaClass.getMethod("apply").invoke(tx)
            sc.getMethod("destroyDisplay", sc).invoke(null, token)
        }.onFailure { note("release failed: ${describe(it)}") }
        surface = null
    }

    private fun statusLocked(): String = buildString {
        append(if (displayToken != null) "镜像中" else "空闲")
        append(" ${frameW}x$frameH")
        append(" rot=$rotation")
        append(" panel=${naturalW}x$naturalH")
        append(" touch=$injectedTouch key=$injectedKey")
        if (lastError.isNotEmpty()) append(" err=$lastError")
    }

    @Suppress("DEPRECATION")
    private fun readPanelSize() {
        if (naturalW > 0 && naturalH > 0) return
        runCatching {
            val dm = systemContext().getSystemService(DisplayManager::class.java)
            val display = dm.getDisplay(Display.DEFAULT_DISPLAY) ?: return
            val size = Point().also { display.getRealSize(it) }
            // Rotated logical size -> natural panel size.
            if (rotation == DisplayRotationMath.ROTATION_90 || rotation == DisplayRotationMath.ROTATION_270) {
                naturalW = size.y
                naturalH = size.x
            } else {
                naturalW = size.x
                naturalH = size.y
            }
        }.onFailure { note("panel size unknown: ${describe(it)}") }
    }

    private fun surfaceRotationDegrees(): Int = when (rotation) {
        DisplayRotationMath.ROTATION_90 -> 1
        DisplayRotationMath.ROTATION_180 -> 2
        DisplayRotationMath.ROTATION_270 -> 3
        else -> 0
    }

    // --- input ---

    private fun injectTouchInternal(action: Int, actionIndex: Int, ids: IntArray, xs: FloatArray, ys: FloatArray) {
        if (displayToken == null) return
        val count = minOf(ids.size, xs.size, ys.size)
        if (count <= 0 || count > 10) return
        val pw = if (naturalW > 0) naturalW else frameW
        val ph = if (naturalH > 0) naturalH else frameH
        if (pw <= 0 || ph <= 0) return
        val props = Array(count) { i ->
            MotionEvent.PointerProperties().apply { id = ids[i]; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }
        val coords = Array(count) { i ->
            val p = DisplayRotationMath.toPanel(
                xs[i].toInt(), ys[i].toInt(), frameW, frameH, pw, ph, rotation,
            )
            MotionEvent.PointerCoords().apply {
                x = p.x.toFloat()
                y = p.y.toFloat()
                pressure = if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) 0f else 1f
                size = 1f
            }
        }
        val masked = action or (if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            actionIndex shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        } else 0)
        val downTime = if (action == MotionEvent.ACTION_DOWN) android.os.SystemClock.uptimeMillis() else touchDownTime
        val event = MotionEvent.obtain(
            downTime,
            android.os.SystemClock.uptimeMillis(),
            masked,
            count,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0,
        )
        try {
            if (action == MotionEvent.ACTION_DOWN) touchDownTime = downTime
            if (injectEvent(event)) injectedTouch++
        } finally {
            event.recycle()
        }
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
    private var inputManager: Any? = null

    private fun injectEvent(event: android.view.InputEvent): Boolean = runCatching {
        val im = inputManager ?: Class.forName("android.hardware.input.InputManager")
            .getMethod("getInstance").invoke(null).also { inputManager = it }
        val ok = im.javaClass.getMethod(
            "injectInputEvent",
            android.view.InputEvent::class.java,
            Int::class.javaPrimitiveType,
        ).invoke(im, event, 0) as Boolean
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
