package zrx.zeroxware.icons

import kotlin.math.abs

/** The holes of [glyph]: background that the outside of the glyph does not reach. */
internal class GlyphHoles(private val glyph: GlyphArt) {
    private val size = glyph.size
    private val count = glyph.count
    private val queue = PixelQueue(count)
    private val hole = findHoles()

    /**
     * Whether the holes disagree with the artwork, so its shades would draw the artwork's shapes
     * rather than the glyph's: an outline glyph of a solid logo ([isOutline]: Drive, Gmail) or a
     * glyph drawn a little apart from its logo ([isShifted]: the G of Google News).
     */
    fun disagree() = hole.any { it } && (isOutline() || isShifted())

    private fun findHoles(): BooleanArray {
        val outside = BooleanArray(count)
        fun reach(i: Int) {
            if (glyph.solid[i] || outside[i]) return
            outside[i] = true
            queue.add(i)
        }
        queue.clear()
        for (i in 0 until size) {
            reach(i)
            reach(count - 1 - i)
            reach(i * size)
            reach(i * size + size - 1)
        }
        queue.forEach { i -> forEachNeighbour(i, size, ::reach) }
        return BooleanArray(count) { !glyph.solid[it] && !outside[it] }
    }

    /** Whether the artwork fills much of the holes ([MAX_OUTLINE]) with the colour of the glyph around them. */
    private fun isOutline(): Boolean {
        val nearest = IntArray(count) { -1 }
        queue.clear()
        for (i in 0 until count) if (glyph.solid[i]) {
            nearest[i] = i
            queue.add(i)
        }
        queue.forEach { i ->
            forEachNeighbour(i, size) { j ->
                if (hole[j] && nearest[j] < 0) {
                    nearest[j] = nearest[i]
                    queue.add(j)
                }
            }
        }
        val continued = (0 until count).count { i ->
            val from = nearest[i]
            hole[i] && glyph.art[i] && from >= 0 && glyph.art[from] && abs(glyph.light[i] - glyph.light[from]) < SAME_LIGHT
        }
        return continued >= glyph.area * MAX_OUTLINE
    }

    /** Whether much of the holes' own colours ([MAX_LEAK]) lies under the glyph next to them. */
    private fun isShifted(): Boolean {
        val mark = IntArray(count) { -1 }
        val distance = IntArray(count)
        var leaked = 0
        var inside = 0
        eachHole().forEachIndexed { k, pixels ->
            val inner = IntArray(BINS)
            for (i in pixels) if (glyph.art[i]) inner[bin(glyph.light[i])]++
            // Rings may overlap, so each hole walks its own.
            val outer = IntArray(BINS)
            queue.clear()
            for (i in pixels) {
                mark[i] = k
                distance[i] = 0
                queue.add(i)
            }
            queue.forEach { i ->
                if (glyph.solid[i] && glyph.art[i]) outer[bin(glyph.light[i])]++
                if (distance[i] < (size * RING).toInt()) forEachNeighbour(i, size) { j ->
                    if (mark[j] != k) {
                        mark[j] = k
                        distance[j] = distance[i] + 1
                        queue.add(j)
                    }
                }
            }
            val own = median(inner)
            val around = median(outer)
            if (own < 0 || around < 0 || abs(own - around) < MIN_CONTRAST) return@forEachIndexed
            inside += inner.sum()
            for (b in (own - SAME_BINS).coerceAtLeast(0)..(own + SAME_BINS).coerceAtMost(BINS - 1)) leaked += outer[b]
        }
        return inside > 0 && leaked >= inside * MAX_LEAK
    }

    /** The pixels of each hole. */
    private fun eachHole(): List<IntArray> {
        val holes = ArrayList<IntArray>()
        val seen = BooleanArray(count)
        for (start in 0 until count) {
            if (!hole[start] || seen[start]) continue
            queue.clear()
            queue.add(start)
            seen[start] = true
            queue.forEach { i ->
                forEachNeighbour(i, size) { j ->
                    if (hole[j] && !seen[j]) {
                        seen[j] = true
                        queue.add(j)
                    }
                }
            }
            holes += queue.toArray()
        }
        return holes
    }

    private fun bin(light: Float) = (light * (BINS - 1) + 0.5f).toInt()

    /** Median bin of a brightness histogram; -1 for fewer than [MIN_PIXELS] pixels. */
    private fun median(histogram: IntArray): Int {
        val total = histogram.sum()
        if (total < MIN_PIXELS) return -1
        var run = 0
        return histogram.indices.first { b ->
            run += histogram[b]
            run * 2 >= total
        }
    }

    private companion object {
        /** Hole pixels continuing the colour around them, as a share of the glyph, from which it is an outline. */
        const val MAX_OUTLINE = 0.2f
        /** Brightness difference under which a hole pixel continues the colour of the glyph. */
        const val SAME_LIGHT = 0.06f
        /** Glyph pixels in a hole's own colour, as a share of the holes, from which the layers are apart. */
        const val MAX_LEAK = 0.3f
        /** Reach, as a share of the icon, of the glyph around a hole that is compared with it. */
        const val RING = 0.05f
        /** Steps of brightness. */
        const val BINS = 101
        /** Brightness difference, in [BINS], from which a hole shows a colour of its own. */
        const val MIN_CONTRAST = 15
        /** Bins either side of a hole's brightness that count as its colour (under 0.08). */
        const val SAME_BINS = 7
        const val MIN_PIXELS = 20
    }
}
