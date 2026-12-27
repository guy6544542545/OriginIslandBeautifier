package zrx.zeroxware.icons

import kotlin.math.min
import zrx.zeroxware.core.smoothstep

/**
 * The logo in a [size] x [size] picture of [pixels] ([colours]): what stands apart by colour from
 * its [ground], one colour or one a pixel, on a plate of [area] pixels.
 */
internal class Logo(val pixels: IntArray, val colours: Lab, ground: Lab, val size: Int, area: Int) {
    /** Each pixel's share of logo, 0..1. */
    val visible = FloatArray(pixels.size)
    /** The ground's lightness under each pixel, 0..1. */
    val under = FloatArray(pixels.size)
    /** The share of the plate the logo covers. */
    val cover: Float
    /** The share of the plate half-way between logo and ground: little for a real logo, whose edges are sharp. */
    val unsure: Float

    init {
        val each = ground.size == pixels.size
        val distance = colours.distancesFrom(ground)
        val contrast = contrastOf(distance)
        var sum = 0f
        var half = 0
        for (i in pixels.indices) {
            under[i] = ground.l[if (each) i else 0] / 100f
            val alpha = (pixels[i] ushr 24) / 255f
            if (alpha <= 0f) continue
            visible[i] = alpha * standsApart(distance[i], contrast)
            sum += visible[i]
            if (visible[i] > 0.1f && visible[i] < 0.9f) half++
        }
        cover = sum / area
        unsure = half / area.toFloat()
    }

    /**
     * The distance over which a pixel is all logo: [CONTRAST_HIGH], or less for a logo of little
     * contrast ([CONTRAST_SHARE] of the distance 90 % of its opaque pixels past [CONTRAST_SEEN]
     * keep), not under [CONTRAST_FLOOR].
     */
    private fun contrastOf(distance: FloatArray): Float {
        val counts = IntArray(DISTANCE_BINS)
        var count = 0
        for (i in pixels.indices) {
            if (pixels[i] ushr 24 < 128 || distance[i] <= CONTRAST_SEEN) continue
            counts[min(DISTANCE_BINS - 1, (distance[i] * 2f).toInt())]++
            count++
        }
        if (count < MIN_WEIGHT * pixels.size / (ANALYSIS * ANALYSIS).toFloat()) return CONTRAST_HIGH
        var sum = 0
        for (k in counts.indices) {
            sum += counts[k]
            if (sum >= 0.9f * count) return (CONTRAST_SHARE * (k + 0.5f) / 2f).coerceIn(CONTRAST_FLOOR, CONTRAST_HIGH)
        }
        return CONTRAST_HIGH
    }

    /** How far a pixel [distance] from the ground stands apart from it, for a logo of [contrast]: 0 ground .. 1 logo. */
    private fun standsApart(distance: Float, contrast: Float): Float {
        val low = contrast * (CONTRAST_LOW / CONTRAST_HIGH)
        return smoothstep((distance - low) / (contrast - low))
    }

    companion object {
        /** The side the 72 dp an icon shows are analysed at, at least; thresholds in pixels are for it. */
        const val ANALYSIS = 288
        /** A logo of less weight than this (pixels at [ANALYSIS]) is nothing. */
        const val MIN_WEIGHT = 50f
        /** Colour distance (ΔE) from the ground under which a pixel is ground, and over which it is logo. */
        private const val CONTRAST_LOW = 6f
        private const val CONTRAST_HIGH = 20f
        /**
         * A logo of little contrast (vivo's white gear on a light grey plate) is all logo from
         * [CONTRAST_SHARE] of the distance 90 % of it keeps from the ground, not under
         * [CONTRAST_FLOOR]; pixels closer than [CONTRAST_SEEN] are ground for that. Distances are
         * counted in [DISTANCE_BINS] steps of half a unit.
         */
        private const val CONTRAST_SHARE = 0.75f
        private const val CONTRAST_FLOOR = 10f
        private const val CONTRAST_SEEN = 3f
        private const val DISTANCE_BINS = 512
    }
}
