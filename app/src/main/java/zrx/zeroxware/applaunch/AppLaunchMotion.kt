package zrx.zeroxware.applaunch

import android.graphics.Bitmap
import android.graphics.RectF
import android.os.Parcel
import android.view.SurfaceControl
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.TYPED_MAX
import zrx.zeroxware.launcher.LauncherActivity
import zrx.zeroxware.launcher.LauncherNames

/**
 * App open and close as a genie, like ColorOS 16 and iOS: the window pours out of the icon, its
 * far end running ahead while its end at the icon stays narrow, and goes back into the icon the
 * same way. Plus the length of vivo's app open and close animations.
 *
 * vivo's launcher draws no frame of these animations: it hands the start and end rects and the
 * springs to SurfaceFlinger (`AnimationServer`, [LauncherNames.animationServer]), which moves the
 * app's leash on its side and answers with a handle. Ending, cancelling, reversing an open into a
 * close and the recents gesture taking the window over are further calls with that handle, and
 * SurfaceFlinger reports the end through the transition's callback binder. All of that stays
 * vivo's. SurfaceFlinger can only move, scale and crop the window, not bend it (its deform shader
 * has fixed shapes, and bending it from here each frame runs out of step with its own clock), so
 * the genie is drawn here, the way HyperSpring draws it on HyperOS:
 *
 * - [GenieLayer], a layer of the launcher's window above all it draws, shows the window bent; the
 *   real windows (vivo's stand-in, the app's leash) are hidden meanwhile, and vivo's icon over the
 *   window (`IconAnimData`, drawn by SurfaceFlinger) is switched off.
 * - Its timing is vivo's own: the springs are solved here frame by frame from the parameters vivo
 *   sent. Its shape keeps to the screen: every edge goes between the icon's and the screen's.
 * - The content is vivo's stand-in (its snapshot buffer) at the start of an open, then captures of
 *   the app's leash; a close captures the window once. The icon is vivo's icon picture.
 * - An open hands over to the real window when it fills the screen; a close lands on the icon and
 *   keeps it until the launcher shows its own icon again. The recents gesture, a cancel or anything
 *   unexpected give the real window back at once.
 *
 * Here are the settings and the hooks. [VivoTransition] reads what vivo sends, [GenieRun] is one
 * window's genie, [GenieStage] plays it, [GenieShape] gives its outline, [IconPicture] its icon, and
 * [GenieCard] keeps it on the recents gesture's card.
 */
internal object AppLaunchMotion {
    const val SETTING = "zeroxware_app_genie"
    /** How much the window bends, percent. */
    const val SETTING_STRENGTH = "zeroxware_app_genie_strength"
    const val STRENGTH_DEFAULT = 100
    val STRENGTHS = 25..200
    /** Length of vivo's app open and close animations, percent of vivo's own. */
    const val SETTING_DURATION = "zeroxware_app_anim_duration"
    const val DURATION_DEFAULT = 100
    val DURATIONS = 50..200
    /** Shorter than this the animation is a blink vivo's own timing does not keep up with. */
    val DURATIONS_TYPED = 10..TYPED_MAX
    /**
     * How a close goes into the icon, percent: 0 bends it into a funnel like the open (macOS), 100
     * tilts it like a card with straight sides (iOS; [GenieFrame.tilt]).
     */
    const val SETTING_TILT = "zeroxware_app_genie_tilt"
    const val TILT_DEFAULT = 100
    val TILTS = 0..100
    /** Past 100 the sides bend outward; further than this they cross. */
    val TILTS_TYPED = 0..300
    /** How much a closing window's content bunches up toward its narrow end, percent ([GenieFrame.perspective]). */
    const val SETTING_PERSPECTIVE = "zeroxware_app_genie_perspective"
    const val PERSPECTIVE_DEFAULT = 70
    val PERSPECTIVES = 0..100
    /**
     * How much of its tilt a close keeps down to the icon, percent: 0 straightens it out early (from
     * 0.4 of the width's growth on; in v2 its rows from 0.48), 100 keeps it until the last frames
     * turn it into the icon ([GenieShape]).
     */
    const val SETTING_HOLD = "zeroxware_app_genie_hold"
    const val HOLD_DEFAULT = 70
    val HOLDS = 0..100
    /**
     * How much of the swipe's speed a close from the gesture keeps, percent (0: from rest), from an
     * open app and from one still opening alike.
     */
    const val SETTING_THROW = "zeroxware_app_genie_throw"
    const val THROW_DEFAULT = 100
    val THROWS = 0..200
    /**
     * Which close: [STYLE_V1], the first one, keeps the card's tilt to the last frames and
     * the icon comes in at its own proportions in the card's middle as the card fades around it;
     * [STYLE_V2] flies into the icon more softly and turns into it in its own outline. Opens are the same.
     */
    const val SETTING_STYLE = "zeroxware_app_genie_style"
    const val STYLE_V1 = 1
    const val STYLE_V2 = 2
    const val STYLE_DEFAULT = STYLE_V2

