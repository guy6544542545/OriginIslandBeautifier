package zrx.zeroxware.island

import android.app.Application
import android.app.Notification
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.phoneText

/** A picture from the app's notification; [tinted] when it is a mask to be coloured, not a finished drawing. */
internal class RouteIcon(val drawable: Drawable, val tinted: Boolean)

/** The countdown of the traffic light ahead and the colour it shows. */
internal class TrafficLight(val text: String, val color: Int)

/** What a guidance notification of Yandex Maps or Navigator says about the route. */
internal class YandexRoute private constructor(
    val maneuver: RouteIcon?,
    /** The maneuver after this one. */
    val nextManeuver: RouteIcon?,
    /** The distance to the maneuver, or whatever the app shows largest. */
    val headline: String,
    /** The street or the instruction. */
    val instruction: String,
    /** The line under [headline]: [instruction] or what the app has instead of it. */
    val detail: String,
    val remainingDistance: String? = null,
    val remainingTime: String? = null,
    val arrivalTime: String? = null,
    val lanes: List<Bitmap> = emptyList(),
    val trafficLight: TrafficLight? = null,
    val isStandby: Boolean = false,
) {
    /** Tells one arrow from another without keeping its picture. */
    val iconHash = maneuver?.let { RouteIcons.fingerprint(it.drawable) } ?: 0

    /** The right side of the collapsed island in [mode], one of the values of [YandexMapsIsland.SETTING_RIGHT]. */
    fun capsuleText(mode: Int): String {
        val distance = headline.takeIf { PURE_DISTANCE.matches(it) || it.length in 1..MAX_CAPSULE_CHARS }
        val chosen = when (mode) {
            YandexMapsIsland.RIGHT_TIME -> remainingTime ?: arrivalTime ?: distance
            YandexMapsIsland.RIGHT_ETA -> arrivalTime ?: remainingTime ?: distance
            else -> distance ?: remainingTime ?: arrivalTime
        } ?: headline.ifEmpty { instruction }.ifEmpty { navigation }
        return if (chosen.length <= MAX_CAPSULE_CHARS) chosen else chosen.take(MAX_CAPSULE_CHARS - 1) + "…"
    }

    /** The visible views of the notification by their resource names, from its two layouts. */
    private class Layouts(private val small: Map<String, View>, private val big: Map<String, View>) {
        val isEmpty get() = small.isEmpty() && big.isEmpty()

        /** The text of [name], from the small layout if it has one there. */
        fun text(name: String) = small.text(name) ?: big.text(name)
        fun textInBig(name: String) = big.text(name) ?: small.text(name)

        fun icon(name: String, tinted: Boolean) = (small.picture(name) ?: big.picture(name))?.let { RouteIcon(it, tinted) }
        fun iconInBig(name: String, tinted: Boolean) = (big.picture(name) ?: small.picture(name))?.let { RouteIcon(it, tinted) }

        fun lanes(): List<Bitmap> = LANES.mapNotNull { big.picture(it) }.map(RouteIcons::lane)

        fun trafficLight(): TrafficLight? {
            val countdown = big.label("traffic_light_data_expanded") ?: big.label("traffic_light_data")
                ?: small.label("traffic_light_data") ?: return null
            val text = countdown.trimmed() ?: return null
            val lamp = big["traffic_light_expanded"] ?: big["traffic_light_view_expanded"] ?: big["traffic_light_view"]
                ?: small["traffic_light_view"] ?: countdown
            return TrafficLight(text, RouteIcons.lampColor(lamp, countdown))
        }

        private fun Map<String, View>.label(name: String) = this[name] as? TextView
        private fun Map<String, View>.text(name: String) = label(name)?.trimmed()
        private fun Map<String, View>.picture(name: String) = (this[name] as? ImageView)?.drawable
        private fun TextView.trimmed() = text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    companion object {
        private val navigation get() = phoneText("Навигация", "Navigation")
        private const val MAX_CAPSULE_CHARS = 14
        private const val DISTANCE = """\d+(?:[.,]\d+)?\s*(?:м|км|m|km|ft|mi)"""
        private val LEADING_DISTANCE = Regex("""^($DISTANCE)\s*[,·—–-]?\s+(.+)$""", RegexOption.IGNORE_CASE)
        private val PURE_DISTANCE = Regex("^$DISTANCE$", RegexOption.IGNORE_CASE)
        private val LANES = (1..8).map { "lane$it" }

        /** The route [notification] shows, or null when it has no guidance in it. */
        fun read(app: Application, notification: Notification): YandexRoute? {
            // The maps apps still post plain RemoteViews: the deprecated fields are where they are.
            @Suppress("DEPRECATION")
            val views = Layouts(small = inflate(app, notification.contentView), big = inflate(app, notification.bigContentView))
            if (views.isEmpty) return null

            val maneuver = views.icon("primaryIconTinted", true) ?: views.icon("primaryIcon", false)
                ?: views.icon("nextManeuverViewTinted", true) ?: views.icon("nextManeuverView", false)
            val title = views.text("titleView") ?: notification.extra(Notification.EXTRA_TITLE)
            val top = views.text("topDescriptionView")
            val (headline, instruction) = splitHeadline(title.orEmpty(), views.text("descriptionView").orEmpty(), top.orEmpty())
            if (headline.isEmpty() && instruction.isEmpty() && maneuver == null) return null
            return YandexRoute(
                maneuver = maneuver,
                nextManeuver = views.iconInBig("secondaryIconTinted", true) ?: views.iconInBig("secondaryIcon", false),
                headline = headline,
                instruction = instruction,
                detail = instruction.ifEmpty {
                    views.textInBig("location_quality_warning")
                        ?: top?.takeIf { it != headline }
                        ?: notification.extra(Notification.EXTRA_TEXT)?.takeIf { it != headline }.orEmpty()
                },
                remainingDistance = views.textInBig("remainingDistanceView"),
                remainingTime = views.textInBig("remainingTimeView"),
                arrivalTime = views.textInBig("timeOfArrivalView"),
                lanes = views.lanes(),
                trafficLight = views.trafficLight(),
            )
        }

        /** A route to hold the card's place while the app is on screen and posts no guidance. */
        fun standby(notification: Notification): YandexRoute? {
            if (notification.flags and Notification.FLAG_ONGOING_EVENT == 0) return null
            return YandexRoute(
                maneuver = null, nextManeuver = null, headline = navigation, instruction = "",
                detail = notification.extra(Notification.EXTRA_TITLE).orEmpty(), isStandby = true
            )
        }

        private fun Notification.extra(key: String) = extras.getCharSequence(key)?.toString()?.trim()?.takeIf { it.isNotEmpty() }

        /** The distance and the instruction, however the app has spread them over its three lines. */
        private fun splitHeadline(title: String, description: String, top: String): Pair<String, String> {
            if (title.isEmpty()) return if (description.isEmpty()) top to "" else description to top
            if (description.isNotEmpty()) return title to description
            val left = title.substringBefore(" · ").trim()
            val right = title.substringAfter(" · ", "").trim()
            if (left.isNotEmpty() && right.isNotEmpty()) return left to right
            val match = LEADING_DISTANCE.matchEntire(title) ?: return title to top
            return match.groupValues[1].trim() to match.groupValues[2].trim()
        }

        private fun inflate(app: Application, remote: RemoteViews?): Map<String, View> {
            if (remote == null) return emptyMap()
            val root = HookDiagnostics.attempt(YandexMapsIsland.FEATURE, "inflate RemoteViews") { remote.apply(app, FrameLayout(app)) }
                ?: return emptyMap()
            return HashMap<String, View>(24).also { collectVisible(root, it) }
        }

        private fun collectVisible(view: View, out: MutableMap<String, View>) {
            if (view.visibility != View.VISIBLE) return
            if (view.id != View.NO_ID) {
                runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull()?.let { out.putIfAbsent(it, view) }
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) collectVisible(view.getChildAt(i), out)
        }
    }
}
