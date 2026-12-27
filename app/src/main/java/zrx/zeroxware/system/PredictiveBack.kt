package zrx.zeroxware.system

import android.content.Context
import android.provider.Settings
import android.util.Log
import java.util.concurrent.TimeUnit
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.RootResult
import zrx.zeroxware.core.RootShell

/**
 * vivo's predictive back switch. Apps read the property [PROPERTY], but vivo keeps the choice in
 * the secure setting [SECURE]: system_server (`VivoInputPolicy.updatePredictbackStatus`, on start
 * and on every change of the setting) writes the property from it. Setting only the property, as
 * older builds did, lasted until the next boot or root restore (zygote restart), when the unset
 * setting turned it back to 0. The choice is also kept in a setting of our own ([SETTING]) so
 * SystemUI can bring the secure setting up to date for users of those builds ([syncInSystemUi]).
 */
object PredictiveBack {
    const val PROPERTY = "persist.vivo.debug.predictive_back"
    private const val SECURE = "predict_back_enable"
    private const val SETTING = "zeroxware_predictive_back"

    /** Remembers [enabled] for [restore] and [syncInSystemUi]. */
    fun remember(context: Context, enabled: Boolean) {
        runCatching { Settings.Global.putInt(context.contentResolver, SETTING, if (enabled) 1 else 0) }
            .onFailure { Log.e("ZeroXWare", "predictive back: remember failed", it) }
    }

    /**
     * SystemUI start (it holds WRITE_SECURE_SETTINGS): a choice made by an older build exists only
     * as [SETTING]; vivo's own setting is set to match, and vivo then sets the property itself.
     */
    fun syncInSystemUi(context: Context) {
        val resolver = context.contentResolver
        if (Settings.Global.getString(resolver, SETTING) != "1") return
        if (Settings.Secure.getInt(resolver, SECURE, 0) == 1) return
        Settings.Secure.putInt(resolver, SECURE, 1)
        HookDiagnostics.applied("PredictiveBack", "vivo setting turned on to match the module's choice")
    }

    /**
     * After an app update: turns the switch back on when it was on. A first run without a
     * remembered choice takes the property as it is now.
     */
    fun restore(context: Context) {
        val wanted = Settings.Global.getString(context.contentResolver, SETTING)
        val current = read() ?: return
        if (wanted == null) {
            remember(context, current)
            return
        }
        if (wanted == "1" && !current) Log.i("ZeroXWare", "predictive back: restored=${set(true).success}")
    }

    fun read(): Boolean? = runCatching {
        val process = ProcessBuilder("getprop", PROPERTY).redirectErrorStream(true).start()
        if (!process.waitFor(3, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return null
        }
        when (process.inputStream.bufferedReader().readText().trim()) {
            "1" -> true
            "0", "" -> false
            else -> null
        }
    }.onFailure { Log.e("ZeroXWare", "predictive back: read failed", it) }.getOrNull()

    /** Writes vivo's setting (which survives reboots) and the property, which applies at once. */
    fun set(enabled: Boolean): RootResult {
        val value = if (enabled) "1" else "0"
        val script = "settings put secure $SECURE $value && setprop $PROPERTY $value && [ \"\$(getprop $PROPERTY)\" = $value ]"
        val result = RootShell.run(script, limitS = 10)
        val success = result.success && read() == enabled
        Log.i("ZeroXWare", "predictive back: requested=$value verified=$success")
        return if (success) result else RootResult(false, result.message.ifEmpty { "$PROPERTY did not change" })
    }
}
