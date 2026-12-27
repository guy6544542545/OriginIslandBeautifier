package zrx.zeroxware.systemapps

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.view.View
import android.widget.ImageView
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.FutureTask
import zrx.zeroxware.app.Keys
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter

/**
 * Own picture for the OriginOS banner in Settings → About phone. vivo puts the banner
 * (`about_phone_origin_os_img`, a rounded 1248×824 card) into `origin_logo_image` and its soft
 * glow (`about_phone_origin_os_img_bg`, 1440×995) into `origin_logo_image_bg` of
 * `vivo_origin_logo_image_layout`, then sizes the glow from the resources' own bounds. A
 * [SettingsWindows] patch swaps both drawables by view id before a frame, so the obfuscated
 * preference class does not matter; the glow becomes the picture blurred behind the card.
 *
 * The app crops the picture to the banner's aspect and copies it, with root, into Settings' own
 * data directory ([AboutBannerPicture.INSTALLED]); [Keys.ABOUT_BANNER] holds its stamp, 0 or missing means vivo's banner.
 * Every change restarts Settings, so the stamp and the picture are read once per process; the
 * picture is decoded off the main thread while Settings starts. An animated picture (GIF,
 * animated WebP) is copied as is: the file then holds it despite its name, the hook crops it while
 * decoding, plays it in a loop and builds the glow from its first frame.
 */
object AboutBannerHook {
    private const val FEATURE = "AboutBannerHook"
    private const val FILE = AboutBannerPicture.INSTALLED
    private const val GLOW_WIDTH = 1440
    private const val GLOW_HEIGHT = 995
    /** Glow scale relative to the full-size resource: blurred anyway, a small bitmap is enough. */
    private const val GLOW_SCALE = 0.25f
    private const val GLOW_BLUR = 18f
    private const val GLOW_ALPHA = 150

    /**
     * [card]: the still picture, null for an animation (its frames come from [FILE]);
     * [animation]: one decoded ahead for the first window that shows the banner.
     */
    private class Picture(
        val card: Bitmap?,
        val glow: Bitmap,
        val width: Int,
        val height: Int,
        val animated: Boolean,
        var animation: AnimatedImageDrawable?,
    )

    private class Config(val logo: Int, val background: Int, val stamp: String)

    @Volatile private var preload: FutureTask<Picture?>? = null
    private var picture: Picture? = null
    private var pictureRead = false
    private var config: Config? = null
    private var configRead = false

    fun install() {
        // The file exists only while the own banner is on: no decode for vivo's.
        if (File(FILE).exists()) {
            preload = FutureTask { decode() }.also { Thread(it, "ZeroXWare-about-banner").apply { isDaemon = true }.start() }
        }
        SettingsWindows.add { activity -> config(activity)?.let(::Window) }
        HookDiagnostics.event(FEATURE, "INSTALLED", "SettingsWindows preload=${preload != null}")
    }

