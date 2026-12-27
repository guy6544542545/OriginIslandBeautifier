package zrx.zeroxware.island

import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Bundle
import android.service.notification.StatusBarNotification

/** [route] as vivo's native navigation card (SuperX template 9), made from the app's notification [source]. */
internal class RouteCard(
    private val app: Application,
    private val source: StatusBarNotification,
    private val route: YandexRoute,
    private val capsuleText: String,
    private val lanes: List<Bitmap>,
    private val light: TrafficLight?,
) {
    /** Changes with anything the card shows. */
    val signature = listOf(
        route.headline, route.instruction, route.detail, route.remainingTime, route.remainingDistance, capsuleText,
        route.iconHash, lanes.size, light?.text, light?.color
    ).joinToString("|")

    private val clickIntent = source.notification.contentIntent ?: launchIntent()

    /** The card; [update] when it replaces the one already up. */
    fun build(update: Boolean): StatusBarNotification {
        val original = source.notification
        val capsuleIcon = RouteIcons.maneuver(route.maneuver, CAPSULE_ICON_PX, inset = 0.12f)
        val infos = infos()
        val card = Notification.Builder(app, original.channelId.orEmpty())
            .setContentTitle(route.headline.ifEmpty { route.instruction })
            .setContentText(route.detail.ifEmpty { route.instruction })
            .setContentIntent(clickIntent)
            .setDeleteIntent(original.deleteIntent)
            .setWhen(original.`when`)
            .setShowWhen(false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_NAVIGATION)
            .setSmallIcon(original.smallIcon ?: capsuleIcon)
            .build()
        card.extras.apply {
            putInt("${SUPERX}operation", if (update) 1 else 0)
            putInt("${SUPERX}template", TEMPLATE_NAVIGATION)
            putString("${SUPERX}scene", SCENE)
            putInt("${SUPERX}displays", DISPLAY_ISLAND)
            putBoolean("${SUPERX}showNotify", false)
            putBoolean("${SUPERX}islandNotify", false)
            if (clickIntent != null) putParcelable("${SUPERX}clickResp", clickIntent)
            putBundle("${SUPERX}infos", infos)
            putBundle("${SUPERX}island", island(capsuleIcon, infos))
        }
        @Suppress("DEPRECATION") // SystemUI builds its own records with this constructor too
        return StatusBarNotification(source.packageName, source.opPkg, source.id, source.tag, source.uid, 0, 0,
            card, source.user, source.postTime)
    }

    /** What the expanded card shows. */
    private fun infos() = Bundle().apply {
        putParcelable("${INFOS}dirIcon", RouteIcons.maneuver(route.maneuver, CARD_ICON_PX, inset = 0.10f))
        putString("${INFOS}mainHighlightText", route.headline)
        if (route.detail.isNotEmpty()) putCharSequence("${INFOS}dirSubText", route.detail)
        route.remainingTime?.let { putString(REMAINING_TIME, it) }
        route.remainingDistance?.let { putString(REMAINING_DISTANCE, it) }
        if (lanes.isNotEmpty()) putParcelableArrayList("${INFOS}laneList", lanes.mapTo(ArrayList(), Icon::createWithBitmap))
        if (light != null) {
            putInt("${INFOS}dirAssistType", ASSIST_BUTTON)
            putString("${INFOS}dirAssistText", light.text)
            putInt("${INFOS}dirAssistTextColor", Color.WHITE)
            putInt("${INFOS}dirAssistBtnColor", light.color)
        } else if (route.nextManeuver != null) {
            putInt("${INFOS}dirAssistType", ASSIST_ICON)
            putParcelable("${INFOS}dirAssistIcon", RouteIcons.assist(route.nextManeuver))
        }
    }

    /** What the collapsed island shows and where a tap on it leads. */
    private fun island(icon: Icon, infos: Bundle) = Bundle().apply {
        putInt("${ISLAND}template", TEMPLATE_NAVIGATION)
        putInt("${ISLAND}leftTemplate", LEFT_ICON)
        putInt("${ISLAND}rightTemplate", RIGHT_TEXT)
        putBundle("${ISLAND}leftInfo", Bundle().apply { putParcelable("${ISLAND}leftInfo.icon", icon) })
        putBundle("${ISLAND}rightInfo", Bundle().apply { putCharSequence("${ISLAND}rightInfo.content", capsuleText) })
        putInt("${ISLAND}islandClick", 0)
        if (clickIntent != null) putParcelable("${ISLAND}clickResp", clickIntent)
        putString("${ISLAND}landingInfo", """{"mPkgName":"${source.packageName}","mType":"app","isDeepLink":false}""")
        putString("${ISLAND}landingPkg", source.packageName)
        putString("${ISLAND}scene", SCENE)
        putInt("${ISLAND}priority", 3)
        putBundle("${ISLAND}infos", infos)
    }

    private fun launchIntent(): PendingIntent? = runCatching {
        val launch = app.packageManager.getLaunchIntentForPackage(source.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return null
        PendingIntent.getActivity(app, source.packageName.hashCode(), launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }.getOrNull()

    companion object {
        /** vivo's name for navigation cards. */
        const val SCENE = "NAVIGATION"
        /** Extras of the module's own among the card's infos, read by [RouteCardLook]. */
        private const val REMAINING_TIME = "zeroxware.nav.remTime"
        private const val REMAINING_DISTANCE = "zeroxware.nav.remDist"

        private const val SUPERX = "notification.superx."
        private const val INFOS = "${SUPERX}infos."
        private const val ISLAND = "island.superx."
        private const val TEMPLATE_NAVIGATION = 9
        private const val DISPLAY_ISLAND = 256
        private const val LEFT_ICON = 101
        private const val RIGHT_TEXT = 102
        private const val ASSIST_BUTTON = 2
        private const val ASSIST_ICON = 3
        private const val CARD_ICON_PX = 144
        private const val CAPSULE_ICON_PX = 96

        /** The remaining time and distance that [card] was built with, those of them there are. */
        fun remaining(card: Notification): List<String> {
            val infos = card.extras.getBundle("${SUPERX}island")?.getBundle("${ISLAND}infos") ?: card.extras.getBundle("${SUPERX}infos")
            return listOfNotNull(infos?.getString(REMAINING_TIME), infos?.getString(REMAINING_DISTANCE))
                .map(String::trim)
                .filter(String::isNotEmpty)
        }
    }
}
