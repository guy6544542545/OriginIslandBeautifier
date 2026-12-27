package zrx.zeroxware.island

import android.content.ContentResolver
import android.provider.Settings

/**
 * Settings of the island card that pops up when a Bluetooth device connects. SystemUI records
 * every device it has shown in [SETTING_SEEN] so the app can list them without Bluetooth
 * permissions of its own; [SETTING_EXCLUDED] holds the addresses that never pop up.
 */
object BluetoothIsland {
    const val SETTING_ENABLED = "zeroxware_island_bluetooth"
    /** Comma-separated device addresses. */
    const val SETTING_EXCLUDED = "zeroxware_island_bluetooth_excluded"
    /** One device per line: address, a tab, its name. */
    const val SETTING_SEEN = "zeroxware_island_bluetooth_seen"

    class Device(val address: String, val name: String)

    fun seen(value: String?): List<Device> = value.orEmpty().lines().mapNotNull { line ->
        val parts = line.split('\t', limit = 2)
        if (parts.size == 2 && parts[0].isNotBlank()) Device(parts[0], parts[1]) else null
    }

    /** Adds or renames [device], newest first, keeping at most [MAX_SEEN]. */
    fun remember(resolver: ContentResolver, device: Device) {
        val list = listOf(device) + seen(Settings.Global.getString(resolver, SETTING_SEEN)).filter { it.address != device.address }
        val value = list.take(MAX_SEEN).joinToString("\n") { "${it.address}\t${it.name.replace('\n', ' ').replace('\t', ' ')}" }
        Settings.Global.putString(resolver, SETTING_SEEN, value)
    }

    fun excluded(resolver: ContentResolver): Set<String> =
        ProgressExclusions.parse(Settings.Global.getString(resolver, SETTING_EXCLUDED))

    private const val MAX_SEEN = 24
}
