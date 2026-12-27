package zrx.zeroxware.island

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Choreographer
import android.view.View
import android.view.ViewTreeObserver
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import zrx.zeroxware.core.ClassWatcher
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.diagnosticMethod
import zrx.zeroxware.core.findField
import zrx.zeroxware.core.requireField
import zrx.zeroxware.core.typed

/**
 * Replaces vivo's looped five-bar keyframe wave in the collapsed Origin Island
 * (`com.vivo.island.widget.music.IslandMusicWaveView`) with a real-time spectrum equalizer
 * driven by [AudioSpectrum] and [EqualizerBars].
 *
 * Album-art colors come from vivo's `prepareColors(int[])` / `setColors(int[])` and crossfade
 * over 250 ms. Optional frame pacing via `Choreographer.postFrameCallbackDelayed` (display rate
 * by default, or 60 / 30 fps) plus dirty-checked invalidation avoids redundant redraws. Screen-off
 * broadcasts (`ACTION_SCREEN_OFF`), visibility checks and detach hooks stop callbacks and release
 * `Visualizer(0)` immediately so background/idle overhead stays at zero.
 */
object IslandVisualizer {
    const val SETTING = "zeroxware_island_visualizer"
    const val SETTING_LAYOUT = "zeroxware_island_vis_layout"
    const val SETTING_HEIGHT = "zeroxware_island_vis_height"
    const val SETTING_DIM = "zeroxware_island_vis_dim"
    const val SETTING_GAIN = "zeroxware_island_vis_gain"
    const val SETTING_SMOOTH = "zeroxware_island_vis_smooth"
    const val SETTING_FPS = "zeroxware_island_vis_fps"

    const val LAYOUT_CENTER = 0
    const val LAYOUT_LINEAR = 1
    const val LAYOUT_MIRROR = 2

    const val HEIGHT_DEFAULT = 100
    val HEIGHTS = 50..140

    const val GAIN_DEFAULT = 100
    val GAINS = 40..200

    const val SMOOTH_DEFAULT = 100
    val SMOOTHS = 30..250

    const val FPS_30 = 30
    const val FPS_60 = 60
    const val FPS_DISPLAY = 0

    internal const val FEATURE = "IslandVisualizer"

    private const val BARS = 5
    private const val WAVE_VIEW = "com.vivo.island.widget.music.IslandMusicWaveView"
    private const val WAVE_ANIMATOR = "com.vivo.island.widget.music.WaveAnimator"
    private const val COLOR_TRANSITION_NS = 250_000_000L
    private const val DIRTY_LEVEL_EPS = 0.004f

    private val watching = AtomicBoolean(false)
    private val observing = AtomicBoolean(false)
    private val screenListening = AtomicBoolean(false)
    private val hookedTypes = Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    private val views = WeakHashMap<View, ViewState>()
    @Volatile private var screenInteractive = true

    /** Live-cached user preferences; refreshed whenever any [SETTING]* key changes. */
    @Volatile private var cfgLayout = LAYOUT_CENTER
    @Volatile private var cfgHeightScale = 1f
    @Volatile private var cfgDimQuiet = true
    @Volatile private var cfgGain = GAIN_DEFAULT
    @Volatile private var cfgSmooth = SMOOTH_DEFAULT
    @Volatile private var cfgFps = FPS_DISPLAY

    private class Handles(
        val waveViewClass: Class<*>,
        val mColors: Field,
        val mPercentTransition: Field,
        val mPaint: Field,
        val mMusicLineWidth: Field,
        val mMusicLineWidthSpace: Field,
        val mMusicPaintWidth: Field,
        val mMusicTotalWidth: Field,
        val mWaveAnimator: Field,
        val mWaveEnable: Field,
        val mMusicStart: Field,
        val mWaveVisible: Field,
        val mScreenOff: Field,
        val startMusicRhythmAnim: Method,
        val animStop: Method?,
        val animColors: Field?,
        val animWaveView: Field?,
        val animTime: Field?,
        val animStart: Field?,
        val animEnd: Field?
    ) {
        // A missing method can abort registration midway. Leave vivo in control until every
        // callback, including onDraw and detach, is installed for this particular class loader.
        @Volatile var ready = false

        fun wave(param: MethodHookParam): View? = if (ready) param.thisObject as? View else null
    }

