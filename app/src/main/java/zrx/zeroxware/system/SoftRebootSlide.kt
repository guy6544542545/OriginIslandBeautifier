package zrx.zeroxware.system

import android.Manifest
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.os.Binder
import android.os.DeadObjectException
import android.os.IBinder
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.reflect.InvocationTargetException
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.core.ClassWatcher
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.VivoPlugin
import zrx.zeroxware.core.phoneText
import zrx.zeroxware.core.requireField

/**
 * "Swipe to soft restart" in vivo's power menu, a slider like "Swipe to restart".
 *
 * vivo's `VivoShutdownActionDialog` has a fourth slider, "Update and power off", above "Power off":
 * its slot is always laid out and only shown when the updater has an update waiting
 * (`mShowUpdate`, read in `enterAnimator`). That slider gets the restart icon and texts, the dialog
 * always shows it, and its end (`updateAndShutdown`) restarts the system instead of installing.
 * vivo's slide physics, sweep light and animations stay its own.
 *
 * The restart is `IActivityManager.restart()`: system_server sends ACTION_SHUTDOWN (userspace
 * only), stops activities, writes its state and kills itself, and zygote starts it again; the
 * kernel and root stay. It checks SET_ACTIVITY_WATCHER, which SystemUI holds, but its shutdown
 * step then checks SHUTDOWN, which SystemUI lacks. The module in system_server
 * ([installSystemServer]) lets the call through as system for a caller that holds both
 * SET_ACTIVITY_WATCHER and REBOOT. Without the module there (it loads only with a system_server
 * start after the module's install) the call is refused, and SystemUI falls back to
 * `IPowerManager.crash()`, which needs REBOOT only: system_server dies at once, without the
 * orderly shutdown. Either call does not return, so it runs on a thread of its own.
 *
 * With "verify to power off" on and the phone locked, the restart waits for the unlock as vivo's
 * own sliders do: `startVerify` with an operation of this module's, which `notifyUnlocked` hands
 * back here instead of to vivo's three.
 */
object SoftRebootSlide {
    const val SETTING = "zeroxware_soft_reboot_slide"
    private const val FEATURE = "SoftRebootSlide"
    private const val PACKAGE = "com.vivo.systemuiplugin.systemui.statusbar.globalactions"
    /** The plugin component SystemUI loads by name; the dialog is found in its class loader. */
    private const val COMPONENT = "$PACKAGE.VivoGlobalActionImp"
    private const val DIALOG = "$PACKAGE.VivoShutdownActionDialog"
    private const val STATE = "$PACKAGE.VivoGlobalActionsStateManager"
    /** vivo's verify operations are 1 power off, 2 restart, 3 update; this one is the module's. */
    private const val VERIFY_OPERATION = 41
    private const val ICON = "reboot_anim.json"
    private const val AMS = "com.android.server.am.ActivityManagerService"

    private val serverInstalled = AtomicBoolean(false)
    private val hooked = Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    /** Dialogs whose update slider is the soft restart. */
    private val ours = Collections.newSetFromMap(WeakHashMap<Any, Boolean>())

    /** Who called `restart()`, given back once it returns. */
    private val identity = ThreadLocal<Long>()

