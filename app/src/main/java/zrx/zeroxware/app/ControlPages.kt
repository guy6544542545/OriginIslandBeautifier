package zrx.zeroxware.app

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.TouchApp
import zrx.zeroxware.google.CircleSearch
import zrx.zeroxware.system.EdgeKeys
import zrx.zeroxware.system.SoftRebootSlide

/** Keys, gestures and what they open. */
internal object ControlPages {
    private fun popOut(values: Values) = values.on(EdgeKeys.SETTING_ENABLED)

    private val popOutPage = Page(
        "pop_out", Txt("Прогиб у кнопок", "Pop Out buttons"),
        Txt("Край экрана прогибается у нажатой", "The edge dents next to a pressed key"),
        master = SwitchOption(EdgeKeys.SETTING_ENABLED, Txt("Прогиб у кнопок", "Pop Out buttons"), null),
        groups = listOf(
            Group(null, listOf(
                SliderOption(
                    EdgeKeys.SETTING_DEPTH, Txt("Глубина", "Depth"), EdgeKeys.DEFAULT_DEPTH.toInt(), EdgeKeys.DEPTHS, " dp",
                    visible = ::popOut
                ),
                BlockOption("pop_out_editor", Txt("Настроить на экране", "Edit on screen"), visible = ::popOut)
            )),
            Group(Txt("Положение от верха экрана", "Position from the top"), listOf(
                SliderOption(
                    EdgeKeys.SPOTS[0].position, Txt("Громкость вверх", "Volume up"), EdgeKeys.SPOTS[0].defaultPx,
                    0..EdgeKeys.MAX_POSITION_PX, " px", visible = ::popOut
                ),
                SliderOption(
                    EdgeKeys.SPOTS[1].position, Txt("Громкость вниз", "Volume down"), EdgeKeys.SPOTS[1].defaultPx,
                    0..EdgeKeys.MAX_POSITION_PX, " px", visible = ::popOut
                ),
                SliderOption(
                    EdgeKeys.SPOTS[2].position, Txt("Питание", "Power"), EdgeKeys.SPOTS[2].defaultPx, 0..EdgeKeys.MAX_POSITION_PX, " px",
                    visible = ::popOut
                )
            ))
        )
    )

    private val circleSearchPage = Page(
        "circle_search", Txt("Circle to Search", "Circle to Search"),
        Txt("Поиск Google по удержанию полосы жестов", "Google search on a gesture bar hold"),
        master = SwitchOption(
            CircleSearch.SETTING, Txt("Circle to Search", "Circle to Search"), Txt("Удержание полосы жестов", "Hold the gesture bar")
        ),
        intro = Txt(
            "Удержание середины полосы жестов (0,4 с, до лёгкой вибрации) открывает Circle to Search приложения Google — как на " +
                "глобальных vivo, и со скрытой полосой тоже. Поиск vivo на этом жесте больше не открывается. Нужно приложение Google. В " +
                "Vector отметьте «Системный фреймворк» и Google. Служба поиска живёт в системном сервере: он берёт модуль, его новую " +
                "версию и новую отметку только при загрузке телефона.",
            "Holding the middle of the gesture bar (0.4 s, until a light buzz) opens the Google app's Circle to Search, as on global " +
                "vivo phones, with the bar hidden too. vivo's own search no longer opens on this gesture. Needs the Google app. In " +
                "Vector tick System Framework and Google. The search service lives in the system server, which takes the module, a new " +
                "version of it and a new tick only when the phone boots."
        ),
        groups = listOf(Group(
            null,
            listOf(SwitchOption(
                CircleSearch.SETTING_PIXEL, Txt("Google видит Pixel", "Google sees a Pixel"),
                Txt("Модель Pixel 9 Pro для приложения Google", "A Pixel 9 Pro's make and model for the Google app"), default = true,
                visible = { it.on(CircleSearch.SETTING) },
                help = Txt(
                    "Google включает Circle to Search на своих серверах не для всех телефонов. С этим переключателем приложение Google " +
                        "(и только оно) видит производителя и модель Pixel 9 Pro. Если удержание вибрирует, а поиск не открывается, " +
                        "остановите Google в настройках приложений и попробуйте снова; иногда помогает очистка его данных.",
                    "Google turns Circle to Search on per phone on its servers. With this switch the Google app (and only it) sees a " +
                        "Pixel 9 Pro's make and model. If the hold buzzes but no search opens, force-stop Google in the app settings " +
                        "and try again; clearing its data sometimes helps."
                )
            )),
            Txt(
                "Live-перевод: в Circle to Search нажмите «Перевести», затем кнопку перевода при прокрутке (Scroll and translate) — " +
                    "перевод идёт дальше, пока вы листаете и переключаете приложения. Захват экрана и право рисовать перевод поверх " +
                    "приложений даёт сам Android, а модуль показывает Google телефон с Circle to Search и live-переводом; кнопку Google " +
                    "включает своими флагами, поэтому она может появиться не сразу.",
                "Live translation: in Circle to Search tap Translate, then Scroll and translate; it keeps translating as you scroll and " +
                    "switch apps. Android itself gives the screen capture and the right to draw the translation over apps, and the " +
                    "module shows Google a phone with Circle to Search and live translation; Google turns the button on with its own " +
                    "flags, so it may take a while to show."
            )
        ))
    )

