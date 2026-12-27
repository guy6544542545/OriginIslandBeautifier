package zrx.zeroxware.app

import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import zrx.zeroxware.island.BluetoothIsland
import zrx.zeroxware.island.ProgressExclusions

/** An installed app as the pickers show it. */
private class AppEntry(val packageName: String, val label: String, val icon: ImageBitmap?)

private fun loadApp(pm: PackageManager, packageName: String): AppEntry = runCatching {
    val info = pm.getApplicationInfo(packageName, 0)
    val icon = runCatching { pm.getApplicationIcon(info).toBitmap(96, 96).asImageBitmap() }.getOrNull()
    AppEntry(packageName, pm.getApplicationLabel(info).toString(), icon)
}.getOrElse { AppEntry(packageName, packageName, null) }

/** Apps with a launcher entry, by label; the picker's choices. */
private fun launchableApps(pm: PackageManager): List<AppEntry> =
    pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { it.activityInfo.packageName }.distinct()
        .map { loadApp(pm, it) }
        .sortedBy { it.label.lowercase() }

@Composable
private fun AppIcon(icon: ImageBitmap?) {
    if (icon != null) Image(icon, null, Modifier.size(36.dp).clip(CircleShape))
    else Box(Modifier.size(36.dp))
}

/**
 * The apps "Any progress" leaves alone: each with a button to bring it back, and a picker to add
 * more. [onChange] gets the new comma-separated list.
 */
@Composable
fun ProgressExclusionsBlock(values: Values, onChange: (String) -> Unit) {
    val context = LocalContext.current
    val excluded = ProgressExclusions.parse(values[ProgressExclusions.SETTING])
    val entries by produceState(emptyList<AppEntry>(), excluded) {
        value = withContext(Dispatchers.IO) { excluded.map { loadApp(context.packageManager, it) } }
    }
    var picking by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
        Text(t("Исключения", "Exceptions"), Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyLarge)
        Text(
            if (excluded.isEmpty()) t("Пока нет: в островке прогресс всех приложений", "None yet: every app's progress goes to the island")
            else t("Прогресс этих приложений остаётся обычным уведомлением", "These apps' progress stays a plain notification"),
            Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        entries.forEach { app ->
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(app.icon)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton({ onChange(ProgressExclusions.format(excluded - app.packageName)) }) {
                    Icon(Icons.Rounded.Close, t("Вернуть в островок: ${app.label}", "Back to the island: ${app.label}"))
                }
            }
        }
        FilledTonalButton({ picking = true }, Modifier.padding(start = 20.dp, top = 12.dp)) {
            Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(t("Добавить приложение", "Add an app"))
        }
    }
    if (picking) AppPickerDialog(excluded, { picking = false }) { onChange(ProgressExclusions.format(it)) }
}

/** All launchable apps with a search field; checking one adds it to [selected]. */
@Composable
private fun AppPickerDialog(selected: Set<String>, onDismiss: () -> Unit, onChange: (Set<String>) -> Unit) {
    val context = LocalContext.current
    val apps by produceState<List<AppEntry>?>(null) { value = withContext(Dispatchers.IO) { launchableApps(context.packageManager) } }
    var query by rememberSaveable { mutableStateOf("") }
    var chosen by remember { mutableStateOf(selected) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton({
            onChange(chosen)
            onDismiss()
        }) { Text(t("Готово", "Done")) } },
        dismissButton = { TextButton(onDismiss) { Text(t("Отмена", "Cancel")) } },
        title = { Text(t("Приложения без островка", "Apps kept out")) },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text(t("Поиск", "Search")) })
                Spacer(Modifier.size(8.dp))
                val list = apps
                if (list == null) Text(t("Загружаю…", "Loading…"), Modifier.padding(16.dp))
                else {
                    val q = query.trim().lowercase()
                    val shown = if (q.isEmpty()) list else list.filter { q in it.label.lowercase() || q in it.packageName.lowercase() }
                    LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        items(shown, key = { it.packageName }) { app ->
                            val on = app.packageName in chosen
                            Row(
                                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                                    .toggleable(on, role = Role.Checkbox) { chosen = if (on) chosen - app.packageName else chosen + app.packageName }
                                    .heightIn(min = 48.dp).padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AppIcon(app.icon)
                                Spacer(Modifier.width(12.dp))
                                Text(app.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Checkbox(on, null)
                            }
                        }
                    }
                }
            }
        }
    )
}

/**
 * Bluetooth devices SystemUI has seen connect, each with a switch: off keeps it out of the
 * island. [onChange] gets the new comma-separated list of excluded addresses.
 */
@Composable
fun BluetoothDevicesBlock(values: Values, onChange: (String) -> Unit) {
    val devices = BluetoothIsland.seen(values[BluetoothIsland.SETTING_SEEN])
    val excluded = ProgressExclusions.parse(values[BluetoothIsland.SETTING_EXCLUDED])
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
        Text(t("Устройства", "Devices"), Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyLarge)
        if (devices.isEmpty()) Text(
            t("Здесь появятся устройства после первого подключения", "Devices appear here after they first connect"),
            Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        devices.forEach { device ->
            val shown = device.address !in excluded
            Row(
                Modifier.fillMaxWidth()
                    .toggleable(shown, role = Role.Switch) {
                        onChange(ProgressExclusions.format(if (shown) excluded + device.address else excluded - device.address))
                    }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(device.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(device.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                RowSwitch(shown)
            }
        }
    }
}
