package com.carlife.mirror.input

/**
 * 触摸坐标的旋转 + letterbox 对齐（纯函数，可在 JVM 上单测）。
 *
 * 已在小米 12X（Android 16，物理面板 1080×2400，720×1280 横屏时 letterbox `physicalFrame=[240,0,2160,1080]`）
 * 通过 `dumpsys input` 的 4 个真实 `Display 0 transform` 矩阵实测验证：
 * - rot=0 (`ROT_0`):   x_log = (px - padX)/k,              y_log = (py - padY)/k
 * - rot=1 (`ROT_270`): x_log = (py - padY)/k,              y_log = (padX + activeW - px)/k
 * - rot=2 (`ROT_180`): x_log = (padX + activeW - px)/k,    y_log = (padY + activeH - py)/k
 * - rot=3 (`ROT_90`):  x_log = (padY + activeH - py)/k,    y_log = (px - padX)/k
 *
 * 物理活动区算法：当逻辑尺寸宽高比与物理面板不一致（如 9:16 配 9:20 面板）时，
 * Android 把逻辑屏等比缩放居中显示在物理面板内部，四周留出 [padX]/[padY] 黑边；
 * 反变换必须先映射到物理活动区 `[padX, padX+activeW] × [padY, padY+activeH]`，否则边缘会偏到屏外。
 */
object DisplayRotationMath {
    const val ROTATION_0 = 0
    const val ROTATION_90 = 1
    const val ROTATION_180 = 2
    const val ROTATION_270 = 3

    /** 完整映射（含 letterbox 适配）：内容/逻辑坐标 `(x, y)` ∈ `[0..contentW, 0..contentH]` → 面板绝对坐标。 */
    fun map(
        x: Float,
        y: Float,
        contentW: Int,
        contentH: Int,
        panelW: Int,
        panelH: Int,
        rotation: Int,
        logicalW: Int = contentW,
        logicalH: Int = contentH,
    ): Pair<Float, Float> {
        if (contentW <= 0 || contentH <= 0 || panelW <= 0 || panelH <= 0 || logicalW <= 0 || logicalH <= 0) {
            return 0f to 0f
        }
        val u = (x / contentW).coerceIn(0f, 1f)
        val v = (y / contentH).coerceIn(0f, 1f)
        val swaps = swapsAxes(rotation)
        // 自然方向（rot=0）下的逻辑宽高
        val natLogW = if (swaps) logicalH else logicalW
        val natLogH = if (swaps) logicalW else logicalH
        val scale = minOf(panelW.toFloat() / natLogW, panelH.toFloat() / natLogH)
        val activeW = natLogW * scale
        val activeH = natLogH * scale
        val padX = (panelW - activeW) / 2f
        val padY = (panelH - activeH) / 2f

        val (ax, ay) = when (rotation and 3) {
            ROTATION_90 -> (1f - v) to u
            ROTATION_180 -> (1f - u) to (1f - v)
            ROTATION_270 -> v to (1f - u)
            else -> u to v
        }
        val px = (padX + ax * activeW).coerceIn(0f, (panelW - 1).toFloat())
        val py = (padY + ay * activeH).coerceIn(0f, (panelH - 1).toFloat())
        return px to py
    }

    /** 面板方向是否与逻辑方向交换（rotation 90/270）。 */
    fun swapsAxes(rotation: Int): Boolean = (rotation and 3) == ROTATION_90 || (rotation and 3) == ROTATION_270

    /**
     * 按面板自然宽高计算 `wm size` 参数：Android `wm size` 传的是**自然方向**（ROTATION_0）下的 W×H。
     * 自然竖屏（如手机 1080×2400）要横屏出图 `outW×outH` 时，必须传 `短边 × 长边`（如 `720×1280`），
     * 再配合 `user_rotation=1/3` 摆横；自然横屏（如平板）才传 `长边 × 短边`。
     */
    fun wmSizeForNaturalPanel(panelW: Int, panelH: Int, outW: Int, outH: Int): Pair<Int, Int> {
        val longSide = maxOf(outW, outH)
        val shortSide = minOf(outW, outH)
        return if (panelW <= panelH) shortSide to longSide else longSide to shortSide
    }
}
