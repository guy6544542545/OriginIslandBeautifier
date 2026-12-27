package zrx.zeroxware.app

import androidx.compose.material.icons.Icons
import zrx.zeroxware.glass.GlassSettings
import zrx.zeroxware.icons.FluxIcons
import zrx.zeroxware.icons.FluxOutline
import zrx.zeroxware.icons.FluxPalette
import zrx.zeroxware.icons.IconLook
import zrx.zeroxware.icons.ThemedIcons

/** The page of the icons' looks. */
internal object IconPages {
    private fun ownHomeGlass(values: Values) = GlassPages.apple(values) && !values.on(GlassSettings.ICON_SYNC, true)

    /** The Flux colour, written by the swatch row ("flux_colors") rather than shown itself. */
    val FLUX_COLOR = ChoiceOption(
        FluxIcons.SETTING_COLOR, Txt("Цвет", "Colour"), null, "0",
        (0 until FluxPalette.COUNT).map { Choice(it.toString(), Txt("$it", "$it")) }, Restart.LAUNCHER, visible = { false }
    )
    /** The Flux shape, written by the row of shapes ("flux_shapes"): six names do not fit a segmented row. */
    val FLUX_SHAPE = ChoiceOption(
        FluxIcons.SETTING_SHAPE, Txt("Форма", "Shape"), null, FluxOutline.DEFAULT, FluxOutline.ALL.map { Choice(it, Txt(it, it)) },
        Restart.LAUNCHER, visible = { false }
    )

    private fun glyphSize(visible: (Values) -> Boolean = { true }) =
        SliderOption(
            Keys.MONET_SCALE, Txt("Размер глифа", "Glyph size"), 100, ThemedIcons.SCALES, "%", Restart.LAUNCHER,
            typed = ThemedIcons.SCALES_TYPED, visible = visible
        )

