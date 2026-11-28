package com.carlife.mirror.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 旋转对齐：内容帧(1920x1080) ↔ 面板(1080x2400) 的四个分支与边界。 */
class DisplayRotationMathTest {
    private val cw = 1920
    private val ch = 1080
    private val pw = 1080
    private val ph = 2400

    @Test fun rotation0KeepsOrder() {
        val (x, y) = DisplayRotationMath.map(0f, 0f, cw, ch, pw, ph, DisplayRotationMath.ROTATION_0)
        assertEquals(0f, x, 0.5f)
        assertEquals(0f, y, 0.5f)
    }

    @Test fun rotation90MapsTopLeftToTopRight() {
        val (x, y) = DisplayRotationMath.map(0f, 0f, cw, ch, pw, ph, DisplayRotationMath.ROTATION_90)
        assertEquals(0f, x, 1.5f)
        assertEquals((ph - 1).toFloat(), y, 1.5f)
    }

    @Test fun rotation180FlipsBothAxes() {
        val (x, y) = DisplayRotationMath.map(0f, 0f, cw, ch, pw, ph, DisplayRotationMath.ROTATION_180)
        assertEquals((pw - 1).toFloat(), x, 1.5f)
        assertEquals((ph - 1).toFloat(), y, 1.5f)
    }

    @Test fun rotation270MapsTopLeftToBottomLeft() {
        val (x, y) = DisplayRotationMath.map(0f, 0f, cw, ch, pw, ph, DisplayRotationMath.ROTATION_270)
        assertEquals((pw - 1).toFloat(), x, 1.5f)
        assertEquals(0f, y, 1.5f)
    }

    @Test fun outOfRangeIsClamped() {
        val (x, y) = DisplayRotationMath.map(-500f, 99999f, cw, ch, pw, ph, DisplayRotationMath.ROTATION_0)
        assertTrue(x >= 0f && x <= (pw - 1).toFloat())
        assertTrue(y >= 0f && y <= (ph - 1).toFloat())
    }

    @Test fun degenerateSizesFallBackToOrigin() {
        assertEquals(0f to 0f, DisplayRotationMath.map(10f, 10f, 0, 0, pw, ph, DisplayRotationMath.ROTATION_0))
    }

    @Test fun swapsAxesOnlyForQuarterTurns() {
        assertTrue(DisplayRotationMath.swapsAxes(DisplayRotationMath.ROTATION_90))
        assertTrue(DisplayRotationMath.swapsAxes(DisplayRotationMath.ROTATION_270))
        assertTrue(!DisplayRotationMath.swapsAxes(DisplayRotationMath.ROTATION_0))
        assertTrue(!DisplayRotationMath.swapsAxes(DisplayRotationMath.ROTATION_180))
    }
}