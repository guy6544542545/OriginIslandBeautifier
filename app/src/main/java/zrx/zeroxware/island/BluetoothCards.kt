package zrx.zeroxware.island

import android.app.Application
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.StatusBarNotification
import zrx.zeroxware.R
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.phoneText

/**
 * Like the iPhone's AirPods pop-up: a device that connects shows its name and battery on the
 * island for a few seconds. A battery report arriving meanwhile (headsets send theirs a moment
 * after the link) updates the card; a disconnect takes it down.
 */
internal class BluetoothCards(private val app: Application) : BroadcastReceiver() {
    private val handler = Handler(Looper.getMainLooper())
    private val linkedAt = HashMap<String, Long>()
    private var showing: String? = null
    private val hide = Runnable { takeDown() }

    fun register() {
        val filter = IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED).apply {
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(ACTION_BATTERY)
        }
        app.registerReceiver(this, filter, null, handler, Context.RECEIVER_EXPORTED)
        HookDiagnostics.event(IslandCards.TAG, "REGISTERED", "bluetooth receiver")
    }

    override fun onReceive(context: Context, intent: Intent) {
        val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val address = device.address ?: return
        HookDiagnostics.event(IslandCards.TAG, "CALLBACK", "bluetooth ${intent.action?.substringAfterLast('.')}")
        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> {
                // Dropping and coming back right after its card is not news.
                val last = linkedAt[address]
                if (last != null && SystemClock.uptimeMillis() - last < AGAIN_MS) return
                // The name and the first battery report settle shortly after the link.
                handler.postDelayed({
                    linkedAt[address] = SystemClock.uptimeMillis()
                    show(device, battery(device))
                }, SETTLE_MS)
            }
            ACTION_BATTERY -> {
                val level = intent.getIntExtra(EXTRA_BATTERY, -1)
                if (level >= 0 && showing == address) show(device, level)
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> if (showing == address) {
                handler.removeCallbacks(hide)
                takeDown()
            }
        }
    }

    private fun show(device: BluetoothDevice, level: Int) {
        val loader = IslandCards.latest ?: return
        if (!Island.bluetooth()) return
        val address = device.address ?: return
        val name = runCatching { device.alias ?: device.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: address
        runCatching { BluetoothIsland.remember(app.contentResolver, BluetoothIsland.Device(address, name)) }
        if (address in BluetoothIsland.excluded(app.contentResolver)) return
        IslandCards.guard("bluetooth show") {
            if (showing != null && showing != address) takeDown()
            showing = address
            NativeIsland.post(loader, card(name, level))
            handler.removeCallbacks(hide)
            handler.postDelayed(hide, SHOWN_MS)
            HookDiagnostics.applied(IslandCards.TAG, "bluetooth card, battery $level")
        }
    }

    private fun takeDown() {
        if (showing == null) return
        showing = null
        val loader = IslandCards.latest ?: return
        IslandCards.guard("bluetooth hide") { NativeIsland.take(loader, card("", -1).key) }
    }

    /** BluetoothDevice.getBatteryLevel() is hidden; -1 while unknown. */
    private fun battery(device: BluetoothDevice): Int =
        runCatching { device.javaClass.getMethod("getBatteryLevel").invoke(device) as Int }.getOrDefault(-1)

    private fun card(fullName: String, level: Int): StatusBarNotification {
        val name = fullName.replace(PAIRING_CODE, "").ifEmpty { fullName }
        val known = level in 0..100
        // Tapping opens Bluetooth settings; having a content intent also lets the card expand.
        val settings = PendingIntent.getActivity(
            app, ID, Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val filled = if (known) level else 100
        return IslandCards.card(app, TAG, ID, R.drawable.ic_bluetooth_island, 100, filled, byProgress = true, build = {
            setContentIntent(settings)
            setContentTitle(name)
            val connected = phoneText("Подключено", "Connected")
            setContentText(if (known) "$connected · ${percent(level)}" else connected)
            setShowWhen(false)
            // Collapsed: the rune and the battery on the left, the name on the right.
            setShortCriticalText(name)
        }) {
            if (known) putCharSequence(IslandCards.LEFT_TEXT, percent(level))
        }
    }

    private fun percent(level: Int) = phoneText("$level %", "$level%")

    companion object {
        /** The card's notification tag. */
        const val TAG = "zeroxware_bluetooth"
        private const val ID = 0x4f42
        private const val ACTION_BATTERY = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        private const val EXTRA_BATTERY = "android.bluetooth.device.extra.BATTERY_LEVEL"
        private const val SHOWN_MS = 5_000L
        private const val SETTLE_MS = 1_200L
        private const val AGAIN_MS = 15_000L
        /** "Galaxy Watch7 (78GN)" → "Galaxy Watch7": the pairing code does not fit the island. */
        private val PAIRING_CODE = Regex("""\s*\([0-9A-Z]{4}\)$""")
    }
}
