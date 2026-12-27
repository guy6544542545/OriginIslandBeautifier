package zrx.zeroxware.app

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import zrx.zeroxware.island.BluetoothIsland
import zrx.zeroxware.island.Island
import zrx.zeroxware.island.IslandCoverFlip
import zrx.zeroxware.island.IslandGlass
import zrx.zeroxware.island.IslandKaraoke
import zrx.zeroxware.island.IslandIcon
import zrx.zeroxware.island.IslandOffset
import zrx.zeroxware.island.IslandVisualizer
import zrx.zeroxware.island.YandexMapsIsland
import zrx.zeroxware.systemui.SystemNotices

/** Origin Island and the player. */
internal object IslandPages {
    private fun visualizer(values: Values) = values.on(IslandVisualizer.SETTING)

    private val visualizerPage = Page(
        "island_visualizer", Txt("Живой визуализатор", "Live visualizer"),
        Txt("Полосы островка реагируют на звук музыки", "Island bars react to live audio"),
        master = SwitchOption(IslandVisualizer.SETTING, Txt("Живой визуализатор", "Live visualizer"), null),
        intro = Txt(
            "Заменяет зацикленную анимацию пяти полос в свёрнутом Origin Island на реальный спектр воспроизводимой музыки. " +
                "Все настройки действуют сразу, а при паузе, скрытии островка и выключении экрана захват звука останавливается.",
            "Replaces the looped five-bar animation in the collapsed Origin Island with a live audio spectrum. " +
                "Every setting applies immediately, and capture stops on pause, island hide and screen off."
        ),
        groups = listOf(
            Group(Txt("Вид", "Look"), listOf(
                ChoiceOption(
                    IslandVisualizer.SETTING_LAYOUT, Txt("Раскладка частот", "Frequency layout"), null,
                    IslandVisualizer.LAYOUT_CENTER.toString(),
                    listOf(
                        Choice(IslandVisualizer.LAYOUT_CENTER.toString(), Txt("От центра", "Center out")),
                        Choice(IslandVisualizer.LAYOUT_LINEAR.toString(), Txt("Слева направо", "Left to right")),
                        Choice(IslandVisualizer.LAYOUT_MIRROR.toString(), Txt("Симметричная", "Mirrored"))
                    ),
                    visible = ::visualizer,
                    help = Txt(
                        "От центра — бас в средней полосе, средние и высокие к краям. Слева направо — классический эквалайзер от баса " +
                            "к высоким. Симметричная — бас в центре и зеркальные полосы по бокам.",
                        "Center out puts bass in the middle and higher bands outwards. Left to right runs bass to treble. Mirrored puts " +
                            "bass in the middle with symmetric sides."
                    )
                ),
                SliderOption(
                    IslandVisualizer.SETTING_HEIGHT, Txt("Высота полос", "Bar height"),
                    IslandVisualizer.HEIGHT_DEFAULT, IslandVisualizer.HEIGHTS, "%",
                    visible = ::visualizer,
                    help = Txt(
                        "Максимальный размах полос по высоте внутри капсулы островка.",
                        "Maximum vertical reach of the bars inside the island capsule."
                    )
                ),
                SwitchOption(
                    IslandVisualizer.SETTING_DIM, Txt("Яркость от громкости", "Dim quiet bars"),
                    Txt("Тихие полосы приглушаются", "Quiet bars soften in brightness"), default = true,
                    visible = ::visualizer
                )
            )),
            Group(Txt("Отклик", "Response"), listOf(
                SliderOption(
                    IslandVisualizer.SETTING_GAIN, Txt("Чувствительность", "Sensitivity"),
                    IslandVisualizer.GAIN_DEFAULT, IslandVisualizer.GAINS, "%",
                    visible = ::visualizer,
                    ends = Txt("Спокойнее", "Calmer") to Txt("Энергичнее", "Punchier"),
                    help = Txt(
                        "Насколько сильно полосы реагируют на перепады громкости и биты. Ниже — спокойнее, выше — контрастнее.",
                        "How strongly the bars swing on beats and volume changes. Lower is calmer, higher is punchier."
                    )
                ),
                SliderOption(
                    IslandVisualizer.SETTING_SMOOTH, Txt("Плавность", "Smoothing"),
                    IslandVisualizer.SMOOTH_DEFAULT, IslandVisualizer.SMOOTHS, "%",
                    visible = ::visualizer,
                    ends = Txt("Резче", "Snappier") to Txt("Плавнее", "Smoother"),
                    help = Txt(
                        "Скорость реакции и спада полос: меньше — быстрее отклик на каждый удар, больше — более плавное движение.",
                        "Attack and release speed: lower reacts sharper to every hit, higher glides more smoothly."
                    )
                ),
                ChoiceOption(
                    IslandVisualizer.SETTING_FPS, Txt("Частота кадров", "Frame rate"), null,
                    IslandVisualizer.FPS_DISPLAY.toString(),
                    listOf(
                        Choice(IslandVisualizer.FPS_DISPLAY.toString(), Txt("Как экран", "Display")),
                        Choice(IslandVisualizer.FPS_60.toString(), Txt("60 к/с", "60 fps")),
                        Choice(IslandVisualizer.FPS_30.toString(), Txt("30 к/с", "30 fps"))
                    ),
                    visible = ::visualizer,
                    help = Txt(
                        "По умолчанию полосы обновляются с частотой экрана. Снижение до 60 или 30 к/с может уменьшить нагрузку на " +
                            "процессор и GPU.",
                        "Matches the display refresh rate by default. Lowering to 60 or 30 fps can reduce CPU and GPU load."
                    )
                )
            ))
        )
    )

