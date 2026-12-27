package zrx.zeroxware.app

import android.content.Context
import android.provider.Settings
import android.util.Log
import zrx.zeroxware.system.EdgeKeys

/** Settings saved by older ZeroXWare builds that newer hooks read differently. */
object SettingsMigration {
    fun run(context: Context) {
        runCatching {
            val resolver = context.contentResolver
            // The clock styles but the anime one are gone: an anime clock stays on.
            if (Settings.Global.getString(resolver, Keys.LOCK_CLOCK_ANIME) == null &&
                Settings.Global.getString(resolver, "zeroxware_lock_clock_style") == "anime"
            ) Settings.Global.putString(resolver, Keys.LOCK_CLOCK_ANIME, "1")
        }.onFailure { Log.w("PrismOrigin", "Settings migration failed", it) }
        // Pop Out positions moved from percents to pixels, and the side from one switch to each key.
        runCatching { EdgeKeys.migrate(context) }.onFailure { Log.w("PrismOrigin", "Pop Out migration failed", it) }
    }
}
