package zrx.zeroxware.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import zrx.zeroxware.app.SettingsMigration
import zrx.zeroxware.system.PredictiveBack

/** After an update of the app or a reboot: the same upkeep as at app start, plus what vivo resets on boot. */
class ModuleUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in HANDLED) return
        SettingsMigration.run(context)
        LsposedScopeSync.start(context)
        // Builds before 2.2 set only the predictive back property, which vivo resets from its own
        // setting on boot. Restoring it needs root, which must not run on the main thread, so the
        // broadcast stays open until it is done.
        val result = goAsync()
        val app = context.applicationContext
        Thread({
            try {
                PredictiveBack.restore(app)
            } finally {
                result.finish()
            }
        }, "ZeroXWareBoot").start()
    }

    private companion object {
        val HANDLED = setOf(Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_BOOT_COMPLETED)
    }
}
