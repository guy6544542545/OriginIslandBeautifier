package zrx.zeroxware.glass

import java.security.MessageDigest

/** vivo's glass shader and what the module makes of it: the texts [GlassShader] writes. */
internal object GlassShaderText {
    /** What of vivo's GlassFilter is replaced: from its first line under `uNeedLiquidGlass` to its return. */
    private const val FUNCTION = "half4 GlassFilter(float2 coord, float3 sdf, float2 halfSize, float2 centers, float2 lightNormal, float anisotropyScale){"
    private const val START = "float minSize = min(size.x, size.y);"
    private const val END = "return half4(col.rgb * sdf_alpha, srcCol.a * sdf_alpha);"
    private const val OLD_LENGTH = 8187
    private const val OLD_SHA = "7bbfa401e93d7342d16e313f1bf749670c71b8b43697cac6b6be865fa5114ee8"

    /** vivo's glass shaders in this process's memory, and the function they were made of. */
    fun find(): List<HwuiStrings.Text> = HwuiStrings.find(OLD_LENGTH, START)

    /** A shader Skia compiles, not only the function the others were made of. */
    fun isWhole(text: HwuiStrings.Text) = "half4 main(" in text.source

    /** Where vivo's body starts in [text], [OLD_LENGTH] long; null when it is not the known one. */
    private fun known(text: HwuiStrings.Text): Int? {
        val function = text.source.indexOf(FUNCTION)
        val from = text.source.indexOf(START, function)
        val to = from + OLD_LENGTH
        if (function < 0 || from < 0 || to > text.source.length || !text.source.startsWith(END, to - END.length)) return null
        val sha = MessageDigest.getInstance("SHA-256").digest(text.bytes.copyOfRange(from, to)).joinToString("") { "%02x".format(it) }
        return if (sha == OLD_SHA) from else null
    }

    /**
     * [text] as vivo has it, but for its dispersion ([FRINGES]): seven samples from red to violet
     * along the edge's normal, here for every glass of the process and all round its edge. vivo
     * scales them by x * y from the centre (nothing along the middle of each side, the colours
     * swapped from corner to corner) and draws them only where a view asks. Padded to the same
     * length; null when vivo's text is not the known one.
     */
    fun fringed(text: HwuiStrings.Text): String? {
        val source = text.source
        val from = known(text) ?: return null
        var body = source.substring(from, from + OLD_LENGTH)
        FRINGES.forEach { (old, new) ->
            val at = body.indexOf(old)
            if (at < 0 || body.indexOf(old, at + 1) >= 0) return null
            body = body.replace(old, new)
        }
        return (source.substring(0, from) + body + source.substring(from + OLD_LENGTH)).padEnd(source.length)
    }

    /**
     * vivo's dispersion made fringes: red from [ORIGIN_FRINGE] of the lens's own shift deeper in,
     * violet as far out, about what iOS shows ([BODY]'s at 100 %); one sample where nothing bends.
     */
    private const val ORIGIN_FRINGE = "0.2"
    private val FRINGES = listOf(
        "if (uDispersionIntensity <= 0.0) {" to "if (d == 0.0) {",
        "float dispScale = (centeredCoord.x * centeredCoord.y) / (halfSize.x * halfSize.y);" to "float dispScale = $ORIGIN_FRINGE;",
        "float2 dispersedCoord = d * nrm * dispScale * uDispersionIntensity;" to "float2 dispersedCoord = d * nrm * dispScale;",
        "float sat = uDispersionSaturation;" to "float sat = 1.0;"
    )

    /** [text] with [BODY] instead of vivo's, padded to the same length; null when vivo's is not the known one. */
    fun replaced(text: HwuiStrings.Text): String? {
        val source = text.source
        val function = source.indexOf(FUNCTION)
        val from = known(text) ?: return null
        val to = from + OLD_LENGTH
        val fusion = source.contains(MOVED_FUSION[1])
        var rest = source.substring(to)
        (if (fusion) MOVED_FUSION else MOVED).forEach { line ->
            val at = source.indexOf(line)
            if (at < to || source.indexOf(line, at + 1) >= 0) return null
            rest = rest.replace(line, "")
        }
        val head = (if (fusion) HEAD_FUSION else HEAD) + "\n" + TONE + "\n"
        val fresh = source.substring(0, function) + head + source.substring(function, from) + BODY + rest
        return if (fresh.length > source.length) null else fresh.padEnd(source.length)
    }

