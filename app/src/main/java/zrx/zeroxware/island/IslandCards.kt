package zrx.zeroxware.island

import android.app.Application
import android.app.Notification
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.service.notification.StatusBarNotification
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.BuildConfig
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.systemui.SystemNotices

/**
 * The module's own island cards, posted from SystemUI as SuperX progress cards through
 * [NativeIsland]: the flashlight while it burns ([TorchIsland]), a Bluetooth device that has just
 * connected ([BluetoothCards]), and screenshot and clipboard notices ([NoticeCards]).
 */
internal object IslandCards {
    /** Extras read by [Island]'s left-side hook: text, a colour icon, or text with no icon. */
    const val LEFT_TEXT = "zeroxware.island.leftText"
    const val LEFT_ICON = "zeroxware.island.leftIcon"
    const val LEFT_BARE = "zeroxware.island.leftNoIcon"

    /** The name of all the cards in the log. */
    const val TAG = "IslandCards"
    private const val RETRY_MS = 1_500L

    private val bluetoothStarted = AtomicBoolean(false)
    private val noticesStarted = AtomicBoolean(false)
    /** The plugin's newest class loader; receivers registered once post through it. */
    @Volatile var latest: ClassLoader? = null
        private set

    fun isOurs(tag: String?) = when (tag) {
        TorchIsland.TAG -> Island.torch()
        BluetoothCards.TAG -> Island.bluetooth()
        NoticeCards.SCREENSHOT -> notice(SystemNotices.SETTING_SCREENSHOT)
        NoticeCards.CLIPBOARD -> notice(SystemNotices.SETTING_CLIPBOARD)
        else -> false
    }

    fun noticesOn() = notice(SystemNotices.SETTING_SCREENSHOT) || notice(SystemNotices.SETTING_CLIPBOARD)

    private fun notice(key: String) = SettingCache.int(key, SystemNotices.OFF) == SystemNotices.ISLAND

    /** Starts every card for the plugin behind [loader]; waits once if SystemUI has no Application yet. */
    fun start(loader: ClassLoader) {
        if (runCatching { HookDiagnostics.findClass(Island.POLICY, false, loader) }.isFailure) return
        latest = loader
        if (Island.application() != null) startNow(loader)
        else Handler(Looper.getMainLooper()).postDelayed({ startNow(loader) }, RETRY_MS)
    }

    private fun startNow(loader: ClassLoader) {
        val app = Island.application() ?: return
        // The policy lives in SystemUI; the island's own process must not post a second card.
        if (Application.getProcessName() != HookRouter.SYSTEMUI) return
        guard("torch") { TorchIsland.watch(app, loader) }
        if (bluetoothStarted.compareAndSet(false, true)) {
            runCatching { BluetoothCards(app).register() }.onFailure {
                bluetoothStarted.set(false)
                HookDiagnostics.event(TAG, "CALLBACK_ERROR", "bluetooth", it)
            }
        }
        guard("notices") { if (noticesStarted.compareAndSet(false, true)) NoticeCards(app).register() }
    }

    /** Runs [block] of a card; a failure goes to the log under [what] and leaves the others alone. */
    fun guard(what: String, block: () -> Unit) {
        runCatching(block).onFailure { HookDiagnostics.event(TAG, "CALLBACK_ERROR", what, it) }
    }

    /**
     * A ProgressStyle card from SystemUI, the shape vivo's SuperX policy takes: one segment of
     * [segment] filled to [value], business type 1, and the rune as the left icon.
     */
    fun card(
        app: Application, tag: String, id: Int, icon: Int, segment: Int, value: Int, byProgress: Boolean,
        build: Notification.Builder.() -> Unit, extras: Bundle.() -> Unit,
    ): StatusBarNotification {
        val uid = app.packageManager.getApplicationInfo(HookRouter.SYSTEMUI, 0).uid
        val rune = Icon.createWithResource(BuildConfig.APPLICATION_ID, icon)
        val style = Notification.ProgressStyle()
            .addProgressSegment(Notification.ProgressStyle.Segment(segment))
            .setProgress(value)
        if (byProgress) style.setStyledByProgress(true)
        val notification = Notification.Builder(app, tag)
            .setSmallIcon(rune)
            .setStyle(style)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply(build)
            .build()
        notification.extras.apply {
            putString(Notification.EXTRA_TEMPLATE, IslandProgress.PROGRESS_STYLE)
            putInt("progress_style_business_type", 1)
            putString("island.superx.landingInfo", HookRouter.SYSTEMUI)
            putParcelable("island.superx.leftInfo.icon", rune)
            extras()
        }
        @Suppress("DEPRECATION") // SystemUI builds its own records with this constructor too
        return StatusBarNotification(
            HookRouter.SYSTEMUI, HookRouter.SYSTEMUI, id, tag, uid, 0, 0, notification,
            UserHandle.getUserHandleForUid(uid), System.currentTimeMillis(),
        )
    }
}
