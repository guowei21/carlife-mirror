package com.carlife.mirror.knob

import org.junit.Assert.assertEquals
import org.junit.Test

class KnobFocusNavTest {
    private fun n(left: Int, top: Int, w: Int = 100, h: Int = 50) =
        KnobFocusNav.Node(left, top, left + w, top + h)

    /** 三行两列：行优先排序不能被输入顺序带偏。 */
    private val grid = listOf(
        n(300, 0), n(0, 0),
        n(300, 100), n(0, 100),
        n(0, 200), n(300, 200),
    )

    @Test fun orderIsRowMajor() {
        val ordered = KnobFocusNav.order(grid)
        assertEquals(listOf(0, 300, 0, 300, 0, 300), ordered.map { it.left })
        assertEquals(listOf(0, 0, 100, 100, 200, 200), ordered.map { it.top })
    }

    @Test fun rotationWrapsBothWays() {
        assertEquals(0, KnobFocusNav.next(6, 5, 1))
        assertEquals(5, KnobFocusNav.next(6, 0, -1))
        assertEquals(2, KnobFocusNav.next(6, 0, 2))
        assertEquals(-1, KnobFocusNav.next(0, 0, 1))
    }

    @Test fun directionRightPicksSameRow() {
        val ordered = KnobFocusNav.order(grid)
        val from = 0 // (0,0)
        assertEquals(1, KnobFocusNav.direction(ordered, from, 1, 0))
    }

    @Test fun directionDownSkipsToNextRow() {
        val ordered = KnobFocusNav.order(grid)
        val from = 0 // (0,0) -> 期望 (0,100) 即 index 2
        assertEquals(2, KnobFocusNav.direction(ordered, from, 0, 1))
    }

    @Test fun directionWithoutCandidatesIsMinusOne() {
        val ordered = KnobFocusNav.order(grid)
        assertEquals(-1, KnobFocusNav.direction(ordered, 0, -1, 0))
    }
}