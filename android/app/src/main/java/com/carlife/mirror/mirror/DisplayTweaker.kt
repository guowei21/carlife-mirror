package com.carlife.mirror.mirror

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import com.carlife.mirror.AppLog
import com.carlife.mirror.input.DisplayRotationMath
import com.carlife.mirror.root.RootShell
import com.carlife.mirror.ui.MirrorPrefs
/**
 * Fits the phone's own main display to the head unit and keeps it awake.
 *
 * This is what makes "mirror display 0" produce a full-screen, correctly oriented image: the head unit
 * frame (usually landscape) is written into the panel's natural orientation and the rotation is locked, so
 * SurfaceFlinger composites exactly the frame the encoder expects - no letterboxing, and touch coordinates
 * line up 1:1 after [DisplayRotationMath].
 */
internal object DisplayTweaker {

    /**
     * Apply [frameW] x [frameH] at [density] with the panel locked to [rotation] (Surface.ROTATION_*).
     * Blocking; call from a worker thread.
     */
    fun apply(context: Context, frameW: Int, frameH: Int, density: Int, rotation: Int): Boolean {
        val prefs = MirrorPrefs(context)
        val (naturalW, naturalH) = ensureNaturalSize(context, prefs)
        if (naturalW <= 0 || naturalH <= 0 || frameW <= 0 || frameH <= 0) {
            AppLog.i("PANEL skip: natural=${naturalW}x$naturalH frame=${frameW}x$frameH")
            return false
        }
        val (w, h) = DisplayRotationMath.wmSize(frameW, frameH, naturalW, naturalH, rotation)
        val dpi = if (density > 0) density else DesktopDensity.forFrame(frameW, frameH)
        val cmd = buildString {
            append("wm size ${w}x$h; ")
            append("wm density $dpi; ")
            append("settings put system accelerometer_rotation 0; ")
            append("settings put system user_rotation $rotation; ")
            append("echo OK")
        }
        val r = RootShell.run(cmd, 20_000L)
        AppLog.i("PANEL apply ${frameW}x$frameH dpi=$dpi -> wm ${w}x$h rot=$rotation: ${RootShell.describe(r)}")
        if (!r.ok) return false
        // Rotation and density are applied asynchronously; give WindowManager a short settle window
        // before the host reads the live logical size.
        runCatching { Thread.sleep(150) }
        MirrorHostLink.resize(frameW, frameH, dpi, rotation)
        return true
    }

    /** Capture the physical panel size even when the service booted headless before MainActivity opened. */
    private fun ensureNaturalSize(context: Context, prefs: MirrorPrefs): Pair<Int, Int> {
        if (prefs.naturalWidth > 0 && prefs.naturalHeight > 0) {
            return prefs.naturalWidth to prefs.naturalHeight
        }
        val mode = runCatching {
            context.getSystemService(DisplayManager::class.java)
                ?.getDisplay(Display.DEFAULT_DISPLAY)
                ?.mode
        }.getOrNull()
        var nw = mode?.physicalWidth ?: 0
        var nh = mode?.physicalHeight ?: 0
        if (nw <= 0 || nh <= 0) {
            val out = RootShell.run("wm size", 8_000L).output
            val m = Regex("""Physical size:\s*(\d+)x(\d+)""").find(out)
            if (m != null) {
                nw = m.groupValues[1].toIntOrNull() ?: 0
                nh = m.groupValues[2].toIntOrNull() ?: 0
            }
        }
        if (nw > 0 && nh > 0) {
            val short = minOf(nw, nh)
            val long = maxOf(nw, nh)
            prefs.naturalWidth = short
            prefs.naturalHeight = long
            AppLog.i("PANEL natural resolved ${short}x$long")
            return short to long
        }
        return 0 to 0
    }

    fun applyAsync(context: Context, frameW: Int, frameH: Int, density: Int, rotation: Int, onDone: ((Boolean) -> Unit)? = null) {
        val app = context.applicationContext ?: context
        Thread({
            val ok = runCatching { apply(app, frameW, frameH, density, rotation) }.getOrDefault(false)
            onDone?.invoke(ok)
        }, "mirror-panel").apply { isDaemon = true; start() }
    }

    /** Undo the override: back to the panel's own resolution, density and auto-rotation. */
    fun restore(context: Context) {
        val r = RootShell.run(
            "wm size reset; wm density reset; settings put system accelerometer_rotation 1; echo OK",
            20_000L,
        )
        AppLog.i("PANEL restore: ${RootShell.describe(r)}")
    }

    fun restoreAsync(context: Context) {
        val app = context.applicationContext ?: context
        Thread({ runCatching { restore(app) } }, "mirror-panel-restore").apply { isDaemon = true; start() }
    }
}

/**
 * Density that keeps a head unit frame usable: short side around 576 dp, the point where Gboard stops
 * deciding the screen is a tablet and splitting the keyboard in half.
 */
internal object DesktopDensity {
    fun forFrame(width: Int, height: Int): Int {
        val short = minOf(width, height)
        if (short <= 0) return 160
        return (160.0 * short / 576.0).toInt().coerceIn(120, 640)
    }
}
