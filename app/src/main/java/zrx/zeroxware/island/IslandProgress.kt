package zrx.zeroxware.island

import android.annotation.SuppressLint
import android.app.Notification
import android.graphics.drawable.Icon
import android.os.Bundle
import android.service.notification.StatusBarNotification
import zrx.zeroxware.core.phoneText

/** Which notifications count as running progress or live updates, and their SuperX progress card. */
internal object IslandProgress {
    const val PROGRESS_STYLE = "android.app.Notification\$ProgressStyle"
    private const val CONVERTED = "zrx.zeroxware.convertedProgress"
    private const val SUPERX = "notification.superx."
    private val CHAT_ACTIONS = setOf(Notification.Action.SEMANTIC_ACTION_REPLY, Notification.Action.SEMANTIC_ACTION_MARK_AS_READ)
    private val CHAT_EXTRAS = listOf(Notification.EXTRA_MEDIA_SESSION, Notification.EXTRA_MESSAGES, Notification.EXTRA_HISTORIC_MESSAGES)

    private fun template(notification: Notification) = notification.extras.getString(Notification.EXTRA_TEMPLATE).orEmpty()

    /** [template] names [style] (the part after the `$`), compared in place: this runs on every list pass. */
    private fun isStyle(template: String, style: String) = template.endsWith(style) &&
        (template.length == style.length || template[template.length - style.length - 1] == '$')

    fun isProgressStyle(notification: Notification) = isStyle(template(notification), "ProgressStyle")

    /** Styles the island's renderer can draw: none, ProgressStyle or MetricStyle. */
    fun isDrawn(notification: Notification): Boolean {
        val template = template(notification)
        return template.isEmpty() || template.endsWith('$') ||
            isStyle(template, "ProgressStyle") || isStyle(template, "MetricStyle")
    }

    fun isConverted(notification: Notification) = notification.extras.getBoolean(CONVERTED, false)

    /** An Android 16 live update: promoted by the system, or asking for it while ongoing. */
    @SuppressLint("InlinedApi") // only a key of the extras, compiled in
    fun isLiveUpdate(notification: Notification): Boolean {
        val flags = notification.flags
        if (flags and Notification.FLAG_PROMOTED_ONGOING != 0) return true
        return flags and Notification.FLAG_ONGOING_EVENT != 0 &&
            notification.extras.getBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, false)
    }

    /** Shows progress that has not reached its end. Players and chats are never progress. */
    fun isRunning(notification: Notification) =
        !isMediaOrChat(notification) && showsProgress(notification) && !isFinished(notification)

    fun isFinished(notification: Notification): Boolean {
        val extras = notification.extras
        if (extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)) return false
        val end = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        return end > 0 && extras.getInt(Notification.EXTRA_PROGRESS, 0) >= end
    }

    /** Has a progress bar, running or not (a download, a timer); [YandexMapsIsland] leaves these here. */
    fun showsProgress(notification: Notification): Boolean {
        if (isProgressStyle(notification)) return true
        val extras = notification.extras
        if (!extras.containsKey(Notification.EXTRA_PROGRESS)) return false
        return extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0 || extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
    }

    private fun isMediaOrChat(notification: Notification): Boolean {
        if (notification.category == Notification.CATEGORY_TRANSPORT || notification.category == Notification.CATEGORY_MESSAGE) return true
        if (CHAT_EXTRAS.any(notification.extras::containsKey)) return true
        return notification.actions.orEmpty().any { !it.remoteInputs.isNullOrEmpty() || it.semanticAction in CHAT_ACTIONS }
    }

    /**
     * [source] rebuilt as a SuperX progress card: a ProgressStyle with the same numbers, every
     * original extra kept, and the `notification.superx.*` fields vivo's own apps send.
     * [update] marks it as replacing the card that is already up.
     */
    fun convert(source: StatusBarNotification, update: Boolean): StatusBarNotification {
        val app = Island.application() ?: error("no Application yet")
        val original = source.notification
        val extras = original.extras
        val end = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 100).coerceAtLeast(1)
        val done = extras.getInt(Notification.EXTRA_PROGRESS, 0).coerceIn(0, end)
        val spinning = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        val packages = app.packageManager
        val info = runCatching { packages.getApplicationInfo(source.packageName, 0) }.getOrNull()
        val title: CharSequence = extras.getCharSequence(Notification.EXTRA_TITLE)
            ?: info?.let(packages::getApplicationLabel) ?: source.packageName
        val text: CharSequence = extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT)
            ?: if (spinning) phoneText("Выполняется", "In progress") else "$done / $end"
        val icon: Icon? = original.smallIcon ?: info?.let { Icon.createWithResource(source.packageName, it.icon) }
        val style = Notification.ProgressStyle()
            .addProgressSegment(Notification.ProgressStyle.Segment(end))
            .setProgress(done)
            .setProgressIndeterminate(spinning)
            .setStyledByProgress(true)
        val card = Notification.Builder(app, original.channelId.orEmpty()).run {
            setStyle(style)
            setContentTitle(title)
            setContentText(text)
            setContentIntent(original.contentIntent)
            setDeleteIntent(original.deleteIntent)
            setColor(original.color)
            setWhen(original.`when`)
            setShowWhen(original.`when` > 0L)
            setOngoing(true)
            setOnlyAlertOnce(true)
            icon?.let(::setSmallIcon)
            build()
        }
        card.extras.apply {
            putAll(extras)
            putString(Notification.EXTRA_TEMPLATE, PROGRESS_STYLE)
            putBoolean(CONVERTED, true)
            putInt("${SUPERX}operation", if (update) 1 else 0)
            putBoolean("${SUPERX}showNotify", false)
            putInt("${SUPERX}template", 1)
            putString("${SUPERX}scene", "PROGRESS")
            putParcelable("${SUPERX}clickResp", original.contentIntent)
            putBundle("${SUPERX}baseInfos", Bundle().apply {
                putParcelable("${SUPERX}baseInfos.icon", icon)
                putCharSequence("${SUPERX}baseInfos.title", title)
                putCharSequence("${SUPERX}baseInfos.content", text)
            })
        }
        @Suppress("DEPRECATION") // SystemUI builds its own records with this constructor too
        return StatusBarNotification(source.packageName, source.opPkg, source.id, source.tag, source.uid, 0, 0,
            card, source.user, source.postTime)
    }
}
