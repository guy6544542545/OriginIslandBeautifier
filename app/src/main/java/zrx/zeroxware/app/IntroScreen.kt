package zrx.zeroxware.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/** First start: what the module needs before it can do anything. */
@Composable
fun IntroScreen(model: MainViewModel) {
    val c = MaterialTheme.colorScheme
    // Touches stop here: the screens lie right below.
    Column(
        Modifier.fillMaxSize().background(c.page).pointerInput(Unit) {}
            .statusBarsPadding().navigationBarsPadding().padding(horizontal = maxOf(24.dp, sideRoom()))
    ) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
            Spacer(Modifier.height(48.dp))
            Wordmark()
            Text(t("Системные твики для vivo X300", "System tweaks for the vivo X300"), Modifier.padding(top = 4.dp, bottom = 40.dp),
                style = MaterialTheme.typography.titleMedium, color = c.onSurfaceVariant)
            val steps = listOf(
                Triple(Icons.Rounded.Security, "Root",
                    t("Записывает настройки. Подтвердите запрос доступа", "Writes the settings. Approve the access prompt")),
                Triple(Icons.Rounded.Extension, "Vector",
                    t("Меняет SystemUI и рабочий стол. Включите модуль и подтвердите scope",
                        "Changes SystemUI and the home screen. Enable the module and approve the scope")),
                Triple(Icons.Rounded.Tune, t("Разделы", "Sections"),
                    t("Функции включаются по одной, ничего не меняется само", "Features turn on one by one, nothing changes by itself"))
            )
            Column(verticalArrangement = Arrangement.spacedBy(ROW_GAP)) {
                steps.forEachIndexed { i, (icon, title, text) -> InfoRow(title, text, icon, Place(i, steps.size)) }
            }
            Spacer(Modifier.height(24.dp))
        }
        Button(model::acceptIntro, Modifier.fillMaxWidth().padding(vertical = 24.dp).height(56.dp)) {
            Text(t("Начать", "Start"), style = MaterialTheme.typography.titleMedium)
        }
    }
}