    /**
     * The helpers put before vivo's function in the plain and the glowing glass: the corner the
     * point belongs to (radius, exponent) and the real normal.
     */
    private val HEAD = """
        uniform int uIsG2Style;
        uniform float4 uCornerRadius;
        uniform float4 uRadiusCurvature;
        float2 zrxCorner(float2 c) {
            if (c.x < 0.0) { return c.y < 0.0 ? float2(uCornerRadius.x, uRadiusCurvature.x) : float2(uCornerRadius.w, uRadiusCurvature.w); }
            return c.y < 0.0 ? float2(uCornerRadius.y, uRadiusCurvature.y) : float2(uCornerRadius.z, uRadiusCurvature.z);
        }
        float2 zrxNormal(float2 c, float2 halfSize, float2 n) {
            return gradSdRoundedRect(c, halfSize, uCornerRadius, uRadiusCurvature, uIsG2Style);
        }
        """.trimIndent()

    /** The same for shapes that melt together: their common outline has only the normal it came with. */
    private val HEAD_FUSION = """
        uniform int uIsG2Style;
        uniform float uCornerRadius[3];
        uniform float uRadiusCurvature[3];
        float2 zrxCorner(float2 c) { return float2(uCornerRadius[0], uRadiusCurvature[0]); }
        float2 zrxNormal(float2 c, float2 halfSize, float2 n) { return n; }
        """.trimIndent()

    /**
     * The tone is iOS's shell glass (home screen, dock, control centre), measured on iOS
     * screenshots right inside the edge against the backdrop right outside it: over a dark
     * backdrop it lifts it by about 25 of 255 (13 becomes 37, 80 becomes 103), over a light one it
     * takes off 20 to 40 (198 becomes 160, 210 becomes 191), one rule for every size. Under Like
     * Apple the launcher's glass all wears the light masks of its big folders ([ShellGlass]),
     * which already lift a dark backdrop by about 20, so the pull goes to 0.27 at 0.26: on the
     * phone 30 becomes about 55 and 200 about 168. A stronger pull (0.58 at 0.35, fitted on pastel
     * backdrops) turns 30 into 85 over a dark wallpaper: icons, folders and the dock read as white.
     * Half of the pull follows the pixel, half the element's mean [m] (two points across it), so
     * detail stays and the whole element moves together.
     */
    private val TONE = """
        float3 zrxTone(float3 c, float m, float amount) {
            float y = dot(c, float3(0.2126, 0.7152, 0.0722));
            float lift = (0.27 - mix(y, m, 0.5)) * 0.26 * amount;
            return clamp(y + lift + (c - y) * (1.0 + 0.15 * amount), 0.0, 1.0);
        }
        """.trimIndent()

    /** The uniforms [HEAD] and [HEAD_FUSION] declare, taken out of vivo's main. */
    private val MOVED = listOf("uniform int uIsG2Style;", "uniform float4 uCornerRadius;", "uniform float4 uRadiusCurvature;")
    private val MOVED_FUSION = listOf("uniform int uIsG2Style;", "uniform float uCornerRadius[kMaxShapes];", "uniform float uRadiusCurvature[kMaxShapes];")

