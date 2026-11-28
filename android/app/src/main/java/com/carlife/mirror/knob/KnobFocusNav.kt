package com.carlife.mirror.knob

/**
 * 旋钮焦点导航的纯逻辑（无 Android 依赖，可在 JVM 上单测）。
 *
 * 控件矩形来自无障碍节点的 `getBoundsInScreen`；排序按"从左到右、从上到下"的行网格
 * （同一行的判定用 [ROW_BAND_PX]，避免高度不齐的卡片被拆成两行）。
 */
object KnobFocusNav {
    /** 同一行的纵向容差（像素）。 */
    const val ROW_BAND_PX = 64

    data class Node(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val cx: Int get() = (left + right) / 2
        val cy: Int get() = (top + bottom) / 2
    }

    /**
     * 行优先排序：先按 top 分带（每带 [ROW_BAND_PX]），带内按 left。
     * 输入顺序不稳定（无障碍遍历顺序随窗口层级变），所以不能依赖调用方顺序。
     */
    fun order(nodes: List<Node>): List<Node> =
        nodes.sortedWith(compareBy({ it.top / ROW_BAND_PX }, { it.left }))

    /** 旋转一步：delta > 0 顺时针（下一个），< 0 逆时针。空列表返回 -1。 */
    fun next(count: Int, current: Int, delta: Int): Int {
        if (count <= 0) return -1
        if (current !in 0 until count) return if (delta >= 0) 0 else count - 1
        val step = delta % count
        return ((current + step) % count + count) % count
    }

    /**
     * 四向拨杆：在 [dx]/[dy] 指明的半平面里找"最近且方向最正"的节点，返回其下标；没有则 -1。
     * 打分 = 主轴距离 + 副轴距离 × 2（偏离主轴越远越不吃香），平局取更近的中心。
     */
    fun direction(nodes: List<Node>, current: Int, dx: Int, dy: Int): Int {
        if (nodes.isEmpty() || current !in nodes.indices) return -1
        val from = nodes[current]
        var best = -1
        var bestScore = Double.MAX_VALUE
        for (i in nodes.indices) {
            if (i == current) continue
            val node = nodes[i]
            val vx = node.cx - from.cx
            val vy = node.cy - from.cy
            if (dx != 0 && Integer.signum(vx) != dx) continue
            if (dy != 0 && Integer.signum(vy) != dy) continue
            if (dx == 0 && dy == 0) continue
            val primary = if (dx != 0) kotlin.math.abs(vx) else kotlin.math.abs(vy)
            val secondary = if (dx != 0) kotlin.math.abs(vy) else kotlin.math.abs(vx)
            val score = primary + secondary * 2.0
            if (score < bestScore) {
                bestScore = score
                best = i
            }
        }
        return best
    }
}