    private fun config(activity: Activity): Config? {
        if (configRead) return config
        configRead = true
        val stamp = Settings.Global.getString(activity.contentResolver, Keys.ABOUT_BANNER)
        if (stamp.isNullOrEmpty() || stamp == "0") return null
        val res = activity.resources
        val logo = res.getIdentifier("origin_logo_image", "id", HookRouter.SETTINGS)
        val background = res.getIdentifier("origin_logo_image_bg", "id", HookRouter.SETTINGS)
        if (logo == 0 || background == 0) {
            HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "origin_logo_image=$logo origin_logo_image_bg=$background")
            return null
        }
        return Config(logo, background, stamp).also { config = it }
    }

    /** The decoded picture, waiting for the preload if it is still running; a failure is kept too. */
    private fun picture(): Picture? {
        if (pictureRead) return picture
        pictureRead = true
        val task = preload
        preload = null
        picture = if (task != null) runCatching { task.get() }.getOrNull() else decode()
        return picture
    }

    /** Decodes [FILE] (the first frame of an animation) and builds the glow; null keeps vivo's banner. */
    private fun decode(): Picture? {
        val file = File(FILE)
        var animated = false
        val bitmap = runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                // Software: the glow is drawn from it on a plain Canvas.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                animated = info.isAnimated
                AboutBannerPicture.fit(decoder, info.size)
            }
        }.getOrNull()
        if (bitmap == null) {
            HookDiagnostics.event(FEATURE, "NOT_APPLIED", "${file.path} exists=${file.exists()} readable=${file.canRead()}")
            return null
        }
        val glow = glow(bitmap)
        val animation = if (animated) animation() else null
        // An animation draws its own frames: the first one is not kept once the glow is made.
        val card = if (animation != null) null else bitmap
        if (card == null) bitmap.recycle()
        return Picture(card, glow, bitmap.width, bitmap.height, animated, animation)
    }

    /** A fresh looping animation of [FILE]; null keeps the first frame. */
    private fun animation(): AnimatedImageDrawable? {
        val drawable = runCatching {
            ImageDecoder.decodeDrawable(ImageDecoder.createSource(File(FILE))) { decoder, info, _ -> AboutBannerPicture.fit(decoder, info.size) }
        }.onFailure { HookDiagnostics.event(FEATURE, "CALLBACK_ERROR", "animated banner", it) }.getOrNull()
        return (drawable as? AnimatedImageDrawable)?.apply { repeatCount = AnimatedImageDrawable.REPEAT_INFINITE }
    }

    /** The picture where the card sits inside the glow resource, with transparent margins for the blur. */
    private fun glow(source: Bitmap): Bitmap {
        val w = (GLOW_WIDTH * GLOW_SCALE).toInt()
        val h = (GLOW_HEIGHT * GLOW_SCALE).toInt()
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cardW = AboutBannerPicture.WIDTH * GLOW_SCALE
        val cardH = AboutBannerPicture.HEIGHT * GLOW_SCALE
        val card = RectF((w - cardW) / 2f, (h - cardH) / 2f, (w + cardW) / 2f, (h + cardH) / 2f)
        val radius = cardH * 0.12f
        Canvas(out).apply {
            clipPath(Path().apply { addRoundRect(card, radius, radius, Path.Direction.CW) })
            drawBitmap(source, null, card, Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = GLOW_ALPHA })
        }
        return out
    }

    /** One window: the two banner views, found after a layout, and the drawables put into them. */
    private class Window(val config: Config) : SettingsWindows.Patch {
        private var logo: WeakReference<ImageView>? = null
        private var background: WeakReference<ImageView>? = null
        /** Kept per window: vivo rebinding the banner gets the same drawable, not a new decode. */
        private var ownLogo: Drawable? = null
        private var ownGlow: Drawable? = null
        /** No drawable could be made: vivo's banner stays, without a decode per frame. */
        private var cardFailed = false

        override fun layout(root: View) {
            logo = kept(logo) ?: image(root, config.logo)
            background = kept(background) ?: image(root, config.background)
        }

        private fun kept(view: WeakReference<ImageView>?) = view?.takeIf { it.get()?.isAttachedToWindow == true }

        private fun image(root: View, id: Int) = (root.findViewById<View>(id) as? ImageView)?.let(::WeakReference)

        override fun preDraw() {
            // Only a drawable vivo has put is replaced: an empty view stays empty until vivo binds it.
            val logoView = logo?.get()?.takeIf { !cardFailed && it.drawable != null && it.drawable !== ownLogo }
            val glowView = background?.get()?.takeIf { it.drawable != null && it.drawable !== ownGlow }
            if (logoView == null && glowView == null) return
            val picture = picture() ?: return
            if (logoView != null) {
                val own = ownLogo ?: card(logoView, picture).also {
                    ownLogo = it
                    cardFailed = it == null
                }
                if (own != null) {
                    logoView.setImageDrawable(own)
                    (own as? AnimatedImageDrawable)?.start()
                    val animated = own is AnimatedImageDrawable
                    HookDiagnostics.applied(FEATURE, "banner ${picture.width}x${picture.height} animated=$animated stamp=${config.stamp}")
                }
            }
            if (glowView != null) {
                val own = ownGlow ?: BitmapDrawable(glowView.resources, picture.glow).also { ownGlow = it }
                glowView.scaleType = ImageView.ScaleType.FIT_XY
                glowView.setImageDrawable(own)
                val blur = GLOW_BLUR * glowView.resources.displayMetrics.density
                glowView.setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.DECAL))
            }
        }

        /** The preloaded animation goes to the first window; a drawable draws for one view only. */
        private fun card(view: ImageView, picture: Picture): Drawable? {
            picture.animation?.let {
                picture.animation = null
                return it
            }
            if (picture.animated) animation()?.let { return it }
            return picture.card?.let { BitmapDrawable(view.resources, it) }
        }
    }
}
