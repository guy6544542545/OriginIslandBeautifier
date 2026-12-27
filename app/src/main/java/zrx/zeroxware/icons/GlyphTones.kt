package zrx.zeroxware.icons

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import kotlin.math.abs

/**
 * iOS-style clear glyphs: white whose opacity follows the brightness of the app's own coloured
 * artwork under the glyph, so the parts of a multi-coloured logo become shades, plus a soft fade
 * from top to bottom.
 */
internal object GlyphTones {
    /** Opacity of the darkest part of a multi-coloured glyph, relative to its brightest. */
    private const val DARKEST = 0.42f
    /** Opacity lost from the top of the glyph to its bottom. */
    private const val FADE = 0.16f

    /** Draws [glyph] over a square of [size], toned by [artwork] laid out like it ([GlyphArt.shades]), or only faded. */
    fun draw(canvas: Canvas, glyph: Drawable, artwork: Drawable?, size: Int) {
        val shape = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        glyph.draw(Canvas(shape))
        val pixels = IconArt.pixelsOf(shape)
        tone(pixels, artwork?.let { GlyphArt(pixels, laidOut(it, glyph, size), size) }?.shades(), size)
        shape.setPixels(pixels, 0, size, 0, 0, size, size)
        canvas.drawBitmap(shape, 0f, 0f, null)
    }

    private fun laidOut(artwork: Drawable, glyph: Drawable, size: Int): IntArray {
        val saved = artwork.copyBounds()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        artwork.bounds = glyph.copyBounds()
        artwork.draw(Canvas(bitmap))
        artwork.bounds = saved
        return IconArt.pixelsOf(bitmap)
    }

    /** Turns the glyph's [pixels] into tones: [shades] of 0..1, -1 for none, and the fade. */
    private fun tone(pixels: IntArray, shades: FloatArray?, size: Int) {
        val first = pixels.indexOfFirst(::isSolid)
        val top = if (first < 0) size else first / size
        val span = (pixels.indexOfLast(::isSolid) / size - top).coerceAtLeast(1)
        for (i in pixels.indices) {
            val alpha = pixels[i] ushr 24
            if (alpha == 0) continue
            var opacity = 1f - FADE * (i / size - top).coerceIn(0, span) / span
            val shade = shades?.get(i) ?: -1f
            if (shade >= 0f) opacity *= DARKEST + (1f - DARKEST) * shade
            pixels[i] = ((alpha * opacity).toInt().coerceIn(0, 255) shl 24) or (pixels[i] and 0xFFFFFF)
        }
    }

    fun isSolid(pixel: Int) = pixel ushr 24 >= 128
}

/** A glyph's pixels and the app's coloured artwork under them, both [size] x [size]. */
internal class GlyphArt(private val pixels: IntArray, colors: IntArray, val size: Int) {
    val count = pixels.size
    /** Pixels of the glyph itself, without its soft edge. */
    val solid = BooleanArray(count) { GlyphTones.isSolid(pixels[it]) }
    /** Pixels with artwork, not its backdrop. */
    val art = BooleanArray(count)
    val light = FloatArray(count) { IconArt.luma(colors[it]) }

    init {
        val backdrop = backdrop(colors)
        for (i in 0 until count) art[i] = isArtwork(colors[i], backdrop)
    }

    /** The glyph's size in pixels. */
    val area = solid.count { it }

    fun isDrawn(i: Int) = pixels[i] ushr 24 != 0

    /**
     * The brightness of the artwork under each pixel of the glyph, 0 its darkest .. 1 its brightest
     * and -1 for none. Null for a one-colour logo, artwork drawn apart from the glyph (less than
     * [MIN_COVER] of its inside covered) and glyph holes the artwork disagrees with ([GlyphHoles]).
     */
    fun shades(): FloatArray? {
        var low = 1f
        var high = 0f
        for (i in 0 until count) if (solid[i] && art[i]) {
            if (light[i] < low) low = light[i]
            if (light[i] > high) high = light[i]
        }
        if (!isAligned() || high - low <= MIN_CONTRAST || GlyphHoles(this).disagree()) return null
        return ShadeMap(this, low, high).build()
    }

    /** Whether the artwork covers the glyph. The two may differ in scale by a few pixels, so the glyph's inside tells. */
    private fun isAligned(): Boolean {
        val inset = (size * INSET).toInt().coerceAtLeast(1)
        var covered = 0
        var inside = 0
        var insideCovered = 0
        for (i in 0 until count) {
            if (!solid[i]) continue
            if (art[i]) covered++
            val x = i % size
            val y = i / size
            if (x < inset || x >= size - inset || y < inset || y >= size - inset) continue
            if (!solid[i - inset] || !solid[i + inset] || !solid[i - inset * size] || !solid[i + inset * size]) continue
            inside++
            if (art[i]) insideCovered++
        }
        return if (inside > 0) insideCovered >= inside * MIN_COVER else covered >= area * MIN_COVER
    }

    /**
     * The artwork's opaque backdrop, one colour in all four corners (the white square of Play), or
     * null: it is not a colour of the logo.
     */
    private fun backdrop(colors: IntArray): Int? {
        val far = size - 1 - BACKDROP_INSET
        val corners = intArrayOf(
            colors[BACKDROP_INSET * size + BACKDROP_INSET], colors[BACKDROP_INSET * size + far],
            colors[far * size + BACKDROP_INSET], colors[far * size + far]
        )
        if (corners.any { it ushr 24 < MIN_ALPHA }) return null
        for (shift in CHANNELS) {
            val channel = corners.map { it shr shift and 0xFF }
            if (channel.max() - channel.min() > BACKDROP_TOLERANCE) return null
        }
        return corners[0]
    }

