package zrx.zeroxware.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import zrx.zeroxware.BuildConfig

/** The app's own settings: its look, the module's access, backup. */
@Composable
internal fun AppScreen(state: UiState, model: MainViewModel, onBack: () -> Unit, open: (String) -> Unit) {
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(model::exportSettings)
    }
    var loaded by rememberSaveable { mutableStateOf<Uri?>(null) }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> loaded = uri }
    loaded?.let { uri ->
        AlertDialog(
            onDismissRequest = { loaded = null },
            title = { Text(t("Заменить настройки?", "Replace the settings?")) },
            text = {
                Text(t("Значения из файла перезапишут текущие. Отменить нельзя — сначала сделайте экспорт.",
                    "The file's values replace the current ones. There is no undo: export first."))
            },
            confirmButton = { TextButton({
                loaded = null
                model.importSettings(uri)
            }) { Text(t("Заменить", "Replace")) } },
            dismissButton = { TextButton({ loaded = null }) { Text(t("Отмена", "Cancel")) } }
        )
    }
    ListScreen(t("Приложение", "App"), onBack) {
        item { SectionLabel(t("Вид", "Look"), first = true) }
        item {
            ChoiceRow(
                t("Тема", "Theme"), null, listOf(t("Системная", "System"), t("Тёмная", "Dark"), t("Светлая", "Light")),
                state.appThemeMode, Place(0, 4), onSelect = model::setAppThemeMode
            )
        }
        item {
            SwitchRow(
                t("Цвета обоев", "Wallpaper colours"), t("Вместо палитры ZeroXWare", "Instead of ZeroXWare's palette"),
                state.monetColors, Place(1, 4), onChange = model::setMonetColors
            )
        }
        item {
            SliderRow(
                t("Масштаб интерфейса", "Interface scale"), state.uiScale.toInt(), 100, UI_SCALES, UI_SCALES_TYPED, "%", Place(2, 4), live = false
            ) { model.setUiScale(it.toFloat()) }
        }
        item {
            ChoiceRow(t("Язык", "Language"), null, listOf("Русский", "English"), if (state.language == AppLanguage.RUSSIAN) 0 else 1, Place(3, 4)) {
                model.setLanguage(if (it == 0) AppLanguage.RUSSIAN else AppLanguage.ENGLISH)
            }
        }
        item { SectionLabel(t("Модуль", "Module")) }
        item {
            LinkRow(t("Доступ root", "Root access"), rootAccess(state), Place(0, 3), trailing = { RowMark(Icons.Rounded.Refresh) }) {
                model.checkRoot()
            }
        }
        item {
            LinkRow(t("Доступ Vector", "Vector access"), vectorAccess(state), Place(1, 3), trailing = { RowMark(Icons.Rounded.Refresh) }) {
                model.requestVectorScope()
            }
        }
        item {
            LinkRow(
                t("Состояние хуков", "Hook status"), t("Что работает и что сломала прошивка", "What works and what a firmware broke"),
                Place(2, 3), trailing = { Chevron() }
            ) { open(Routes.HOOKS) }
        }
        item { SectionLabel(t("Резервная копия", "Backup")) }
        item {
            LinkRow(
                t("Экспорт", "Export"), t("Все настройки в один файл", "Every setting in one file"),
                Place(0, 2), trailing = { RowMark(Icons.Rounded.Upload) }
            ) {
                save.launch("zeroxware-${SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())}.json")
            }
        }
        item {
            LinkRow(
                t("Импорт", "Import"), t("Из сохранённого файла", "From a saved file"),
                Place(1, 2), trailing = { RowMark(Icons.Rounded.Download) }
            ) {
                load.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
        item {
            val version = "ZeroXWare ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
            LinkRow(t("О приложении", "About"), version, Place.ALONE, trailing = { Chevron() }) { open(Routes.ABOUT) }
        }
    }
}

private fun rootAccess(state: UiState): String = when (state.root) {
    true -> t("Выдан", "Granted")
    false -> t("Нет, нажмите для проверки", "Denied, tap to check")
    null -> t("Проверяю…", "Checking…")
}

private fun vectorAccess(state: UiState): String = when {
    state.moduleActive == null -> t("Проверяю…", "Checking…")
    state.moduleActive == false -> t("Включите ZeroXWare в Vector", "Enable ZeroXWare in Vector")
    state.scope.problem != null -> state.scope.problem.toString()
    state.scope.complete -> t("Предоставлен", "Granted")
    else -> t("Не хватает: ", "Missing: ") + state.scope.missing.joinToString()
}