    val section = Section(Icons.Rounded.TouchApp, Page(
        "controls", Txt("Кнопки и жесты", "Buttons & gestures"),
        Txt("Жест «назад», Circle to Search, кнопки, панели AOSP", "Back gesture, Circle to Search, keys, AOSP panels"),
        groups = listOf(
            Group(Txt("Жесты", "Gestures"), listOf(
                BlockOption("predictive_back", Txt("Предиктивный жест «назад»", "Predictive back gesture")),
                PageOption(circleSearchPage)
            )),
            Group(Txt("Боковые кнопки", "Side keys"), listOf(
                PageOption(popOutPage),
                SwitchOption(
                    EdgeKeys.SETTING_POWER_ASSISTANT, Txt("Gemini на кнопке питания", "Gemini on power hold"),
                    Txt("Удержание 0,5 с вместо меню питания", "0.5 s hold instead of the power menu"),
                    help = Txt(
                        "Меню питания тогда открывает сочетание питания и громкости вверх, если оно включено ниже.",
                        "The power menu is then on power + volume up, if that is on below."
                    )
                ),
                SwitchOption(
                    Keys.POWER_VOLUME_UP, Txt("Питание + громкость вверх", "Power + volume up"),
                    Txt("Открывает меню питания, как на Pixel", "Opens the power menu, as on a Pixel"), onValue = Keys.POWER_VOLUME_UP_MENU,
                    help = Txt(
                        "Нажмите питание и громкость вверх вместе — откроется меню питания. Это настройка самого Android, у vivo она " +
                            "выключена: модуль для неё не нужен, действует сразу и без перезагрузки.",
                        "Press power and volume up together to open the power menu. It is Android's own setting, off on vivo: it needs " +
                            "no module and works at once, without a reboot."
                    )
                ),
                SwitchOption(
                    SoftRebootSlide.SETTING, Txt("Мягкая перезагрузка", "Soft restart"),
                    Txt("Ползунок в меню питания", "A slider in the power menu"), default = true,
                    help = Txt(
                        "В меню питания vivo над «Выключением» появляется «Проведите для мягкой перезагрузки». Перезапускается только " +
                            "Android (system_server и zygote), ядро и root остаются, это быстрее полной перезагрузки. Ползунок занимает " +
                            "место «Обновить и выключить», которое vivo показывает при скачанном обновлении. Если включено " +
                            "подтверждение выключения паролем, на заблокированном телефоне сначала нужно разблокировать его. Действует " +
                            "со следующего открытия меню.",
                        "vivo's power menu gets \"Swipe to soft restart\" above Power off. Only Android restarts (system_server and " +
                            "zygote): the kernel and root stay, and it is quicker than a full restart. The slider takes the place of " +
                            "\"Update and power off\", which vivo shows when an update is downloaded. With the password required to " +
                            "power off, a locked phone asks to unlock first. Works from the next time the menu opens."
                    )
                )
            )),
            Group(
                Txt("Панели AOSP", "AOSP panels"),
                listOf(
                    SwitchOption(
                        Keys.AOSP_VOLUME, Txt("Панель громкости", "Volume panel"), Txt("Штатная панель Android", "Android's own panel"),
                        restart = Restart.SYSTEMUI
                    ),
                    SwitchOption(
                        Keys.AOSP_POWER_MENU, Txt("Меню питания", "Power menu"), Txt("Штатное меню Android", "Android's own menu"),
                        restart = Restart.SYSTEMUI
                    )
                ),
                Txt(
                    "Если SystemUI дважды подряд упадёт с панелью AOSP, модуль сам вернёт панель vivo.",
                    "If SystemUI crashes twice in a row with an AOSP panel, the module restores vivo's."
                )
            )
        )
    ))
}