    /** The feature's name in the diagnostics and in its kill switch, for the genie's other classes too. */
    const val FEATURE = "AppLaunchMotion"

    /** vivo's call to SurfaceFlinger waits at most this long for the genie's first frame. */
    private const val FIRST_FRAME_WAIT_MS = 40L
    /** vivo's END_LAST_APP_WINDOW, END_WINDOW_ANIM and CANCEL_ANIMATION to SurfaceFlinger. */
    private val ENDING_EVENTS = setOf(1, 2, 3)
    private const val EVENT_CANCEL = 3
    private const val CLEAR_WINDOWS_KEPT = 8
    /** Where the window's alpha is in what upSlideInterrupt returns. */
    private val INTERRUPT_ALPHAS = listOf(5, 15)
    /** The callback binder's onAnimationFinished. */
    private const val CALLBACK_FINISHED = 1

    private val installed = AtomicBoolean(false)
    /** The latest transitions whose window the genie made clear (their handles). */
    private val clearWindows = Collections.synchronizedSet(LinkedHashSet<Int>())
    private val preparing = ThreadLocal<GenieRun?>()
    /** The reverse call on this thread had its alpha cleared (before → after of the same call). */
    private val reverseCleared = ThreadLocal<Boolean>()
    /** The classes of SurfaceFlinger's callback binders hooked so far. */
    private val callbacks = ConcurrentHashMap.newKeySet<Class<*>>()
    /**
     * The launcher's calls to SurfaceFlinger: static methods of `AnimationServer`, obfuscated to
     * one-letter names, so each is matched by its whole signature.
     */
    private class Server(val type: Class<*>) {
        private val int = Int::class.javaPrimitiveType!!
        private val float = Float::class.javaPrimitiveType!!
        private val boolean = Boolean::class.javaPrimitiveType!!
        private val statics = type.declaredMethods.filter { Modifier.isStatic(it.modifiers) }

        private fun method(name: String, returns: Class<*>, vararg params: Class<*>) =
            statics.firstOrNull { it.name == name && it.returnType == returns && it.parameterTypes.contentEquals(params) }

        val starts = listOfNotNull(method("m", int, Any::class.java), method("n", int, Any::class.java))
        /** (handle, event): an animation ends or is cancelled. */
        val event = method("a", Void.TYPE, int, int)
        /** upSlideInterrupt(handle): the window is taken over; returns where it is. */
        val interrupt = method("o", ArrayList::class.java, int)
        val retarget = method("q", Void.TYPE, int, RectF::class.java)
        /**
         * updateOffset: (handle, dx, dy) from where the home screen's page scroll began; the window
         * rides along with the page it closes onto.
         */
        val offset = method("h", Void.TYPE, int, float, float)
        val progress = method("c", float, int)
        /** updateTargetAlpha(handle, alpha). */
        val targetAlpha = method("p", Void.TYPE, int, float)
        /**
         * replaceAppWindow / updateWindowLeashs: (handle, app leashes, transaction). An open starts
         * on the stand-in alone; the app's leash arrives here once the app has a window.
         */
        val swaps = listOfNotNull(
            method("d", Void.TYPE, int, ArrayList::class.java, SurfaceControl.Transaction::class.java),
            method("r", Void.TYPE, int, ArrayList::class.java, SurfaceControl.Transaction::class.java)
        )
        /** reverseAppWindow / reverseAppWindow(spring set) / reverseVAppWindow: (handle, isOpenWindow, params...). */
        val reverses = statics.filter {
            it.name in setOf("e", "f", "g") && it.returnType == boolean &&
                it.parameterTypes.size >= 3 && it.parameterTypes[0] == int && it.parameterTypes[1] == boolean
        }

