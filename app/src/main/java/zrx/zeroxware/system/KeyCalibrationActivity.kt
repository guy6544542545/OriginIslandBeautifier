package zrx.zeroxware.system

import android.content.ContentResolver
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import zrx.zeroxware.app.AppLanguage
import zrx.zeroxware.app.MainViewModel
import zrx.zeroxware.app.ZeroXTheme
import zrx.zeroxware.app.t
import zrx.zeroxware.core.RootShell

/**
 * Lines the Pop Out dents up with the physical keys. While it is open SystemUI keeps every dent
 * out ([EdgeKeys.SETTING_EDIT]), so moving a marker moves the real dent. Positions are display
 * pixels from the top; dragging a marker across the screen moves its key to the other edge.
 * Leaving any way other than Done puts the old placement back.
 */
class KeyCalibrationActivity : ComponentActivity() {
    private val spots = EdgeKeys.SPOTS
    private val writer by lazy { GlobalWriter(contentResolver, packageName) }
    private lateinit var before: List<Placement>
    private var finished = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fullScreen()
        val longSide = EdgeKeys.longSide(this)
        before = spots.map { Placement(EdgeKeys.positionPx(contentResolver, it, longSide), EdgeKeys.onLeft(contentResolver, it)) }
        writer.start(EdgeKeys.SETTING_EDIT, "1")
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leave(keep = false)
        })
        AppLanguage.init(this)
        val look = getSharedPreferences(MainViewModel.PREFS, 0)
        setContent {
            val dark = when (look.getInt(MainViewModel.PREF_THEME, 0)) {
                1 -> true
                2 -> false
                else -> isSystemInDarkTheme()
            }
            ZeroXTheme(dark, look.getBoolean(MainViewModel.PREF_MONET, false)) {
                Calibration(
                    spots = spots,
                    start = before,
                    displayHeight = longSide,
                    depth = depth(),
                    onMove = { i, px -> writer.put(spots[i].position, text(px)) },
                    onSide = { i, left -> writer.put(spots[i].leftSide, flag(left)) },
                    onDone = { keep -> leave(keep) },
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Home or screen off ends the session too, so the dents never stay out.
        if (!isChangingConfigurations) leave(keep = false)
    }

    private fun leave(keep: Boolean) {
        if (finished) return
        finished = true
        val restore = if (keep) emptyList() else spots.flatMapIndexed { i, spot ->
            listOf(spot.position to text(before[i].px), spot.leftSide to flag(before[i].left))
        }
        writer.finish(restore + (EdgeKeys.SETTING_EDIT to "0"))
        setResult(RESULT_OK)
        finish()
    }

    private fun depth(): Float {
        val set = Settings.Global.getString(contentResolver, EdgeKeys.SETTING_DEPTH)?.toFloatOrNull()
        return (set ?: EdgeKeys.DEFAULT_DEPTH).coerceIn(1f, MARKER_DEPTH_MOST)
    }

    private fun text(px: Float) = px.roundToInt().toString()

    private fun flag(left: Boolean) = if (left) "1" else "0"

    private fun fullScreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        WindowInsetsControllerCompat(window, window.decorView).run {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}

/**
 * Settings.Global writes in order on one background thread. The app grants itself
 * WRITE_SECURE_SETTINGS through su once; until then, or if that fails, each write goes
 * through su.
 */
private class GlobalWriter(private val resolver: ContentResolver, private val packageName: String) {
    private val queue: ExecutorService = Executors.newSingleThreadExecutor()
    @Volatile private var direct = false

    fun start(key: String, value: String) = queue.execute {
        RootShell.run("pm grant $packageName android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; settings put global $key $value")
        direct = tryPut(key, value)
    }

    fun put(key: String, value: String) {
        if (queue.isShutdown) return
        queue.execute { if (!(direct && tryPut(key, value))) RootShell.run("settings put global $key $value") }
    }

    /** Writes [last] and stops taking writes. */
    fun finish(last: List<Pair<String, String>>) {
        if (queue.isShutdown) return
        queue.execute {
            val left = if (direct) last.filterNot { (k, v) -> tryPut(k, v) } else last
            if (left.isNotEmpty()) RootShell.run(left.joinToString("; ") { (k, v) -> "settings put global $k $v" })
        }
        queue.shutdown()
    }

    private fun tryPut(key: String, value: String) =
        runCatching { Settings.Global.putString(resolver, key, value) }.getOrDefault(false)
}

/** The markers stop this far in from the edge, however deep a dent was typed, dp. */
private const val MARKER_DEPTH_MOST = 120f

/** Where one key's dent sits: [px] from the top of the display, on the left edge or the right. */
private data class Placement(val px: Float, val left: Boolean)

@Composable
private fun Calibration(
    spots: List<EdgeKeys.Spot>,
    start: List<Placement>,
    displayHeight: Float,
    depth: Float,
    onMove: (Int, Float) -> Unit,
    onSide: (Int, Boolean) -> Unit,
    onDone: (Boolean) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val positions = remember { start.map { mutableFloatStateOf(it.px) } }
    val sides = remember { start.map { mutableStateOf(it.left) } }
    val held = remember { mutableIntStateOf(-1) }
    BoxWithConstraints(Modifier.fillMaxSize().background(c.surface)) {
        // The activity is full screen, so its height is the display's; scale anyway in case it is not.
        val toLocal = constraints.maxHeight / displayHeight
        val screenWidth = constraints.maxWidth.toFloat()
        Column(Modifier.align(Alignment.Center).padding(horizontal = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(t("Прогиб у кнопок", "Pop Out buttons"), style = MaterialTheme.typography.headlineMedium, color = c.onSurface)
            Text(
                t(
                    "Ведите метку вдоль края, пока серый прогиб не встанет напротив своей кнопки: её длина — длина кнопки. " +
                        "Кнопка на другом крае — перетащите метку туда.",
                    "Slide each marker along the edge until its grey dent sits opposite its key: the dent is as long as the key. " +
                        "A key on the other edge: drag its marker across."
                ),
                Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, textAlign = TextAlign.Center
            )
        }
        spots.forEachIndexed { i, spot ->
            KeyMarker(
                label = spot.title.toString(),
                keyLength = (spot.halfDp * 2).dp,
                depth = depth.dp,
                px = positions[i].floatValue,
                left = sides[i].value,
                active = held.intValue == i,
                toLocal = toLocal,
                screenWidth = screenWidth,
                onHold = { held.intValue = if (it) i else -1 },
                onMove = { dy ->
                    val next = (positions[i].floatValue + dy / toLocal).coerceIn(0f, displayHeight)
                    positions[i].floatValue = next
                    onMove(i, next)
                },
                onCross = {
                    sides[i].value = !sides[i].value
                    onSide(i, sides[i].value)
                },
            )
        }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 36.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FilledTonalButton({ onDone(false) }, Modifier.weight(1f).height(48.dp)) { Text(t("Отмена", "Cancel")) }
            FilledTonalButton({
                spots.forEachIndexed { i, spot ->
                    positions[i].floatValue = spot.defaultPx.toFloat()
                    onMove(i, spot.defaultPx.toFloat())
                    if (sides[i].value) {
                        sides[i].value = false
                        onSide(i, false)
                    }
                }
            }, Modifier.weight(1f).height(48.dp)) { Text(t("Сброс", "Reset")) }
            Button({ onDone(true) }, Modifier.weight(1f).height(48.dp)) { Text(t("Готово", "Done")) }
        }
    }
}

/**
 * One key's marker at its edge: a tag with the position in pixels and a line pointing at the
 * middle of the dent, which SystemUI draws grey while calibrating so the key's length shows. It
 * follows the finger; let go past the middle of the screen and the key moves to that edge.
 */
@Composable
private fun BoxWithConstraintsScope.KeyMarker(
    label: String,
    keyLength: Dp,
    depth: Dp,
    px: Float,
    left: Boolean,
    active: Boolean,
    toLocal: Float,
    screenWidth: Float,
    onHold: (Boolean) -> Unit,
    onMove: (Float) -> Unit,
    onCross: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val sideways = remember { mutableFloatStateOf(0f) }
    val markerHeight = maxOf(keyLength + 16.dp, 48.dp)
    val markerPx = with(LocalDensity.current) { markerHeight.toPx() }
    val y = px * toLocal - markerPx / 2f
    val tint = if (active) c.primary else c.outline
    Row(
        Modifier
            .align(if (left) Alignment.TopStart else Alignment.TopEnd)
            .offset { IntOffset(sideways.floatValue.roundToInt(), y.roundToInt()) }
            .height(markerHeight)
            .pointerInput(left) {
                detectDragGestures(
                    onDragStart = { onHold(true) },
                    onDragEnd = {
                        // Past the middle, towards the other edge: the key lives there now.
                        val towardsOther = if (left) sideways.floatValue else -sideways.floatValue
                        sideways.floatValue = 0f
                        onHold(false)
                        if (towardsOther > screenWidth / 2f) onCross()
                    },
                    onDragCancel = {
                        sideways.floatValue = 0f
                        onHold(false)
                    },
                ) { change, amount ->
                    change.consume()
                    sideways.floatValue += amount.x
                    onMove(amount.y)
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The line stops just short of the dent, which reaches [depth] in from the edge.
        val tick: @Composable () -> Unit = { Box(Modifier.width(18.dp).height(2.dp).background(tint)) }
        val gap: @Composable () -> Unit = { Spacer(Modifier.width(depth + 4.dp)) }
        val tag: @Composable () -> Unit = {
            Box(
                Modifier
                    .background(if (active) c.primary else c.surfaceContainerHighest, CircleShape)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    "$label · ${px.roundToInt()} px",
                    style = MaterialTheme.typography.labelLarge, color = if (active) c.onPrimary else c.onSurface
                )
            }
        }
        val outwards = listOf(gap, tick, tag)
        for (part in if (left) outwards else outwards.asReversed()) part()
    }
}
