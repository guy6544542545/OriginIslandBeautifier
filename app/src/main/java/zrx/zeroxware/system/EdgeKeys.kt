package zrx.zeroxware.system

import android.content.ContentResolver
import android.content.Context
import android.provider.Settings
import android.view.WindowManager
import kotlin.math.roundToInt
import zrx.zeroxware.app.Txt

/**
 * Pop Out buttons: the screen edge dents in next to a physical key while it is held, and holding
 * power can open the assistant instead of vivo's power menu.
 *
 * Key presses come from one of three places, best first: system_server ([EdgeKeysRelay], when the
 * module runs there), the root key daemon ([PopOutKeyDaemon]), or, inside SystemUI, volume changes,
 * which only tell that a press happened ([EdgeKeysHook]). The first two arrive as an [ACTION_KEY]
 * broadcast. SystemUI draws the dents ([EdgeKeysController], [DentOverlay]) only while the screen
 * is on.
 */
object EdgeKeys {
    private const val KEYS = "zeroxware_pop_out_"
    const val SETTING_ENABLED = KEYS + "buttons"
    /** 1 while [KeyCalibrationActivity] is open: every dent stays out. */
    const val SETTING_EDIT = KEYS + "edit"
    /** Older builds: every dent on the left edge. A key's own [Spot.leftSide] wins over it. */
    private const val LEGACY_LEFT_SIDE = KEYS + "left_side"
    /** How far a dent pushes in, in dp; [DEFAULT_DEPTH] until the user moves the slider. */
    const val SETTING_DEPTH = KEYS + "depth"
    const val DEFAULT_DEPTH = 9f
    val DEPTHS = 2..30
    /** Holding power opens the default assistant (Gemini) instead of vivo's power menu. */
    const val SETTING_POWER_ASSISTANT = "zeroxware_power_assistant"

    /**
     * One side key: where its dent sits, in display pixels from the top in portrait, which edge
     * it is on, and how long the dent is. Defaults are the X300 frame (1216x2640).
     */
    class Spot internal constructor(
        val index: Int, name: String, legacy: String, val defaultPx: Int, val halfDp: Float, val title: Txt,
    ) {
        val position = KEYS + name + "_px"
        /** "1" on the left edge, "0" on the right; unset follows [LEGACY_LEFT_SIDE]. */
        val leftSide = KEYS + name + "_left"
        /** Older builds kept the position as a percent of the display height. */
        internal val legacyPercent = KEYS + legacy
    }

    val SPOTS = listOf(
        Spot(0, "volume_up", "volume_up_y", 523, 20f, Txt("Громкость вверх", "Volume up")),
        Spot(1, "volume_down", "volume_down_y", 734, 20f, Txt("Громкость вниз", "Volume down")),
        Spot(2, "power", "power_y", 1027, 24f, Txt("Питание", "Power")),
    )

    /** Upper end of the position sliders: the long side of the X300 Pro. */
    const val MAX_POSITION_PX = 2800

    /** Where [spot]'s dent sits, in pixels along a display whose long side is [longSide] pixels. */
    internal fun positionPx(resolver: ContentResolver, spot: Spot, longSide: Float): Float {
        fun number(key: String) = runCatching { Settings.Global.getString(resolver, key)?.trim()?.toFloatOrNull() }.getOrNull()
        val px = number(spot.position) ?: number(spot.legacyPercent)?.let { it / 100f * longSide } ?: spot.defaultPx.toFloat()
        return px.coerceIn(0f, longSide)
    }

    internal fun onLeft(resolver: ContentResolver, spot: Spot): Boolean = runCatching {
        Settings.Global.getString(resolver, spot.leftSide)?.let { it == "1" }
            ?: (Settings.Global.getInt(resolver, LEGACY_LEFT_SIDE, 0) == 1)
    }.getOrDefault(false)

    /** Every setting that moves a dent, for observers. */
    internal val PLACEMENT_SETTINGS: List<String> =
        SPOTS.flatMap { listOf(it.position, it.leftSide, it.legacyPercent) } + LEGACY_LEFT_SIDE

    /** The display's long side in pixels, whatever the rotation. */
    internal fun longSide(context: Context): Float {
        val screen = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        return maxOf(screen.width(), screen.height()).toFloat()
    }

    /**
     * Writes positions saved as percents by older builds as pixels, and the old all-left switch
     * as each key's side, so the app's sliders show what the dents use. Needs WRITE_SECURE_SETTINGS.
     */
    internal fun migrate(context: Context) {
        val resolver = context.contentResolver
        fun has(key: String) = Settings.Global.getString(resolver, key) != null
        val long = longSide(context)
        for (spot in SPOTS) {
            if (!has(spot.position) && has(spot.legacyPercent)) {
                Settings.Global.putString(resolver, spot.position, positionPx(resolver, spot, long).roundToInt().toString())
            }
            if (!has(spot.leftSide) && has(LEGACY_LEFT_SIDE)) {
                Settings.Global.putString(resolver, spot.leftSide, if (onLeft(resolver, spot)) "1" else "0")
            }
        }
    }

    /** Broadcast to SystemUI with [EXTRA_KEY] (one of the KEY_ values) and [EXTRA_DOWN]. */
    const val ACTION_KEY = "zrx.zeroxware.POP_OUT_KEY"
    internal const val EXTRA_KEY = "key"
    internal const val EXTRA_DOWN = "down"
    /** Only senders holding this (system_server, shell) may deliver key edges. */
    internal const val SENDER_PERMISSION = "android.permission.INJECT_EVENTS"

    internal const val KEY_VOLUME_UP = 0
    internal const val KEY_VOLUME_DOWN = 1
    internal const val KEY_POWER = 2
    internal const val KEY_COUNT = 3

    internal const val FEATURE = "EdgeKeys"
}
