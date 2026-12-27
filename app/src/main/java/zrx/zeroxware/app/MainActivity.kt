package zrx.zeroxware.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import zrx.zeroxware.core.LsposedScopeSync

/** The app's only screen: the settings UI ([ZrxApp]) with the intro over it on first start. */
class MainActivity : ComponentActivity() {
    private val settings by lazy { ViewModelProvider(this)[MainViewModel::class.java] }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { Screen(settings) }
    }

    /** Values the hooks or the key calibration screen wrote while the app was in the background. */
    override fun onResume() {
        super.onResume()
        runCatching { settings.refreshValues() }
        // A keyboard ticked in Vector meanwhile is restarted now ([LsposedScopeSync.requestMissing]).
        LsposedScopeSync.visible = true
        LsposedScopeSync.requestMissing()
    }

    override fun onPause() {
        LsposedScopeSync.visible = false
        super.onPause()
    }

    @Composable
    private fun Screen(model: MainViewModel) {
        val ui by model.state.collectAsStateWithLifecycle()
        val dark = when (ui.appThemeMode) {
            1 -> true
            2 -> false
            else -> isSystemInDarkTheme()
        }
        LaunchedEffect(dark) {
            val bars = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            enableEdgeToEdge(bars, bars)
        }
        // The in-app scale setting multiplies the system density.
        val system = LocalDensity.current
        val scale = ui.uiScale.coerceIn(UI_SCALES_TYPED.first.toFloat(), UI_SCALES_TYPED.last.toFloat()) / 100f
        val scaled = Density(system.density * scale, system.fontScale)
        CompositionLocalProvider(LocalDensity provides scaled) {
            ZeroXTheme(dark, ui.monetColors) {
                Box(Modifier.fillMaxSize()) {
                    // Under the intro the screens are there to be seen through its fade, not to be read or touched.
                    Box(if (ui.showIntro) Modifier.clearAndSetSemantics {} else Modifier) { ZrxApp(ui, model) }
                    AnimatedVisibility(ui.showIntro, enter = fadeIn(), exit = fadeOut(tween(450))) { IntroScreen(model) }
                }
            }
        }
    }
}
