package zrx.zeroxware.glass

import android.graphics.Color

/**
 * The colour masks among the arguments of vivo's material setters: two or three in a row, each a
 * colour, an opacity and a fusion (its blend mode, 0 = plain), then the opacity and fusion of them
 * all together. Reads and writes go straight to [args].
 */
internal class GlassMasks private constructor(private val args: Array<Any?>, private val first: Int, private val count: Int) {
    fun color(mask: Int) = args.getOrNull(first + mask * 3) as? Int

    fun opacity(mask: Int) = args.getOrNull(first + mask * 3 + 1) as? Float

    fun fusion(mask: Int) = args.getOrNull(first + mask * 3 + 2) as? Int

    /** One of the masks is a state fill (an active tile, a slider's level), not the glass itself. */
    val dense get() = (0 until count).any { (opacity(it) ?: 0f) >= STATE_FILL_OPACITY }

    /** No mask at all: a plain blur. */
    val plain get() = (0 until count).all { (opacity(it) ?: 0f) <= 0f }

    /** Leaves one plain mask of [color] at [opacity]. */
    fun only(color: Int, opacity: Float) {
        for (mask in 0 until count) set(mask, if (mask == 0) color else 0, if (mask == 0) opacity else 0f, 0)
        args[first + count * 3] = 1f
        args[first + count * 3 + 1] = 0
    }

    /**
     * The masks at the [style]'s tint, tone and frost. The shade's background is made of dense
     * blend masks ([denseBlend]); elsewhere a dense mask is a state fill and stays.
     */
    fun recolor(style: GlassStyle, denseBlend: Boolean, tinted: Boolean) {
        for (mask in 0 until count) {
            val color = color(mask) ?: continue
            val opacity = opacity(mask) ?: continue
            val fusion = fusion(mask) ?: continue
            if (opacity >= STATE_FILL_OPACITY && !(denseBlend && fusion != 0)) continue
            // In SystemUI the glass is mostly dark masks in blend modes, and a tint on them turns
            // deep navy (also from an extra mask on top): only light plain masks take it there.
            val tint = tinted || fusion == 0 && opacity > 0f && luminance(color) >= LIGHT_MASK
            set(mask, style.color(color, tint), style.opacity(opacity, fusion, tint), fusion)
        }
    }

    private fun set(mask: Int, color: Int, opacity: Float, fusion: Int) {
        args[first + mask * 3] = color
        args[first + mask * 3 + 1] = opacity
        args[first + mask * 3 + 2] = fusion
    }

    private fun luminance(color: Int) = (0.2126f * Color.red(color) + 0.7152f * Color.green(color) + 0.0722f * Color.blue(color)) / 255f

    companion object {
        private const val STATE_FILL_OPACITY = 0.6f
        private const val LIGHT_MASK = 0.6f

        /** Of setMaterialCustomized(blurRadius, saturation, masks[, positionType]); null for its Bundle form. */
        fun customized(args: Array<Any?>) =
            if (args.size >= 10 && args[2] is Int) GlassMasks(args, 2, if (args.size >= 13) 3 else 2) else null

        /** Of setMaterialMaskFusion(saturation, masks); null for its Bundle form. */
        fun fusion(args: Array<Any?>) =
            if (args.size >= 9 && args[1] is Int) GlassMasks(args, 1, if (args.size >= 12) 3 else 2) else null
    }
}
