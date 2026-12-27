package zrx.zeroxware.google

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.view.MotionEvent
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.WeakHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.onGlobalChange
import zrx.zeroxware.core.requireField
import zrx.zeroxware.system.ServerSettings

/**
 * Google's Circle to Search on the gesture bar, as on vivo's global phones.
 *
 * vivo's launcher carries the global long press of the bottom gesture area
 * (`GoogleCircleSearchInputConsumer`: 400 ms still in `NavigationTouchRegionHelper`'s circle search
 * region, then the haptic and `GoogleCircleSearchController.invokeOmni(context, 1)`), but picks it
 * only on global firmware (`FeatureUtils.isOversea()`); the CN build takes its own
 * `CircleSearchInputConsumer` (vivo's copilot, `g.M()`), and its `invokeOmni` is an empty stub
 * (`@RestrictedUsage(supportRegions = 1)`). The region is the bottom gesture strip whether or not
 * the bar is drawn, so with the bar hidden the long press works the same; vivo's copilot path
 * gives up there (`shouldShowForceNotice`).
 *
 * In the launcher ([installLauncher]): [SETTING] makes the long press vivo's global one (the CN
 * consumer hands its events to a global twin) and makes `invokeOmni` start Android's contextual
 * search (`ContextualSearchManager.startContextualSearch`, entrypoint 1: long press of the nav handle).
 *
 * In system_server ([installSystemServer]): AOSP's `ContextualSearchManagerService` starts only when
 * `config_defaultContextualSearchPackageName` is set, and the CN build leaves it empty. The service
 * is started at boot with [SETTING] on, or on the spot when it is turned on later; it then sends the
 * screenshot to the Google app (its constructor also writes that package to `Settings.Secure`
 * `contextual_search_package`), and the launcher may call it (it lacks ACCESS_CONTEXTUAL_SEARCH).
 * Testing without the launcher: `cmd contextual_search` (the service's shell command).
 *
 * In the Google app ([installGoogle]): Google turns Circle to Search on per device on its servers
 * ("Omni invocation failed: not enabled"); with [SETTING_PIXEL] the app sees a Pixel's make and model.
 * It sees the system features of a Circle to Search phone too ([CTS_FEATURES]).
 *
 * Live translation (Google's "Scroll and translate" behind the Translate button) needs nothing else
 * from the system: Android 17's service puts a projection of the screen into the launch intent
 * (`getMediaProjection`: `createProjection` with `setRecordingOverlay(true)`,
 * `EXTRA_MEDIA_PROJECTION`), and while it runs `MediaProjection.start` lets the app draw over others
 * (SYSTEM_ALERT_WINDOW and op 164); vivo only notes the capture (`noteScreenShot`). The Google app
 * shows the button where the phone declares `com.google.android.feature.CONTEXTUAL_SEARCH_LIVE_TRANSLATE`
 * and its own server flags allow it; the module answers that feature too ([CTS_FEATURES]).
 */
object CircleSearch {
    const val SETTING = "zeroxware_circle_search"
    /** On by default: the Google app sees a Pixel 9 Pro while Circle to Search is on. */
    const val SETTING_PIXEL = "zeroxware_circle_search_pixel"
    const val GOOGLE = "com.google.android.googlequicksearchbox"
    private const val FEATURE = "CircleSearch"

    private const val SERVICE = "contextual_search"
    private const val SERVICE_CLASS = "com.android.server.contextualsearch.ContextualSearchManagerService"
    private const val SERVICE_MANAGER = "com.android.server.SystemServiceManager"
    private const val ACTION = "android.app.contextualsearch.action.LAUNCH_CONTEXTUAL_SEARCH"
    /** `ContextualSearchManager.ENTRYPOINT_LONG_PRESS_NAV_HANDLE`, what vivo passes too. */
    private const val ENTRY_NAV_HANDLE = 1
    /** System components the service lets start a search: SystemUI, the launcher. */
    private const val CALLER_PERMISSION = "android.permission.STATUS_BAR"

    private val inSystemServer = AtomicBoolean(false)
    private val inLauncher = AtomicBoolean(false)
    private val inGoogle = AtomicBoolean(false)