    private val progressPage = Page(
        "island_progress", Txt("Прогресс из уведомлений", "Notification progress"),
        Txt("Загрузки и таймеры карточками", "Downloads and timers as cards"),
        master = SwitchOption(
            Island.SETTING_ANY_PROGRESS, Txt("Прогресс из уведомлений", "Notification progress"), null, restart = Restart.SYSTEMUI
        ),
        groups = listOf(Group(null, listOf(BlockOption(
            "progress_exclusions", Txt("Приложения без островка", "Apps kept out of the island"),
            visible = { it.on(Island.SETTING_ANY_PROGRESS) }
        ))))
    )

    private val bluetoothPage = Page(
        "island_bluetooth", Txt("Bluetooth-устройства", "Bluetooth devices"),
        Txt("Имя и заряд при подключении", "Name and battery on connect"),
        master = SwitchOption(BluetoothIsland.SETTING_ENABLED, Txt("Bluetooth-устройства", "Bluetooth devices"), null),
        groups = listOf(Group(null, listOf(
            BlockOption("bluetooth_devices", Txt("Список устройств", "Device list"), visible = { it.on(BluetoothIsland.SETTING_ENABLED) })
        )))
    )

    private val yandexMapsPage = Page(
        "island_yandex_maps", Txt("Яндекс Карты", "Yandex Maps"),
        Txt("Навигатор и ведение в островке", "Navigation and guidance in the island"),
        master = SwitchOption(YandexMapsIsland.SETTING_ENABLED, Txt("Яндекс Карты", "Yandex Maps"), null),
        intro = Txt(
            "Показывает подсказки Яндекс Карт и Навигатора в Origin Island, пока приложение свёрнуто: манёвр, расстояние, время в пути, " +
                "полосы и светофоры. В Яндекс Картах должно быть включено фоновое ведение.",
            "Shows Yandex Maps and Navigator guidance in Origin Island while the app is in the background: maneuver, distance, " +
                "remaining time, lanes and traffic lights. Background guidance must be enabled in Yandex Maps."
        ),
        groups = listOf(Group(null, listOf(
            ChoiceOption(
                YandexMapsIsland.SETTING_RIGHT, Txt("В свёрнутом островке", "In collapsed island"), null,
                YandexMapsIsland.RIGHT_MANEUVER.toString(),
                listOf(
                    Choice(YandexMapsIsland.RIGHT_MANEUVER.toString(), Txt("До манёвра", "To maneuver")),
                    Choice(YandexMapsIsland.RIGHT_TIME.toString(), Txt("В пути", "Time left")),
                    Choice(YandexMapsIsland.RIGHT_ETA.toString(), Txt("Прибытие", "Arrival"))
                ),
                visible = { it.on(YandexMapsIsland.SETTING_ENABLED) }
            ),
            SwitchOption(
                YandexMapsIsland.SETTING_LANES, Txt("Полосы движения", "Lane guidance"),
                Txt("Ряд полос в раскрытой карточке", "Lane row in the expanded card"), default = true,
                visible = { it.on(YandexMapsIsland.SETTING_ENABLED) }
            ),
            SwitchOption(
                YandexMapsIsland.SETTING_TRAFFIC_LIGHT, Txt("Светофор", "Traffic light"),
                Txt("Таймер светофора в раскрытой карточке", "Traffic light timer in the expanded card"), default = true,
                visible = { it.on(YandexMapsIsland.SETTING_ENABLED) }
            )
        )))
    )


