package com.carlife.mirror

import com.carlife.mirror.input.DisplayRotationMath
import com.carlife.mirror.input.DisplayRotationMath.ROTATION_0
import com.carlife.mirror.input.DisplayRotationMath.ROTATION_180
import com.carlife.mirror.input.DisplayRotationMath.ROTATION_270
import com.carlife.mirror.input.DisplayRotationMath.ROTATION_90
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A mirroring stack that only works in one orientation is the classic failure mode, so the rotation
 * mapping is pinned by tests before anything runs on a device.
 */
class DisplayRotationMathTest {

    private val naturalW = 1080
    private val naturalH = 2400

    @Test
    fun logicalSizeSwapsOnQuarterTurns() {
        assertEquals(1080 to 2400, DisplayRotationMath.logicalSize(naturalW, naturalH, ROTATION_0))
        assertEquals(2400 to 1080, DisplayRotationMath.logicalSize(naturalW, naturalH, ROTATION_90))
        assertEquals(1080 to 2400, DisplayRotationMath.logicalSize(naturalW, naturalH, ROTATION_180))
        assertEquals(2400 to 1080, DisplayRotationMath.logicalSize(naturalW, naturalH, ROTATION_270))
    }

    @Test
    fun everyCornerStaysInsideThePanel() {
        for (rotation in intArrayOf(ROTATION_0, ROTATION_90, ROTATION_180, ROTATION_270)) {
            val (fw, fh) = DisplayRotationMath.logicalSize(naturalW, naturalH, rotation)
            val corners = listOf(0 to 0, fw - 1 to 0, 0 to fh - 1, fw - 1 to fh - 1)
            for ((x, y) in corners) {
                val p = DisplayRotationMath.toPanel(x, y, fw, fh, naturalW, naturalH, rotation)
                assertTrue("rotation=$rotation x=$x y=$y -> ${p.x},${p.y}", p.x in 0 until naturalW)
                assertTrue("rotation=$rotation x=$x y=$y -> ${p.x},${p.y}", p.y in 0 until naturalH)
            }
        }
    }

    @Test
    fun landscapeFrameMapsWithoutDistortion() {
        // 1920x720 head unit frame on a portrait panel locked to landscape.
        val frameW = 1920
        val frameH = 720
        val centre = DisplayRotationMath.toPanel(
            frameW / 2, frameH / 2, frameW, frameH, naturalW, naturalH, ROTATION_90,
        )
        // The centre must land near the centre of the panel in both axes.
        assertEquals(naturalW / 2.0, centre.x.toDouble(), 2.0)
        assertEquals(naturalH / 2.0, centre.y.toDouble(), 2.0)
    }

    @Test
    fun roundTripThroughFrameIsStable() {
        for (rotation in intArrayOf(ROTATION_0, ROTATION_90, ROTATION_180, ROTATION_270)) {
            val (fw, fh) = DisplayRotationMath.logicalSize(naturalW, naturalH, rotation)
            val x = fw / 3
            val y = fh / 3
            val panel = DisplayRotationMath.toPanel(x, y, fw, fh, naturalW, naturalH, rotation)
            val back = DisplayRotationMath.toFrame(panel.x, panel.y, fw, fh, naturalW, naturalH, rotation)
            assertEquals("rotation=$rotation x", x.toDouble(), back.x.toDouble(), 2.0)
            assertEquals("rotation=$rotation y", y.toDouble(), back.y.toDouble(), 2.0)
        }
    }

    @Test
    fun wmSizeUsesNaturalSpaceForPortraitPanels() {
        // Landscape head unit frame on a portrait panel: the override is expressed tall-first.
        assertEquals(720 to 1920, DisplayRotationMath.wmSize(1920, 720, naturalW, naturalH, ROTATION_90))
    }

    @Test
    fun logicalDisplayMapsMatchedAndLetterboxedFrames() {
        val (mx, my) = DisplayRotationMath.toLogicalDisplay(960f, 540f, 1920, 1080, 1920, 1080)
        assertEquals(960f, mx, 0.5f)
        assertEquals(540f, my, 0.5f)

        // Portrait 1080x2400 centered inside landscape 1920x1080: center still hits 540, 1200.
        val (px, py) = DisplayRotationMath.toLogicalDisplay(960f, 540f, 1920, 1080, 1080, 2400)
        assertEquals(540f, px, 1.0f)
        assertEquals(1200f, py, 1.0f)

        val (fx, fy) = DisplayRotationMath.fromLogicalDisplay(540, 1200, 1920, 1080, 1080, 2400)
        assertEquals(960f, fx, 1.0f)
        assertEquals(540f, fy, 1.0f)
    }
}