        override fun toString() = "${type.name}: starts=${starts.size} event=${event != null} interrupt=${interrupt != null} " +
            "reverses=${reverses.size} swaps=${swaps.size} alpha=${targetAlpha != null}"
    }

    fun install(loader: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return
        val server = Server(HookDiagnostics.findClass(LauncherNames.animationServer(loader), false, loader))
        if (server.starts.size != 2) {
            HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "$server")
            return
        }
        // The length works on its own; the genie needs every call that ends, turns or shows a window.
        val event = server.event
        val interrupt = server.interrupt
        val genie = event != null && interrupt != null && server.reverses.isNotEmpty() && server.swaps.size == 2 && server.targetAlpha != null
        if (!genie) HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "$server")
        hookStarts(server, genie)
        if (!genie) return
        GenieStage.progressOf = server.progress
        GenieStage.targetAlpha = server.targetAlpha
        hookHome(loader)
        hookPicture(loader)
        GenieCard.install(loader)
        hookEvents(event)
        hookInterrupt(interrupt)
        server.offset?.let(::hookOffset)
            ?: HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "${server.type.name}: no updateOffset, the genie ignores page scrolls")
        server.retarget?.let(::hookRetarget)
        server.swaps.forEach(::hookSwap)
        server.reverses.forEach(::hookReverse)
    }

    /** A transition goes to SurfaceFlinger: it gets its length, and the genie starts with it. */
    private fun hookStarts(server: Server, genie: Boolean) = server.starts.forEach {
        HookBridge.hookMethod(it, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val transition = param.args[0] ?: return
                val vivo = VivoTransition.of(transition)
                val scale = vivo?.let(::stretch) ?: 1f
                preparing.set(null)
                if (!genie) return
                val searchIcon = vivo?.let { HookDiagnostics.attempt(FEATURE, "search launch") { SearchLaunch.take(it) } }
                if (searchIcon == null && !SettingCache.on(SETTING)) return
                val asked = System.nanoTime()
                val run = HookDiagnostics.attempt(FEATURE, "prepare") {
                    if (vivo == null) GenieStart.skip("not a Transition: ${transition.javaClass.name}")
                    else GenieStart.prepare(vivo, scale, searchIcon)?.also { hookCallback(vivo.callback) }
                } ?: return
                preparing.set(run)
                // The genie starts now and is on screen before SurfaceFlinger gets the
                // transition: from SurfaceFlinger's first frame on the real window is clear.
                val prepared = System.nanoTime()
                GenieStage.post { GenieStage.begin(run) }
                run.shown.await(FIRST_FRAME_WAIT_MS, TimeUnit.MILLISECONDS)
                run.heldMs = "${(prepared - asked) / 1_000_000L}+${(System.nanoTime() - prepared) / 1_000_000L}"
            }

            override fun afterSafe(param: MethodHookParam) {
                val run = preparing.get() ?: return
                preparing.set(null)
                val handle = param.result as? Int ?: -1
                run.handle = handle
                if (handle < 0) {
                    GenieStage.post { GenieStage.finish(run, why = "no handle") }
                    return
                }
                // Ended before its handle was known (its first frame failed): the window fades in.
                if (run.finished && run.open && !run.released && !run.handedOver) GenieStage.fadeIn(handle)
                synchronized(clearWindows) {
                    clearWindows += handle
                    if (clearWindows.size > CLEAR_WINDOWS_KEPT) clearWindows.remove(clearWindows.first())
                }
            }
        })
    }

    private fun hookEvents(event: Method) {
        HookBridge.hookMethod(event, object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val what = param.args[1] as Int
                if (what !in ENDING_EVENTS) return
                val run = GenieStage.runOf(param.args[0] as Int) ?: return
                // A broken genie waits for the next transition (or gives the window back itself).
                if (run.broken != 0L) return
                val why = if (what == EVENT_CANCEL) "cancel" else "ended by vivo ($what)"
                if (run.open) {
                    // SurfaceFlinger has stopped animating the window: it shows from here on.
                    GenieStage.release(run, why)
                    GenieStage.post { if (GenieStage.alive(run)) GenieStage.finish(run, why) }
                } else {
                    // vivo ends a close before the genie lands: a hard swipe's window is in the icon
                    // at ~150 ms, and the next app's start ends the last close. A cancel comes when
                    // the recents gesture starts on the next app while this close still flies. The
                    // window is leaving all the same: it stays clear and the genie still lands, as
                    // after SurfaceFlinger's end.
                    run.trace?.append(" | $why at ${run.ageMs} ms")
                    GenieStage.post { if (GenieStage.alive(run)) GenieStage.sfEnd(run) }
                }
            }
        })
    }

    /**
     * A window taken over in flight: by the recents gesture, which moves it itself, visible, or by
     * vivo's next transition, which goes on from where the window is.
     */
    private fun hookInterrupt(interrupt: Method) {
        HookBridge.hookMethod(interrupt, object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val handle = param.args[0] as Int
                // Whatever became of the genie by now (SurfaceFlinger may have let go first).
                if (handle !in clearWindows) return
                // The gesture's spring starts from the state SurfaceFlinger hands back (rect, radius,
                // alpha at 0..5 and again at 10..15), whose alpha is the genie's 0: it would fade the
                // window in.
                @Suppress("UNCHECKED_CAST")
                val state = param.result as? ArrayList<Any?>
                fun setAlpha(value: Float) = state?.let { INTERRUPT_ALPHAS.filter { i -> i < it.size }.forEach { i -> it[i] = value } }
                setAlpha(1f)
                val run = GenieStage.runOf(handle) ?: return
                val drawn = GenieStage.alive(run) && !run.released
                val recents = fromRecents()
                if (drawn && !recents) {
                    GenieStage.breakOff(run)
                    return
                }
                if (drawn && run.frames > 0) {
                    // The gesture's card starts from SurfaceFlinger's rect, and that is not where the
                    // genie is (vivo's height and centre run ahead of its width on the way out): a
                    // plain window would pop up around the genie. The card grows out of the genie's rect.
                    state?.let { GenieCard.handBack(run, it) }
                    if (GenieCard.hooked && run.open && !run.handedOver) {
                        // The genie stands in for the card, whose spring starts clear too.
                        setAlpha(0f)
                        GenieCard.hold(run)
                        return
                    }
                }
                GenieStage.release(run, "recents")
                GenieStage.post { if (GenieStage.alive(run)) GenieStage.finish(run, why = "recents") }
            }
        })
    }

    /** The recents gesture takes the window over (VivoSfAnimaHelper), rather than vivo's next transition. */
    private fun fromRecents() = Thread.currentThread().stackTrace.any { it.className.contains("VivoSfAnimaHelper") }

    private fun hookOffset(offset: Method) {
        HookBridge.hookMethod(offset, object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val run = GenieStage.runOf(param.args[0] as Int) ?: return
                run.shiftX = param.args[1] as Float
                run.shiftY = param.args[2] as Float
            }
        })
    }

    /** The icon a close flies to has moved. */
    private fun hookRetarget(retarget: Method) {
        HookBridge.hookMethod(retarget, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val handle = param.args[0] as Int
                val rect = RectF(param.args[1] as? RectF ?: return)
                GenieStage.post {
                    val run = GenieStage.live(handle)?.takeIf { !it.open } ?: return@post
                    if (rect.isEmpty) return@post
                    run.trace?.append(" | retarget at ${run.ageMs} ms: ${rect.toShortString()}")
                    run.icon.set(rect)
                }
            }
        })
    }

    /**
     * The app's window has come. SurfaceFlinger animates it with the transition's alpha (none): it
     * only has to be captured.
     */
    private fun hookSwap(swap: Method) {
        HookBridge.hookMethod(swap, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                val run = GenieStage.live(param.args[0] as Int) ?: return
                val leashes = (param.args[1] as? List<*>).orEmpty().filterIsInstance<SurfaceControl>()
                leashes.filter { it !in run.targets }.forEach { run.targets += it }
                if (run.released) GenieStage.showTargets(run)
                GenieStage.post { if (run.open && GenieStage.alive(run)) GenieStage.captureSoon(run) }
            }
        })
    }

    private fun hookReverse(reverse: Method) {
        HookBridge.hookMethod(reverse, object : DiagnosticHook() {
            override fun beforeSafe(param: MethodHookParam) {
                reverseCleared.set(false)
                val run = GenieStage.live(param.args[0] as Int)?.takeIf { !it.released } ?: return
                // The reversed leg keeps the window as transparent as the first one.
                runCatching { VivoTransition.clearReversedAlpha(param.args) }.onSuccess { reverseCleared.set(true) }.onFailure {
                    HookDiagnostics.event(FEATURE, "NOT_APPLIED", "reverse alpha: $it")
                    GenieStage.release(run, "reverse alpha")
                }
            }

            override fun afterSafe(param: MethodHookParam) {
                val cleared = reverseCleared.get() == true
                reverseCleared.set(false)
                if (param.result != true) return
                val handle = param.args[0] as Int
                val open = param.args[1] as Boolean
                val leg = runCatching { VivoTransition.reversedLeg(param.args) }.getOrNull()
                GenieStage.post { GenieStage.reverse(handle, open, leg, cleared) }
            }
        })
    }

    /**
     * IconWindow.updateBuffer (`u.f.q(Bitmap, SurfaceControl, String, isIcon, ...)`): the picture
     * vivo flies for the icon, glass included ([zrx.zeroxware.glass.GlassIconMaterial] puts it
     * there). Kept as a copy, since vivo recycles its pictures; a software one, which the genie
     * uploads to its own texture.
     */
    private fun hookPicture(loader: ClassLoader) {
        runCatching {
            val window = HookDiagnostics.findClass(LauncherNames.iconWindow(loader), false, loader)
            HookBridge.hookAllMethods(window, LauncherNames.iconWindowUpload(loader), object : DiagnosticHook() {
                override fun beforeSafe(param: MethodHookParam) {
                    if (param.args.size < 4 || param.args[3] != true || !SettingCache.on(SETTING)) return
                    val picture = param.args[0] as? Bitmap ?: return
                    if (picture.isRecycled) return
                    GenieStart.iconPicture(picture.copy(Bitmap.Config.ARGB_8888, false) ?: return)
                }
            })
        }.onFailure { HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "IconWindow picture: $it") }
    }

    /** The launcher's activity: its window is where the genie's layer hangs. */
    private fun hookHome(loader: ClassLoader) {
        HookDiagnostics.guarded(FEATURE, "launcher lifecycle") {
            LauncherActivity.onResume(FEATURE, loader) {
                GenieStart.home = WeakReference(it)
                if (SettingCache.on(SETTING) || SettingCache.on(SearchLaunch.SETTING)) GenieStage.warm()
                SearchLaunch.register(it)
            }
        }
    }

    /**
     * SurfaceFlinger's callback binder of a transition (`u.j`): code 1 is
     * onAnimationFinished(handle, canceled, interrupted, ...). Hooked once per class.
     */
    private fun hookCallback(binder: Any?) {
        val type = binder?.javaClass ?: return
        if (!callbacks.add(type)) return
        runCatching {
            HookBridge.hookAllMethods(type, "onTransact", object : DiagnosticHook() {
                override fun beforeSafe(param: MethodHookParam) {
                    if (param.args[0] as Int != CALLBACK_FINISHED) return
                    val data = param.args[1] as? Parcel ?: return
                    val at = data.dataPosition()
                    try {
                        animationFinished(handle = data.readInt(), canceled = data.readBoolean(), interrupted = data.readBoolean())
                    } finally {
                        data.setDataPosition(at)
                    }
                }
            })
        }.onFailure { HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "callback ${type.name}: $it") }
    }

    private fun animationFinished(handle: Int, canceled: Boolean, interrupted: Boolean) {
        val run = GenieStage.runOf(handle) ?: return
        if (run.broken != 0L) return
        val why = "sf canceled=$canceled interrupted=$interrupted"
        // A canceled close (vivo's cancel, see [hookEvents]) keeps its window clear and its genie
        // landing: shown, the window would stand still as a plain rectangle where SurfaceFlinger stopped.
        val stop = interrupted || canceled && run.open
        if (run.open || stop) GenieStage.release(run, why)
        if (canceled && !stop) run.trace?.append(" | $why at ${run.ageMs} ms")
        GenieStage.post {
            if (!GenieStage.alive(run)) return@post
            if (stop) GenieStage.finish(run, why) else GenieStage.sfEnd(run)
        }
    }

    /** Stretches a transition by the length setting. Returns the duration scale it now has. */
    private fun stretch(transition: VivoTransition): Float {
        val vivo = transition.durationScale
        val percent = SettingCache.int(SETTING_DURATION, DURATION_DEFAULT).coerceIn(DURATIONS_TYPED)
        if (percent == DURATION_DEFAULT || vivo <= 0f) return vivo
        return (vivo * percent / 100f).also { transition.durationScale = it }
    }
}
