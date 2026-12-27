package zrx.zeroxware.icons

import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import zrx.zeroxware.core.smoothstep

/**
 * A [logo] in tones of white by its lightness: the strongest ink (the lightest, or as
 * [darkStrengths] has it for a logo darker than its ground) [PEAK], the faintest [FAINTEST]
 * (nearer [PEAK] for lightnesses close together), one flat tone [PEAK]. What it finds goes to
 * [notes].
 */
internal class ClearTones(private val logo: Logo, private val notes: StringBuilder) {
    private val size = logo.size
    private val count = logo.pixels.size
    private val visible = logo.visible
    /** [visible] in steps of 255. */
    private val levels by lazy { IntArray(count) { (visible[it] * 255f).toInt() } }

    private fun light(i: Int) = logo.colours.l[i] / 100f

    /**
     * A byte of opacity a pixel. Null for a picture: one covering over [MAX_COVER] of the icon, or
     * textured in many colours; and for a logo of hardly any pixels.
     */
    fun make(): ByteArray? {
        notes.append("cover ").append(logo.cover.note()).append(' ')
        if (logo.cover > MAX_COVER) return nothing("picture ")
        val lights = LightHistogram()
        var light = 0.0
        var ground = 0.0
        for (i in 0 until count) {
            val v = visible[i]
            if (v <= 0f) continue
            lights.add(light(i), v.toDouble())
            light += light(i) * v
            ground += logo.under[i] * v
        }
        if (lights.total < Logo.MIN_WEIGHT * count / (Logo.ANALYSIS * Logo.ANALYSIS).toFloat()) return nothing("empty ")
        val low = lights.percentile(0.05)
        val spread = lights.percentile(0.95) - low
        val darker = light / lights.total < ground / lights.total - DARKER
        notes.append(if (darker) "darker" else "lighter").append(" spread ").append(spread.note()).append(' ')
        // The tones' range: none for one tone (all PEAK), all of PEAK - FAINTEST from FULL_SPREAD on.
        val range = (PEAK - FAINTEST) * ((spread - FLAT_SPREAD) / (FULL_SPREAD - FLAT_SPREAD)).coerceIn(0f, 1f)
        val strengths = if (darker && range > 0f) darkStrengths() else null
        val alpha = FloatArray(count)
        for (i in 0 until count) {
            if (visible[i] <= 0f) continue
            val strength = when {
                range <= 0f -> 1f
                strengths != null -> strengths[i]
                else -> ((light(i) - low) / spread).coerceIn(0f, 1f)
            }
            alpha[i] = min(1f, visible[i] * (PEAK - range * (1f - strength.pow(MIDDLE))))
        }
        if (isTextured(alpha)) return nothing("picture ")
        return ByteArray(count) { (alpha[it] * 255f + 0.5f).toInt().toByte() }
    }

    private fun nothing(why: String): ByteArray? {
        notes.append(why)
        return null
    }

    /**
     * How strong each pixel of a logo darker than its ground is, 0 faintest .. 1 strongest. Its
     * colours by darkness among them: the darkest colour strongest (Gmail's M, Chrome's segments).
     * Its greys by their own lightness ([greyStrengths]). Edges are blends: the colours are told by
     * the pixels at least [HALF_LOGO] logo, the greys by the logo's inside ([CORE]).
     */
    private fun darkStrengths(): FloatArray {
        val least = leastTold()
        val colour = colourfulness(least)
        val core = erode(levels, size, share(CORE))
        val colours = LightHistogram()
        val greys = LightHistogram()
        val insideGreys = LightHistogram()
        var weight = 0.0
        for (i in 0 until count) {
            val v = visible[i]
            if (v <= 0f || v < least) continue
            val coloured = (v * colour[i]).toDouble()
            weight += v
            colours.add(light(i), coloured)
            greys.add(light(i), v - coloured)
            if (core[i] >= 128) insideGreys.add(light(i), v - coloured)
        }
        val share = if (weight > 0.0) (colours.total / weight).toFloat() else 0f
        notes.append("colour ").append(share.note())
        val byGrey = greyStrengths(if (insideGreys.total >= MIN_CORE * greys.total) insideGreys else greys, colour, 1f - share)
        val lightest = colours.percentile(0.95)
        val spread = lightest - colours.percentile(0.05)
        return FloatArray(count) { i ->
            if (visible[i] <= 0f) return@FloatArray 0f
            val byColour = if (spread < FLAT_SPREAD) 1f else ((lightest - light(i)) / spread).coerceIn(0f, 1f)
            colour[i] * byColour + (1f - colour[i]) * byGrey[i]
        }
    }

