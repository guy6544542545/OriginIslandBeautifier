package zrx.zeroxware.app

import android.app.Application
import zrx.zeroxware.core.LsposedScopeSync

/**
 * Process start of the app: the language is read before any screen, settings saved by older
 * builds are brought up to date, and LSPosed's scope follows the switches. Nothing here writes
 * as root or restarts other processes.
 */
class ZeroXWareApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val context: Application = this
        AppLanguage.init(context)
        SettingsMigration.run(context)
        LsposedScopeSync.start(context)
    }
}
