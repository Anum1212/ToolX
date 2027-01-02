package com.toolx.app.tools.image

import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/** Photo → pencil sketch, on ARGB pixels. Pure, so it's unit-tested. */
internal object SketchOps {

    /** Line thickness in pixels; relative to the image, so preview and export look the same. */
    fun radiusFor(thickness: Float, longSide: Int): Int = max(1, ((0.0015f + thickness * 0.014f) * longSide).roundToInt())

    /**
     * The classic "colour dodge" sketch: the grey photo divided by its own blurred surroundings.
     * Flat areas come out paper white and edges stay as pencil lines. [darkness] 0..1 presses
     * harder. With [color], the lines are drawn over a pale version of the photo's colours.
     */
    fun sketch(src: IntArray, w: Int, h: Int, radius: Int, darkness: Float, color: Boolean): IntArray {
        val grey = IntArray(src.size) { luma(onWhite(src[it])) }
        val around = grey.copyOf()
        BlurOps.blurChannel(around, w, h, radius)
        val power = 1.0 + darkness.coerceIn(0f, 1f) * 4.0
        val curve = IntArray(256) { (255 * (it / 255.0).pow(power)).roundToInt() }
        return IntArray(src.size) { i ->
            val line = curve[(grey[i] * 255 / max(1, around[i])).coerceAtMost(255)]
            if (!color) argb(line, line, line)
            else {
                val c = onWhite(src[i])
                fun tint(v: Int) = (v + (255 - v) * 45 / 100) * line / 255
                argb(tint((c shr 16) and 255), tint((c shr 8) and 255), tint(c and 255))
            }
        }
    }

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    private fun luma(c: Int) = (((c shr 16) and 255) * 299 + ((c shr 8) and 255) * 587 + (c and 255) * 114) / 1000

    /** Transparent pixels become paper, not black. */
    private fun onWhite(c: Int): Int {
        val a = c ushr 24
        if (a == 255) return c
        fun mix(v: Int) = (v * a + 255 * (255 - a)) / 255
        return argb(mix((c shr 16) and 255), mix((c shr 8) and 255), mix(c and 255))
    }
}
