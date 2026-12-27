package zrx.zeroxware.google

import android.content.Intent
import android.content.pm.ResolveInfo
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.reflect.Field
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.requireField
import zrx.zeroxware.system.ServerSettings

/**
 * Google pushes (FCM) that start a closed app, as on global firmware.
 *
 * Play services hand a push to its app as an ordered broadcast `com.google.android.c2dm.intent.RECEIVE`
 * (only they may send it: `com.google.android.c2dm.permission.SEND`). When the app is not running,
 * `BroadcastQueueImpl.scheduleReceiverColdLocked` asks vivo's `VivoBroadcastQueueModernImpl.filterBroadcastIfNeed`
 * (vivo-services.jar) first, and for an app vivo keeps from starting on its own (`mForbidAppsName`,
 * i Manager's Autostart, `bg_start_up_apps`) the broadcast is dropped: "skip for auto start". An
 * app that runs, frozen or not, gets it. vivo lets these pushes through itself on its Taiwan
 * firmware (`ro.product.customize.bbk` = TW puts the action with Play services as the sender into
 * `UNFILTER_ACTION_MAP`); with [SETTING] on the CN build does the same: a RECEIVE sent by Play
 * services' uid is not filtered. Every other broadcast stays under vivo's autostart control. The
 * later `startBroadcastCheck` (vivo's app life bookkeeping) has its result ignored by the queue.
 *
 * The hook is a plain [XC_MethodHook] reading [ServerSettings]' cache, as in [GmsGlobal]: broadcasts
 * may be scheduled before boot phase 550, where a [DiagnosticHook] would lose the kill switches.
 * Until then the switch reads as off and vivo decides.
 */
object FcmWake {
    const val SETTING = "zeroxware_fcm_wake"
    private const val FEATURE = "FcmWake"
    private const val FILTER = "com.android.server.am.VivoBroadcastQueueModernImpl"
    private const val RECEIVE = "com.google.android.c2dm.intent.RECEIVE"

    private val installed = AtomicBoolean(false)
    @Volatile private var intentField: Field? = null
    @Volatile private var uidField: Field? = null

    fun installSystemServer(loader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        ServerSettings.watch(loader, SETTING)
        ServerSettings.watch(loader, HookDiagnostics.killSwitch(FEATURE))
        val type = runCatching { HookDiagnostics.findClass(FILTER, false, loader) }.getOrElse { return }
        val hooks = HookBridge.hookAllMethods(type, "filterBroadcastIfNeed", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!ServerSettings.on(SETTING) || ServerSettings.on(HookDiagnostics.killSwitch(FEATURE))) return
                val record = param.args.getOrNull(0) ?: return
                HookDiagnostics.attempt(FEATURE, "filterBroadcastIfNeed") {
                    val intent = field(record, "intent", intentField) { intentField = it }.get(record) as? Intent ?: return
                    if (intent.action != RECEIVE) return
                    val uid = field(record, "callingUid", uidField) { uidField = it }.getInt(record)
                    if (!GmsGlobal.isGmsUid(uid)) return
                    param.result = false
                    val target = (param.args.getOrNull(1) as? ResolveInfo)?.activityInfo?.packageName
                    HookDiagnostics.applied(FEATURE, "push from Play services starts $target")
                }
            }
        })
        if (hooks.isEmpty()) HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "$FILTER#filterBroadcastIfNeed")
        else HookDiagnostics.event(FEATURE, "INSTALLED", "system_server")
    }

    /** BroadcastRecord's own field, looked up once. */
    private inline fun field(record: Any, name: String, cached: Field?, keep: (Field) -> Unit): Field =
        cached ?: record.javaClass.requireField(name).also(keep)
}
