package zrx.zeroxware.system

import android.app.Application
import android.app.Instrumentation
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.system.EdgeKeys.FEATURE

/** SystemUI side of [EdgeKeys]: starts [EdgeKeysController] and tells it what vivo's SystemUI knows of the keys. */
internal object EdgeKeysHook {
    private val installed = AtomicBoolean(false)
    @Volatile private var controller: EdgeKeysController? = null
    @Volatile internal var assistManager: WeakReference<Any>? = null

    fun install(loader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        HookBridge.hookAllMethods(Instrumentation::class.java, "callApplicationOnCreate", object : DiagnosticHook(owner = FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                val app = param.args.firstOrNull() as? Application ?: return
                if (app.packageName != HookRouter.SYSTEMUI || Application.getProcessName() != HookRouter.SYSTEMUI) return
                HookDiagnostics.attempt(FEATURE, "SystemUI start") { controller = EdgeKeysController(app).also { it.start() } }
                HookDiagnostics.attempt("PredictiveBack", "SystemUI start") { PredictiveBack.syncInSystemUi(app) }
            }
        })
        hookVolumeChanges(loader)
        hookPowerWakefulness(loader)
        hookAssistant(loader)
    }

    /** AudioManager flags of a key-driven change: FLAG_SHOW_UI, FLAG_FROM_KEY. */
    private const val VOLUME_KEY_FLAGS = 1 or (1 shl 12)

    /**
     * Fallback without system_server or the daemon: a volume key reaches SystemUI's volume
     * controller as a change with key flags; slider drags and apps carry neither flag.
     */
    private fun hookVolumeChanges(loader: ClassLoader) = HookDiagnostics.optional(FEATURE, "volume controller") {
        val callbacks = HookDiagnostics.findClass("com.android.systemui.volume.VolumeDialogControllerImpl\$VC", false, loader, FEATURE)
        HookBridge.hookAllMethods(callbacks, "volumeChanged", object : DiagnosticHook(owner = FEATURE) {
            override fun beforeSafe(param: MethodHookParam) {
                val stream = param.args.getOrNull(0) as? Int ?: return
                val flags = param.args.getOrNull(1) as? Int ?: return
                if (flags and VOLUME_KEY_FLAGS == 0) return
                controller?.onVolumeKey(stream) ?: HookDiagnostics.event(FEATURE, "NOT_APPLIED", "volume key before SystemUI start")
            }
        })
    }

    /** PowerManager's sleep reason of the power key. */
    private const val POWER_SLEEP_REASON = 4

    /**
     * OriginOS 7 tells SystemUI about wake and sleep through the IKeyguardService binder, with
     * the reason. Every wake and sleep keeps the dents in step with the screen; a power sleep may
     * also undo the release after the power-hold assistant. A wake or sleep press is not guessed
     * into a dent: the screen is dark during the one and goes dark after the other.
     */
    private fun hookPowerWakefulness(loader: ClassLoader) = HookDiagnostics.optional(FEATURE, "keyguard service binder") {
        val binder = HookDiagnostics.findClass("com.android.systemui.keyguard.KeyguardService\$2", false, loader, FEATURE)
        val hook = object : DiagnosticHook(owner = FEATURE) {
            override fun beforeSafe(param: MethodHookParam) {
                val reason = param.args.getOrNull(0) as? Int ?: return
                val target = controller ?: return
                if (param.method.name == "onStartedWakingUp") {
                    target.onWake()
                    return
                }
                target.onSleep()
                if (reason == POWER_SLEEP_REASON) target.onPowerSleep()
            }
        }
        HookBridge.hookAllMethods(binder, "onStartedWakingUp", hook)
        HookBridge.hookAllMethods(binder, "onStartedGoingToSleep", hook)
    }

    /**
     * Keeps SystemUI's AssistManager for the power-hold assistant, and swallows vivo's power menu
     * while that hold is armed: vivo ignores power_button_long_press and always asks SystemUI for
     * its menu after ~400 ms.
     */
    private fun hookAssistant(loader: ClassLoader) {
        HookDiagnostics.optional(FEATURE, "assist manager") {
            val manager = HookDiagnostics.findClass("com.android.systemui.assist.AssistManager", false, loader, FEATURE)
            HookBridge.hookAllConstructors(manager, object : DiagnosticHook(owner = FEATURE) {
                override fun afterSafe(param: MethodHookParam) {
                    assistManager = WeakReference(param.thisObject)
                }
            })
        }
        HookDiagnostics.optional(FEATURE, "global actions") {
            val menu = HookDiagnostics.findClass("com.android.systemui.globalactions.GlobalActionsComponent", false, loader, FEATURE)
            val swallow = object : DiagnosticHook(owner = FEATURE) {
                override fun beforeSafe(param: MethodHookParam) {
                    if (controller?.powerHeldForAssistant() != true) return
                    param.result = null
                    HookDiagnostics.applied(FEATURE, "power menu replaced by assistant")
                }
            }
            HookBridge.hookAllMethods(menu, "handleShowGlobalActionsMenu", swallow)
            HookBridge.hookAllMethods(menu, "handleShowOrHideGlobalActionsMenu", swallow)
        }
    }
}
