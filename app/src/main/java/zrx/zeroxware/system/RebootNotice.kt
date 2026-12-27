package zrx.zeroxware.system

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import zrx.zeroxware.app.Txt
import zrx.zeroxware.app.t

/** What system_server runs, by its [ServerSettings.MARK]. */
enum class ServerModule { CURRENT, OLD, ABSENT }

/**
 * A switch of a feature hooked in system_server was turned on while that process lacks the module
 * ([module]): the module loads there only when system_server starts.
 */
data class RebootNotice(val feature: Txt, val module: ServerModule)

private const val NOTICE_SECONDS = 3

/**
 * Stays [NOTICE_SECONDS] before it can be closed, so it is read and not tapped away. [framework]:
 * Vector's scope lacks system_server's row too, and the module would not load even then; the app
 * adds the row itself within a second or two, so this is read live and the step leaves the text then.
 */
@Composable
internal fun RebootNoticeDialog(notice: RebootNotice, framework: Boolean, onDone: () -> Unit) {
    var left by remember(notice) { mutableIntStateOf(NOTICE_SECONDS) }
    LaunchedEffect(notice) {
        while (left > 0) {
            delay(1000)
            left--
        }
    }
    val feature = "«${notice.feature}»"
    val what = when (notice.module) {
        ServerModule.OLD -> t(
            "В системе Android ещё работает прошлая версия модуля. " +
                "$feature из этой версии заработает только после перезагрузки.",
            "Android still runs the module's previous version. $feature of this version works only after a restart.",
        )
        else -> t(
            "$feature работает внутри самой системы Android, а модуль в неё ещё не загружен. " +
                "До перезагрузки функция не работает.",
            "$feature works inside Android itself, and the module is not loaded there yet. " +
                "The feature does nothing until a restart.",
        )
    }
    val access = if (!framework) "" else t(
        "Сначала добавьте «Системный фреймворк» в Vector — кнопкой в красной карточке на главном экране. ",
        "First add \"System framework\" in Vector with the red card's button on the main screen. "
    )
    val restart = t("Перезагрузите телефон полностью: выключите и включите. Мягкий перезапуск не подходит.",
        "Restart the phone fully: turn it off and on. A soft restart is not enough.")
    val root = t("С временным root после перезагрузки получите его снова.", "With a temporary root, get it again after the restart.")
    AlertDialog(
        onDismissRequest = { if (left == 0) onDone() },
        properties = DialogProperties(dismissOnBackPress = left == 0, dismissOnClickOutside = left == 0),
        icon = { Icon(Icons.Rounded.RestartAlt, null) },
        title = { Text(t("Нужна полная перезагрузка", "A full restart is needed")) },
        text = { Text("$what\n\n$access$restart\n\n$root") },
        confirmButton = {
            val understood = t("Понятно", "Got it")
            TextButton(onDone, enabled = left == 0) { Text(if (left > 0) "$understood · $left" else understood) }
        }
    )
}