    /**
     * Uses only what vivo's function has at this point: `coord`, `sdf` (distance on the screen, then
     * the outward normal; inside is negative), `size`, `srcCol`, `sdf_alpha`, `lightNormal`, the uniforms.
     * ASCII only: the length in memory is counted in bytes.
     *
     * The two dispersion uniforms carry the sliders ([GlassShader.tune]): `uDispersionIntensity` is 2048 *
     * the finger's point ([GlassShader.spot], only while held) + 1 + the fringes' strength + 8 * the tone's
     * percent, `uDispersionSaturation` is 2^20 * press (0..15, [GlassShader.press]) + 2048 * width + strength
     * of the lens, percents.
     * Vivo's own values (0 and 1) stand for all sliders at 100 %. A tone of 255 % ([GlassShader.FOLDER_TONE])
     * asks for the glass of vivo's folder plates instead: its own lens (the backdrop taken up to the
     * full refraction strength inwards at the edge, on a circle over the refraction range), its own
     * edge light, no fringes, no tone; the finger's swell stays.
     */
    private val BODY = """
            float zFringe = 1.0, zTone = 1.0, zHot = 0.0;
            if (uDispersionIntensity >= 1.0) {
                zHot = floor(uDispersionIntensity / 2048.0);
                float zCode = uDispersionIntensity - zHot * 2048.0;
                zTone = floor((zCode - 1.0) / 8.0);
                zFringe = zCode - 1.0 - zTone * 8.0;
                zTone = zTone / 100.0;
            }
            bool zVivo = zTone > 2.5;
            if (zVivo) { zTone = 0.0; zFringe = 0.0; }
            float zWide = 1.0, zLens = 1.0, zPress = 0.0;
            if (uDispersionSaturation >= 2048.0) {
                zPress = floor(uDispersionSaturation / 1048576.0);
                float zRest = uDispersionSaturation - zPress * 1048576.0;
                zWide = floor(zRest / 2048.0);
                zLens = (zRest - zWide * 2048.0) / 100.0;
                zWide = zWide / 100.0;
                zPress = zPress / 15.0;
            }
            // The lens is 0.6 of the corner radius wide; a superellipse counts as the circle that
            // cuts its corner as deep. Vivo fades the glass in and out through its intensity.
            float2 local = coord - centers;
            float zMin = min(halfSize.x, halfSize.y);
            float2 corner = zrxCorner(local);
            float R = min(corner.x, zMin);
            if (uIsG2Style == 1) { R *= mix(1.0, (1.0 - exp2(-1.0 / max(corner.y, 2.0))) / 0.2929, 0.35); }
            float capsule = smoothstep(0.7, 0.98, R / zMin);
            float zMean = 0.0;
            if (zTone > 0.0) {
                // Around each point, not the element: moved over a still backdrop it keeps its tone.
                float2 r = float2(min(0.5 * zMin, 120.0), 0.0);
                float4 m = uBackdropImage.eval(coord + r) + uBackdropImage.eval(coord - r) + uBackdropImage.eval(coord + r.yx) + uBackdropImage.eval(coord - r.yx);
                zMean = dot(m.rgb / max(m.a, 0.01), float3(0.2126, 0.7152, 0.0722));
            }
            float W = min(0.6 * max(R, 0.16 * zMin) * zWide, 0.9 * zMin);
            float k = clamp(uRefractionIntensity / 50.0, 0.0, 1.0) * 1.25 * zLens * mix(0.85, 1.1, smoothstep(50.0, 260.0, zMin)) * (1.0 + 0.5 * zPress);
            float x = -sdf.x;
            float wide = W * anisotropyScale;
            if (zVivo) { wide = max(min(uRefractionRange, zMin), 0.001); }
            // A held finger: the glass swells towards it like a drop and lights up a little from
            // inside, strongest under the finger and gone a glass-width away.
            float2 zShift = float2(0.0);
            float zGlow = 0.0;
            if (zPress > 0.0 && zHot > 0.0) {
                float2 cell = float2(mod(zHot - 1.0, 16.0), floor((zHot - 1.0) / 16.0)) / 15.0;
                float2 to = (cell * 2.0 - 1.0) * halfSize - local;
                float r = length(to) / max(zMin, 1.0);
                float drop = zPress * exp(-r * r * 1.5);
                zShift = to * 0.12 * drop;
                zGlow = 0.07 * drop;
                if (drop > 0.004) { srcCol = uBackdropImage.eval(coord + zShift); }
            }
            if (x > max(max(wide, uLight2StrokeWidth), uLight1StrokeWidth * 8.0)) {
                if (zGlow > 0.0) {
                    float3 e = zTone > 0.0 ? zrxTone(srcCol.rgb, zMean, zTone) : srcCol.rgb;
                    return half4(mix(e, float3(1.0), zGlow), srcCol.a);
                }
                return zTone > 0.0 ? half4(zrxTone(srcCol.rgb, zMean, zTone), srcCol.a) : srcCol;
            }
            float2 n = zrxNormal(local, halfSize, safeNormalize(sdf.yz));
            float4 col = srcCol;
            if (zVivo) {
                if (x < wide) { col = uBackdropImage.eval(coord + zShift - circleMap(min(1.0 - x / wide, 1.0)) *uRefractionIntensity / anisotropyScale * safeNormalize(sdf.yz) * smoothstep(0.0, 1.0, length(sdf.yz))); }
            } else if (x < wide && k > 0.0) {
                // The outer quarter shows one ring from 0.64 W inside, past 0.9 W nothing is bent. A
                // second, thin lens at the very edge shows what is deeper again, as a mirror does.
                float t = x / wide;
                float s = mix(0.64, t, smoothstep(0.24, 0.90, t)) + 0.32 * pow(1.0 - min(t / 0.30, 1.0), 2.0);
                // Held by a finger the ring becomes the full fold, deep at the edge and wide.
                s = mix(s, max(s, 1.0 - 0.35 * t), zPress);
                // Corners and capsules bend in full, a card's straight sides less.
                float bend = mix(mix(0.8, 1.0, capsule), 1.0, smoothstep(0.0, 0.7, 2.0 * abs(n.x * n.y)));
                float d = max(s - t, 0.0) * W * k * bend;
                float2 p = coord + zShift - d * n;
                // Red comes from deeper than blue, the same all the way round, and only in the bent part.
                float a = 0.13 * zFringe * W * min(k, 1.5) * mix(0.6, 1.0, bend) * (1.0 - smoothstep(0.10, 0.7, t));
                if (a > 0.1) {
                    float3 sum = float3(0.0);
                    float alpha = 0.0;
                    for (int i = -3; i <= 3; i++) {
                        float o = float(i) / 3.0;
                        float4 c = uBackdropImage.eval(p - n * a * o);
                        sum += c.rgb * clamp(1.0 - abs(float3(o) - float3(0.6667, 0.0, -0.6667)) * 1.5, 0.0, 1.0);
                        alpha += c.a;
                    }
                    col = float4(sum * 0.5, alpha / 7.0);
                } else {
                    col = uBackdropImage.eval(p);
                }
            }
            if (zTone > 0.0) { col.rgb = zrxTone(col.rgb, zMean, zTone); }
            col.rgb = mix(col.rgb, float3(1.0), zGlow);
            if (zVivo) {
                // Vivo's edge light, as its batch draws it on the folder plates. Like the lens it
                // counts from the edge as vivo moved it before this body (sdf.x - 1), no second shift.
                float e = abs(x);
                float g = max(halfSize.x, halfSize.y) * 2.8284;
                float2 ln = safeNormalize(lightNormal);
                if (e <= uLight1StrokeWidth) {
                    float t = lerp(uLight1StrokeWidth, 0.0, e);
                    t *= t;
                    if (uLight1LengthL != -2.0 && uLight1LengthR != -2.0) {
                        float a = max(dot(ln, normalize(calcLightPosition(centers, g * (0.5 + 0.5 * uLight1LengthL), uLight1Rad) - coord)), 0.0)
                            + max(dot(ln, normalize(calcLightPosition(centers, g * (0.5 + 0.5 * uLight1LengthR), uLight1Rad + PI) - coord)), 0.0);
                        t *= a * a;
                    }
                    col = mix(col, float4(saturation(col.rgb, uLight1Saturation), 1.0) + uLightColor * uLight1Intensity, t);
                }
                if (e <= uLight2StrokeWidth) {
                    float t = lerp(uLight2StrokeWidth, 0.0, e);
                    float a = max(dot(ln, normalize(calcLightPosition(centers, g * (0.5 + 0.5 * uLight2Length), uLight2Rad) - coord)), 0.0);
                    col = mix(col, float4(saturation(col.rgb, uLight1Saturation), 2.0) + uLightColor * uLight2Intensity, t * t * a * a);
                }
            }
            if (!zVivo && uLight1Intensity > 0.0 && uLight1StrokeWidth > 0.0) {
                // A line on the very edge, about two pixels wide and gone by the fourth.
                float d = max(x - 1.0, 0.0) / (0.26 * uLight1StrokeWidth);
                float b = exp(-d * d);
                float lit = 0.55;
                if (uLight1LengthL != -2.0 && uLight1LengthR != -2.0) {
                    // Lit where the edge faces the light (from above, a little from the left) and,
                    // weaker, where it faces away; the sides keep only a hairline.
                    float c = dot(safeNormalize(lightNormal), float2(sin(uLight1Rad - 0.2), -cos(uLight1Rad - 0.2)));
                    float side = c > 0.0 ? (uLight1LengthL > 0.0 ? 1.0 : 0.0) : (uLight1LengthR > 0.0 ? 0.6 : 0.0);
                    lit = uLight1LengthL > 0.0 || uLight1LengthR > 0.0 ? 0.06 + 0.94 * side * pow(abs(c), 1.5) : 0.0;
                }
                float power = uLight1Intensity * 1.3;
                // Vivo's own care for an HDR screen: a bright backdrop needs less light on it.
                if (uHdrSdrRatio > 1.0 && uLight1Intensity != 0.24 && uLight1Intensity != 0.48) {
                    power *= mix(1.0, 0.15 / uHdrSdrRatio, smoothstep(0.0, 0.5, dot(col.rgb, float3(0.299, 0.587, 0.114))));
                }
                // White mixed in, as on iOS: much over a dark backdrop, little over a light one.
                col.rgb = mix(col.rgb, uLightColor.rgb, clamp(power * lit * b, 0.0, 1.0));
            }
            if (!zVivo && x <= uLight2StrokeWidth) {
                float l2 = max(dot(safeNormalize(lightNormal), float2(sin(uLight2Rad), -cos(uLight2Rad))), 0.0);
                float b2 = 1.0 - x / max(uLight2StrokeWidth, 1.0);
                col.rgb += uLightColor.rgb * uLight2Intensity * b2 * b2 * l2 * l2;
            }
            col.rgb = clamp(col.rgb, float3(0.0), float3(1.0));
            """.trimIndent() + "\n" + END
}
