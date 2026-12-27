package zrx.zeroxware.app

import android.view.animation.PathInterpolator
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A screen in the stack: [route] says which one, [id] keeps two visits to the same one apart. */
data class Entry(val id: Int, val route: String)

/**
 * The stack of screens and the motion between the top two. A new screen slides in over the old one,
 * which moves back a little and dims; going back is the same in reverse, and the back gesture holds
 * the top screen as a card under the finger until it is let go.
 */
class Navigator(initial: List<Entry>) {
    var stack by mutableStateOf(initial)
        private set

    /** 1: the top screen stands in place; 0: it has gone past the right edge. */
    var progress by mutableFloatStateOf(1f)
        private set

    /** How far the back gesture has pulled the top screen, 0..1, and the side it came from. */
    var pull by mutableFloatStateOf(0f)
        private set
    var fromLeft by mutableStateOf(true)
        private set

    internal lateinit var scope: CoroutineScope
    private var motion: Job? = null
    private var leaving = false
    private var lastId = initial.maxOf { it.id }

    val canGoBack get() = stack.size > 1

    fun open(route: String) {
        // The second tap of a double tap still reaches the row, the screen it opened is on its way in.
        if (!leaving && progress < 1f && stack.last().route == route) return
        settle()
        stack = stack + Entry(++lastId, route)
        progress = 0f
        run(1f) {}
    }

    /** A screen already on its way out is not asked twice by its own arrow ([again] false). */
    fun back(again: Boolean = false) {
        if (leaving && !again) return
        if (leaving) settle()
        if (!canGoBack) return
        leaving = true
        // A card let go by the finger already moves.
        run(0f, if (again) -2f else 0f) { drop() }
    }

    internal fun pull(event: BackEventCompat) {
        if (leaving) settle()
        if (!canGoBack) return
        motion?.cancel()
        progress = 1f
        fromLeft = event.swipeEdge == BackEventCompat.EDGE_LEFT
        pull = PULL_EASING.getInterpolation(event.progress)
    }

    internal fun release() {
        motion = scope.launch { animate(pull, 0f, 0f, SPRING) { v, _ -> pull = v } }
    }

    /** Puts an unfinished way back at its end, so the next move starts from a whole screen. */
    private fun settle() {
        motion?.cancel()
        if (leaving) drop()
        progress = 1f
        pull = 0f
    }

    private fun drop() {
        leaving = false
        stack = stack.dropLast(1)
        progress = 1f
        pull = 0f
    }

    private fun run(target: Float, velocity: Float = 0f, then: () -> Unit) {
        motion?.cancel()
        motion = scope.launch {
            animate(progress, target, velocity, SPRING) { v, _ -> progress = v.coerceIn(0f, 1f) }
            then()
        }
    }

    companion object {
        /** Android's own curve for the back gesture: quick to answer, slow to the end. */
        private val PULL_EASING = PathInterpolator(0.1f, 0.1f, 0f, 1f)
        private val SPRING = spring<Float>(dampingRatio = 1f, stiffness = 420f, visibilityThreshold = 0.001f)
        internal val Saver = listSaver<Navigator, String>({ n -> n.stack.map { "${it.id}|${it.route}" } }) { saved ->
            Navigator(saved.map { Entry(it.substringBefore('|').toInt(), it.substringAfter('|')) })
        }
    }
}

@Composable
fun rememberNavigator(start: String): Navigator {
    val scope = rememberCoroutineScope()
    return rememberSaveable(saver = Navigator.Saver) { Navigator(listOf(Entry(0, start))) }.also { it.scope = scope }
}

@Composable
fun NavigationHost(navigator: Navigator, screen: @Composable (String) -> Unit) {
    PredictiveBackHandler(navigator.canGoBack) { events ->
        try {
            events.collect { navigator.pull(it) }
            navigator.back(again = true)
        } catch (e: CancellationException) {
            navigator.release()
            throw e
        }
    }
    val states = rememberSaveableStateHolder()
    val stack = navigator.stack
    // Screens that left forget where they were scrolled.
    val known = remember { HashSet<Int>() }
    LaunchedEffect(stack) {
        val ids = stack.map { it.id }.toSet()
        (known - ids).forEach(states::removeState)
        known.clear()
        known += ids
    }

    val page = MaterialTheme.colorScheme.page
    Box(Modifier.fillMaxSize().background(page)) {
        // The screen below the top stays composed, so going back starts without a hitch; it draws only while it shows.
        stack.takeLast(2).forEach { entry ->
            val top = entry.id == stack.last().id
            key(entry.id) {
                Box(
                    Modifier.fillMaxSize()
                        .then(if (top) Modifier else Modifier.clearAndSetSemantics {})
                        .graphicsLayer {
                            if (top) {
                                val pull = navigator.pull
                                val scale = 1f - PULL_SCALE * pull
                                scaleX = scale
                                scaleY = scale
                                // The card keeps 8 dp from the edge the finger moves it to.
                                val room = (size.width * PULL_SCALE / 2f - 8.dp.toPx()) * pull * (if (navigator.fromLeft) 1f else -1f)
                                translationX = (1f - navigator.progress) * size.width + room
                                val moving = 1f - navigator.progress + pull
                                if (moving > 0f) {
                                    shape = RoundedCornerShape((moving * 6f).coerceAtMost(1f) * 32.dp.toPx())
                                    clip = true
                                }
                            } else translationX = -UNDER_SHIFT * navigator.progress * (1f - navigator.pull) * size.width
                        }
                        .drawWithContent {
                            if (top) drawContent()
                            else if (navigator.progress < 1f || navigator.pull > 0f) {
                                drawContent()
                                // Wider than the screen by what it has moved, so no bright strip is left at the right edge.
                                val dim = UNDER_DIM * navigator.progress * (1f - navigator.pull * 0.5f)
                                drawRect(Color.Black, size = size.copy(width = size.width * (1f + UNDER_SHIFT)), alpha = dim)
                            }
                        }
                        .background(page)
                        // Touches stop at the screen they land on.
                        .pointerInput(Unit) {}
                ) { CompositionLocalProvider(LocalOnTop provides top) { states.SaveableStateProvider(entry.id) { screen(entry.route) } } }
            }
        }
    }
}

/** False for the screen under the top one: it is kept composed, but nothing on it needs to move. */
val LocalOnTop = compositionLocalOf { true }

private const val PULL_SCALE = 0.1f
private const val UNDER_SHIFT = 0.2f
private const val UNDER_DIM = 0.4f
