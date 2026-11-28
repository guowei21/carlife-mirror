package com.carlife.mirror

import com.carlife.mirror.input.BridgeChAndroid
import com.carlife.mirror.input.CarKeyRouter
import com.carlife.mirror.input.CarKeyRouter.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarKeyRouterTest {

    @Test
    fun vendorCodesAreInterceptedBeforeAndroidMapping() {
        assertEquals(Action.OPEN_NAVI, CarKeyRouter.decide(CarKeyRouter.CAR_KEY_NAVI, 0, 0, 0, true).action)
        assertEquals(Action.OPEN_MUSIC, CarKeyRouter.decide(CarKeyRouter.CAR_KEY_MUSIC, 0, 0, 0, true).action)
    }

    @Test
    fun singleHomeGoesToTheDefaultLauncher() {
        val d = CarKeyRouter.decide(0x1E, BridgeChAndroid.KEYCODE_HOME, 0, 1_000, true)
        assertEquals(Action.HOME, d.action)
    }

    @Test
    fun secondHomeInsideTheWindowReturnsToTheHeadUnit() {
        val d = CarKeyRouter.decide(0x1E, BridgeChAndroid.KEYCODE_HOME, 1_000, 1_500, true)
        assertEquals(Action.HU_DESKTOP, d.action)
    }

    @Test
    fun secondHomeOutsideTheWindowIsJustHome() {
        val d = CarKeyRouter.decide(0x1E, BridgeChAndroid.KEYCODE_HOME, 1_000, 3_000, true)
        assertEquals(Action.HOME, d.action)
    }

    @Test
    fun doubleHomeCanBeDisabled() {
        val d = CarKeyRouter.decide(0x1E, BridgeChAndroid.KEYCODE_HOME, 1_000, 1_200, false)
        assertEquals(Action.HOME, d.action)
    }

    @Test
    fun voiceKeyUsesTheVoiceAction() {
        val d = CarKeyRouter.decide(0x21, BridgeChAndroid.KEYCODE_SEARCH, 0, 0, true)
        assertEquals(Action.VOICE, d.action)
    }

    @Test
    fun mediaAndBackAreStraightInjects() {
        assertEquals(Action.INJECT, CarKeyRouter.decide(0x10, BridgeChAndroid.KEYCODE_MEDIA_NEXT, 0, 0, true).action)
        assertEquals(Action.INJECT, CarKeyRouter.decide(0x0E, BridgeChAndroid.KEYCODE_BACK, 0, 0, true).action)
    }

    @Test
    fun unknownCodeWithoutAndroidTwinIsDropped() {
        assertEquals(Action.DROP, CarKeyRouter.decide(0x7F, 0, 0, 0, true).action)
    }

    @Test
    fun rotaryWalkUsesTabPairsForBackwardSteps() {
        val forward = CarKeyRouter.rotaryKeys(2, useTabs = true)
        assertEquals(2, forward.size)
        assertTrue(forward.all { it == BridgeChAndroid.KEYCODE_TAB })

        val backward = CarKeyRouter.rotaryKeys(-1, useTabs = true)
        assertEquals(2, backward.size)
        assertEquals(BridgeChAndroid.KEYCODE_SHIFT_LEFT, backward[0])
        assertEquals(BridgeChAndroid.KEYCODE_TAB, backward[1])
    }

    @Test
    fun rotaryWithoutTabsFallsBackToDpad() {
        assertEquals(BridgeChAndroid.KEYCODE_DPAD_DOWN, CarKeyRouter.rotaryKeys(1, useTabs = false).single())
        assertEquals(BridgeChAndroid.KEYCODE_DPAD_UP, CarKeyRouter.rotaryKeys(-1, useTabs = false).single())
    }

    @Test
    fun rotaryClampsHugeDeltas() {
        assertEquals(8, CarKeyRouter.rotaryKeys(999, useTabs = false).size)
        assertEquals(0, CarKeyRouter.rotaryKeys(0, useTabs = true).size)
    }
}
