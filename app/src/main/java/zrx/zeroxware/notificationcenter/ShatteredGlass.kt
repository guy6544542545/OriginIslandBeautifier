package zrx.zeroxware.notificationcenter

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.abs
import kotlin.math.cos
import kotlin.random.Random

/** Reveal the fracture from its crushed edge, leaving it in place while the chips fall away. */
internal class ShatteredGlass(private val density: Float, private val fracture: Bitmap) : Drawable() {
    private companion object {
        fun between(low: Float, high: Float) = low + Random.nextFloat() * (high - low)
    }

    var time = 0f
    private val origin = between(-13f, 13f)
    private val mirror = if (Random.nextBoolean()) 1f else -1f
    private val split = Paint(Paint.FILTER_BITMAP_FLAG)
    private val reveal = Path()
    private val area = RectF()
    private val flash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 1f, intArrayOf(-1, 0xaacef6ff.toInt(), 0x0052baff),
            floatArrayOf(0f, 0.22f, 1f), Shader.TileMode.CLAMP)
    }
    private val face = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(-0.5f, -0.75f, 0.45f, 0.8f,
            intArrayOf(0xfff4ffff.toInt(), 0x636bafcf, 0x3492dafa, 0xe7edffff.toInt(), 0x75284362),
            floatArrayOf(0f, 0.34f, 0.52f, 0.55f, 1f), Shader.TileMode.CLAMP)
    }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val facet = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xffe6faff.toInt() }

    private class Shard(index: Int) {
        val size = when (index) {
            in 0..7 -> between(6f, 13f)
            in 8..26 -> between(3f, 7f)
            else -> between(0.7f, 2.8f)
        }
        val start = between(-28f, 28f)
        val vx = start * 3f + between(-235f, 235f)
        val vy = between(460f, 1320f)
        val spin = between(-420f, 420f)
        val tilt = between(0f, 6.28f)
        val tumble = between(5f, 15f)
        val width = between(0.24f, 0.69f)
        val tip = between(-0.65f, 0.65f)
        val side = between(-0.26f, 0.68f)
        val outline = Path().apply {
            moveTo(tip, -1f)
            lineTo(1f, side)
            lineTo(between(-0.9f, 0.4f), 1f)
            lineTo(-1f, between(-0.5f, 0.75f))
            close()
        }
        val bevel = Path().apply {
            moveTo(tip, -1f)
            lineTo(1f, side)
            lineTo(0.48f, side + 0.08f)
            close()
        }
    }

    private val shards = Array(54, ::Shard)

    override fun draw(canvas: Canvas) {
        canvas.save()
        canvas.translate(bounds.exactCenterX(), bounds.bottom.toFloat())
        canvas.scale(density, density)
        canvas.translate(origin, 0f)
        val light = (1f - time * 11f).coerceAtLeast(0f)
        if (light > 0f) {
            canvas.save()
            canvas.scale(240f - light * 120f, 15f + light * 36f)
            flash.alpha = (165 * light * light).toInt()
            canvas.drawCircle(0f, 0f, 1f, flash)
            canvas.restore()
        }
        drawCracks(canvas)
        for (shard in shards) drawShard(canvas, shard)
        canvas.restore()
    }

    private fun drawCracks(canvas: Canvas) {
        val width = minOf(bounds.width(), bounds.height()) * 1.1f / density
        val height = width * fracture.height / fracture.width
        area.set(-width / 2f, -height, width / 2f, 0f)
        canvas.save()
        canvas.scale(mirror, 1f)
        // The fracture stays at full size. Only the front revealing the branches travels.
        if (time < 0.10f) {
            reveal.rewind()
            reveal.addCircle(0f, 0f, width * (0.03f + time * 10f), Path.Direction.CW)
            canvas.clipPath(reveal)
        }
        split.alpha = (255 * ((1f - time) * 2.2f).coerceIn(0f, 1f)).toInt()
        canvas.drawBitmap(fracture, null, area, split)
        canvas.restore()
    }

    private fun drawShard(canvas: Canvas, shard: Shard) {
        val y = time * (2080f * time - shard.vy)
        if (y > shard.size) return
        val x = shard.start + shard.vx * time
        val turn = cos(shard.tilt + shard.tumble * time)
        val glint = 1f - abs(turn)
        val fade = ((1f - time) * 3f).coerceAtMost(1f)
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(shard.spin * time + shard.tilt * 57.3f)
        canvas.scale(shard.size * shard.width * turn, shard.size)
        face.alpha = ((146 + 109 * glint) * fade).toInt()
        canvas.drawPath(shard.outline, face)
        facet.alpha = ((70 + 180 * glint) * fade).toInt()
        canvas.drawPath(shard.bevel, facet)
        edge.color = 0xffefffff.toInt()
        edge.strokeWidth = 0.84f / shard.size
        edge.alpha = ((165 + 90 * glint) * fade).toInt()
        canvas.drawPath(shard.outline, edge)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