    private val karaokePage = Page(
        "island_karaoke", Txt("Караоке в островке", "Island Karaoke"),
        Txt("Пословный текст песни из LRCLIB", "Word-by-word lyrics from LRCLIB"),
        master = SwitchOption(IslandKaraoke.SETTING, Txt("Караоке в островке", "Island Karaoke"), null),
        groups = listOf(Group(null, listOf(
            ChoiceOption(
                IslandKaraoke.SETTING_STYLE, Txt("Стиль караоке", "Karaoke style"), null, "1",
                listOf(
                    Choice("0", Txt("Слово за словом", "Word by word")),
                    Choice("1", Txt("Волна (Apple Music)", "Wave (Apple Music)")),
                    Choice("2", Txt("Свечение", "Glow"))
                )
            ),
            SliderOption(
                IslandKaraoke.SETTING_OFFSET, Txt("Сдвиг текста", "Lyrics offset"),
                0, -1000..1000, " мс"
            )
        )))
    )

    private val coverFlipPage = Page(
        "island_cover_flip", Txt("Переворот обложки", "Cover flip"),
        Txt("3D-переворот обложки при смене трека", "3D cover flip on track change"),
        master = SwitchOption(IslandCoverFlip.SETTING, Txt("Переворот обложки", "Cover flip"), null),
        groups = listOf(Group(null, listOf(
            ChoiceOption(
                IslandCoverFlip.SETTING_STYLE, Txt("Стиль переворота", "Flip style"), null, "0",
                listOf(
                    Choice("0", Txt("3D-переворот (Y)", "3D Flip (Y)")),
                    Choice("1", Txt("3D-маятник (X)", "3D Tilt (X)")),
                    Choice("2", Txt("2D-вращение", "2D Spin"))
                )
            ),
            SliderOption(
                IslandCoverFlip.SETTING_DUR, Txt("Длительность", "Duration"),
                420, 220..800, " мс"
            )
        )))
    )

    private val karaokePage = Page(
        "island_karaoke", Txt("Караоке в островке", "Island Karaoke"),
        Txt("Пословный текст песни из LRCLIB", "Word-by-word lyrics from LRCLIB"),
        master = SwitchOption(IslandKaraoke.SETTING, Txt("Караоке в островке", "Island Karaoke"), null),
        groups = listOf(Group(null, listOf(
            ChoiceOption(
                IslandKaraoke.SETTING_STYLE, Txt("Стиль караоке", "Karaoke style"), null, "1",
                listOf(
                    Choice("0", Txt("Слово за словом", "Word by word")),
                    Choice("1", Txt("Волна (Apple Music)", "Wave (Apple Music)")),
                    Choice("2", Txt("Свечение", "Glow"))
                )
            ),
            SliderOption(
                IslandKaraoke.SETTING_OFFSET, Txt("Сдвиг текста", "Lyrics offset"),
                0, -1000..1000, " мс"
            )
        )))
    )

    private val coverFlipPage = Page(
        "island_cover_flip", Txt("Переворот обложки", "Cover flip"),
        Txt("3D-переворот обложки при смене трека", "3D cover flip on track change"),
        master = SwitchOption(IslandCoverFlip.SETTING, Txt("Переворот обложки", "Cover flip"), null),
        groups = listOf(Group(null, listOf(
            ChoiceOption(
                IslandCoverFlip.SETTING_STYLE, Txt("Стиль переворота", "Flip style"), null, "0",
                listOf(
                    Choice("0", Txt("3D-переворот (Y)", "3D Flip (Y)")),
                    Choice("1", Txt("3D-маятник (X)", "3D Tilt (X)")),
                    Choice("2", Txt("2D-вращение", "2D Spin"))
                )
            ),
            SliderOption(
                IslandCoverFlip.SETTING_DUR, Txt("Длительность", "Duration"),
                420, 220..800, " мс"
            )
        )))
    )


