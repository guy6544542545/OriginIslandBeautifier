package zrx.zeroxware.island

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import zrx.zeroxware.BuildConfig
import zrx.zeroxware.R
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.phoneText
import zrx.zeroxware.systemui.SystemNotices

/**
 * Screenshot and clipboard notices ([SystemNotices]). The apps that saw a screenshot come from
 * SmartShot as a broadcast; the clipboard is watched here in SystemUI.
 */
internal class NoticeCards(private val app: Application) {
    private val handler = Handler(Looper.getMainLooper())
    private val hides = HashMap<String, Runnable>()
    private var nextStage: Runnable? = null

    fun register() {
        val screenshots = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = onScreenshot(intent)
        }
        IslandCards.guard("screenshot receiver") {
            val detected = IntentFilter(SystemNotices.ACTION_SCREENSHOT_DETECTED)
            app.registerReceiver(screenshots, detected, SystemNotices.SENDER_PERMISSION, handler, Context.RECEIVER_EXPORTED)
        }
        val clipboard = app.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.addPrimaryClipChangedListener { onClip(clipboard) }
        HookDiagnostics.event(IslandCards.TAG, "REGISTERED", "screenshot and clipboard notices")
    }

    private fun onScreenshot(intent: Intent) {
        val apps = intent.getStringArrayExtra(SystemNotices.EXTRA_PACKAGES)?.toList().orEmpty()
        if (apps.isEmpty()) return
        val names = apps.map { SystemNotices.appLabel(app, it) }
        val saw = if (names.size == 1) "обнаружило" else "обнаружили"
        val text = names.joinToString(", ") + phoneText(" $saw создание скриншота", " detected this screenshot")
        val title = phoneText("Скриншот обнаружен", "Screenshot detected")
        when (SystemNotices.mode(app.contentResolver, SystemNotices.SETTING_SCREENSHOT)) {
            SystemNotices.ISLAND -> {
                // Two beats, like the iPhone: "Screenshot · detected" around the camera, then
                // the first app's icon and who saw it.
                nextStage?.let(handler::removeCallbacks)
                val icon = CoverIcon.of(app, apps[0])
                show(
                    SCREENSHOT, SCREENSHOT_ID, R.drawable.ic_screenshot_island, title, text, phoneText("обнаружен", "detected"),
                    left = phoneText("Скриншот", "Screenshot"), shownMs = FIRST_MS + SHOWN_MS,
                )
                val second = Runnable {
                    nextStage = null
                    val short = if (names.size == 1) names[0] else phoneText("${names.size} прил.", "${names.size} apps")
                    show(SCREENSHOT, SCREENSHOT_ID, R.drawable.ic_screenshot_island, title, text, short, leftIcon = icon)
                }
                nextStage = second
                handler.postDelayed(second, FIRST_MS)
            }
            SystemNotices.AOSP -> plain(SCREENSHOT_ID, R.drawable.ic_screenshot_island, title, text)
        }
    }

    private fun onClip(clipboard: ClipboardManager) {
        when (SystemNotices.mode(app.contentResolver, SystemNotices.SETTING_CLIPBOARD)) {
            SystemNotices.OFF -> return
            SystemNotices.AOSP -> {
                if (!SystemNotices.showAospClipboard()) HookDiagnostics.event(IslandCards.TAG, "NOT_FOUND", "AOSP clipboard listener")
                return
            }
        }
        val clip = HookDiagnostics.attempt(IslandCards.TAG, "clipboard read") { clipboard.primaryClip }
        // A locked phone keeps the clip to itself (null): the card then only says it was copied.
        val preview = clip?.let { SystemNotices.preview(app, it) }
            ?: phoneText("Скопировано в буфер обмена", "Copied to the clipboard")
        val copied = phoneText("Скопировано", "Copied")
        val source = SystemNotices.clipSource(clipboard)?.let { SystemNotices.appLabel(app, it) }
        val title = if (source == null) copied else phoneText("Скопировано из «$source»", "Copied from $source")
        show(CLIPBOARD, CLIPBOARD_ID, R.drawable.ic_clipboard_island, title, preview, copied)
    }

    private fun show(
        tag: String, id: Int, icon: Int, title: String, text: String, short: String,
        left: String? = null, leftIcon: Icon? = null, shownMs: Long = SHOWN_MS,
    ) {
        val loader = IslandCards.latest ?: return
        IslandCards.guard("$tag card") {
            val card = card(tag, id, icon, title, text, short, left, leftIcon)
            hides.remove(tag)?.let(handler::removeCallbacks)
            NativeIsland.post(loader, card)
            val hide = Runnable {
                hides.remove(tag)
                IslandCards.guard("$tag hide") { NativeIsland.take(loader, card.key) }
            }
            hides[tag] = hide
            handler.postDelayed(hide, shownMs)
            HookDiagnostics.applied(IslandCards.TAG, "$tag card")
        }
    }

    /** The Android way: an ordinary heads-up notification from SystemUI. */
    private fun plain(id: Int, icon: Int, title: String, text: String) = IslandCards.guard("plain notice") {
        val manager = app.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            val channel = NotificationChannel(CHANNEL, "ZeroXWare", NotificationManager.IMPORTANCE_HIGH)
            manager.createNotificationChannel(channel)
        }
        val notification = Notification.Builder(app, CHANNEL)
            .setSmallIcon(Icon.createWithResource(BuildConfig.APPLICATION_ID, icon))
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setTimeoutAfter(PLAIN_MS)
            .build()
        manager.notify(SCREENSHOT, id, notification)
    }

    /** A short-lived notice: the rune (or [left]) on the left, [short] on the right, [title] and [text] expanded. */
    private fun card(
        tag: String, id: Int, icon: Int, title: String, text: String, short: String, left: String?, leftIcon: Icon?,
    ) = IslandCards.card(app, tag, id, icon, 100, 100, byProgress = false, build = {
        setContentTitle(title)
        setContentText(text)
        setShowWhen(false)
        setShortCriticalText(short)
    }) {
        if (left != null) putCharSequence(IslandCards.LEFT_TEXT, left)
        when {
            leftIcon != null -> putParcelable(IslandCards.LEFT_ICON, leftIcon)
            left != null -> putBoolean(IslandCards.LEFT_BARE, true)
        }
    }

    companion object {
        /** The cards' notification tags. */
        const val SCREENSHOT = "zeroxware_screenshot"
        const val CLIPBOARD = "zeroxware_clipboard"
        private const val SCREENSHOT_ID = 0x4f53
        private const val CLIPBOARD_ID = 0x4f43
        private const val CHANNEL = "zeroxware_notices"
        private const val SHOWN_MS = 4_000L
        private const val PLAIN_MS = 10_000L
        /** How long the screenshot card says just that, before it names the apps. */
        private const val FIRST_MS = 1_500L
    }
}
