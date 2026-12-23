package io.github.fpqc.composecontent

import kotlin.math.roundToInt

/** The same affine transform is used for drawing and hit testing. */
data class StripProjection(
    val width: Int,
    val height: Int,
    val scale: Float,
    val gap: Float,
) {
    init {
        require(width > 0 && height > 0 && scale in 0.5f..1f && gap >= 0)
    }

    val stride = width * scale + gap
    val inset = width * (1f - scale) / 2f
    val top = height * (1f - scale) / 2f

    fun left(slot: Int, offset: Float) = inset + (slot - offset) * stride

    fun hit(x: Float, y: Float, offset: Float): Int? {
        if (y < top || y >= height - top) return null
        val slot = ((x - width / 2f) / stride + offset).roundToInt()
        val distance = x - left(slot, offset)
        return slot.takeIf { distance >= 0 && distance < width * scale }
    }
}