    val island = Section(IslandIcon, Page(
        "island", Txt("Origin Island", "Origin Island"), Txt("Карточки, события, положение", "Cards, events, position"),
        groups = listOf(
            Group(Txt("Карточки", "Cards"), listOf(
                SwitchOption(
                    Island.SETTING_LIVE_UPDATES, Txt("Live Updates", "Live Updates"),
                    Txt("Живые уведомления Android 16", "Android 16 live notifications"), restart = Restart.SYSTEMUI
                ),
                PageOption(progressPage),
                PageOption(bluetoothPage),
                PageOption(yandexMapsPage),
                SwitchOption(
                    Island.SETTING_FLASHLIGHT, Txt("Фонарик", "Flashlight"),
                    Txt("Яркость в раскрытом островке", "Brightness in the expanded island"), restart = Restart.SYSTEMUI
                )
            )),
            Group(Txt("Стекло", "Glass"), listOf(
                SwitchOption(
                    IslandGlass.SETTING, Txt("Стекло в островке", "Island glass"),
                    Txt("Применяет настройки из раздела «Стекло» (OriginOS / iOS)", "Uses settings from the Glass section (OriginOS / iOS)")
                )
            )),
            Group(Txt("Музыка", "Music"), listOf(
                PageOption(visualizerPage),
                PageOption(karaokePage),
                PageOption(coverFlipPage)
            )),
            Group(Txt("События", "Events"), listOf(
                ChoiceOption(
                    SystemNotices.SETTING_SCREENSHOT, Txt("Обнаружение скриншота", "Screenshot detection"), null, "0",
                    listOf(Choice("0", Txt("Выкл", "Off")), Choice("1", Txt("Островок", "Island")), Choice("2", Txt("Шторка", "Shade"))),
                    help = Txt(
                        "Когда приложение на экране узнаёт о вашем скриншоте (API Android 14): карточка в островке или уведомление. При " +
                            "первом включении подтвердите доступ к SmartShot в Vector.",
                        "When an app on screen learns about your screenshot (Android 14 API): an island card or a notification. Allow " +
                            "SmartShot in Vector on first use."
                    )
                ),
                ChoiceOption(
                    SystemNotices.SETTING_CLIPBOARD, Txt("Копирование", "Copying"), null, "0",
                    listOf(Choice("0", Txt("Выкл", "Off")), Choice("1", Txt("Островок", "Island")), Choice("2", Txt("Android", "Android"))),
                    help = Txt(
                        "Островок с началом скопированного текста или окно копирования Android с правкой и «Поделиться». Пароли из " +
                            "менеджеров паролей не показываются.",
                        "An island card with the start of the copied text, or Android's copy preview with edit and share. Passwords " +
                            "from password managers are hidden."
                    )
                )
            )),
            Group(Txt("Положение", "Position"), listOf(SliderOption(
                IslandOffset.SETTING, Txt("Сдвиг по высоте", "Vertical shift"), 0, IslandOffset.MIN_PX..IslandOffset.MAX_PX, " px",
                ends = Txt("Выше", "Higher") to Txt("Ниже", "Lower"),
                help = Txt(
                    "Вместе с раскрытыми карточками и замком на экране блокировки. В альбомной ориентации островок остаётся на месте.",
                    "Together with expanded cards and the lock screen lock. In landscape the island stays put."
                )
            )))
        )
    ))

    val player = Section(Icons.Rounded.MusicNote, Page(
        "player", Txt("Плеер", "Player"), Txt("Режим, лайки, текст песни", "Playback mode, likes, lyrics"),
        groups = listOf(
            Group(Txt("Spotify", "Spotify"), listOf(
                SwitchOption(
                    Keys.ISLAND_PLAYBACK_MODE, Txt("Режим воспроизведения", "Playback mode"),
                    Txt("Вместо значка приложения", "Instead of the app icon"),
                    help = Txt(
                        "В островке и плеере пункта управления: по порядку, повтор, повтор трека, перемешивание, умное перемешивание. " +
                            "Нажатие переключает дальше.",
                        "In the island and the control center player: in order, repeat, repeat one, shuffle, smart shuffle. Tap for the " +
                            "next one."
                    )
                ),
                SwitchOption(
                    Keys.ISLAND_LIKE, Txt("Лайки", "Likes"), Txt("Сердце сохраняет в «Любимые треки»", "The heart saves to Liked Songs")
                )
            )),
            Group(
                Txt("Полноэкранный плеер", "Full screen player"),
                listOf(
                    SwitchOption(Keys.PLAYER_LYRICS, Txt("Текст песни", "Lyrics"), Txt("Spotify, Tidal и AIMP", "Spotify, Tidal and AIMP"))
                ),
                Txt(
                    "Текст ищется в открытой базе LRCLIB: при смене трека его название, исполнитель, альбом и длительность уходят на " +
                        "lrclib.net. Работает со следующего трека.",
                    "Lyrics come from the open LRCLIB database: on each track change its title, artist, album and length are sent to " +
                        "lrclib.net. Starts with the next track."
                )
            )
        )
    ))
}
