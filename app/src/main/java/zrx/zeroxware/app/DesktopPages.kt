package zrx.zeroxware.app

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridView
import zrx.zeroxware.applaunch.AppLaunchMotion
import zrx.zeroxware.applaunch.SearchLaunch
import zrx.zeroxware.launcher.GoogleFeed
import zrx.zeroxware.launcher.HomeDeclutter
import zrx.zeroxware.launcher.IconJiggle
import zrx.zeroxware.launcher.ShakeToFall
import zrx.zeroxware.launcher.ShortcutResize
import zrx.zeroxware.tilt.IconParallax

/** The home screen: its icons, the way apps open and what the module takes off or adds. */
internal object DesktopPages {
    private fun genie(values: Values) = values.on(AppLaunchMotion.SETTING)
    private fun genieTilts(values: Values) = genie(values) && values.int(AppLaunchMotion.SETTING_TILT, AppLaunchMotion.TILT_DEFAULT) > 0
    private fun iconTilt(values: Values) = values.on(IconParallax.SETTING)

    private val geniePage = Page(
        "genie", Txt("Джин", "Genie"), Txt("Окно вытекает из значка воронкой", "Windows pour out of their icon"),
        master = SwitchOption(AppLaunchMotion.SETTING, Txt("Джин", "Genie"), null),
        intro = Txt(
            "Окно вытекает из значка, как в ColorOS 16, а закрываясь, наклоняется в него карточкой, как в iOS.",
            "The window pours out of its icon as on ColorOS 16 and tilts back into it like a card, as on iOS."
        ),
        groups = listOf(
            Group(null, listOf(
                ChoiceOption(
                    AppLaunchMotion.SETTING_STYLE, Txt("Полёт в значок", "Flight into the icon"), null,
                    AppLaunchMotion.STYLE_DEFAULT.toString(),
                    listOf(
                        Choice(AppLaunchMotion.STYLE_V1.toString(), Txt("Прежний", "Former")),
                        Choice(AppLaunchMotion.STYLE_V2.toString(), Txt("Мягкий", "Soft"))
                    ),
                    visible = ::genie,
                    help = Txt(
                        "Прежний — как в 2.4.0: карточка держит наклон до самого значка, значок проявляется в её середине. Мягкий — " +
                            "карточка мягче летит в значок и ложится в него своим контуром.",
                        "The former is 2.4.0's: the card keeps its tilt down to the icon, which comes in at the card's middle. The soft " +
                            "one flies into the icon more softly and turns into it in its own outline."
                    )
                )
            )),
            Group(Txt("Форма", "Shape"), listOf(
                SliderOption(
                    AppLaunchMotion.SETTING_STRENGTH, Txt("Сила изгиба", "Funnel depth"), AppLaunchMotion.STRENGTH_DEFAULT,
                    AppLaunchMotion.STRENGTHS, "%", visible = ::genie,
                    help = Txt(
                        "Насколько дальний край окна обгоняет ближний к значку.",
                        "How far the window's far edge runs ahead of the edge near the icon."
                    )
                ),
                SliderOption(
                    AppLaunchMotion.SETTING_TILT, Txt("Вид закрытия", "Close look"), AppLaunchMotion.TILT_DEFAULT, AppLaunchMotion.TILTS,
                    "%", typed = AppLaunchMotion.TILTS_TYPED, visible = ::genie,
                    help = Txt(
                        "0 % — окно втягивается воронкой, как в macOS; 100 % — наклоняется карточкой с прямыми краями, как в iOS.",
                        "0 % draws the window back as a funnel, as on macOS; 100 % tilts it like a card with straight sides, as on iOS."
                    ),
                    ends = Txt("Воронка", "Funnel") to Txt("Карточка", "Card")
                ),
                SliderOption(
                    AppLaunchMotion.SETTING_PERSPECTIVE, Txt("Перспектива", "Perspective"), AppLaunchMotion.PERSPECTIVE_DEFAULT,
                    AppLaunchMotion.PERSPECTIVES, "%", visible = ::genieTilts,
                    help = Txt(
                        "Насколько содержимое закрывающегося окна сжимается к узкому краю, как у карточки, наклонённой от вас.",
                        "How much a closing window's content bunches up toward its narrow end, like a card tilted away from you."
                    )
                ),
                SliderOption(
                    AppLaunchMotion.SETTING_HOLD, Txt("Наклон у значка", "Tilt at the icon"), AppLaunchMotion.HOLD_DEFAULT,
                    AppLaunchMotion.HOLDS, "%", visible = ::genieTilts,
                    help = Txt(
                        "Сколько наклона окно сохраняет у самого значка: 0 % — выпрямляется заранее, 100 % — держит до посадки.",
                        "How much tilt the window keeps right at the icon: 0 % straightens it out early, 100 % keeps it until it lands."
                    )
                )
            )),
            Group(Txt("Жест", "Gesture"), listOf(SliderOption(
                AppLaunchMotion.SETTING_THROW, Txt("Реакция на силу свайпа", "Swipe response"), AppLaunchMotion.THROW_DEFAULT,
                AppLaunchMotion.THROWS, "%", visible = ::genie,
                help = Txt(
                    "Насколько скорость свайпа уносит окно, закрытое жестом, — открытое и ещё открывающееся: 0 % — всегда с места, 100 " +
                        "% — как у vivo, 200 % — вдвое сильнее.",
                    "How far the swipe's speed carries a window closed by the gesture, an open app and one still opening alike: 0 % " +
                        "always starts from rest, 100 % is vivo's own, 200 % twice as hard."
                )
            )))
        )
    )

