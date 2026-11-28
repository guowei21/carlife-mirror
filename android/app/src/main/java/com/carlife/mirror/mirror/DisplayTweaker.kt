package com.carlife.mirror.mirror

import android.content.Context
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
        val naturalW = prefs.naturalWidth
        val naturalH = prefs.naturalHeight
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
        // Rotation and density are applied asynchronously; the mirror host reads the panel size lazily, so
        // a short settle keeps the first frame from being composited at the old geometry.
        MirrorHostLink.resize(frameW, frameH, dpi, rotation)
        return true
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
