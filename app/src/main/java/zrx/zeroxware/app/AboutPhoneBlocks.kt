package zrx.zeroxware.app

import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.widget.ImageView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import zrx.zeroxware.systemapps.AboutBannerPicture
import zrx.zeroxware.systemapps.AboutSpecs

/** Own texts for the About phone spec rows; an empty field keeps vivo's. */
@Composable
internal fun AboutSpecsBlock(values: Values, model: MainViewModel) {
    val saved = AboutSpecs.rows.associate { it.key to (AboutSpecs.decode(values[it.key]) ?: "") }
    // What is typed but not applied outlives leaving the page and turning the phone.
    val texts = saved + model.specsDraft
    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AboutSpecs.rows.forEachIndexed { i, row ->
            OutlinedTextField(texts[row.key].orEmpty(), { model.specsDraft[row.key] = it }, Modifier.fillMaxWidth(),
                label = { Text(row.title.toString()) }, placeholder = { Text(t("Как в системе", "As in the system")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = if (i < AboutSpecs.rows.lastIndex) ImeAction.Next else ImeAction.Done))
        }
        Button({ model.setAboutSpecs(texts) }, Modifier.padding(top = 4.dp).fillMaxWidth().height(48.dp), enabled = texts != saved) {
            Text(t("Применить", "Apply"))
        }
    }
}

/** Preview of the About phone banner with pick and reset buttons. */
@Composable
internal fun AboutBannerBlock(values: Values, model: MainViewModel) {
    val context = LocalContext.current
    val stamp = values.text(Keys.ABOUT_BANNER, "0")
    val custom = stamp != "0"
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(model::setAboutBanner) }
    // A drawable, not an ImageBitmap: a GIF keeps playing in the preview. Decoded off the main
    // thread: a big GIF would stall the screen while it opens.
    val picture by produceState<Drawable?>(null, stamp) {
        value = if (custom) withContext(Dispatchers.IO) { AboutBannerPicture.preview(context) } else null
    }
    Column(Modifier.fillMaxWidth().padding(12.dp)) {
        val frame = Modifier.fillMaxWidth().aspectRatio(AboutBannerPicture.WIDTH / AboutBannerPicture.HEIGHT.toFloat()).clip(RoundedCornerShape(16.dp))
        if (picture != null) AndroidView({ ImageView(it).apply { scaleType = ImageView.ScaleType.CENTER_CROP } }, frame,
            update = { view ->
                view.setImageDrawable(picture)
                (picture as? AnimatedImageDrawable)?.start()
            })
        else Box(
            frame.background(Brush.linearGradient(listOf(Color(0xFFE9A24A), Color(0xFF9A3F1E), Color(0xFF2A120B)))),
            contentAlignment = Alignment.Center
        ) {
            Text(
                if (custom) t("Картинка задана", "Picture set") else "originOS 7",
                color = Color.White, style = MaterialTheme.typography.headlineSmall
            )
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.weight(1f).height(48.dp)) {
                ButtonLabel(if (custom) t("Сменить", "Change") else t("Выбрать картинку", "Choose a picture"))
            }
            if (custom) FilledTonalButton(model::resetAboutBanner, Modifier.weight(1f).height(48.dp)) {
                ButtonLabel(t("Вернуть OriginOS", "Restore OriginOS"))
            }
        }
    }
}
