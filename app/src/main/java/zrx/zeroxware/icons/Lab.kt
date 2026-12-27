package zrx.zeroxware.icons

import kotlin.math.pow
import kotlin.math.sqrt

/** CIELAB (D65) colours, their alpha aside: lightness [l] (0..100) and the colour axes [a] and [b]. */
internal class Lab private constructor(val l: FloatArray, val a: FloatArray, val b: FloatArray) {
    val size get() = l.size

    /** How colourful colour [i] is; 0 for a grey. */
    fun chroma(i: Int) = sqrt(a[i] * a[i] + b[i] * b[i])

    /** The distance (ΔE) of each colour from [ground], one colour for all or one for each. */
    fun distancesFrom(ground: Lab): FloatArray {
        val each = ground.size == size
        return FloatArray(size) { i ->
            val g = if (each) i else 0
            val dl = l[i] - ground.l[g]
            val da = a[i] - ground.a[g]
            val db = b[i] - ground.b[g]
            sqrt(dl * dl + da * da + db * db)
        }
    }

    companion object {
        private const val ROOT_STEPS = 4096

        /** sRGB to linear light, by channel value. */
        private val LINEAR = FloatArray(256) {
            val c = it / 255f
            if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
        }

        /** CIELAB's f(t), the cube root with its linear foot, over 0..1 in [ROOT_STEPS]. */
        private val ROOT = FloatArray(ROOT_STEPS + 2) {
            val t = it / ROOT_STEPS.toDouble()
            (if (t > 0.008856) Math.cbrt(t) else 7.787 * t + 16.0 / 116.0).toFloat()
        }

        private fun root(t: Float): Float {
            val at = t.coerceIn(0f, 1f) * ROOT_STEPS
            val i = at.toInt()
            return ROOT[i] + (ROOT[i + 1] - ROOT[i]) * (at - i)
        }

        fun of(pixels: IntArray): Lab {
            val l = FloatArray(pixels.size)
            val a = FloatArray(pixels.size)
            val b = FloatArray(pixels.size)
            for (i in pixels.indices) {
                val c = pixels[i]
                val red = LINEAR[c shr 16 and 0xFF]
                val green = LINEAR[c shr 8 and 0xFF]
                val blue = LINEAR[c and 0xFF]
                val fx = root((red * 0.4124f + green * 0.3576f + blue * 0.1805f) / 0.95047f)
                val fy = root(red * 0.2126f + green * 0.7152f + blue * 0.0722f)
                val fz = root((red * 0.0193f + green * 0.1192f + blue * 0.9505f) / 1.08883f)
                l[i] = 116f * fy - 16f
                a[i] = 500f * (fx - fy)
                b[i] = 200f * (fy - fz)
            }
            return Lab(l, a, b)
        }
    }
}
