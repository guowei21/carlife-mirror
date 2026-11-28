package com.carlife.mirror.input

/**
 * Coordinate mapping between the head unit frame and the phone panel.
 *
 * A uinput touchscreen opened for display 0 reports raw panel coordinates in the panel's **natural**
 * orientation (portrait on every phone we target). The head unit frame, however, is the *rotated*
 * logical space (usually landscape). Injecting logical coordinates directly into a rotated panel puts
 * every touch in the wrong quadrant, which is the classic symptom of a mirroring stack that "works"
 * in one orientation only.
 *
 * Pure logic, no Android imports: unit tested in [DisplayRotationMathTest].
 */
object DisplayRotationMath {

    /** Android Surface.ROTATION_* values, kept local so this file stays Android free. */
    const val ROTATION_0 = 0
    const val ROTATION_90 = 1
    const val ROTATION_180 = 2
    const val ROTATION_270 = 3

    data class Point(val x: Int, val y: Int)

    /** Logical frame size for a panel of [naturalW] x [naturalH] shown at [rotation]. */
    fun logicalSize(naturalW: Int, naturalH: Int, rotation: Int): Pair<Int, Int> =
        if (rotation == ROTATION_90 || rotation == ROTATION_270) naturalH to naturalW
        else naturalW to naturalH

    /**
     * Logical (head unit) point -> raw panel point.
     *
     * [naturalW] / [naturalH] describe the panel in its natural orientation; [frameW] / [frameH] are the
     * logical frame the head unit draws into (it may differ from the panel after `wm size`, so the point
     * is first scaled into panel space).
     */
    fun toPanel(
        x: Int, y: Int,
        frameW: Int, frameH: Int,
        naturalW: Int, naturalH: Int,
        rotation: Int,
    ): Point {
        require(frameW > 0 && frameH > 0) { "frame must be positive" }
        require(naturalW > 0 && naturalH > 0) { "panel must be positive" }
        val (lw, lh) = logicalSize(naturalW, naturalH, rotation)
        // Scale the logical point into the rotated panel box first, so a resized frame needs no
        // separate calibration on the head unit side.
        val sx = (x.toLong() * lw / frameW).toInt().coerceIn(0, lw - 1)
        val sy = (y.toLong() * lh / frameH).toInt().coerceIn(0, lh - 1)
        return when (rotation) {
            ROTATION_90 -> Point(sy.coerceIn(0, naturalW - 1), (naturalH - 1 - sx).coerceIn(0, naturalH - 1))
            ROTATION_180 -> Point(
                (naturalW - 1 - sx).coerceIn(0, naturalW - 1),
                (naturalH - 1 - sy).coerceIn(0, naturalH - 1),
            )
            ROTATION_270 -> Point((naturalW - 1 - sy).coerceIn(0, naturalW - 1), sx.coerceIn(0, naturalH - 1))
            else -> Point(sx.coerceIn(0, naturalW - 1), sy.coerceIn(0, naturalH - 1))
        }
    }

    /** Raw panel point -> logical point; the inverse of [toPanel], used by the focus ring hit tests. */
    fun toFrame(
        x: Int, y: Int,
        frameW: Int, frameH: Int,
        naturalW: Int, naturalH: Int,
        rotation: Int,
    ): Point {
        require(frameW > 0 && frameH > 0) { "frame must be positive" }
        require(naturalW > 0 && naturalH > 0) { "panel must be positive" }
        val (lw, lh) = logicalSize(naturalW, naturalH, rotation)
        val rx = x.coerceIn(0, naturalW - 1)
        val ry = y.coerceIn(0, naturalH - 1)
        val (sx, sy) = when (rotation) {
            ROTATION_90 -> (naturalH - 1 - ry) to rx
            ROTATION_180 -> (naturalW - 1 - rx) to (naturalH - 1 - ry)
            ROTATION_270 -> ry to (naturalW - 1 - rx)
            else -> rx to ry
        }
        return Point(
            (sx.toLong() * frameW / lw).toInt().coerceIn(0, frameW - 1),
            (sy.toLong() * frameH / lh).toInt().coerceIn(0, frameH - 1),
        )
    }
    /**
     * Logical (head unit) point -> current Display 0 logical coordinates for `InputManager.injectInputEvent`.
     * Handles both 1:1 / matched aspect ratios (after `DisplayTweaker`) and letterboxed/pillarboxed
     * mirroring (when Display 0 kept its portrait aspect ratio inside a landscape mirror surface).
     */
    fun toLogicalDisplay(
        x: Float, y: Float,
        frameW: Int, frameH: Int,
        logicalW: Int, logicalH: Int,
    ): Pair<Float, Float> {
        require(frameW > 0 && frameH > 0) { "frame must be positive" }
        require(logicalW > 0 && logicalH > 0) { "logical display must be positive" }
        val scale = minOf(frameW.toDouble() / logicalW, frameH.toDouble() / logicalH)
        val drawnW = logicalW * scale
        val drawnH = logicalH * scale
        val offX = (frameW - drawnW) / 2.0
        val offY = (frameH - drawnH) / 2.0
        val lx = ((x.toDouble() - offX) * logicalW / drawnW).toFloat().coerceIn(0f, (logicalW - 1).toFloat())
        val ly = ((y.toDouble() - offY) * logicalH / drawnH).toFloat().coerceIn(0f, (logicalH - 1).toFloat())
        return lx to ly
    }

    /** Inverse of [toLogicalDisplay]: Display 0 logical pixel -> head-unit frame pixel (used by knob tap fallback). */
    fun fromLogicalDisplay(
        x: Int, y: Int,
        frameW: Int, frameH: Int,
        logicalW: Int, logicalH: Int,
    ): Pair<Float, Float> {
        require(frameW > 0 && frameH > 0) { "frame must be positive" }
        require(logicalW > 0 && logicalH > 0) { "logical display must be positive" }
        val scale = minOf(frameW.toDouble() / logicalW, frameH.toDouble() / logicalH)
        val drawnW = logicalW * scale
        val drawnH = logicalH * scale
        val offX = (frameW - drawnW) / 2.0
        val offY = (frameH - drawnH) / 2.0
        val fx = (offX + x.toDouble() * drawnW / logicalW).toFloat().coerceIn(0f, (frameW - 1).toFloat())
        val fy = (offY + y.toDouble() * drawnH / logicalH).toFloat().coerceIn(0f, (frameH - 1).toFloat())
        return fx to fy
    }

    /**
     * `wm size` argument for a head unit frame of [frameW] x [frameH] on a panel with the given
     * natural orientation. Portrait panels take the short side first and rely on the locked rotation.
     */
    fun wmSize(frameW: Int, frameH: Int, naturalW: Int, naturalH: Int, rotation: Int): Pair<Int, Int> {
        val (lw, lh) = logicalSize(naturalW, naturalH, rotation)
        // The override is expressed in the natural (unrotated) space.
        return if (lw >= lh) frameH to frameW else frameW to frameH
    }
}
