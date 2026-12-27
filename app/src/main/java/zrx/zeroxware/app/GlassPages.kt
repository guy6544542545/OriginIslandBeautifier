package zrx.zeroxware.app

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Notifications
import zrx.zeroxware.glass.AppleTheme
import zrx.zeroxware.glass.GlassMotion
import zrx.zeroxware.glass.GlassSettings
import zrx.zeroxware.glass.GlassShader
import zrx.zeroxware.icons.IconLook

/** The glass of the shell. */
internal object GlassPages {
    private fun highlights(values: Values) = values.on(GlassSettings.HIGHLIGHTS, true)

    /** The glass is iOS's ([GlassShader]), not vivo's. */
    fun apple(values: Values) = values.on(GlassShader.SETTING)

    private val APPLE_THEMES = listOf(
        Choice("0", Txt("Прозрачная", "Clear")), Choice("1", Txt("Светлая", "Light")), Choice("2", Txt("Тёмная", "Dark"))
    )

    /** iOS's glass of the shell: a theme, a transparency for each theme and a tint, the system's or the home screen's own. */
    fun appleLook(themeKey: String, clarityKeys: List<String>, tintKey: String, strengthKey: String, visible: (Values) -> Boolean): Array<Option> = (
        listOf<Option>(ChoiceOption(themeKey, Txt("Тема", "Theme"), null, "0", APPLE_THEMES, visible = visible)) +
            AppleTheme.entries.map { theme ->
                SliderOption(clarityKeys[theme.ordinal], Txt("Прозрачность", "Transparency"), theme.clarity, 0..100, "%",
                    visible = { visible(it) && it.int(themeKey, 0) == theme.ordinal },
                    ends = Txt("Плотное", "Dense") to Txt("Прозрачное", "Clear"))
            } +
            TintOption(tintKey, Txt("Оттенок", "Tint"), visible = visible) +
            SliderOption(strengthKey, Txt("Сила оттенка", "Tint strength"), 40, 0..100, "%",
                visible = { visible(it) && it.int(tintKey, 0) != 0 },
                ends = Txt("Едва заметно", "Faint") to Txt("Насыщенно", "Rich"))
        ).toTypedArray()