    private fun isArtwork(color: Int, backdrop: Int?): Boolean {
        if (color ushr 24 < MIN_ALPHA) return false
        if (backdrop == null) return true
        return CHANNELS.any { abs((color shr it and 0xFF) - (backdrop shr it and 0xFF)) > BACKDROP_TOLERANCE }
    }

    private companion object {
        val CHANNELS = intArrayOf(16, 8, 0)
        /** Artwork pixels below this are anti-aliasing, not a colour of the logo. */
        const val MIN_ALPHA = 160
        /** Brightness spread under which a logo counts as one colour. */
        const val MIN_CONTRAST = 0.12f
        /** Share of the glyph's inside the artwork must cover; less means the two layers are drawn differently. */
        const val MIN_COVER = 0.8f
        /** Depth, as a share of the icon, from which a glyph pixel counts as inside. */
        const val INSET = 0.025f
        /** The artwork's corners are read this far in, past any anti-aliasing. */
        const val BACKDROP_INSET = 2
        /** Channel difference within which a colour is the artwork's backdrop. */
        const val BACKDROP_TOLERANCE = 24
    }
}

/** The shades of [glyph], whose artwork's brightness goes from [low] to [high]. */
private class ShadeMap(private val glyph: GlyphArt, low: Float, high: Float) {
    private val size = glyph.size
    private val count = glyph.count
    private val shade = FloatArray(count) { -1f }
    /** The shade in [LEVELS] steps for each solid pixel, [LEVELS] itself without artwork, -1 outside. */
    private val level = IntArray(count) { -1 }

    init {
        for (i in 0 until count) if (glyph.solid[i]) {
            if (glyph.art[i]) {
                shade[i] = ((glyph.light[i] - low) / (high - low)).coerceIn(0f, 1f)
                level[i] = (shade[i] * (LEVELS - 1) + 0.5f).toInt()
            } else level[i] = LEVELS
        }
    }

    fun build(): FloatArray {
        absorbDetails()
        shadeRim()
        shadeSoftEdge()
        return shade
    }

    /**
     * A part of one shade mostly bordered by one other shade ([DOMINANT]) is a detail when it is
     * smaller than [MIN_PART] of the glyph or a stroke no thicker than [THIN]: an anti-aliased seam
     * or a detail the monochrome layer draws a little apart. It takes the shade around it. A band
     * of a gradient lies between two shades and keeps its own, so gradients stay smooth.
     */
    private fun absorbDetails() {
        val minPart = (glyph.area * MIN_PART).toInt()
        val depth = distanceToEdge(level, size)
        val seen = BooleanArray(count)
        val part = PixelQueue(count)
        val votes = IntArray(LEVELS + 1)
        for (start in 0 until count) {
            if (level[start] < 0 || seen[start]) continue
            val own = level[start]
            var deepest = 0f
            votes.fill(0)
            part.clear()
            part.add(start)
            seen[start] = true
            part.forEach { i ->
                if (depth[i] > deepest) deepest = depth[i]
                forEachNeighbour(i, size) { j ->
                    if (level[j] == own) {
                        if (!seen[j]) {
                            seen[j] = true
                            part.add(j)
                        }
                    } else if (level[j] >= 0) votes[level[j]]++
                }
            }
            val total = votes.sum()
            val around = votes.indices.maxBy { votes[it] }
            if (total == 0 || votes[around] < total * DOMINANT || part.size >= minPart && deepest > size * THIN) continue
            part.forEach { i ->
                level[i] = around
                shade[i] = if (around == LEVELS) -1f else around / (LEVELS - 1f)
            }
        }
    }

    /** The glyph's rim ([RIM]) may reach past the artwork or onto its backdrop: it takes the shade from further in. */
    private fun shadeRim() {
        val depth = distanceToEdge(IntArray(count) { if (glyph.solid[it]) 0 else -1 }, size)
        val rim = (0 until count).filter { glyph.solid[it] && depth[it] < size * RIM }.sortedByDescending { depth[it] }
        for (i in rim) {
            var from = -1
            var deepest = depth[i]
            forEachNeighbour(i, size) { j ->
                if (level[j] >= 0 && depth[j] > deepest) {
                    from = j
                    deepest = depth[j]
                }
            }
            if (from >= 0) copy(from, i)
        }
    }

    /** The glyph's soft edge, two pixels at most, copies the shade next to it. */
    private fun shadeSoftEdge() = repeat(2) {
        for (i in 0 until count) {
            if (level[i] >= 0 || !glyph.isDrawn(i)) continue
            var from = -1
            forEachNeighbour(i, size) { j -> if (from < 0 && level[j] >= 0) from = j }
            if (from >= 0) copy(from, i)
        }
    }

    private fun copy(from: Int, to: Int) {
        shade[to] = shade[from]
        level[to] = level[from]
    }

    private companion object {
        /** Shade steps used to find the parts of a logo. */
        const val LEVELS = 6
        /** Share of the glyph under which a part of one shade counts as a detail, not a colour of the logo. */
        const val MIN_PART = 0.025f
        /** Half thickness, as a share of the icon, up to which a part of one shade is a stroke. */
        const val THIN = 0.02f
        /** Share of a part's border one other shade must hold for the part to be a detail inside it. */
        const val DOMINANT = 0.6f
        /** Depth, as a share of the icon, of the glyph's rim that takes its shade from further in. */
        const val RIM = 0.015f
    }
}
