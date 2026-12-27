package zrx.zeroxware.core

/** From [a] at [t] = 0 to [b] at 1; past either end it goes on straight. */
internal fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/** [x] clamped to 0..1 and eased at both ends. */
internal fun smoothstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
