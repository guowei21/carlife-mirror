package com.carlife.mirror.knob

/**
 * Focus navigation for the hardware wheel over an arbitrary third-party launcher.
 *
 * The ring collects every interactive node rectangle visible on screen and then answers two questions:
 * where does the ring start, and which rectangle is the next one for a given wheel step or tilt.
 * Pure logic so it can be unit tested without an emulator.
 */
object KnobFocusNav {

    data class Rect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
        val cx: Int get() = (left + right) / 2
        val cy: Int get() = (top + bottom) / 2
        val area: Long get() = width.toLong() * height

        fun contains(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
        fun sameAs(o: Rect): Boolean = left == o.left && top == o.top && right == o.right && bottom == o.bottom
    }

    enum class Direction { NEXT, PREVIOUS, UP, DOWN, LEFT, RIGHT }

    /** Below this a node is treated as decoration (dividers, badges) rather than a target. */
    const val MIN_SIDE = 24

    /** Nodes must be at least this large on both axes to accept focus. */
    fun usable(r: Rect): Boolean = r.width >= MIN_SIDE && r.height >= MIN_SIDE

    /**
     * Reading order for [Direction.NEXT]: top to bottom, then left to right, with a row tolerance so a
     * slightly misaligned icon is not pushed to the end of the list.
     */
    fun order(rects: List<Rect>): List<Rect> {
        val list = rects.filter(::usable)
        if (list.isEmpty()) return emptyList()
        val tolerance = (list.map { it.height }.sorted()[list.size / 2] / 2).coerceAtLeast(8)
        return list.sortedWith(compareBy<Rect> { it.cy / tolerance }.thenBy { it.cx }.thenBy { it.top })
    }

    /**
     * Next target for [direction] starting from [current]. Returns the first entry when [current] is
     * null (the ring has not been shown yet), and null when there is nothing to focus.
     */
    fun move(rects: List<Rect>, current: Rect?, direction: Direction): Rect? {
        val ordered = order(rects)
        if (ordered.isEmpty()) return null
        val idx = current?.let { c -> ordered.indexOfFirst { it.sameAs(c) } }?.takeIf { it >= 0 } ?: -1
        return when (direction) {
            Direction.NEXT -> ordered[(idx + 1).floorMod(ordered.size)]
            Direction.PREVIOUS -> ordered[(if (idx <= 0) ordered.size - 1 else idx - 1)]
            else -> nearest(ordered, current ?: ordered.first(), direction) ?: ordered[(idx + 1).floorMod(ordered.size)]
        }
    }

    /**
     * Geometric neighbour in [direction]. Score prefers nodes that are actually ahead of the current
     * one; the perpendicular distance dominates so the ring moves row by row instead of jumping to a
     * far-corner control just because it is marginally closer on the primary axis.
     */
    fun nearest(rects: List<Rect>, from: Rect, direction: Direction): Rect? {
        var best: Rect? = null
        var bestScore = Long.MAX_VALUE
        for (r in rects) {
            if (r.sameAs(from)) continue
            val dx = r.cx - from.cx
            val dy = r.cy - from.cy
            val primary: Long
            val secondary: Long
            when (direction) {
                Direction.RIGHT -> { if (dx <= 0) continue; primary = dx.toLong(); secondary = kotlin.math.abs(dy).toLong() }
                Direction.LEFT -> { if (dx >= 0) continue; primary = -dx.toLong(); secondary = kotlin.math.abs(dy).toLong() }
                Direction.DOWN -> { if (dy <= 0) continue; primary = dy.toLong(); secondary = kotlin.math.abs(dx).toLong() }
                Direction.UP -> { if (dy >= 0) continue; primary = -dy.toLong(); secondary = kotlin.math.abs(dx).toLong() }
                else -> continue
            }
            // Weight the cross-axis twice: staying in the same row/column reads as "natural" to a driver.
            val score = primary + secondary * 2
            if (score < bestScore) { bestScore = score; best = r }
        }
        return best
    }

    /** Index of the rectangle containing the point, used to sync the ring with a physical touch. */
    fun at(rects: List<Rect>, x: Int, y: Int): Rect? =
        order(rects).firstOrNull { it.contains(x, y) }

    private fun Int.floorMod(n: Int): Int = ((this % n) + n) % n
}
