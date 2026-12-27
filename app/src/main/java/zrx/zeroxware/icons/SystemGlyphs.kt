package zrx.zeroxware.icons

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import zrx.zeroxware.BuildConfig
import zrx.zeroxware.R

/**
 * Stand-ins for vivo's own apps when icons are themed. vivo's system apps ship flat bitmaps
 * without a monochrome layer; when the matching Google app is installed its adaptive icon is
 * used, otherwise one of the module's Material glyphs.
 *
 * Keys are package names, except vivo's dialer: it lives inside com.android.contacts, so its
 * activity class [DIALER] is the key.
 */
internal object SystemGlyphs {
    const val DIALER = "com.android.dialer.TwelveKeyDialer"

    private val googleTwins = mapOf(
        "com.android.camera" to "com.google.android.GoogleCamera",
        "com.vivo.gallery" to "com.google.android.apps.photos",
        "com.android.contacts" to "com.google.android.contacts",
        DIALER to "com.google.android.dialer",
        "com.android.mms" to "com.google.android.apps.messaging",
        "com.android.BBKClock" to "com.google.android.deskclock",
        "com.bbk.calendar" to "com.google.android.calendar",
        "com.android.bbkcalculator" to "com.google.android.calculator",
        "com.android.bbksoundrecorder" to "com.google.android.apps.recorder",
        "com.vivo.email" to "com.google.android.gm",
        "com.vivo.health" to "com.fitbit.FitbitMobile",
        "com.bbk.appstore" to "com.android.vending",
    )

    private val glyphs = mapOf(
        "com.android.camera" to R.drawable.ic_glyph_camera,
        "com.vivo.gallery" to R.drawable.ic_glyph_gallery,
        "com.android.contacts" to R.drawable.ic_glyph_contacts,
        DIALER to R.drawable.ic_glyph_phone,
        "com.android.mms" to R.drawable.ic_glyph_messages,
        "com.android.BBKClock" to R.drawable.ic_glyph_clock,
        "com.bbk.calendar" to R.drawable.ic_glyph_calendar,
        "com.android.bbkcalculator" to R.drawable.ic_glyph_calculator,
        "com.android.bbksoundrecorder" to R.drawable.ic_glyph_recorder,
        "com.android.settings" to R.drawable.ic_glyph_settings,
        "com.vivo.weather" to R.drawable.ic_glyph_weather,
        "com.vivo.compass" to R.drawable.ic_glyph_compass,
        "com.vivo.email" to R.drawable.ic_glyph_mail,
        "com.vivo.safecenter" to R.drawable.ic_glyph_shield,
        "com.vivo.health" to R.drawable.ic_glyph_heart,
        "com.vivo.Tips" to R.drawable.ic_glyph_lightbulb,
    )

    /** Share of each side left empty around a glyph, so it sits like a monochrome layer. */
    private const val GLYPH_MARGIN = 0.29f

    /** The installed Google counterpart's icon for [key], if there is one. */
    fun googleTwin(context: Context, key: String?): Drawable? {
        val twin = twinOf(key) ?: return null
        return runCatching { context.packageManager.getApplicationIcon(twin) }.getOrNull()
    }

    /** The package of [key]'s Google counterpart, installed or not. */
    fun twinOf(key: String?): String? = googleTwins[key ?: return null]

    /** The module's glyph for [key], padded like a monochrome layer, or null. */
    fun glyph(context: Context, key: String?): Drawable? {
        val id = glyphs[key ?: return null] ?: return null
        val drawable = runCatching { moduleOf(context).getDrawable(id) }.getOrNull() ?: return null
        return InsetDrawable(drawable, GLYPH_MARGIN)
    }

    /** The key glyph lookups use for [component]. */
    fun keyOf(component: ComponentName): String = if (component.className == DIALER) DIALER else component.packageName

    /** Inside a hooked app R ids belong to the module APK, so its resources come from its own context. */
    @Volatile
    private var moduleContext: Context? = null

    private fun moduleOf(context: Context): Context {
        if (context.packageName == BuildConfig.APPLICATION_ID) return context
        return moduleContext ?: context.createPackageContext(BuildConfig.APPLICATION_ID, Context.CONTEXT_IGNORE_SECURITY)
            .also { moduleContext = it }
    }
}
