package zrx.zeroxware.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import zrx.zeroxware.BuildConfig

private const val FORUM_THREAD = "https://forum.zeroxware.cc/threads/20"

private fun Context.openUrl(url: String) {
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
internal fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    ListScreen(t("О приложении", "About"), onBack) {
        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Wordmark()
                Text("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · vivo X300 · OriginOS 7", Modifier.padding(top = 8.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { InfoRow(t("Автор", "Author"), "ZeroX", Icons.Rounded.Person, Place(0, 2)) }
        item {
            InfoRow(t("Источник", "Source"), t("zeroxware.cc или личные сообщения автору в Telegram. Других источников модуля нет",
                "zeroxware.cc or a direct message to the author on Telegram. The module has no other sources"), Icons.Rounded.Verified, Place(1, 2))
        }
        item { Spacer(Modifier.height(16.dp)) }
        val links = listOf(
            Triple(t("Тред на форуме", "Forum thread"), "forum.zeroxware.cc", Icons.Rounded.Forum) to FORUM_THREAD,
            Triple("Telegram", "@ProjectEVA02", Icons.AutoMirrored.Rounded.Send) to "https://t.me/ProjectEVA02",
            Triple("GitHub", t("0xPROSTO, исходный код под GPLv3", "0xPROSTO, source code under GPLv3"), Icons.Rounded.Code) to
                "https://github.com/0xPROSTO"
        )
        links.forEachIndexed { i, (texts, url) ->
            item {
                LinkRow(texts.first, texts.second, Place(i, links.size), texts.third,
                    trailing = { RowMark(Icons.AutoMirrored.Rounded.OpenInNew) }) { context.openUrl(url) }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
        item { LicensesRow(Place.ALONE) }
    }
}

@Composable
internal fun InfoRow(title: String, text: String, icon: ImageVector, place: Place) = Segment(place) {
    Row(Modifier.heightIn(min = 72.dp).padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon)
        Column(Modifier.padding(start = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The app's name in full, as wide as the page allows. */
@Composable
internal fun Wordmark() = ProvideTextStyle(MaterialTheme.typography.displaySmall) { GlitchTitle("PrismOrigin") }
