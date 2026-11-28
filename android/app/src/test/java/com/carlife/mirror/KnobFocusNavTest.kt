package com.carlife.mirror

import com.carlife.mirror.knob.KnobFocusNav
import com.carlife.mirror.knob.KnobFocusNav.Direction
import com.carlife.mirror.knob.KnobFocusNav.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnobFocusNavTest {

    // A 3x2 icon grid, deliberately not perfectly aligned on the second row.
    private val grid = listOf(
        Rect(0, 0, 200, 200), Rect(220, 0, 420, 200), Rect(440, 0, 640, 200),
        Rect(0, 220, 200, 420), Rect(220, 232, 420, 432), Rect(440, 220, 640, 420),
    )

    @Test
    fun orderReadsTopToBottomThenLeftToRight() {
        val ordered = KnobFocusNav.order(grid)
        assertEquals(6, ordered.size)
        assertEquals(0, ordered.first().top)
        // The slightly lower second-row icon must still sort inside its row.
        assertEquals(220, ordered[3].top)
        assertEquals(232, ordered[4].top)
    }

    @Test
    fun tinyNodesAreIgnored() {
        val withNoise = grid + Rect(0, 500, 10, 510)
        assertEquals(6, KnobFocusNav.order(withNoise).size)
    }

    @Test
    fun nextWalksTheWholeGridAndWraps() {
        var current: Rect? = null
        val seen = ArrayList<Rect>()
        repeat(6) {
            current = KnobFocusNav.move(grid, current, Direction.NEXT)
            seen += current!!
        }
        assertEquals(6, seen.distinct().size)
        assertEquals(seen.first(), KnobFocusNav.move(grid, current, Direction.NEXT))
    }

    @Test
    fun previousFromTheFirstEntryWrapsToTheLast() {
        val ordered = KnobFocusNav.order(grid)
        assertEquals(ordered.last(), KnobFocusNav.move(grid, ordered.first(), Direction.PREVIOUS))
    }

    @Test
    fun rightMovesToTheSameRowNeighbour() {
        val ordered = KnobFocusNav.order(grid)
        val moved = KnobFocusNav.move(grid, ordered[0], Direction.RIGHT)
        assertEquals(ordered[1], moved)
    }

    @Test
    fun downPrefersTheColumnBelow() {
        val ordered = KnobFocusNav.order(grid)
        val moved = KnobFocusNav.move(grid, ordered[0], Direction.DOWN)
        assertEquals(ordered[3], moved)
    }

    @Test
    fun directionWithoutCandidatesFallsBackToReadingOrder() {
        val single = listOf(Rect(0, 0, 200, 200))
        assertEquals(single.first(), KnobFocusNav.move(single, single.first(), Direction.RIGHT))
    }

    @Test
    fun emptyScreenHasNoFocus() {
        assertNull(KnobFocusNav.move(emptyList(), null, Direction.NEXT))
        assertTrue(KnobFocusNav.order(emptyList()).isEmpty())
    }

    @Test
    fun touchSyncFindsTheContainingRect() {
        assertEquals(grid[4], KnobFocusNav.at(grid, 300, 300))
        assertNull(KnobFocusNav.at(grid, 900, 900))
    }
}