    /** system_server: `restart()` runs as system for a caller allowed to restart and to reboot. */
    fun installSystemServer(loader: ClassLoader) {
        if (!serverInstalled.compareAndSet(false, true)) return
        val ams = HookDiagnostics.findClass(AMS, false, loader)
        val context = ams.requireField("mContext")
        HookBridge.hookMethod(ams.getDeclaredMethod("restart"), object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val server = context.get(param.thisObject) as? Context ?: return
                val granted = PackageManager.PERMISSION_GRANTED
                if (server.checkCallingPermission("android.permission.SET_ACTIVITY_WATCHER") != granted ||
                    server.checkCallingPermission(Manifest.permission.REBOOT) != granted) return
                HookDiagnostics.event(FEATURE, "APPLIED", "restart for uid ${Binder.getCallingUid()}", once = false)
                identity.set(Binder.clearCallingIdentity())
            }

            override fun afterHookedMethod(param: MethodHookParam) {
                identity.get()?.let(Binder::restoreCallingIdentity)
                identity.remove()
            }
        })
        HookDiagnostics.event(FEATURE, "INSTALLED", "ActivityManagerService.restart")
    }

    fun install() {
        ClassWatcher.watch(COMPONENT, null) { type -> type.classLoader?.let { hook(it, true) } }
        VivoPlugin.onLoaded { hook(it, false) }
    }

    private fun hook(loader: ClassLoader, report: Boolean) {
        val dialog = (if (report) VivoPlugin.find(loader, DIALOG) else runCatching { Class.forName(DIALOG, false, loader) }.getOrNull())
            ?: return
        if (!synchronized(hooked) { hooked.add(dialog) }) return
        val state = HookDiagnostics.findClass(STATE, false, loader)

        HookBridge.hookAllMethods(dialog, "initDialogView", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val owner = param.thisObject as? Dialog ?: return
                val on = Settings.Global.getInt(owner.context.contentResolver, SETTING, 1) == 1
                synchronized(ours) { if (on) ours.add(owner) else ours.remove(owner) }
                if (on) relabel(owner)
            }
        })
        HookBridge.hookAllMethods(dialog, "enterAnimator", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (!isOurs(param.thisObject)) return
                param.thisObject.javaClass.requireField("mShowUpdate").setBoolean(param.thisObject, true)
                space(param.thisObject)
            }
        })
        // vivo lays the cards out again on every size change, with the update card's own gap.
        HookBridge.hookAllMethods(dialog, "updateGridSystem", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (isOurs(param.thisObject)) space(param.thisObject)
            }
        })
        HookBridge.hookAllMethods(dialog, "updateAndShutdown", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val owner = param.thisObject
                if (!isOurs(owner)) return
                param.result = null
                val manager = owner.javaClass.requireField("mStateManager").get(owner)
                if (manager != null && manager.javaClass.getMethod("needVerifyToShutdownOrReboot").invoke(manager) == true) {
                    owner.javaClass.getMethod("exitDialog").invoke(owner)
                    manager.javaClass.getMethod("startVerify", Int::class.javaPrimitiveType).invoke(manager, VERIFY_OPERATION)
                    HookDiagnostics.event(FEATURE, "VERIFY", "soft restart waits for unlock")
                    return
                }
                restart()
            }
        })
        HookBridge.hookAllMethods(state, "notifyUnlocked", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val manager = param.thisObject
                val operation = manager.javaClass.requireField("mUserOperation")
                if (operation.getInt(manager) != VERIFY_OPERATION) return
                param.result = null
                operation.setInt(manager, 0)
                manager.javaClass.requireField("mState").setInt(manager, 0)
                restart()
            }
        })
        HookDiagnostics.applied(FEATURE, "VivoShutdownActionDialog update slider")
    }

    private fun isOurs(dialog: Any?) = dialog != null && synchronized(ours) { dialog in ours }

    private fun relabel(dialog: Dialog) {
        fun part(name: String): Any? = dialog.javaClass.requireField(name).get(dialog)
        (part("mUpdateDesc") as? TextView)?.text = phoneText("Проведите для мягкой перезагрузки", "Swipe to soft restart")
        (part("mAboutToUpdateView") as? TextView)?.text = phoneText("Подготовка к мягкой перезагрузке", "About to soft restart")
        (part("mUpdateRoot") as? View)?.contentDescription = phoneText("Мягкая перезагрузка", "Soft restart")
        part("mUpdateImageView")?.let { it.javaClass.getMethod("setAnimation", String::class.java).invoke(it, ICON) }
    }

    /**
     * vivo leaves a wide gap under the update card (Power off sits at its usual place either way).
     * The card moves down to Power off by the gap Restart has under Power off, so the three are
     * evenly spaced and Power off and Restart stay where they always are. Each card's top margin
     * is its gap to the card above (the update card's, to the top of the screen).
     */
    private fun space(dialog: Any) {
        val update = dialog.javaClass.requireField("mUpdateRoot").get(dialog) as? View ?: return
        val shutdown = dialog.javaClass.requireField("mShutdownRoot").get(dialog) as? View ?: return
        val reboot = dialog.javaClass.requireField("mRebootRoot").get(dialog) as? View ?: return
        val updateParams = update.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val shutdownParams = shutdown.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val gap = (reboot.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin ?: return
        val extra = shutdownParams.topMargin - gap
        if (extra <= 0) return
        updateParams.topMargin += extra
        shutdownParams.topMargin = gap
        update.layoutParams = updateParams
        shutdown.layoutParams = shutdownParams
    }

    /** Asks system_server to restart itself; it dies inside the call. */
    private fun restart() {
        HookDiagnostics.event(FEATURE, "RESTART", "IActivityManager.restart", once = false)
        Thread({
            val refused = call {
                val service = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)
                service.javaClass.getMethod("restart").invoke(service)
            } ?: return@Thread
            HookDiagnostics.event(FEATURE, "RESTART_FALLBACK", "IPowerManager.crash after $refused", once = false)
            call {
                val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "power")
                val power = Class.forName("android.os.IPowerManager\$Stub")
                    .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
                power.javaClass.getMethod("crash", String::class.java).invoke(power, "ZeroXWare soft restart")
            }?.let { HookDiagnostics.event(FEATURE, "CALLBACK_ERROR", it.toString(), it, once = false) }
        }, "zeroxware-soft-restart").start()
    }

    /**
     * Runs a call that kills system_server: null when it did (or returned), else what refused it.
     * DeadObjectException is system_server dying inside the call.
     */
    private fun call(block: () -> Unit): Throwable? = try {
        block()
        null
    } catch (e: Throwable) {
        val cause = (e as? InvocationTargetException)?.targetException ?: e
        cause.takeUnless { it is DeadObjectException }
    }
}
