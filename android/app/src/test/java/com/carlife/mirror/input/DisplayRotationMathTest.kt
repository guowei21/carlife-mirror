package com.carlife.mirror.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 旋转对齐 + letterbox 适配 + `wmSizeForNaturalPanel`（按小米 12X 实测矩阵校准）。 */
class DisplayRotationMathTest {
    private val cw = 1280
    private val ch = 720
    private val pw = 1080
    private val ph = 2400

    @Test fun rotation0FullMatchKeepsOrder() {
        val (x, y) = DisplayRotationMath.map(0f, 0f, 1080, 2400, pw, ph, DisplayRotationMath.ROTATION_0)
        assertEquals(0f, x, 0.5f)
        assertEquals(0f, y, 0.5f)
    }

    @Test fun rotation90MatchesPsycheLetterbox() {
        // 1280x720 横屏投在 1080x2400 竖屏面板上：nat=720x1280, scale=1.5, active=1080x1920, padX=0, padY=240
        // rot=1 (ROTATION_90): ax = 1 - v, ay = u
        val (x0, y0) = DisplayRotationMath.map(0f, 0f, cw, ch, pw, ph, DisplayRotationMath.ROTATION_90)
        assertEquals(1079f, x0, 1.5f)
        assertEquals(240f, y0, 1.5f)

        val (xc, yc) = DisplayRotationMath.map(640f, 360f, cw, ch, pw, ph, DisplayRotationMath.ROTATION_90)
        assertEquals(540f, xc, 1.5f)
        assertEquals(1200f, yc, 1.5f)

        val (x1, y1) = DisplayRotationMath.map(1280f, 720f, cw, ch, pw, ph, DisplayRotationMath.ROTATION_90)
        assertEquals(0f, x1, 1.5f)
        assertEquals(2160f, y1, 1.5f)
    }

    @Test fun rotation180FlipsBothAxes() {
        val (x, y) = DisplayRotationMath.map(0f, 0f, 1080, 2400, pw, ph, DisplayRotationMath.ROTATION_180)
        assertEquals((pw - 1).toFloat(), x, 1.5f)
        assertEquals((ph - 1).toFloat(), y, 1.5f)
    }

    @Test fun rotation270MatchesPsycheLetterbox() {
        // rot=3 (ROTATION_270): ax = v, ay = 1 - u
        val (x0, y0) = DisplayRotationMath.map(0f, 0f, cw, ch, pw, ph, DisplayRotationMath.ROTATION_270)
        assertEquals(0f, x0, 1.5f)
        assertEquals(2160f, y0, 1.5f)

        val (x1, y1) = DisplayRotationMath.map(1280f, 720f, cw, ch, pw, ph, DisplayRotationMath.ROTATION_270)
        assertEquals(1079f, x1, 1.5f)
        assertEquals(240f, y1, 1.5f)
    }

    @Test fun contentScalingIntoDifferentLogicalScreen() {
        // 内容帧 1920x1080 映射到逻辑屏 1280x720 (rot=90)，中点仍落物理中心 540, 1200
        val (xc, yc) = DisplayRotationMath.map(960f, 540f, 1920, 1080, pw, ph, DisplayRotationMath.ROTATION_90, 1280, 720)
        assertEquals(540f, xc, 1.5f)
        assertEquals(1200f, yc, 1.5f)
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

    @Test fun wmSizeFollowsNaturalPanelOrientation() {
        // 竖屏手机 (1080x2400) 输出 1280x720 横屏 -> wm size 720x1280
        assertEquals(720 to 1280, DisplayRotationMath.wmSizeForNaturalPanel(1080, 2400, 1280, 720))
        // 横屏平板 (2560x1600) 输出 1280x720 横屏 -> wm size 1280x720
        assertEquals(1280 to 720, DisplayRotationMath.wmSizeForNaturalPanel(2560, 1600, 1280, 720))
    }
}