    val section = Section(Icons.Rounded.BlurOn, Page(
        "glass", Txt("Стекло", "Glass"), Txt("OriginOS или iOS, цвет, материал, блики", "OriginOS or iOS, colour, material, highlights"),
        header = "glass_preview",
        tabs = true,
        groups = listOf(
            Group(
                Txt("Вид", "Kind"),
                listOf(
                    ChoiceOption(
                        GlassShader.SETTING, Txt("Стекло", "Glass"), null, "0",
                        listOf(Choice("0", Txt("OriginOS", "OriginOS")), Choice("1", Txt("iOS", "iOS"))), Restart.LAUNCHER,
                        restartToo = Restart.SYSTEMUI,
                        help = Txt(
                            "OriginOS — стекло vivo как есть. iOS — линза, кайма и блики iOS 26 в лаунчере и SystemUI, под пальцем " +
                                "стекло прогибается; шторка и рабочий стол — одно стекло с темой ниже. «Преломление» и «Ширина изгиба» " +
                                "меняют обе линзы.",
                            "OriginOS: vivo's glass as it is. iOS: the lens, fringes and highlights of iOS 26 in the launcher and " +
                                "SystemUI, giving under a finger; the shade and the home screen wear one glass with the theme below. " +
                                "Refraction and Bend width change either lens."
                        )
                    ),
                    SwitchOption(
                        GlassShader.SETTING_ORIGIN_FRINGE, Txt("Хроматические аберрации", "Chromatic aberration"),
                        Txt("Радужная кайма по краю стекла", "A rainbow along the glass's edge"), restart = Restart.LAUNCHER,
                        restartToo = Restart.SYSTEMUI, visible = { !apple(it) },
                        help = Txt(
                            "Стекло vivo остаётся прежним, только по всему краю, где оно преломляет фон, идёт цветная кайма: красный " +
                                "изнутри, фиолетовый снаружи. Видна, когда фон за стеклом не слишком размыт.",
                            "vivo's glass stays as it is, with a colour fringe all round the edge where it bends the backdrop: red " +
                                "inside, violet outside. It shows when the backdrop is not too blurred."
                        )
                    ),
                    *appleLook(
                        GlassSettings.APPLE_THEME, GlassSettings.APPLE_CLARITY, GlassSettings.APPLE_TINT, GlassSettings.APPLE_TINT_STRENGTH,
                        ::apple
                    ),
                    SliderOption(
                        GlassSettings.FRINGE, Txt("Аберрации", "Colour fringes"), 100, 0..300, "%", visible = ::apple,
                        ends = Txt("Нет", "None") to Txt("Радуга", "Rainbow"),
                        help = Txt(
                            "Радужная кайма по краю. Видна, когда фон за стеклом не слишком размыт.",
                            "The rainbow at the edge. It shows when the backdrop is not too blurred."
                        )
                    ),
                    SliderOption(
                        GlassSettings.BACKDROP_TONE, Txt("Тон по фону", "Tone from the backdrop"), 100, 0..200, "%", visible = ::apple,
                        ends = Txt("Как у vivo", "As vivo") to Txt("Сильнее", "Stronger"),
                        help = Txt(
                            "Как в iOS: стекло меню и панелей ближе к серому, над тёмным светлее, над светлым темнее.",
                            "As on iOS: menus and panels move towards a middle grey, lighter over dark and darker over light."
                        )
                    )
                ),
                Txt(
                    "Тема, прозрачность и оттенок iOS — для шторки, а пока в «Значках» включено «Как в системе», и для рабочего стола. " +
                        "Меняются сразу.",
                    "iOS's theme, transparency and tint are the shade's and, while Icons keeps «As the system» on, the home screen's. " +
                        "They apply live."
                )
            ),
            Group(
                Txt("Цвет", "Colour"),
                listOf(
                    TintOption(GlassSettings.TINT, Txt("Оттенок", "Tint")),
                    SliderOption(
                        GlassSettings.TINT_STRENGTH, Txt("Сила оттенка", "Tint strength"), 40, 0..100, "%",
                        visible = { it.int(GlassSettings.TINT, 0) != 0 },
                        help = Txt(
                            "Оттенок меняет только цвет стекла, яркость остаётся прежней.",
                            "The tint changes only the colour; the glass keeps its brightness."
                        )
                    ),
                    SliderOption(
                        GlassSettings.TONE, Txt("Тон", "Tone"), 0, -100..100, ends = Txt("Темнее", "Darker") to Txt("Светлее", "Lighter")
                    ),
                    SliderOption(
                        GlassSettings.SATURATION, Txt("Цвета за стеклом", "Colours behind"), 100, 0..200, "%",
                        help = Txt(
                            "Насколько цветными выглядят обои и приложения сквозь стекло.",
                            "How colourful the wallpaper and apps look through the glass."
                        )
                    )
                ),
                Txt(
                    "Со стеклом iOS шторка и рабочий стол берут цвет из «Вида», остальное стекло — отсюда.",
                    "With iOS glass the shade and the home screen take their colour from Kind, the rest of the glass from here."
                )
            ),
            Group(Txt("Материал", "Material"), listOf(
                SliderOption(
                    GlassSettings.BLUR, Txt("Размытие", "Blur"), 100, 0..200, "%",
                    help = Txt(
                        "Насколько размыто то, что за стеклом. Со стеклом iOS ниже половины не опускается: дальше у vivo за стеклом " +
                            "видна сетка.",
                        "How blurred things behind the glass are. With iOS glass it stops at half: below that vivo shows a grid behind " +
                            "the glass."
                    )
                ),
                SliderOption(
                    GlassSettings.FROST, Txt("Матовость", "Frost"), 100, 0..300, "%",
                    help = Txt("Плотность стекла: прозрачное, как в iOS 26, или молочное.", "Density: clear like iOS 26, or milky.")
                ),
                SliderOption(
                    GlassSettings.REFRACTION, Txt("Преломление", "Refraction"), 100, 0..250, "%",
                    help = Txt(
                        "Насколько сильно стекло искажает фон у краёв, как линза.",
                        "How strongly the edges bend the backdrop, like a lens."
                    )
                ),
                SliderOption(
                    GlassSettings.LIQUID, Txt("Ширина изгиба", "Bend width"), 100, 25..250, "%",
                    help = Txt(
                        "Как далеко от края идёт изгиб: узкая кромка или «жидкая» капля.",
                        "How far in from the edge the bend reaches: a thin rim or a liquid drop."
                    )
                )
            )),
            Group(Txt("Блики", "Highlights"), listOf(
                SwitchOption(
                    GlassSettings.HIGHLIGHTS, Txt("Блики", "Highlights"),
                    Txt("Светлая кромка по краю стекла", "The light edge of the glass"), default = true
                ),
                SwitchOption(
                    GlassMotion.SETTING, Txt("Блики от наклона", "Highlights follow tilt"),
                    Txt("Кромка поворачивается, как в iOS 26", "The edge turns, as in iOS 26"), visible = ::highlights
                ),
                SliderOption(GlassSettings.STROKE_WIDTH, Txt("Толщина", "Thickness"), 100, 50..400, "%", visible = ::highlights),
                SliderOption(GlassSettings.STROKE_ALPHA, Txt("Яркость", "Brightness"), 100, 0..300, "%", visible = ::highlights)
            )),
            Group(Txt("Где", "Where"), listOf(
                ShortcutOption(
                    FeatureCatalog.ICONS, IconLook.FOCUS + IconLook.GLASS, Txt("Значки", "Icons"), Txt("Рабочий стол", "Home screen")
                ),
                ShortcutOption("desktop", Keys.GLASS_WIDGETS, Txt("Виджеты", "Widgets"), Txt("Рабочий стол", "Home screen")),
                ShortcutOption("notification_glass", null, Txt("Уведомления", "Notifications"), Txt("Шторка", "Shade"))
            ))
        )
    ))
}