    /** The share of logo a pixel needs to tell its colours: [HALF_LOGO], unless hardly any have it. */
    private fun leastTold(): Float {
        var all = 0.0
        var halfOrMore = 0.0
        for (v in visible) {
            if (v <= 0f) continue
            all += v
            if (v >= HALF_LOGO) halfOrMore += v
        }
        return if (halfOrMore >= MIN_HALF * all) HALF_LOGO else 0f
    }

    /** How much of a colour each pixel is, 0 a grey .. 1; all 1 for a logo that is [MOSTLY_COLOUR]. */
    private fun colourfulness(least: Float): FloatArray {
        val colour = FloatArray(count) { i ->
            if (visible[i] > 0f) smoothstep((logo.colours.chroma(i) - GREY_CHROMA) / (COLOUR_CHROMA - GREY_CHROMA)) else 0f
        }
        var solid = 0.0
        var coloured = 0.0
        for (i in 0 until count) {
            val v = visible[i]
            if (v <= 0f || v < least) continue
            solid += v
            coloured += v * colour[i]
        }
        if (solid > 0.0 && coloured >= MOSTLY_COLOUR * solid) colour.fill(1f)
        return colour
    }

    /**
     * The strengths of [greys] of several levels by their lightness: a camera's black barrel faint
     * and its light rim strong, as iOS draws its camera. A grey at the logo's edge ([BLEND]) is as
     * strong as the inside next to it, not by the lighter blend (a black ring on a white plate would
     * get a white outline). A part of one grey is [flat], as strong as the logo is grey: a black
     * logo full, a black stroke in a red one (Chrome's label strip, an umbrella's handle) faint.
     */
    private fun greyStrengths(greys: LightHistogram, colour: FloatArray, flat: Float): FloatArray {
        val low = greys.percentile(0.05)
        val spread = greys.percentile(0.95) - low
        notes.append(" greys ").append(spread.note()).append(' ')
        if (spread < FLAT_SPREAD) return FloatArray(count) { flat }
        val strengths = FloatArray(count) { ((light(it) - low) / spread).coerceIn(0f, 1f) }
        val blend = share(BLEND)
        val inner = erode(levels, size, blend)
        val plain = IntArray(count) { if (inner[it] >= 128 && colour[it] < 0.5f) (strengths[it] * 255f).toInt() else 255 }
        val nextInside = erode(plain, size, blend + 1)
        for (i in 0 until count) if (visible[i] > 0f && inner[i] < 128) strengths[i] = min(strengths[i], nextInside[i] / 255f)
        return strengths
    }

    /** [part] of the picture's side in pixels, at least one. */
    private fun share(part: Float) = max(1, (part * size).roundToInt())

    /** Whether the logo is a picture: [RICH] in colours and textured. */
    private fun isTextured(alpha: FloatArray): Boolean {
        val colours = countColours(alpha)
        notes.append("colours ").append(colours).append(' ')
        if (colours < RICH) return false
        val texture = texture()
        notes.append("texture ").append(texture.note()).append(' ')
        return texture > MAX_TEXTURE
    }

    /** How many colours (8 levels a channel) hold over [COLOUR_SHARE] of the logo's weight each. */
    private fun countColours(alpha: FloatArray): Int {
        val sums = DoubleArray(512)
        var total = 0.0
        for (i in 0 until count) {
            if (alpha[i] <= 0f) continue
            val c = logo.pixels[i]
            sums[(c shr 21 and 7 shl 6) or (c shr 13 and 7 shl 3) or (c shr 5 and 7)] += alpha[i].toDouble()
            total += alpha[i]
        }
        return sums.count { it > COLOUR_SHARE * total }
    }

    /**
     * The share of the logo's inside ([INSIDE] px in from its edge at [Logo.ANALYSIS]) with sharp
     * detail, a colour change over [EDGE] a pixel. A picture's is high, a logo's (flat, or a
     * gradient) low.
     */
    private fun texture(): Float {
        val ratio = size / Logo.ANALYSIS.toFloat()
        val inside = erode(levels, size, max(1, (INSIDE * ratio).roundToInt()))
        val step = max(1, ratio.roundToInt())
        var solid = 0
        var sharp = 0
        for (i in 0 until count) {
            if (inside[i] <= INSIDE_LEVEL) continue
            solid++
            if (squaredChange(i % size, i / size, step) > EDGE * EDGE) sharp++
        }
        return if (solid > MIN_INSIDE * ratio * ratio) sharp / solid.toFloat() else 0f
    }

