package zrx.zeroxware.app

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/** The notice and every license text the APK ships, in the order they are shown. */
private val LICENSE_FILES = listOf("NOTICE.txt", "Apache-2.0.txt", "OFL-1.1.txt")

/** The About screen's last row: every license on a tap. */
@Composable
internal fun LicensesRow(place: Place) {
    var open by rememberSaveable { mutableStateOf(false) }
    LinkRow(
        t("Лицензии", "Licenses"), t("Открытый код и шрифты", "Open-source code and fonts"), place, Icons.Rounded.Description,
        trailing = { Chevron() }
    ) { open = true }
    if (open) LicensesDialog { open = false }
}

@Composable
private fun LicensesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val text = remember {
        LICENSE_FILES.joinToString("\n\n" + "─".repeat(24) + "\n\n") { name ->
            runCatching { context.assets.open("licenses/$name").bufferedReader().use { it.readText().trimEnd() } }
                .getOrElse { "licenses/$name: ${it.message}" }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Лицензии открытого кода", "Open-source licenses")) },
        text = {
            Text(
                text,
                Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        },
        confirmButton = { TextButton(onDismiss) { Text(t("Закрыть", "Close")) } },
    )
}
