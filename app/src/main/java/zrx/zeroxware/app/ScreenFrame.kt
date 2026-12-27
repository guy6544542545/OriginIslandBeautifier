@file:OptIn(ExperimentalMaterial3Api::class)

package zrx.zeroxware.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Room the lists leave at the bottom for what lies over them. */
internal val LocalBottomRoom = compositionLocalOf { 0.dp }

/** The widest a column of rows gets. */
private val COLUMN = 640.dp

/** Room at the sides of a screen: clear of the camera in landscape, and a column of rows no wider than [COLUMN]. */
@Composable
internal fun sideRoom(): Dp {
    val density = LocalDensity.current
    val cutout = WindowInsets.safeDrawing
    return with(density) {
        val edge = maxOf(cutout.getLeft(density, LayoutDirection.Ltr), cutout.getRight(density, LayoutDirection.Ltr)).toDp()
        maxOf(16.dp + edge, (LocalWindowInfo.current.containerSize.width.toDp() - COLUMN) / 2)
    }
}

/** 0 while the list stands at its top, 1 once a little of it has gone under the bar. */
internal fun LazyListState.under(): Float =
    if (firstVisibleItemIndex > 0) 1f else (firstVisibleItemScrollOffset / 48f).coerceIn(0f, 1f)

/** A low app bar that blurs what goes under it, with [below] pinned to it, over a list that fills the screen. */
@Composable
internal fun Frame(
    /** What a screen reader says as the screen comes. */
    name: String,
    title: @Composable () -> Unit,
    onBack: (() -> Unit)? = null,
    centred: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    below: (@Composable () -> Unit)? = null,
    strength: () -> Float,
    content: @Composable (PaddingValues) -> Unit
) {
    val c = MaterialTheme.colorScheme
    val blur = rememberBarBlur()
    Scaffold(
        Modifier.semantics { paneTitle = name },
        containerColor = Color.Transparent,
        contentColor = c.onSurface,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            Column(Modifier.blurBehind(blur, c.surfaceContainer, strength)) {
                val colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent)
                val back: @Composable () -> Unit = {
                    if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, t("Назад", "Back")) }
                }
                if (centred) CenterAlignedTopAppBar(title, navigationIcon = back, actions = actions, colors = colors)
                else TopAppBar(title, navigationIcon = back, actions = actions, colors = colors)
                below?.invoke()
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().blurSource(blur, c.page)) {
            val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val side = sideRoom()
            content(PaddingValues(side, padding.calculateTopPadding() + 4.dp, side, bottom + 24.dp + LocalBottomRoom.current))
        }
    }
}

@Composable
internal fun BarTitle(text: String) = Text(text, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis)

/** A screen with one list. */
@Composable
internal fun ListScreen(
    title: String, onBack: (() -> Unit)?, list: LazyListState = rememberLazyListState(), below: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit
) = Frame(title, { BarTitle(title) }, onBack, below = below, strength = list::under) { padding ->
    LazyColumn(Modifier.fillMaxSize().imePadding(), list, padding, verticalArrangement = Arrangement.spacedBy(ROW_GAP), content = content)
}
