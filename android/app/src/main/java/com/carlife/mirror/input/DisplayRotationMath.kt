package com.carlife.mirror.input

/**
 * 触摸坐标的旋转对齐（纯函数，可在 JVM 上单测）。
 *
 * 三方坐标系：
 * - 内容帧：车机看到的画面 [contentW] × [contentH]（CarLife 视频帧，横屏）；
 * - 面板：手机原生方向的面板尺寸 [panelW] × [panelH]（小米 12X 是竖屏 1080×2400）；
 * - uinput 设备：绝对轴范围按面板尺寸打开，Android 再按当前 display rotation 把它转成逻辑坐标。
 *
 * 因此注入前必须把内容帧坐标反变换回面板坐标：[rotation] = `Surface.ROTATION_*`（0/1/2/3 = 0°/90°/180°/270°）。
 * 做法是先把内容帧归一化到 0..1，绕中心旋转，再乘面板尺寸 —— 四个分支各自对应一种物理摆放。
 *
 * 实机校验顺序（刷机后冒烟清单第 2 条）：竖排手机横着用（rotation=1）应当是 [ROTATION_90] 分支；
 * 若触摸整体镜像到对角，只可能是 90/270 选反了，改一行即可。
 */
object DisplayRotationMath {
    const val ROTATION_0 = 0
    const val ROTATION_90 = 1
    const val ROTATION_180 = 2
    const val ROTATION_270 = 3

    /** 内容帧坐标 → 面板绝对坐标。越界会被夹到面板内，不会产生负值事件。 */
    fun map(
        x: Float,
        y: Float,
        contentW: Int,
        contentH: Int,
        panelW: Int,
        panelH: Int,
        rotation: Int,
    ): Pair<Float, Float> {
        if (contentW <= 0 || contentH <= 0 || panelW <= 0 || panelH <= 0) return 0f to 0f
        val u = (x / contentW).coerceIn(0f, 1f)
        val v = (y / contentH).coerceIn(0f, 1f)
        val (pu, pv) = when (rotation and 3) {
            ROTATION_90 -> v to (1f - u)
            ROTATION_180 -> (1f - u) to (1f - v)
            ROTATION_270 -> (1f - v) to u
            else -> u to v
        }
        val rx = (pu * (panelW - 1)).coerceIn(0f, (panelW - 1).toFloat())
        val ry = (pv * (panelH - 1)).coerceIn(0f, (panelH - 1).toFloat())
        return rx to ry
    }

    /**
     * 面板尺寸下，内容帧是否横竖互换（rotation 90/270）。
     * 用来决定触摸设备开多大：旋转 90/270 时内容的长边对应面板的短边。
     */
    fun swapsAxes(rotation: Int): Boolean = (rotation and 3) == ROTATION_90 || (rotation and 3) == ROTATION_270
}
