package zrx.zeroxware.icons

import kotlin.math.min

/*
 * Tools on square pictures of [size] x [size] values, one a pixel, row by row.
 */

/** Calls [action] with each of the up to four pixels beside pixel [i]. */
internal inline fun forEachNeighbour(i: Int, size: Int, action: (Int) -> Unit) {
    val x = i % size
    if (x > 0) action(i - 1)
    if (x < size - 1) action(i + 1)
    if (i >= size) action(i - size)
    if (i + size < size * size) action(i + size)
}

/** Pixels to visit, first in first out: those added while [forEach] runs are visited too. */
internal class PixelQueue(capacity: Int) {
    private val pixels = IntArray(capacity)
    var size = 0
        private set

    operator fun get(at: Int) = pixels[at]
    fun add(pixel: Int) { pixels[size++] = pixel }
    fun clear() { size = 0 }
    fun toArray(): IntArray = pixels.copyOf(size)

    inline fun forEach(visit: (Int) -> Unit) {
        var at = 0
        while (at < size) visit(this[at++])
    }
}

private val NEIGHBOUR_DX = intArrayOf(-1, 0, -1, 1)
private val NEIGHBOUR_DY = intArrayOf(0, -1, -1, -1)
private val NEIGHBOUR_STEP = floatArrayOf(1f, 1f, 1.4f, 1.4f)

/** Chamfer distance from each pixel of a [region] (an id, 0 or more) to the nearest pixel of another one or the border. */
internal fun distanceToEdge(region: IntArray, size: Int): FloatArray {
    val distance = FloatArray(region.size) { if (region[it] < 0) 0f else Float.MAX_VALUE }
    // Down from the top left corner, then back up: each pass looks at the neighbours it has been to.
    fun sweep(range: IntProgression, side: Int) {
        for (y in range) for (x in range) {
            val i = y * size + x
            if (region[i] < 0) continue
            var best = distance[i]
            for (k in 0 until 4) {
                val nx = x + side * NEIGHBOUR_DX[k]
                val ny = y + side * NEIGHBOUR_DY[k]
                if (nx !in 0 until size || ny !in 0 until size) {
                    best = min(best, 1f)
                    continue
                }
                val j = ny * size + nx
                best = min(best, if (region[j] != region[i]) NEIGHBOUR_STEP[k] else distance[j] + NEIGHBOUR_STEP[k])
            }
            distance[i] = best
        }
    }
    sweep(0 until size, 1)
    sweep(size - 1 downTo 0, -1)
    return distance
}

/** The least [level] (up to 255) in the square [radius] around each pixel, edge pixels repeated past the edge. */
internal fun erode(level: IntArray, size: Int, radius: Int): IntArray {
    val rows = IntArray(level.size)
    for (y in 0 until size) for (x in 0 until size) {
        var least = 255
        for (dx in -radius..radius) least = min(least, level[y * size + (x + dx).coerceIn(0, size - 1)])
        rows[y * size + x] = least
    }
    val out = IntArray(level.size)
    for (y in 0 until size) for (x in 0 until size) {
        var least = 255
        for (dy in -radius..radius) least = min(least, rows[(y + dy).coerceIn(0, size - 1) * size + x])
        out[y * size + x] = least
    }
    return out
}