    fun installSystemServer(loader: ClassLoader) {
        if (!inSystemServer.compareAndSet(false, true)) return
        val service = runCatching { HookDiagnostics.findClass(SERVICE_CLASS, false, loader) }.getOrElse { return }

        // Boot: SystemServer starts the service only when the package config string is set, in a check
        // small enough for ART to inline. It is started here instead once the settings are read (boot
        // phase 550; it needs no boot phase of its own), and on the spot when the switch is turned on.
        // The listener runs in ServerSettings' plain boot phase hook, not in a DiagnosticHook: the
        // feature's kill switch is asked here (the settings are up by then).
        ServerSettings.watch(loader, SETTING) { on -> if (on && HookDiagnostics.enabled(FEATURE)) startService(loader, service) }

        // The package the screenshot goes to: the config string, empty on CN.
        val name = HookBridge.hookAllMethods(service, "getContextualSearchPackageName", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if ((param.result as? String).isNullOrEmpty() && ServerSettings.on(SETTING)) param.result = GOOGLE
            }
        })
        // SystemUI and the launcher hold STATUS_BAR but not ACCESS_CONTEXTUAL_SEARCH.
        val permission = HookBridge.hookAllMethods(service, "enforcePermission", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (!ServerSettings.on(SETTING)) return
                val context = ServerSettings.context() ?: return
                val allowed = context.checkCallingPermission(CALLER_PERMISSION) == PackageManager.PERMISSION_GRANTED ||
                    context.packageManager.getNameForUid(Binder.getCallingUid()) == HookRouter.LAUNCHER
                if (!allowed) return
                param.result = null
                HookDiagnostics.applied(FEATURE, "contextual search started by a system component")
            }
        })
        // Callers ask before showing anything; AOSP also wants Google's feature flag declared.
        runCatching {
            val stub = HookDiagnostics.findClass("$SERVICE_CLASS\$ContextualSearchManagerStub", false, loader)
            HookBridge.hookAllMethods(stub, "isContextualSearchAvailable", object : DiagnosticHook() {
                override fun afterSafe(param: MethodHookParam) {
                    if (param.result == true || !ServerSettings.on(SETTING)) return
                    val context = ServerSettings.context() ?: return
                    param.result = googleResolves(context)
                }
            })
        }
        if (name.isEmpty() || permission.isEmpty()) {
            HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "$SERVICE_CLASS: package ${name.size}, permission ${permission.size}")
        } else {
            HookDiagnostics.event(FEATURE, "INSTALLED", "system_server")
        }
    }

    /** `SystemServiceManager.startService(Class)`, on system_server's main thread; skipped once the service runs. */
    private fun startService(loader: ClassLoader, service: Class<*>) = HookDiagnostics.attempt(FEATURE, "start contextual search service") {
        val registry = Class.forName("android.os.ServiceManager")
        if (registry.getMethod("checkService", String::class.java).invoke(null, SERVICE) != null) return@attempt
        val manager = loader.loadClass(SERVICE_MANAGER)
        val services = loader.loadClass("com.android.server.LocalServices")
            .getMethod("getService", Class::class.java)
            .invoke(null, manager)
            ?: return@attempt HookDiagnostics.event(FEATURE, "NOT_APPLIED", "no SystemServiceManager in LocalServices")
        manager.getMethod("startService", Class::class.java).invoke(services, service)
        HookDiagnostics.applied(FEATURE, "contextual search service started")
    }

    private fun googleResolves(context: Context) = runCatching {
        context.packageManager.queryIntentActivities(Intent(ACTION).setPackage(GOOGLE), PackageManager.MATCH_ALL).isNotEmpty()
    }.getOrDefault(false)

    private const val CONSUMER = "com.android.quickstep.circlesearch.CircleSearchInputConsumer"
    private const val GLOBAL_CONSUMER = "com.android.quickstep.circlesearch.GoogleCircleSearchInputConsumer"
    private const val CONTROLLER = "com.android.quickstep.circlesearch.GoogleCircleSearchController"
    private const val NAV_MODE = "com.android.quickstep.SysUINavigationMode"
    private const val DELEGATE = "com.android.quickstep.inputconsumers.DelegateInputConsumer"

    /** The search call waits on the screenshot in system_server: not on the launcher's main thread. */
    private val starter by lazy {
        Executors.newSingleThreadExecutor { Thread(it, "ZeroXWareCircleSearch").apply { isDaemon = true } }
    }

    fun installLauncher(loader: ClassLoader) {
        if (!inLauncher.compareAndSet(false, true)) return
        val controller = runCatching { HookDiagnostics.findClass(CONTROLLER, false, loader) }.getOrElse { return }
        // The global trigger, an empty stub on CN.
        val omni = HookBridge.hookAllMethods(controller, "invokeOmni", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (!SettingCache.on(SETTING)) return
                val context = param.args.getOrNull(0) as? Context ?: return
                val entry = param.args.getOrNull(1) as? Int ?: ENTRY_NAV_HANDLE
                starter.execute { start(context.applicationContext ?: context, entry) }
                param.result = true
            }
        })
        if (omni.isEmpty()) return HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "$CONTROLLER#invokeOmni")
        HookDiagnostics.guarded(FEATURE, "circle search region") { hookRegion(loader) }
        HookDiagnostics.guarded(FEATURE, "circle search consumer") { hookConsumer(loader) }
    }

    /**
     * `SysUINavigationMode.canCircleSearchAction`: on CN it follows vivo's copilot switches and
     * refuses with the bar hidden. With [SETTING] only the gesture mode, a drag in progress and the
     * touch region count, as on global firmware.
     */
    private fun hookRegion(loader: ClassLoader) {
        val mode = HookDiagnostics.findClass(NAV_MODE, false, loader)
        val dragging = mode.requireField("mIsStartDrag")
        val helperField = mode.requireField("mNavigationTouchRegionHelper")
        val buttons = mode.getDeclaredMethod("isNavibarMode")
        val inRegion = helperField.type.getDeclaredMethod("isTouchInCircleSearArea", MotionEvent::class.java)
        val hooked = HookBridge.hookAllMethods(mode, "canCircleSearchAction", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                if (!SettingCache.on(SETTING)) return
                val event = param.args.getOrNull(0) as? MotionEvent ?: return
                val self = param.thisObject
                val helper = helperField.get(self) ?: return
                param.result = buttons.invoke(self) != true && !dragging.getBoolean(self) && inRegion.invoke(helper, event) == true
            }
        })
        if (hooked.isEmpty()) HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "$NAV_MODE#canCircleSearchAction")
    }

    /**
     * TouchInteractionService builds `isOversea() ? Google… : CircleSearchInputConsumer` for each
     * long-press candidate. The CN consumer hands every event to a global twin built on the same
     * delegate and input monitor, and mirrors its state, which the service reads
     * (`allowInterceptByParent`).
     */
    private fun hookConsumer(loader: ClassLoader) {
        val consumer = HookDiagnostics.findClass(CONSUMER, false, loader)
        val global = HookDiagnostics.findClass(GLOBAL_CONSUMER, false, loader)
        val base = HookDiagnostics.findClass(DELEGATE, false, loader)
        val delegate = base.requireField("mDelegate")
        val monitor = base.requireField("mInputMonitor")
        val state = base.requireField("mState")
        val contextField = consumer.requireField("mContext")
        val make = global.declaredConstructors.single { it.parameterTypes.size == 3 }.apply { isAccessible = true }
        val onMotion = global.getMethod("onMotionEvent", MotionEvent::class.java)
        val twins = WeakHashMap<Any, Any>()
        val hooked = HookBridge.hookAllMethods(consumer, "onMotionEvent", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val self = param.thisObject
                val event = param.args.getOrNull(0) as? MotionEvent ?: return
                val twin = synchronized(twins) {
                    twins[self] ?: run {
                        // A gesture keeps the path it started on, even if the switch flips midway.
                        if (event.actionMasked != MotionEvent.ACTION_DOWN || !SettingCache.on(SETTING)) return
                        make.newInstance(contextField.get(self), delegate.get(self), monitor.get(self)).also { twins[self] = it }
                    }
                }
                onMotion.invoke(twin, event)
                state.setInt(self, state.getInt(twin))
                param.result = null
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    HookDiagnostics.applied(FEATURE, "gesture bar long press goes to Google's consumer")
                }
            }
        })
        if (hooked.isEmpty()) HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "$CONSUMER#onMotionEvent")
    }

    /** `new ContextualSearchManager()` looks the service up again: the cached system service keeps a missing binder. */
    private fun start(context: Context, entry: Int) = HookDiagnostics.attempt(FEATURE, "start Circle to Search in ${context.packageName}") {
        val type = Class.forName("android.app.contextualsearch.ContextualSearchManager")
        val manager = type.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val binder = type.requireField("mService").get(manager)
        if (binder == null) {
            val why = "no contextual search service: System Framework not in the module's scope, or not restarted since"
            return@attempt HookDiagnostics.event(FEATURE, "NOT_APPLIED", why, once = false)
        }
        type.getMethod("startContextualSearch", Int::class.javaPrimitiveType).invoke(manager, entry)
        HookDiagnostics.applied(FEATURE, "Circle to Search started (entrypoint $entry)")
    }

    /** A Pixel 9 Pro's make and model, as Google's own Circle to Search devices report them. */
    private val PIXEL = linkedMapOf("MANUFACTURER" to "Google", "BRAND" to "google", "MODEL" to "Pixel 9 Pro", "DEVICE" to "caiman")
    private val real = HashMap<String, String>()

    /**
     * System features Circle to Search devices declare: Google's own (AOSP's service asks for it too),
     * its live translation ("Scroll and translate"), and `PackageManager.FEATURE_CONTEXTUAL_SEARCH_HELPER`,
     * by which the Google app tells a phone that carries the platform's contextual search. The CN
     * build declares none. A Nothing Phone (2) on Nothing OS 5 that has live translation declares
     * the first two in `/product/etc/sysconfig/sysconfig_contextual_search.xml`, and the Google app
     * (17.81) reads the live one with a plain `hasSystemFeature`, next to its own server flags.
     */
    private val CTS_FEATURES = setOf(
        "com.google.android.feature.CONTEXTUAL_SEARCH",
        "com.google.android.feature.CONTEXTUAL_SEARCH_LIVE_TRANSLATE",
        "android.software.contextualsearch",
    )
    @Volatile private var googleOn = false

    /**
     * Every process of the Google app. The fields are set as soon as the app has a context, before
     * its Application is made, and follow the switches while it runs; with them off the real values return.
     * The app also sees the Circle to Search system features while [SETTING] is on.
     */
    fun installGoogle() {
        if (!inGoogle.compareAndSet(false, true)) return
        // Before, not after: newApplication makes the Application (its class initializer) and attaches
        // it (`attachBaseContext`) before it returns, and what the app reads there must see a Pixel.
        HookBridge.hookAllMethods(Instrumentation::class.java, "newApplication", object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                watchGoogle(param.args.lastOrNull() as? Context ?: return)
            }
        })
        runCatching {
            val packages = HookDiagnostics.findClass("android.app.ApplicationPackageManager")
            HookBridge.hookAllMethods(packages, "hasSystemFeature", object : DiagnosticHook() {
                override fun afterSafe(param: MethodHookParam) {
                    if (googleOn && param.args.getOrNull(0) in CTS_FEATURES && param.result == false) param.result = true
                }
            })
        }
        // Loaded into a process whose Application exists already: no newApplication to wait for.
        HookDiagnostics.currentApplication()?.let(::watchGoogle)
    }

    private val googleWatched = AtomicBoolean(false)

    private fun watchGoogle(context: Context) {
        if (!googleWatched.compareAndSet(false, true)) return
        // The kill switch is read here, through this context: before the Application is made
        // HookDiagnostics.enabled cannot read it and lets everything through, and this observer
        // runs outside any DiagnosticHook.
        fun apply() {
            googleOn = HookDiagnostics.enabled(context, FEATURE) && ServerSettings.read(context, SETTING)
            spoof(googleOn && ServerSettings.read(context, SETTING_PIXEL, true))
        }
        apply()
        runCatching {
            context.contentResolver.onGlobalChange(SETTING, SETTING_PIXEL, HookDiagnostics.killSwitch(FEATURE)) { apply() }
        }.onFailure { HookDiagnostics.event(FEATURE, "NOT_APPLIED", "observe switches in the Google app", it) }
    }

    @Synchronized private fun spoof(on: Boolean) = HookDiagnostics.attempt(FEATURE, "Build fields") {
        for ((name, value) in PIXEL) {
            val field = Build::class.java.requireField(name)
            if (name !in real) real[name] = field.get(null) as? String ?: continue
            val want = if (on) value else real[name]
            setStatic(field, want)
            if (field.get(null) != want) return@attempt HookDiagnostics.event(FEATURE, "NOT_APPLIED", "Build.$name still ${field.get(null)}")
        }
        if (on) HookDiagnostics.applied(FEATURE, "Google app sees a Pixel")
    }

    /**
     * ART on Android 17 refuses to set a static final field even when it is accessible, as the JDK
     * does ("Cannot set public static final field … Build.MANUFACTURER"), and clearing `final` on
     * the [Field] object does not help either. A static field lives in its [Class] object at the
     * field's offset, which ART's Unsafe writes as is.
     */
    private fun setStatic(field: Field, value: Any?) {
        if (!Modifier.isFinal(field.modifiers)) return field.set(null, value)
        val offset = Field::class.java.requireField("offset").getInt(field)
        val type = Class.forName("sun.misc.Unsafe")
        val unsafe = type.requireField("theUnsafe").get(null)
        type.getMethod("putObject", Any::class.java, Long::class.javaPrimitiveType, Any::class.java)
            .invoke(unsafe, field.declaringClass, offset.toLong(), value)
    }
}
