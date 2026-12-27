@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)

package zrx.zeroxware.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.icons.IconLook
import zrx.zeroxware.system.RebootNoticeDialog

/** Screens are named by short strings, so the stack survives the process: "page:glass", "page:glass?key". */
internal object Routes {
    const val HOME = "home"
    const val SEARCH = "search"
    const val APP = "app"
    const val HOOKS = "hooks"
    const val ABOUT = "about"
    fun page(id: String, focus: String? = null) = "page:$id" + (focus?.let { "?$it" } ?: "")
}

/** The look of the icons that [focus] is or belongs to; null when there is none to choose. */
private fun lookOf(focus: String, state: UiState): String? {
    if (focus.startsWith(IconLook.FOCUS)) return focus.removePrefix(IconLook.FOCUS)
    val looks = FeatureCatalog.all.filter { it.option.key == focus }.mapNotNull { it.group?.look }
    val used = IconLook.used(state.values)
    if (looks.isEmpty() || looks.any { IconLook.covers(it, used) }) return null
    // The settings of a pack are the same with any of them.
    return looks.first().let { if (it == IconLook.PACK) it + (state.icons.packs.firstOrNull()?.packageName ?: return null) else it }
}

/** A message with what it says about the outcome. */
private class Notice(override val message: String, val failed: Boolean) : SnackbarVisuals {
    override val actionLabel: String? = null
    override val withDismissAction = failed
    override val duration = if (failed) SnackbarDuration.Long else SnackbarDuration.Short
}

@Composable
fun ZrxApp(state: UiState, model: MainViewModel) {
    val navigator = rememberNavigator(Routes.HOME)
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        val failed = state.success == false
        snackbar.showSnackbar(Notice(message.take(if (failed) 140 else 300), failed))
        model.dismissMessage()
    }
    var restartBar by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        // Not over the keyboard: there it would cover what is being typed.
        val asking = state.pendingRestart.isNotEmpty() && !state.restartLater && !WindowInsets.isImeVisible
        val open: (String) -> Unit = { route ->
            // The icon page opens at the look in use, or at the one that has the setting looked for.
            val page = route.removePrefix(Routes.page(FeatureCatalog.ICONS))
            if (page != route) model.showLook(lookOf(page.removePrefix("?"), state))
            navigator.open(route)
        }
        CompositionLocalProvider(LocalBottomRoom provides if (asking) restartBar else 0.dp) {
            NavigationHost(navigator) { route ->
                val back: () -> Unit = { navigator.back() }
                when (route) {
                    Routes.HOME -> HomeScreen(state, model, open)
                    Routes.SEARCH -> SearchScreen(state, model, back, open)
                    Routes.APP -> AppScreen(state, model, back, open)
                    Routes.HOOKS -> HooksScreen(state, model, back)
                    Routes.ABOUT -> AboutScreen(back)
                    else -> {
                        val target = route.removePrefix("page:")
                        val page = FeatureCatalog.page(target.substringBefore('?'))
                        if (page != null) PageScreen(page, target.substringAfter('?', "").ifEmpty { null }, state, model, back, open)
                    }
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).imePadding().navigationBarsPadding()) {
            val c = MaterialTheme.colorScheme
            SnackbarHost(snackbar, Modifier.align(Alignment.CenterHorizontally)) { data ->
                if ((data.visuals as? Notice)?.failed == true) Snackbar(
                    data, containerColor = c.errorContainer, contentColor = c.onErrorContainer, dismissActionContentColor = c.onErrorContainer
                )
                else Snackbar(data)
            }
            RestartBar(asking, state, model) { restartBar = with(density) { it.toDp() } }
        }
        state.rebootNotice?.let {
            val untrusted = state.moduleActive == true && HookRouter.SYSTEM !in state.scope.granted
            RebootNoticeDialog(it, untrusted, model::dismissRebootNotice)
        }
    }
}

/** Floats over the pages while changed settings wait for a restart of their processes. */
@Composable
private fun RestartBar(asking: Boolean, state: UiState, model: MainViewModel, onHeight: (Int) -> Unit) {
    val spec = MaterialTheme.motionScheme
    // While the bar leaves it still shows what it was asking for.
    var shown by remember { mutableStateOf(emptySet<Restart>()) }
    if (state.pendingRestart.isNotEmpty()) shown = state.pendingRestart
    AnimatedVisibility(
        asking,
        enter = slideInVertically(spec.defaultSpatialSpec()) { it } + fadeIn(spec.defaultEffectsSpec()),
        exit = slideOutVertically(spec.defaultSpatialSpec()) { it } + fadeOut(spec.fastEffectsSpec())
    ) {
        val c = MaterialTheme.colorScheme
        Surface(
            Modifier.fillMaxWidth().padding(horizontal = sideRoom(), vertical = 12.dp).onSizeChanged { onHeight(it.height) },
            shape = RoundedCornerShape(28.dp), color = c.secondaryContainer, contentColor = c.onSecondaryContainer, shadowElevation = 6.dp
        ) {
            Row(
                Modifier.heightIn(min = 72.dp).padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(t("Нужен перезапуск", "Restart needed"), style = MaterialTheme.typography.titleSmall)
                    Text(shown.sortedBy { it.ordinal }.joinToString { it.title.toString() }, style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.width(8.dp))
                val busy = state.restarting != null
                Button(model::restartPending, contentPadding = PaddingValues(horizontal = 16.dp), enabled = !busy) {
                    Box(contentAlignment = Alignment.Center) {
                        // The label keeps the button's width while the ring turns in its place.
                        Text(t("Перезапустить", "Restart"), Modifier.alpha(if (busy) 0f else 1f), maxLines = 1)
                        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                }
                IconButton(model::restartLater) { Icon(Icons.Rounded.Close, t("Позже", "Later")) }
            }
        }
    }
}
