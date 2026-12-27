package zrx.zeroxware.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import zrx.zeroxware.core.HookStatus

/** What the hooked processes say of themselves, read when the screen opens. */
@Composable
internal fun HooksScreen(state: UiState, model: MainViewModel, onBack: () -> Unit) {
    LaunchedEffect(Unit) { model.loadHookStatus() }
    val status = state.hookStatus
    ListScreen(t("Состояние хуков", "Hook status"), onBack) {
        when {
            state.hookStatusLoading || status == null -> item {
                Column(Modifier.fillMaxWidth().padding(top = 96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Text(
                        t("Читаю журналы процессов…", "Reading process logs…"), Modifier.padding(top = 16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            else -> {
                item {
                    LinkRow(
                        when {
                            status.error != null -> t("Журналы не прочитаны", "The logs could not be read")
                            status.processes.isEmpty() -> t("Журналов нет", "No logs yet")
                            status.problemCount == 0 -> t("Проблем нет", "No problems")
                            else -> t("Функций с проблемами: ${status.problemCount}", "Features with problems: ${status.problemCount}")
                        },
                        status.error ?: t("Процессов: ${status.processes.size}", "Processes: ${status.processes.size}"),
                        Place.ALONE, Icons.Rounded.MonitorHeart, trailing = { RowMark(Icons.Rounded.Refresh) }
                    ) { model.loadHookStatus() }
                }
                status.processes.forEach { process ->
                    item(key = process.packageName + process.pid) { HookProcess(process) }
                }
            }
        }
    }
}

/** A hooked process and its features; problems first, each with its last messages. */
@Composable
private fun HookProcess(process: HookStatus.ProcessStatus) {
    val c = MaterialTheme.colorScheme
    Column {
        SectionLabel(process.packageName)
        Segment(Place.ALONE) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (process.alive) "pid ${process.pid}" else t("Процесс перезапущен", "The process has restarted"),
                    style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant
                )
                process.features.forEach { HookFeature(it) }
            }
        }
    }
}

@Composable
private fun HookFeature(feature: HookStatus.FeatureStatus) {
    val c = MaterialTheme.colorScheme
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (feature.ok) Icons.Rounded.Check else Icons.Rounded.PriorityHigh,
                if (feature.ok) t("Работает", "Works") else t("Проблема", "Problem"),
                Modifier.size(16.dp), tint = if (feature.ok) c.primary else c.error
            )
            Spacer(Modifier.width(8.dp))
            Text(
                feature.name, Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text(
                t("хуков ${feature.registered} · сработало ${feature.applied}", "${feature.registered} hooks · ${feature.applied} applied"),
                style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant
            )
        }
        feature.problems.forEach { HookMessage(it, c.error, 3) }
        feature.notes.forEach { HookMessage(it, c.onSurfaceVariant, 2) }
    }
}

@Composable
private fun HookMessage(text: String, color: Color, lines: Int) = Text(
    text, Modifier.padding(start = 24.dp, top = 2.dp),
    style = MaterialTheme.typography.bodySmall, color = color, maxLines = lines, overflow = TextOverflow.Ellipsis
)