    private class ViewState(view: View, val handles: Handles) :
        Choreographer.FrameCallback, ViewTreeObserver.OnWindowVisibilityChangeListener {
        val ref = WeakReference(view)
        val eq = EqualizerBars(BARS)
        val bands = FloatArray(AudioSpectrum.BANDS)
        val colors = IntArray(BARS) { Color.WHITE }
        val lastColors = IntArray(BARS) { Color.WHITE }
        val drawnLevels = FloatArray(BARS) { -1f }
        var drawnColorProgress = -1f
        var drawnHeightScale = -1f
        var drawnDimQuiet = true
        var colorDirty = true
        var hasColors = false
        var colorProgress = 1f
        var colorStartNs = 0L
        var wantPlay = false
        var visible = true
        var carScreenOff = false
        var frameScheduled = false
        var lastFrameNs = 0L

        // A window can disappear and return without a change to the view's own visibility.
        override fun onWindowVisibilityChanged(visibility: Int) {
            val view = ref.get() ?: return
            HookDiagnostics.attempt(FEATURE, "window visibility") {
                if (enabled()) syncView(view, this)
            }
        }

        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled = false
            val view = ref.get() ?: run {
                updateCaptureState()
                return
            }
            if (!enabled()) {
                lastFrameNs = 0L
                updateCaptureState()
                return
            }
            if (!canDraw(view, this)) {
                lastFrameNs = 0L
                eq.resetLevels()
                invalidateDrawnCache()
                updateCaptureState()
                return
            }

            val dt = if (lastFrameNs == 0L) 1.0 / 60.0 else (frameTimeNanos - lastFrameNs) / 1e9
            lastFrameNs = frameTimeNanos

            if (colorProgress < 1f) {
                val elapsed = (frameTimeNanos - colorStartNs).coerceAtLeast(0L)
                colorProgress = (elapsed.toFloat() / COLOR_TRANSITION_NS).coerceIn(0f, 1f)
            }

            val playing = wantPlay
            val hasSpectrum = playing && AudioSpectrum.read(bands)
            val stillMoving = eq.tick(if (hasSpectrum) bands else null, playing, dt)

            val dirty = checkDirty()
            if (dirty) {
                view.invalidate()
            }

            if (playing || stillMoving || colorProgress < 1f) {
                // During silent passages while still playing, back off wakeup rate to 20 Hz until audio returns.
                scheduleFrame(idleSilence = playing && !dirty && eq.isAtRest() && colorProgress >= 1f)
            } else {
                lastFrameNs = 0L
            }
        }

        private fun checkDirty(): Boolean {
            var dirty = colorDirty ||
                colorProgress != drawnColorProgress ||
                cfgHeightScale != drawnHeightScale ||
                cfgDimQuiet != drawnDimQuiet
            for (i in 0 until BARS) {
                val cur = eq.level(i)
                if (abs(cur - drawnLevels[i]) >= DIRTY_LEVEL_EPS || (cur == 0f && drawnLevels[i] != 0f)) {
                    dirty = true
                }
            }
            if (dirty) {
                for (i in 0 until BARS) drawnLevels[i] = eq.level(i)
                drawnColorProgress = colorProgress
                drawnHeightScale = cfgHeightScale
                drawnDimQuiet = cfgDimQuiet
                colorDirty = false
            }
            return dirty
        }

        fun invalidateDrawnCache() {
            drawnLevels.fill(-1f)
            colorDirty = true
        }