    private val iconTiltPage = Page(
        "icon_tilt", Txt("Значки от наклона", "Icons follow tilt"),
        Txt("Рабочий стол и док, как в iOS 26", "Home screen and dock, as in iOS 26"),
        master = SwitchOption(IconParallax.SETTING, Txt("Значки от наклона", "Icons follow tilt"), null),
        groups = listOf(Group(null, listOf(
            SliderOption(IconParallax.SETTING_STRENGTH, Txt("Смещение значков", "Icon shift"), 100, 25..300, "%", visible = ::iconTilt),
            SwitchOption(
                IconParallax.SETTING_DOCK, Txt("Плашка дока", "Dock bar"),
                Txt("Смещается вместе со значками", "Shifts together with the icons"), visible = ::iconTilt
            ),
            SliderOption(
                IconParallax.SETTING_DOCK_STRENGTH, Txt("Смещение плашки", "Dock bar shift"), 100, 0..300, "%",
                visible = { iconTilt(it) && it.on(IconParallax.SETTING_DOCK) },
                help = Txt(
                    "Доля от смещения значков: меньше 100 % — плашка отстаёт, больше — обгоняет.",
                    "Share of the icons' shift: under 100 % the plate lags behind, over it leads."
                )
            ),
            SwitchOption(
                IconParallax.SETTING_SEARCH, Txt("Кнопка «Поиск»", "Search pill"),
                Txt("Смещается вместе со значками", "Shifts together with the icons"), visible = ::iconTilt
            )
        )))
    )

