package zrx.zeroxware.island

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.StatusBarNotification
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.R
import zrx.zeroxware.core.onGlobalChange
import zrx.zeroxware.core.phoneText

/** The flashlight's island card: shown while the torch burns, wherever it was switched on. */
internal object TorchIsland {
    /** The card's notification tag. */
    const val TAG = "zeroxware_flashlight"
    /** Marks vivo's expanded flashlight card, which [Island] swaps for [TorchCard]. */
    val title get() = phoneText("Фонарик", "Flashlight")

    private const val ID = 0x4f49
    private const val ACTION_OFF = "com.android.systemui.action.ZEROXWARE_FLASHLIGHT_OFF"
    /** Does nothing: vivo opens a card's expanded view only when it has a content intent. */
    private const val ACTION_SHOW = "com.android.systemui.action.ZEROXWARE_FLASHLIGHT_SHOW"
    private const val LEVEL_SETTLE_MS = 150L

    /** Reposts the shown card once the torch's level has settled; set while the torch is watched. */
    @Volatile private var repostLevel: (() -> Unit)? = null
    private val levelWatched = AtomicBoolean(false)
    /** The one torch callback of this process and the plugin loader it posts through. */
    private var watched: Pair<ClassLoader, CameraManager.TorchCallback>? = null
    private val receiving = AtomicBoolean(false)

    /** Posts and takes down the card through the plugin behind [loader] from now on. */
    @Synchronized
    fun watch(app: Application, loader: ClassLoader) {
        val previous = watched
        if (previous?.first === loader) return
        val torch = Torch(app)
        val camera = torch.id ?: return
        // A reloaded plugin brings a new loader: the old callback would post through a stale policy.
        previous?.let { (_, old) -> IslandCards.guard("torch callback swap") { torch.stopListening(old) } }
        if (receiving.compareAndSet(false, true)) {
            val off = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action == ACTION_OFF) IslandCards.guard("torch off") { torch.set(false, 0) }
                }
            }
            val actions = IntentFilter(ACTION_OFF).apply { addAction(ACTION_SHOW) }
            app.registerReceiver(off, actions, Context.RECEIVER_NOT_EXPORTED)
        }
        val handler = Handler(Looper.getMainLooper())
        val repost = Runnable {
            IslandCards.guard("torch level") {
                val card = card(app, torch)
                if (Island.torch() && NativeIsland.isShown(card.key)) NativeIsland.post(loader, card)
            }
        }
        // The card keeps its level in a setting; a burst of changes reposts once, after the last.
        val settle = {
            handler.removeCallbacks(repost)
            handler.postDelayed(repost, LEVEL_SETTLE_MS)
            Unit
        }
        val callback = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, on: Boolean) {
                if (cameraId != camera) return
                handler.post {
                    IslandCards.guard("torch card") {
                        val card = card(app, torch)
                        if (on && Island.torch()) NativeIsland.post(loader, card) else NativeIsland.take(loader, card.key)
                    }
                }
            }

            /**
             * A new level from the expanded card or vivo's panel: the collapsed capsule's segment
             * follows it. A stepless torch reports only the HAL's coarse level here.
             */
            override fun onTorchStrengthLevelChanged(cameraId: String, newStrengthLevel: Int) {
                if (cameraId == camera) settle()
            }
        }
        watched = loader to callback
        repostLevel = settle
        // [TorchCard] lives in vivo's island process and keeps a stepless brightness only as the
        // finger lifts, with no coarse level change after it: the setting it writes is the sign.
        if (levelWatched.compareAndSet(false, true)) IslandCards.guard("torch level setting") {
            app.contentResolver.onGlobalChange(torch.levelSetting, handler = handler) { repostLevel?.invoke() }
        }
        IslandCards.guard("torch callback") { torch.listen(callback, handler) }
    }

    private fun card(app: Application, torch: Torch): StatusBarNotification {
        val levels = torch.levels
        val kept = Settings.Global.getInt(app.contentResolver, torch.levelSetting, levels)
        // A stepless torch says its brightness itself, also when vivo's panel set it.
        val level = (if (torch.stepless) torch.level(kept) else kept).coerceIn(1, levels)
        val off = broadcast(app, ACTION_OFF)
        return IslandCards.card(app, TAG, ID, R.drawable.ic_flashlight_island, levels, level, byProgress = true, build = {
            setContentIntent(broadcast(app, ACTION_SHOW))
            setContentTitle(title)
            setContentText(title)
        }) {
            putCharSequence("island.superx.leftInfo.content", title)
            // The round "off" button on the right of the expanded island.
            putCharSequence("island.superx.rightInfo.capsuleContent", phoneText("Выкл.", "Off"))
            putInt("island.superx.rightInfo.capsuleBgColor", 0x33ffffff)
            putParcelable("island.superx.rightInfo.clickResp", off)
        }
    }

    private fun broadcast(app: Application, action: String) = PendingIntent.getBroadcast(
        app, ID, Intent(action).setPackage(app.packageName),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