    /**
     * The squared colour change (ΔE) at ([x], [y]), across [step] pixels either side, one side at
     * the edge of the picture. A bigger picture has a bigger step: the same span of the icon.
     */
    private fun squaredChange(x: Int, y: Int, step: Int): Float {
        val left = max(0, x - step)
        val right = min(size - 1, x + step)
        val top = max(0, y - step)
        val bottom = min(size - 1, y + step)
        fun along(channel: FloatArray): Float {
            val dx = (channel[y * size + right] - channel[y * size + left]) * step / (right - left)
            val dy = (channel[bottom * size + x] - channel[top * size + x]) * step / (bottom - top)
            return dx * dx + dy * dy
        }
        return along(logo.colours.l) + along(logo.colours.a) + along(logo.colours.b)
    }

    private companion object {
        /** The opacity of a logo's strongest tone: not full white, iOS's clear glyphs are greyer. */
        const val PEAK = 0.88f
        /** The opacity of a logo's faintest tone. */
        const val FAINTEST = 0.28f
        /** Strengths go to tones by this power: middle ones greyer. */
        const val MIDDLE = 1.4f
        /** A logo's spread of lightness (5th to 95th percentile) under which it is one tone: plain white. */
        const val FLAT_SPREAD = 0.08f
        /** The spread from which a logo's tones go all the way to [FAINTEST]; a narrower one stays nearer [PEAK]. */
        const val FULL_SPREAD = 0.2f
        /** A logo darker than its ground by this much, on average, has its tones by [darkStrengths]. */
        const val DARKER = 0.08f
        /** A logo covering more of the icon than this is a picture with a ground of its own. */
        const val MAX_COVER = 0.6f

        /** A logo this much colour (by weight) is all colour: its greyish pixels are blends of its colours (Gemini's star). */
        const val MOSTLY_COLOUR = 0.9f
        /** Colourfulness (CIELAB chroma) under which a pixel is grey, and over which it is colour. */
        const val GREY_CHROMA = 8f
        const val COLOUR_CHROMA = 24f
        /** Pixels at least this much logo hold its colours; edges are blends. Unless they are under [MIN_HALF] of it. */
        const val HALF_LOGO = 0.5f
        const val MIN_HALF = 0.3f
        /** A logo's greys are told from its inside, this share of the side in from its edge (fur, blends); unless under [MIN_CORE] of them. */
        const val CORE = 0.03f
        const val MIN_CORE = 0.25f
        /** How wide a logo's edge is blended with its ground, as a share of the side. */
        const val BLEND = 0.007f

        /** A picture's texture: more of the logo's inside than this with sharp detail ([EDGE]) ... */
        const val MAX_TEXTURE = 0.2f
        /** ... in at least this many colours (8 levels a channel), each over [COLOUR_SHARE] of the logo. */
        const val RICH = 15
        const val COLOUR_SHARE = 0.003f
        /** A colour change a pixel (ΔE) that is sharp detail. */
        const val EDGE = 12f
        /** The logo's inside: [INSIDE] px (at [Logo.ANALYSIS]) from its edge, where it is over [INSIDE_LEVEL] of 255. */
        const val INSIDE = 4
        const val INSIDE_LEVEL = 200
        /** Fewer inside pixels than this (at [Logo.ANALYSIS]) have no texture to tell. */
        const val MIN_INSIDE = 100
    }
}

/** Weights by lightness (0..1). */
private class LightHistogram {
    private val weights = DoubleArray(STEPS)
    var total = 0.0
        private set

    fun add(light: Float, weight: Double) {
        weights[(light * (STEPS - 1) + 0.5f).toInt().coerceIn(0, STEPS - 1)] += weight
        total += weight
    }

    /** The lightness under which [share] of the weight lies; 0 without any weight. */
    fun percentile(share: Double): Float {
        if (total <= 0.0) return 0f
        var sum = 0.0
        for (k in weights.indices) {
            sum += weights[k]
            if (sum >= share * total) return k / (STEPS - 1f)
        }
        return 1f
    }

    private companion object {
        const val STEPS = 256
    }
}

/** A number for the log. */
internal fun Float.note(): String = String.format(Locale.ROOT, "%.3f", this)