    val section = Section(Icons.Rounded.GridView, Page(
        "desktop", Txt("Рабочий стол", "Home screen"), Txt("Значки, анимации, движение, виджеты", "Icons, animations, motion, widgets"),
        groups = listOf(
            Group(Txt("Значки, ярлыки и папки", "Icons, shortcuts & folders"), listOf(
                PageOption(IconPages.page),
                SwitchOption(
                    HomeDeclutter.SETTING_SHORTCUT_BADGE, Txt("Ярлыки без значка", "Shortcuts without badge"),
                    Txt("Без значка приложения в углу", "No app icon in the corner"), restart = Restart.LAUNCHER
                ),
                SwitchOption(
                    ShortcutResize.SETTING, Txt("Размер ярлыков", "Shortcut size"),
                    Txt("1×1, 2×1, 1×2 и 2×2, как у приложений", "1×1, 2×1, 1×2 and 2×2, like apps"), restart = Restart.LAUNCHER,
                    help = Txt(
                        "Ярлыки на рабочем столе получают кнопку размера, как приложения. Большой ярлык vivo рисует из его картинки так " +
                            "же, как приложение без значков темы. Ярлык, который уже больше 1×1, остаётся большим и с выключенной " +
                            "настройкой.",
                        "Shortcuts on the home screen get the size button apps have. vivo draws a big shortcut from its own picture, " +
                            "the way it draws an app without theme icons. A shortcut already bigger than 1×1 stays big with the setting " +
                            "off."
                    )
                ),
                SwitchOption(
                    HomeDeclutter.SETTING_FOLDER_PLATE, Txt("Папки без подложки", "Folders without plate"),
                    Txt("Мини-значки в углу большой папки", "Small icons in a big folder's corner")
                )
            )),
            Group(Txt("Открытие приложений", "App launch"), listOf(
                PageOption(geniePage),
                SwitchOption(
                    SearchLaunch.SETTING, Txt("Из глобального поиска", "From global search"),
                    Txt("Открывать из значка в рекомендациях и результатах", "Open from the icon in suggestions and results"),
                    help = Txt(
                        "Нужен доступ к глобальному поиску vivo в Vector. Если джин включён, он работает и в поиске.",
                        "Allow vivo Global Search in Vector. When Genie is on, it also applies to search."
                    )
                ),
                SliderOption(
                    AppLaunchMotion.SETTING_DURATION, Txt("Длительность анимации", "Animation length"), AppLaunchMotion.DURATION_DEFAULT,
                    AppLaunchMotion.DURATIONS, "%", typed = AppLaunchMotion.DURATIONS_TYPED,
                    help = Txt(
                        "Открытие и закрытие приложений с рабочего стола, с джином и без; 100 % — как у vivo.",
                        "Opening and closing apps from the home screen, with the genie or without; 100 % is vivo's own."
                    )
                )
            )),
            Group(Txt("Движение", "Motion"), listOf(
                PageOption(iconTiltPage),
                SwitchOption(
                    IconJiggle.SETTING, Txt("Тряска значков", "Jiggling icons"),
                    Txt("При редактировании, как в iOS", "While editing, as on iOS"),
                    help = Txt(
                        "Пока рабочий стол редактируется или значок перетаскивается, значки, папки и виджеты покачиваются, каждый в " +
                            "своём ритме.",
                        "While the home screen is being edited or an icon is dragged, icons, folders and widgets rock, each to its own " +
                            "beat."
                    )
                ),
                SliderOption(
                    IconJiggle.SETTING_STRENGTH, Txt("Сила тряски", "Jiggle strength"), IconJiggle.STRENGTH_DEFAULT, IconJiggle.STRENGTHS,
                    "%", visible = { it.on(IconJiggle.SETTING) }
                ),
                SwitchOption(
                    ShakeToFall.SETTING_ENABLED, Txt("Падение значков", "Falling icons"), Txt("Встряхните телефон", "Shake the phone"),
                    help = Txt(
                        "Встряхните ещё раз или коснитесь дважды — всё вернётся на место.",
                        "Shake again or double tap to put everything back."
                    )
                )
            )),
            Group(Txt("Виджеты и экран слева", "Widgets & left screen"), listOf(
                SwitchOption(
                    Keys.GLASS_WIDGETS, Txt("Стеклянные виджеты", "Glass widgets"),
                    Txt("Кольцо заряда, дата и стрелки часов", "Battery ring, date and clock hands"), restart = Restart.LAUNCHER
                ),
                SwitchOption(
                    GoogleFeed.SETTING, Txt("Лента Google", "Google feed"),
                    Txt("Discover вместо экрана vivo", "Discover instead of vivo's screen"), restart = Restart.LAUNCHER,
                    help = Txt(
                        "Свайп вправо с первого экрана, как на Pixel. Нужно приложение Google, а экран слева должен быть включён в " +
                            "настройках рабочего стола.",
                        "Swipe right from the first page, as on a Pixel. Needs the Google app, and the left screen must be on in the " +
                            "home screen settings."
                    )
                )
            ))
        )
    ))
}
