package zrx.zeroxware.icons

import android.graphics.Color
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** An icon on a plate of its own (vivo's apps): [pixels] of [size] x [size], the plate over the square. */
internal class PlatedIcon private constructor(
    private val pixels: IntArray, private val size: Int, private val area: Int,
    private val top: Int, private val bottom: Int, private val left: Int, private val right: Int
) {
    /**
     * The logo is what stands apart from the plate, taken as a gradient fitted to its rim or as its
     * rim's commonest colour, whichever leaves fewer pixels half-way between the two (a logo's edges
     * are sharp, a gradient taken for a flat plate is not) and less logo. Null when the two disagree
     * while the chosen one is unsure ([UNSURE]): shaded objects, like vivo's folder and its store's
     * bag.
     */
    fun logo(notes: StringBuilder): Logo? {
        val flat = rimColour() ?: return null
        val fitted = rimGradient() ?: return null
        val colours = Lab.of(pixels)
        val byColour = Logo(pixels, colours, Lab.of(intArrayOf(flat)), size, area)
        val byGradient = Logo(pixels, colours, Lab.of(fitted), size, area)
        val chosen = if (byGradient.unsure + 0.1f * byGradient.cover <= byColour.unsure + 0.1f * byColour.cover) byGradient else byColour
        val gap = abs(byGradient.cover - byColour.cover)
        notes.append("plate ").append(if (chosen === byGradient) "gradient" else "colour")
            .append(" half ").append(chosen.unsure.note()).append(" gap ").append(gap.note()).append(' ')
        if (chosen.unsure > UNSURE && gap > COVER_GAP || gap > WIDE_GAP && chosen.unsure > DOUBTFUL) {
            notes.append("unsure ")
            return null
        }
        return chosen
    }

    /** Each solid pixel of the plate's rim, [width] wide: its place and its colour. */
    private inline fun forRim(width: Int, action: (x: Int, y: Int, colour: Int) -> Unit) {
        for (y in top..bottom) for (x in left..right) {
            if (y in top + width..bottom - width && x in left + width..right - width) continue
            val colour = pixels[y * size + x]
            if (colour ushr 24 >= SOLID) action(x, y, colour)
        }
    }

    /** The commonest colour, in steps of 8, of the plate's rim, 3/20 of its side wide. */
    private fun rimColour(): Int? {
        val width = 3 * max(2, (bottom - top) / 20)
        val counts = IntArray(1 shl 15)
        forRim(width) { _, _, c -> counts[step8(c)]++ }
        val commonest = counts.indices.maxBy { counts[it] }
        val count = counts[commonest]
        if (count == 0) return null
        val sums = LongArray(3)
        forRim(width) { _, _, c -> if (step8(c) == commonest) for (k in 0..2) sums[k] += channel(c, k).toLong() }
        fun mean(k: Int) = ((sums[k] + count / 2) / count).toInt()
        return Color.rgb(mean(0), mean(1), mean(2))
    }

    private fun step8(c: Int) = (c shr 19 and 0x1F shl 10) or (c shr 11 and 0x1F shl 5) or (c shr 3 and 0x1F)

    /** The rim's pixels: their places, 0..1 across the picture, and their colours. */
    private class Rim(val x: FloatArray, val y: FloatArray, val colours: IntArray) {
        val count get() = colours.size
    }

    private fun rim(width: Int): Rim {
        var count = 0
        forRim(width) { _, _, _ -> count++ }
        val rim = Rim(FloatArray(count), FloatArray(count), IntArray(count))
        var at = 0
        forRim(width) { x, y, c ->
            rim.x[at] = x / size.toFloat()
            rim.y[at] = y / size.toFloat()
            rim.colours[at++] = c
        }
        return rim
    }

    /**
     * The plate's colour at every pixel: a plane fitted by least squares to its rim, 1/16 of its
     * side wide, then twice more to the 60 % of the rim it fits best (not the logo where it reaches
     * the rim).
     */
    private fun rimGradient(): IntArray? {
        val rim = rim(max(2, (bottom - top) / 16))
        if (rim.count < 3) return null
        var kept = BooleanArray(rim.count) { true }
        var planes = fit(rim, kept) ?: return null
        repeat(2) {
            if (kept.count { it } > 30) {
                val misfit = FloatArray(rim.count) { i -> misfit(planes, rim, i) }
                val limit = quantile(misfit, 0.6f)
                kept = BooleanArray(rim.count) { misfit[it] <= limit }
            }
            planes = fit(rim, kept) ?: return null
        }
        return IntArray(size * size) { i ->
            val x = (i % size) / size.toFloat()
            val y = (i / size) / size.toFloat()
            fun value(k: Int) = planes[k].at(x, y).roundToInt().coerceIn(0, 255)
            Color.rgb(value(0), value(1), value(2))
        }
    }

    /** One channel over the picture: c0 + c1 x + c2 y. */
    private class Plane(private val c: DoubleArray) {
        fun at(x: Float, y: Float) = c[0] + c[1] * x + c[2] * y
    }

    private fun misfit(planes: List<Plane>, rim: Rim, i: Int): Float {
        var sum = 0.0
        for (k in 0..2) {
            val miss = planes[k].at(rim.x[i], rim.y[i]) - channel(rim.colours[i], k)
            sum += miss * miss
        }
        return sqrt(sum).toFloat()
    }

    /** The least-squares plane of each channel over the [kept] points of the [rim]; null when they lie on a line. */
    private fun fit(rim: Rim, kept: BooleanArray): List<Plane>? {
        val m = DoubleArray(9)
        val v = Array(3) { DoubleArray(3) }
        for (i in kept.indices) {
            if (!kept[i]) continue
            val x = rim.x[i].toDouble()
            val y = rim.y[i].toDouble()
            m[0] += 1.0
            m[1] += x
            m[2] += y
            m[4] += x * x
            m[5] += x * y
            m[8] += y * y
            for (k in 0..2) {
                val c = channel(rim.colours[i], k).toDouble()
                v[k][0] += c
                v[k][1] += c * x
                v[k][2] += c * y
            }
        }
        m[3] = m[1]
        m[6] = m[2]
        m[7] = m[5]
        val det = det3(m)
        if (abs(det) < 1e-9) return null
        // Cramer's rule: each unknown's column swapped for the channel's sums.
        return v.map { sums -> Plane(DoubleArray(3) { column -> det3(DoubleArray(9) { if (it % 3 == column) sums[it / 3] else m[it] }) / det }) }
    }

    private fun det3(m: DoubleArray) =
        m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6]) + m[2] * (m[3] * m[7] - m[4] * m[6])

    /** The [share] quantile of [values], linearly between neighbours. */
    private fun quantile(values: FloatArray, share: Float): Float {
        val sorted = values.copyOf().apply { sort() }
        val at = share * (sorted.size - 1)
        val below = floor(at).toInt()
        val above = min(below + 1, sorted.size - 1)
        return sorted[below] + (sorted[above] - sorted[below]) * (at - below)
    }

    /** Channel [k] of [colour]: 0 red, 1 green, 2 blue. */
    private fun channel(colour: Int, k: Int) = colour shr (16 - 8 * k) and 0xFF

    companion object {
        /** Pixels at least this opaque are a vivo icon's plate. */
        const val SOLID = 251
        /**
         * The plate's two models (a gradient, a flat colour) cover the logo this differently while
         * the chosen one leaves this much of the plate half-way between logo and plate: the logo is
         * a shaded object, not a logo on a plate.
         */
        private const val COVER_GAP = 0.05f
        private const val UNSURE = 0.15f
        private const val WIDE_GAP = 0.15f
        private const val DOUBTFUL = 0.05f

        /** The icon in [pixels] on its plate; null when nothing in it is [SOLID]. */
        fun of(pixels: IntArray, size: Int): PlatedIcon? {
            val plate = IconArt.box(pixels, size, SOLID)?.rect ?: return null
            return PlatedIcon(pixels, size, pixels.count { it ushr 24 >= 128 }, plate.top, plate.bottom - 1, plate.left, plate.right - 1)
        }
    }
}