        fun scheduleFrame(idleSilence: Boolean = false) {
            if (frameScheduled) return
            frameScheduled = true
            val delayMs = when {
                idleSilence -> 45L
                cfgFps == FPS_30 -> 28L
                cfgFps == FPS_60 -> 12L
                else -> 0L
            }
            if (delayMs > 0L) {
                Choreographer.getInstance().postFrameCallbackDelayed(this, delayMs)
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        fun cancelFrame() {
            if (!frameScheduled) return
            frameScheduled = false
            lastFrameNs = 0L
            Choreographer.getInstance().removeFrameCallback(this)
        }
    }

    fun install(loader: ClassLoader?) {
        if (!watching.compareAndSet(false, true)) return
        ClassWatcher.watch(WAVE_VIEW, loader) { type ->
            HookDiagnostics.guarded(FEATURE, "wave view") { hook(type) }
        }
    }

    private fun enabled(): Boolean = SettingCache.on(SETTING)

    private fun readConfig() {
        cfgLayout = SettingCache.int(SETTING_LAYOUT, LAYOUT_CENTER).coerceIn(LAYOUT_CENTER, LAYOUT_MIRROR)
        cfgHeightScale = SettingCache.int(SETTING_HEIGHT, HEIGHT_DEFAULT).coerceIn(HEIGHTS.typed()) / 100f
        cfgDimQuiet = SettingCache.int(SETTING_DIM, 1) != 0
        cfgGain = SettingCache.int(SETTING_GAIN, GAIN_DEFAULT).coerceIn(GAINS.typed())
        cfgSmooth = SettingCache.int(SETTING_SMOOTH, SMOOTH_DEFAULT).coerceIn(SMOOTHS.typed())
        cfgFps = when (SettingCache.int(SETTING_FPS, FPS_DISPLAY)) {
            FPS_30 -> FPS_30
            FPS_60 -> FPS_60
            else -> FPS_DISPLAY
        }
        AudioSpectrum.setPollIntervalMs(if (cfgFps == FPS_30) 33L else 28L)
    }

    private fun ensureObservers() {
        if (!observing.get()) {
            val registered = SettingCache.onChange(
                SETTING, SETTING_LAYOUT, SETTING_HEIGHT, SETTING_DIM, SETTING_GAIN, SETTING_SMOOTH, SETTING_FPS
            ) { onSettingsChanged() }
            if (registered) {
                observing.set(true)
                readConfig()
            }
        }
        if (!screenListening.get()) {
            val app = HookDiagnostics.currentApplication() ?: return
            if (screenListening.compareAndSet(false, true)) {
                screenInteractive = runCatching {
                    (app.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive
                }.getOrNull() ?: true
                val filter = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }
                val main = Handler(Looper.getMainLooper())
                runCatching {
                    app.registerReceiver(object : BroadcastReceiver() {
                        override fun onReceive(context: Context?, intent: Intent?) {
                            onInteractiveChanged(intent?.action != Intent.ACTION_SCREEN_OFF)
                        }
                    }, filter, null, main, Context.RECEIVER_NOT_EXPORTED)
                }.onFailure {
                    screenListening.set(false)
                    HookDiagnostics.event(FEATURE, "NOT_APPLIED", "screen receiver", it)
                }
            }
        }
    }

    private fun onInteractiveChanged(interactive: Boolean) {
        if (screenInteractive == interactive) return
        screenInteractive = interactive
        for ((view, state) in views.toMap()) {
            if (!interactive) {
                state.cancelFrame()
                state.eq.resetLevels()
                state.invalidateDrawnCache()
            } else if (enabled()) {
                syncView(view, state)
            }
        }
        updateCaptureState(immediateRelease = !interactive)
    }

    private fun hook(waveType: Class<*>) {
        if (!synchronized(hookedTypes) { hookedTypes.add(waveType) }) return
        ensureObservers()

        val animType = runCatching { Class.forName(WAVE_ANIMATOR, false, waveType.classLoader) }.getOrNull()
        val h = Handles(
            waveViewClass = waveType,
            mColors = waveType.requireField("mColors"),
            mPercentTransition = waveType.requireField("mPercentTransition"),
            mPaint = waveType.requireField("mPaint"),
            mMusicLineWidth = waveType.requireField("mMusicLineWidth"),
            mMusicLineWidthSpace = waveType.requireField("mMusicLineWidthSpace"),
            mMusicPaintWidth = waveType.requireField("mMusicPaintWidth"),
            mMusicTotalWidth = waveType.requireField("mMusicTotalWidth"),
            mWaveAnimator = waveType.requireField("mWaveAnimator"),
            mWaveEnable = waveType.requireField("mWaveEnable"),
            mMusicStart = waveType.requireField("mMusicStart"),
            mWaveVisible = waveType.requireField("mWaveVisible"),
            mScreenOff = waveType.requireField("mScreenOff"),
            startMusicRhythmAnim = waveType.diagnosticMethod("startMusicRhythmAnim", Boolean::class.javaPrimitiveType)
                .apply { isAccessible = true },
            animStop = animType?.let {
                runCatching { it.getDeclaredMethod("stop", Boolean::class.javaPrimitiveType).apply { isAccessible = true } }.getOrNull()
            },
            animColors = animType?.findField("mColors"),
            animWaveView = animType?.findField("mWaveView"),
            animTime = animType?.findField("mTimeAnimator"),
            animStart = animType?.findField("mStartAnimator"),
            animEnd = animType?.findField("mStopAnimator")
        )

        HookBridge.hookMethod(
            waveType.diagnosticMethod("prepareColors", IntArray::class.java),
            object : DiagnosticHook(owner = FEATURE) {
                override fun afterSafe(param: MethodHookParam) {
                    val view = h.wave(param) ?: return
                    val colors = param.args[0] as? IntArray ?: return
                    applyColors(view, stateFor(view, h), colors, animate = true)
                }
            }
        )

        HookBridge.hookMethod(
            waveType.diagnosticMethod("setColors", IntArray::class.java),
            object : DiagnosticHook(owner = FEATURE) {
                override fun afterSafe(param: MethodHookParam) {
                    val view = h.wave(param) ?: return
                    val colors = param.args[0] as? IntArray ?: return
                    applyColors(view, stateFor(view, h), colors, animate = true)
                }
            }
        )

        HookBridge.hookMethod(h.startMusicRhythmAnim, object : DiagnosticHook(owner = FEATURE) {
            override fun beforeSafe(param: MethodHookParam) {
                val view = h.wave(param) ?: return
                ensureObservers()
                val start = param.args[0] as? Boolean ?: false
                val state = stateFor(view, h)
                state.wantPlay = start
                state.visible = runCatching { h.mWaveVisible.getBoolean(view) }.getOrDefault(state.visible)
                state.carScreenOff = runCatching { h.mScreenOff.getBoolean(view) }.getOrDefault(state.carScreenOff)
                if (!enabled()) return

                h.mMusicStart.setBoolean(view, start)
                stopVivoAnimator(view, h)
                syncView(view, state)
                param.result = null
            }
        })

        HookBridge.hookMethod(
            waveType.diagnosticMethod("onScreenStatusChanged", Boolean::class.javaPrimitiveType),
            object : DiagnosticHook(owner = FEATURE) {
                override fun afterSafe(param: MethodHookParam) {
                    val view = h.wave(param) ?: return
                    val screenOff = param.args[0] as? Boolean ?: false
                    val state = stateFor(view, h)
                    state.carScreenOff = screenOff
                    if (!enabled()) return
                    if (screenOff) stopVivoAnimator(view, h)
                    syncView(view, state)
                }
            }
        )

        HookBridge.hookMethod(
            waveType.diagnosticMethod("onVisibilityChanged", View::class.java, Int::class.javaPrimitiveType),
            object : DiagnosticHook(owner = FEATURE) {
                override fun afterSafe(param: MethodHookParam) {
                    val view = h.wave(param) ?: return
                    val state = stateFor(view, h)
                    state.visible = runCatching { h.mWaveVisible.getBoolean(view) }.getOrDefault(param.args[1] == View.VISIBLE)
                    if (!enabled()) return
                    syncView(view, state)
                }
            }
        )

        HookBridge.hookMethod(
            waveType.diagnosticMethod("onAttachedToWindow"),
            object : DiagnosticHook(owner = FEATURE) {
                override fun afterSafe(param: MethodHookParam) {
                    val view = h.wave(param) ?: return
                    ensureObservers()
                    val state = stateFor(view, h)
                    view.viewTreeObserver.addOnWindowVisibilityChangeListener(state)
                    syncFieldsFromView(view, state, h)
                    if (!enabled()) return
                    stopVivoAnimator(view, h)
                    syncView(view, state)
                }
            }
        )

        HookBridge.hookMethod(
            waveType.diagnosticMethod("onDetachedFromWindow"),
            object : DiagnosticHook(owner = FEATURE) {
                override fun afterSafe(param: MethodHookParam) {
                    val view = h.wave(param) ?: return
                    val state = views[view] ?: return
                    view.viewTreeObserver.takeIf { it.isAlive }?.removeOnWindowVisibilityChangeListener(state)
                    state.wantPlay = false
                    state.cancelFrame()
                    state.eq.resetLevels()
                    state.invalidateDrawnCache()
                    updateCaptureState()
                }
            }
        )

        HookBridge.hookMethod(
            waveType.diagnosticMethod("onDraw", Canvas::class.java),
            object : DiagnosticHook(owner = FEATURE) {
                override fun beforeSafe(param: MethodHookParam) {
                    if (!enabled()) return
                    val view = h.wave(param) ?: return
                    val canvas = param.args[0] as? Canvas ?: return
                    val state = stateFor(view, h)
                    if (drawBars(view, state, canvas, h)) {
                        param.result = null
                    }
                }
            }
        )

        if (animType != null && synchronized(hookedTypes) { hookedTypes.add(animType) }) {
            hookWaveAnimator(animType, h)
        }
        h.ready = true
        HookDiagnostics.event(FEATURE, "REGISTERED", "live visualizer on ${waveType.name}")
    }

    private fun hookWaveAnimator(animType: Class<*>, h: Handles) {
        val start = runCatching { animType.getDeclaredMethod("start") }.getOrNull()
        if (start != null) {
            HookBridge.hookMethod(start, object : DiagnosticHook(owner = FEATURE) {
                override fun beforeSafe(param: MethodHookParam) {
                    if (h.ready && enabled() && belongsToWaveView(param.thisObject, h)) {
                        param.result = null
                    }
                }
            })
        }
        val pause = runCatching {
            animType.getDeclaredMethod("pause", Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
        }.getOrNull()
        if (pause != null) {
            HookBridge.hookMethod(pause, object : DiagnosticHook(owner = FEATURE) {
                override fun beforeSafe(param: MethodHookParam) {
                    val pausing = param.args[0] as? Boolean ?: return
                    if (!pausing && h.ready && enabled() && belongsToWaveView(param.thisObject, h)) {
                        param.result = null
                    }
                }
            })
        }
    }

    private fun belongsToWaveView(animator: Any?, h: Handles): Boolean {
        if (animator == null) return false
        val field = h.animWaveView ?: return true
        val target = runCatching { field.get(animator) }.getOrNull() ?: return true
        return h.waveViewClass.isInstance(target)
    }

    private fun canDraw(view: View, state: ViewState): Boolean =
        screenInteractive && !state.carScreenOff && view.isAttachedToWindow &&
            state.visible && view.windowVisibility == View.VISIBLE

    private fun stateFor(view: View, h: Handles): ViewState {
        views[view]?.let { return it }
        val created = ViewState(view, h)
        created.eq.configure(cfgLayout, cfgGain, cfgSmooth)
        views[view] = created
        syncFieldsFromView(view, created, h)
        return created
    }

    private fun syncFieldsFromView(view: View, state: ViewState, h: Handles) {
        state.visible = runCatching { h.mWaveVisible.getBoolean(view) }.getOrDefault(view.visibility == View.VISIBLE)
        state.carScreenOff = runCatching { h.mScreenOff.getBoolean(view) }.getOrDefault(false)
        val waveEnable = runCatching { h.mWaveEnable.getBoolean(view) }.getOrDefault(false)
        val musicStart = runCatching { h.mMusicStart.getBoolean(view) }.getOrDefault(false)
        state.wantPlay = state.visible && (waveEnable || musicStart)
        if (!state.hasColors) {
            val existing = readColorsFromView(view, h)
            if (existing != null) applyColors(view, state, existing, animate = false)
        }
    }

    private fun readColorsFromView(view: View, h: Handles): IntArray? {
        val animator = runCatching { h.mWaveAnimator.get(view) }.getOrNull()
        val pending = if (animator != null && h.animColors != null) {
            runCatching { h.animColors.get(animator) as? IntArray }.getOrNull()
        } else null
        if (pending != null && pending.size >= BARS) return pending
        val current = runCatching { h.mColors.get(view) as? IntArray }.getOrNull()
        if (current != null && current.size >= BARS) return current
        return null
    }

    private fun applyColors(view: View, state: ViewState, incoming: IntArray, animate: Boolean) {
        if (incoming.size < BARS) return
        if (!state.hasColors || !animate) {
            for (i in 0 until BARS) {
                state.lastColors[i] = incoming[i]
                state.colors[i] = incoming[i]
            }
            state.colorProgress = 1f
            state.hasColors = true
            state.colorDirty = true
            if (enabled()) view.invalidate()
            return
        }
        var same = true
        for (i in 0 until BARS) {
            if (state.colors[i] != incoming[i]) {
                same = false
                break
            }
        }
        if (same) return
        for (i in 0 until BARS) {
            state.lastColors[i] = if (state.colorProgress >= 1f) {
                state.colors[i]
            } else {
                lerpArgb(state.lastColors[i], state.colors[i], state.colorProgress)
            }
            state.colors[i] = incoming[i]
        }
        state.colorStartNs = System.nanoTime()
        state.colorProgress = 0f
        state.colorDirty = true
        if (enabled() && canDraw(view, state)) {
            state.scheduleFrame()
            view.invalidate()
        }
    }

    private fun syncView(view: View, state: ViewState) {
        val drawable = canDraw(view, state)
        val active = enabled() && drawable && state.wantPlay
        if (active) {
            state.scheduleFrame()
        } else if (!drawable) {
            state.cancelFrame()
            state.eq.resetLevels()
            state.invalidateDrawnCache()
        } else if (!state.eq.isAtRest() || state.colorProgress < 1f) {
            state.scheduleFrame()
        } else {
            state.cancelFrame()
            view.invalidate()
        }
        updateCaptureState()
    }

    private fun updateCaptureState(immediateRelease: Boolean = false) {
        var any = false
        if (enabled() && screenInteractive) {
            for ((view, state) in views) {
                if (canDraw(view, state) && state.wantPlay) {
                    any = true
                    break
                }
            }
        }
        AudioSpectrum.setActive(any, immediate = !any && immediateRelease)
    }

    private fun onSettingsChanged() {
        val prevFps = cfgFps
        readConfig()
        val on = enabled()
        val fpsChanged = cfgFps != prevFps
        HookDiagnostics.event(FEATURE, "APPLIED", "config on=$on layout=$cfgLayout fps=$cfgFps")
        for ((view, state) in views.toMap()) {
            val h = state.handles
            state.eq.configure(cfgLayout, cfgGain, cfgSmooth)
            state.invalidateDrawnCache()
            if (on) {
                syncFieldsFromView(view, state, h)
                readColorsFromView(view, h)?.let { applyColors(view, state, it, animate = false) }
                stopVivoAnimator(view, h)
                if (fpsChanged) state.cancelFrame()
                syncView(view, state)
                view.invalidate()
            } else {
                state.cancelFrame()
                state.eq.resetLevels()
                runCatching { h.mPercentTransition.setFloat(view, 1f) }
                if (view.isAttachedToWindow && screenInteractive && !state.carScreenOff) {
                    val visible = runCatching { h.mWaveVisible.getBoolean(view) }.getOrDefault(false)
                    val waveEnable = runCatching { h.mWaveEnable.getBoolean(view) }.getOrDefault(false)
                    if (visible && waveEnable) {
                        runCatching { h.startMusicRhythmAnim.invoke(view, true) }
                    }
                }
                view.invalidate()
            }
        }
        updateCaptureState(immediateRelease = !on)
    }

    private fun stopVivoAnimator(view: View, h: Handles) {
        val animator = runCatching { h.mWaveAnimator.get(view) }.getOrNull() ?: return
        runCatching { (h.animStart?.get(animator) as? ValueAnimator)?.cancel() }
        runCatching { (h.animEnd?.get(animator) as? ValueAnimator)?.cancel() }
        runCatching { (h.animTime?.get(animator) as? ValueAnimator)?.cancel() }
        runCatching { h.animStop?.invoke(animator, false) }
    }

    private fun drawBars(view: View, state: ViewState, canvas: Canvas, h: Handles): Boolean {
        val paint = h.mPaint.get(view) as? Paint ?: return false
        val paintWidth = h.mMusicPaintWidth.getInt(view)
        val lineWidth = h.mMusicLineWidth.getInt(view)
        val step = h.mMusicLineWidthSpace.getInt(view)
        val totalWidth = h.mMusicTotalWidth.getInt(view)
        val height = view.height
        if (paintWidth <= 0 || step <= 0 || height <= 0) return false

        if (!state.hasColors) {
            readColorsFromView(view, h)?.let { applyColors(view, state, it, animate = false) }
        }

        val centerY = height * 0.5f
        val startX = lineWidth * 0.5f
        val baseMaxHalf = minOf((height - paintWidth) * 0.45f, totalWidth * 0.40f).coerceAtLeast(1f)
        val hardMaxHalf = ((height - paintWidth) * 0.48f).coerceAtLeast(1f)
        val maxHalf = (baseMaxHalf * cfgHeightScale).coerceIn(1f, hardMaxHalf)
        val progress = state.colorProgress
        val dimQuiet = cfgDimQuiet

        for (i in 0 until BARS) {
            val baseColor = if (progress >= 1f) {
                state.colors[i]
            } else {
                lerpArgb(state.lastColors[i], state.colors[i], progress)
            }
            val level = state.eq.level(i)
            paint.color = if (dimQuiet) {
                val alpha = (Color.alpha(baseColor) * (0.55f + 0.45f * level)).toInt().coerceIn(0, 255)
                (baseColor and 0x00FFFFFF) or (alpha shl 24)
            } else {
                baseColor
            }
            // Keep a minimal non-zero length so StrokeCap.ROUND always renders a crisp dot at rest.
            val half = maxOf(0.01f, level * maxHalf)
            val x = startX + i * step
            canvas.drawLine(x, centerY + half, x, centerY - half, paint)
        }
        return true
    }

    private fun lerpArgb(from: Int, to: Int, t: Float): Int {
        val a = ((from ushr 24) + (((to ushr 24) - (from ushr 24)) * t).toInt()).coerceIn(0, 255)
        val r = (((from ushr 16) and 0xFF) + ((((to ushr 16) and 0xFF) - ((from ushr 16) and 0xFF)) * t).toInt()).coerceIn(0, 255)
        val g = (((from ushr 8) and 0xFF) + ((((to ushr 8) and 0xFF) - ((from ushr 8) and 0xFF)) * t).toInt()).coerceIn(0, 255)
        val b = ((from and 0xFF) + (((to and 0xFF) - (from and 0xFF)) * t).toInt()).coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}