    /** Every look of the icons on one page: the looks themselves, then what the shown one has to set. */
    val page = Page(
        FeatureCatalog.ICONS, Txt("Значки", "Icons"), Txt("Системные, стекло, Flux, AOSP", "System, glass, Flux, AOSP"),
        groups = listOf(
            Group(null, listOf(BlockOption("icon_looks", Txt("Вид значков", "Icon look")))),
            Group(null, listOf(BlockOption("vivo_icon_style", Txt("Стиль значков vivo", "vivo icon style"))), look = IconLook.SYSTEM),
            Group(null, listOf(glyphSize()), look = IconLook.THEMED),
            Group(null, listOf(
                BlockOption("glass_art", Txt("Под стеклом", "Under the glass")),
                ChoiceOption(
                    ThemedIcons.SETTING_GLASS_GLYPH, Txt("Глифы", "Glyphs"), null, "0",
                    listOf(
                        Choice("0", Txt("Тематические", "Themed")), Choice("1", Txt("Как во Flux", "Like Flux")),
                        Choice("2", Txt("Как в iOS", "Like iOS"))
                    ),
                    Restart.LAUNCHER, visible = IconLook::glassGlyph,
                    help = Txt(
                        "Тематические — монохромный слой значка, у многих приложений это контур. Как во Flux — залитые логотипы " +
                            "OxygenOS 16, а где их нет, логотип приложения в тонах белого. Как в iOS — значок приложения целиком, как " +
                            "на прозрачных значках iOS 26: логотип там же и того же размера, в оттенках белого, у многоцветного свой " +
                            "для каждой части. Значки-картинки (игры, фото) — тематическим глифом.",
                        "Themed: the icon's monochrome layer, an outline for many apps. Like Flux: OxygenOS 16's filled logos, and " +
                            "where it has none the app's logo in shades of white. Like iOS: the app's whole icon, as iOS 26's clear " +
                            "icons show it: the logo where and as large as it is, in shades of white, a many-coloured one with a shade " +
                            "for each part. Picture icons (games, photos) take the themed glyph."
                    )
                ),
                glyphSize(IconLook::glassGlyph),
                SwitchOption(
                    ThemedIcons.SETTING_THEMED_GLASS_TONES, Txt("Оттенки глифа", "Glyph shades"),
                    Txt("Прозрачность частей логотипа", "Parts of a logo keep their opacity"), restart = Restart.LAUNCHER,
                    visible = { IconLook.glassGlyph(it) && it.int(ThemedIcons.SETTING_GLASS_GLYPH, 0) == 0 }
                ),
                SwitchOption(
                    ThemedIcons.SETTING_THEMED_GLASS_FOLDERS, Txt("Стекло в папках", "Glass in folders"),
                    Txt("И под маленькими значками", "Under the small icons too"), restart = Restart.LAUNCHER
                ),
                SwitchOption(
                    Keys.GLASS_DOCK_DIM, Txt("Тёмный док", "Darker dock"),
                    Txt("Стекло значков в доке темнее", "Darker glass on dock icons"), restart = Restart.LAUNCHER
                )
            ), look = IconLook.GLASS),
            Group(
                null,
                listOf(
                    BlockOption("flux_colors", Txt("Цвет Flux", "Flux colour")),
                    FLUX_COLOR,
                    BlockOption("flux_shapes", Txt("Форма Flux", "Flux shape")),
                    FLUX_SHAPE,
                    SliderOption(
                        FluxIcons.SETTING_RADIUS, Txt("Скругление", "Corner radius"), FluxOutline.RADIUS_DEFAULT, FluxOutline.RADII, "",
                        Restart.LAUNCHER, typed = FluxOutline.RADII_TYPED,
                        visible = { it.text(FluxIcons.SETTING_SHAPE, FluxOutline.DEFAULT) == FluxOutline.SQUARE }
                    ),
                    SliderOption(
                        FluxIcons.SETTING_SIZE, Txt("Размер значков", "Icon size"), FluxIcons.SIZE_DEFAULT, FluxIcons.SIZES, "",
                        Restart.LAUNCHER, typed = FluxIcons.SIZES_TYPED,
                        help = Txt("Шкала OnePlus: 56 — как значки vivo.", "OnePlus's scale: 56 is as large as vivo's icons.")
                    )
                ),
                Txt(
                    "Новые цвета обоев применятся, когда вы уйдёте с рабочего стола.",
                    "New wallpaper colours apply once you leave the home screen."
                ),
                IconLook.FLUX
            ),
            Group(
                null,
                listOf(
                    BlockOption("aosp_colour", Txt("Цвет AOSP", "AOSP colour")),
                    BlockOption("aosp_size", Txt("Размер глифа AOSP", "AOSP glyph size")),
                    BlockOption("aosp_invert", Txt("Инверсия AOSP", "Invert AOSP"))
                ),
                Txt(
                    "Значки рисуются один раз: поставили приложение или сменили цвет — нажмите «Обновить». Нужна любая тема, " +
                        "применённая в «Темах» vivo.",
                    "Icons are drawn once: after installing an app or changing the colour tap Redraw. Needs any theme applied in vivo's " +
                        "Themes."
                ),
                IconLook.AOSP
            ),
            Group(null, listOf(
                BlockOption("pack_recolor", Txt("Докрашивать недостающие", "Colour missing icons")),
                BlockOption("pack_background", Txt("Заменять подложки", "Replace backgrounds"))
            ), look = IconLook.PACK),
            // Whatever the icons look like, iOS's glass of the folders, the dock and the widgets is set here too.
            Group(
                Txt("Стекло значков", "Icon glass"),
                listOf(
                    SwitchOption(
                        GlassSettings.ICON_SYNC, Txt("Как в системе", "As the system"),
                        Txt("Тема и оттенок из «Стекла»", "Theme and tint from Glass"), default = true, visible = GlassPages::apple,
                        help = Txt(
                            "Как в iOS, у значков, папок, дока и виджетов одно стекло. Включено — оно такое же, как у шторки; выключено " +
                                "— своя тема, прозрачность и оттенок ниже.",
                            "As on iOS, icons, folders, the dock and widgets share one glass. On, it is the shade's; off, it has its " +
                                "own theme, transparency and tint below."
                        )
                    ),
                    *GlassPages.appleLook(
                        GlassSettings.ICON_THEME, GlassSettings.ICON_CLARITY, GlassSettings.ICON_TINT, GlassSettings.ICON_TINT_STRENGTH,
                        ::ownHomeGlass
                    )
                ),
                Txt(
                    "Для стекла iOS: значки, папки, док и виджеты. Меняется сразу.",
                    "For iOS glass: icons, folders, the dock and widgets. Applies live."
                )
            )
        )
    )
}
