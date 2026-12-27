package zrx.zeroxware.app

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import kotlin.math.roundToInt
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.icons.FluxIcons
import zrx.zeroxware.icons.FluxOutline
import zrx.zeroxware.icons.IconLook
import zrx.zeroxware.icons.IconLooksBlock
import zrx.zeroxware.icons.ThemedIcons
import zrx.zeroxware.island.BluetoothIsland
import zrx.zeroxware.island.ProgressExclusions
import zrx.zeroxware.system.KeyCalibrationActivity

/** The rows the catalog leaves to the screen. */
@Composable
internal fun SettingBlock(option: BlockOption, place: Place, flash: Boolean, state: UiState, model: MainViewModel) {
    val values = state.values
    when (option.key) {
        "icon_looks" -> IconLooksBlock(state, model, flash)
        "vivo_icon_style" -> VivoIconStyleRow(option.title.toString(), place, flash)
        "glass_art" -> ChoiceRow(option.title.toString(), null, listOf(t("Исходные", "Original"), t("Тематические", "Themed")),
            if (IconLook.glassGlyph(values)) 1 else 0, place, flash = flash) { model.setGlassGlyph(it == 1) }
        "aosp_colour" -> Segment(place, flash) {
            TintBlock(t("Цвет", "Colour"), state.icons.aospTint ?: 0) { colour -> model.setAospTint(colour.takeIf { it != 0 }) }
        }
        "aosp_size" -> SliderRow(
            t("Размер глифа", "Glyph size"), (state.icons.aospScale * 100).roundToInt(), 100, ThemedIcons.SCALES, ThemedIcons.SCALES_TYPED, "%",
            place, flash = flash
        ) { model.setAospScale(it / 100f) }
        "aosp_invert" -> SwitchRow(
            t("Инверсия", "Invert"), t("Тёмная подложка и светлый глиф", "Dark plate and light glyph"),
            state.icons.aospInverted, place, flash = flash, onChange = model::setAospInverted
        )
        "pack_recolor" -> SwitchRow(
            option.title.toString(), t("Средним цветом набора", "In the pack's average colour"),
            state.icons.autoRecolor, place, flash = flash, onChange = model::setAutoRecolor
        )
        "pack_background" -> SwitchRow(
            option.title.toString(), t("На iconmask.png набора", "With the pack's iconmask.png"),
            state.icons.replaceIconBackground, place, flash = flash, onChange = model::setReplaceIconBackground
        )
        "predictive_back" -> SwitchRow(
            option.title.toString(), t("Видно, куда вернётесь", "You see where you will return"),
            state.predictiveBack, place, flash = flash, onChange = model::setPredictiveBack
        )
        "pop_out_editor" -> PopOutEditorRow(place, flash, model)
        "about_banner" -> Segment(place, flash) { AboutBannerBlock(values, model) }
        "about_specs" -> Segment(place, flash) { AboutSpecsBlock(values, model) }
        "flux_colors" -> Segment(place, flash) {
            FluxColors(values.int(FluxIcons.SETTING_COLOR, 0)) { model.set(IconPages.FLUX_COLOR, it.toString()) }
        }
        "flux_shapes" -> Segment(place, flash) {
            FluxShapes(values.text(FluxIcons.SETTING_SHAPE, FluxOutline.DEFAULT), values.int(FluxIcons.SETTING_RADIUS, FluxOutline.RADIUS_DEFAULT)) {
                model.set(IconPages.FLUX_SHAPE, it)
            }
        }
        "progress_exclusions" -> Segment(place, flash) { ProgressExclusionsBlock(values) { model.setRaw(ProgressExclusions.SETTING, it) } }
        "bluetooth_devices" -> Segment(place, flash) { BluetoothDevicesBlock(values) { model.setRaw(BluetoothIsland.SETTING_EXCLUDED, it) } }
    }
}

@Composable
private fun VivoIconStyleRow(title: String, place: Place, flash: Boolean) {
    val context = LocalContext.current
    LinkRow(
        title, t("Форма и размер, настройки рабочего стола", "Shape and size, home screen settings"), place, flash = flash,
        trailing = { RowMark(Icons.AutoMirrored.Rounded.OpenInNew) }
    ) {
        val settings = Intent().setClassName(HookRouter.LAUNCHER, "${HookRouter.LAUNCHER}.settings.iconstyle.IconStyleDeformSetting")
        runCatching { context.startActivity(settings) }
    }
}

@Composable
private fun PopOutEditorRow(place: Place, flash: Boolean, model: MainViewModel) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { model.refreshValues() }
    LinkRow(t("Настроить на экране", "Edit on screen"), t("Поставьте метки напротив кнопок", "Set the markers opposite the keys"),
        place, flash = flash, trailing = { Chevron() }) { launcher.launch(Intent(context, KeyCalibrationActivity::class.java)) }
}
