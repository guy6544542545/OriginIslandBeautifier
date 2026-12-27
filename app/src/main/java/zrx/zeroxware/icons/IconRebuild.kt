package zrx.zeroxware.icons

import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.io.File
import java.lang.ref.WeakReference
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics

/**
 * Has the launcher draw its icons anew: they are marked dirty, and the launcher restarts itself
 * while it is out of sight.
 *
 * - Once per boot, with glass on: the launcher binds its icons before the system's themed icons are
 *   ready, and glass icons rendered then keep the wrong source until they are rebuilt. This waits
 *   for the boot to settle and for the screen to go off or an app to cover the launcher.
 * - When the wallpaper's colours change under Flux icons.
 */
internal object IconRebuild {
    private const val SETTLED_MS = 45_000L
    /** From leaving the home screen to the restart. */
    private const val AWAY_MS = 400L
    private const val MARKER = "zeroxware_glass_boot"

    @Volatile private var bootDone = false
    private var receiver = false
    /** The home screen is in front: a Flux rebuild waits for it to go. */
    @Volatile private var resumed = false
    @Volatile private var fluxStale = false
    /** The icons are marked dirty; the launcher restarts once out of sight ([restartAway]). */
    @Volatile private var restartDue = false
    /** The launcher's activity, to tell whether it is in sight. */
    private var launcher: WeakReference<Activity>? = null

    fun install(loader: ClassLoader) {
        val main = HookDiagnostics.findClass("com.bbk.launcher2.LauncherMain", false, loader, OriginOs7IconHook.FEATURE)
        FluxPalette.onSeedChanged = { context ->
            if (IconOptions.isOn(context, FluxIcons.SETTING)) {
                if (resumed) fluxStale = true else rebuildFlux(context)
            }
        }
        HookBridge.hookAllMethods(main, "onResume", object : DiagnosticHook(owner = OriginOs7IconHook.FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                resumed = true
                val activity = param.thisObject as? Activity ?: return
                launcher = WeakReference(activity)
                watchScreen(activity.applicationContext)
            }
        })
        HookBridge.hookAllMethods(main, "onStop", object : DiagnosticHook(owner = OriginOs7IconHook.FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                resumed = false
                val context = (param.thisObject as? Activity)?.applicationContext
                when {
                    restartDue -> restartAway()
                    context == null -> Unit
                    fluxStale -> {
                        fluxStale = false
                        rebuildFlux(context)
                    }
                    else -> rebuildAfterBoot(context)
                }
            }
        })
    }

    private fun watchScreen(context: Context) {
        if (bootDone || receiver) return
        receiver = true
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (bootDone) runCatching { context.unregisterReceiver(this) } else rebuildAfterBoot(context)
            }
        }, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_EXPORTED)
    }

    private fun rebuildAfterBoot(context: Context) {
        if (bootDone || SystemClock.elapsedRealtime() < SETTLED_MS) return
        bootDone = true
        if (Settings.Global.getInt(context.contentResolver, ThemedIcons.SETTING_THEMED_GLASS, 0) != 1) return
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1).toString()
        val marker = File(context.createDeviceProtectedStorageContext().filesDir, MARKER)
        if (runCatching { marker.readText() }.getOrNull() == boot) return
        runCatching { marker.writeText(boot) }
        rebuild(context, "glass icons rebuilt once after boot $boot")
    }

    private fun rebuildFlux(context: Context) = rebuild(context, "Flux icons rebuilt for the new wallpaper")

    @SuppressLint("ApplySharedPref") // on disk before the launcher restarts
    private fun rebuild(context: Context, why: String) {
        context.createDeviceProtectedStorageContext().getSharedPreferences("com.bbk.launcher2.prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("icon_in_db_dirty", true).commit()
        HookDiagnostics.applied(OriginOs7IconHook.FEATURE, why)
        restartDue = true
        restartAway()
    }

    /**
     * Kills the launcher, which comes back with its icons rebuilt, if it is still out of sight
     * shortly after. In sight it may be opening an app or taking one home, and killed then, it
     * leaves that app's input sink shown over the whole screen, which then takes no touches:
     * the next onStop tries again. Its window is shown from onStart to onStop.
     */
    private fun restartAway() {
        Handler(Looper.getMainLooper()).postDelayed({
            val shown = launcher?.get()?.window?.decorView?.isShown == true
            if (restartDue && !resumed && !shown) Process.killProcess(Process.myPid())
            else HookDiagnostics.event(OriginOs7IconHook.FEATURE, "WAIT", "launcher restart waits until it is out of sight")
        }, AWAY_MS)
    }
}
