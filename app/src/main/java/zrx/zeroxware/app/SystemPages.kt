package zrx.zeroxware.app

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhoneAndroid
import zrx.zeroxware.google.FcmWake
import zrx.zeroxware.google.GmsGlobal
import zrx.zeroxware.system.ImeSwitchKey
import zrx.zeroxware.systemapps.AospInstaller

/** What is neither a look nor a key: Google services, the keyboard, installs, About phone. */
internal object SystemPages {
    private val googleRegionPage = Page(
        "google_region", Txt("Google без ограничений", "Google without limits"),
        Txt("Quick Share, Fast Pair, Find Hub и другое", "Quick Share, Fast Pair, Find Hub and more"),
        master = SwitchOption(
            GmsGlobal.SETTING, Txt("Google без ограничений", "Google without limits"),
            Txt("Сервисы Google как на глобальной прошивке", "Google services as on global firmware")
        ),
        intro = Txt(
            "Китайская прошивка объявляет функцию cn.google.services. Увидев её, сервисы Google Play считают телефон китайским и " +
                "выключают у себя всё, чего Google не даёт в Китае. С переключателем системный сервер прячет эту функцию от сервисов " +
                "Google (и только от них) и сам перезапускает их при каждом переключении.\n\n" +
                "Что Google включает у себя:\n" +
                "• Quick Share — обмен файлами с телефонами и компьютерами рядом: «Поделиться» → Quick Share и плитка быстрых настроек.\n" +
                "• Fast Pair — окно подключения наушников и часов, когда открываешь их рядом с телефоном.\n" +
                "• Find Hub — сеть поиска устройств: телефон помогает находить потерянные устройства и метки поблизости.\n" +
                "• Передача геопозиции в Google Картах.\n" +
                "• Цифровой ключ автомобиля в Google Кошельке.\n\n" +
                "Что остаётся как было: место по сети по-прежнему определяет vivo, а Play Маркет остаётся в китайском режиме — иначе он " +
                "может начать ставить системные обновления Google Play на китайскую прошивку.\n\n" +
                "В Vector отметьте «Системный фреймворк»: системный сервер берёт модуль, его новую версию и новую отметку только при " +
                "загрузке телефона.",
            "The Chinese firmware declares the feature cn.google.services. Seeing it, Google Play services take the phone for a Chinese " +
                "one and turn off everything Google does not offer in China. With this switch the system server hides that feature from " +
                "Google services (and only from them) and restarts them on every change.\n\n" +
                "What Google turns on:\n" +
                "• Quick Share: sharing files with phones and computers nearby, from Share → Quick Share and a quick settings tile.\n" +
                "• Fast Pair: the pop-up that connects headphones and watches when you open them next to the phone.\n" +
                "• Find Hub: the device finding network, where the phone helps find lost devices and tags nearby.\n" +
                "• Location sharing in Google Maps.\n" +
                "• Digital car keys in Google Wallet.\n\n" +
                "What stays as it was: vivo still finds the location from networks, and the Play Store stays in China mode, or it might " +
                "start installing Google Play system updates on the Chinese firmware.\n\n" +
                "In Vector tick System Framework: the system server takes the module, a new version of it and a new tick only when the " +
                "phone boots."
        ),
        groups = emptyList()
    )

    private val specsPage = Page(
        "about_specs", Txt("Характеристики", "Specs"), Txt("Свой текст в строках экрана", "Your own text in the screen's rows"),
        intro = Txt(
            "Меняется только текст на экране «О телефоне». Пустое поле — значение системы. «Применить» перезапускает Настройки.",
            "Only the text on the About phone screen changes. An empty field keeps the system value. Apply restarts Settings."
        ),
        groups = listOf(Group(null, listOf(BlockOption("about_specs", Txt("Характеристики", "Specs")))))
    )

    private val aboutPage = Page(
        "settings", Txt("Экран «О телефоне»", "About phone screen"), Txt("Баннер и характеристики", "Banner and specs"),
        groups = listOf(
            Group(
                Txt("Баннер", "Banner"), listOf(BlockOption("about_banner", Txt("Своя картинка или GIF", "Your own picture or GIF"))),
                Txt(
                    "Обрезается по центру, GIF и анимированный WebP играют по кругу. При первом включении подтвердите доступ к " +
                        "«Настройкам» в Vector.",
                    "Centre-cropped; GIFs and animated WebP loop. On first use, allow Settings in Vector."
                )
            ),
            Group(null, listOf(PageOption(specsPage)))
        )
    )

    val section = Section(Icons.Rounded.PhoneAndroid, Page(
        "system", Txt("Система", "System"),
        Txt("Google, клавиатура, установщик, «О\u00A0телефоне»", "Google, keyboard, installer, About\u00A0phone"),
        groups = listOf(
            Group(Txt("Google", "Google"), listOf(
                PageOption(googleRegionPage),
                SwitchOption(
                    FcmWake.SETTING, Txt("Уведомления закрытых приложений", "Notifications of closed apps"),
                    Txt("Пуш Google запускает приложение, как на глобалке", "A Google push starts the app, as on global firmware"),
                    help = Txt(
                        "vivo не даёт закрытому приложению без «Автозапуска» в i Manager запуститься по пушу. Сообщение Google (FCM) " +
                            "для него выбрасывается, и уведомление не придёт, пока не откроешь приложение сам. С переключателем пуш от " +
                            "сервисов Google запускает любое закрытое приложение, как vivo делает сам на тайваньской прошивке. " +
                            "Остальные запреты автозапуска vivo остаются. В Vector отметьте «Системный фреймворк»: системный сервер " +
                            "берёт модуль, его новую версию и новую отметку только при загрузке телефона.",
                        "vivo does not let a closed app without Autostart in i Manager start for a push. Google's message (FCM) for it " +
                            "is thrown away, and no notification comes until you open the app yourself. With this switch a push from " +
                            "Google services starts any closed app, as vivo itself does on its Taiwan firmware. vivo's other autostart " +
                            "limits stay. In Vector tick System Framework: the system server takes the module, a new version of it and " +
                            "a new tick only when the phone boots."
                    )
                )
            )),
            Group(Txt("Клавиатура", "Keyboard"), listOf(
                SwitchOption(
                    ImeSwitchKey.SETTING, Txt("Глобус меняет язык", "Globe switches language"),
                    Txt("Без списка клавиатур vivo", "Without vivo's keyboard list"),
                    help = Txt(
                        "Касание значка клавиатуры под клавиатурой, в полосе жестов, переключает на следующий язык этой клавиатуры; " +
                            "удержание открывает список vivo, чтобы сменить клавиатуру. У клавиатуры с одним языком список открывает и " +
                            "касание. Кнопка — часть самой клавиатуры, поэтому клавиатура должна быть в scope ZeroXWare: отметьте её в " +
                            "Vector → Модули → ZeroXWare (и каждую новую тоже), после этого она перезапустится сама.",
                        "Tapping the keyboard button under the keyboard, in the gesture strip, switches to the keyboard's next " +
                            "language; holding it opens vivo's list to change the keyboard. For a keyboard with one language a tap " +
                            "opens the list too. The button is part of the keyboard itself, so the keyboard must be in ZeroXWare's " +
                            "scope: tick it in Vector → Modules → ZeroXWare (each new one too); it then restarts by itself."
                    )
                ),
                SwitchOption(
                    ImeSwitchKey.SETTING_SWAP, Txt("Глобус справа", "Globe on the right"),
                    Txt("«Свернуть клавиатуру» — слева", "Hide keyboard on the left"),
                    help = Txt(
                        "Меняет местами две кнопки под клавиатурой: у vivo глобус слева, а «свернуть» справа. Действует сразу, и в уже " +
                            "открытой клавиатуре. Кнопки — часть самой клавиатуры, поэтому, как и для «Глобус меняет язык», клавиатура " +
                            "должна быть отмечена в Vector → Модули → ZeroXWare.",
                        "Swaps the two buttons under the keyboard: vivo has the globe on the left and hide on the right. Takes effect " +
                            "at once, in an open keyboard too. The buttons are part of the keyboard itself, so, as for \"Globe switches " +
                            "language\", the keyboard must be ticked in Vector → Modules → ZeroXWare."
                    )
                )
            )),
            Group(Txt("Установка приложений", "App installs"), listOf(SwitchOption(
                AospInstaller.SETTING, Txt("Установщик AOSP", "AOSP installer"),
                Txt("Без проверки приложений vivo", "Without vivo's app check"),
                help = Txt(
                    "Установка APK идёт через экраны Android, как у Google Play: без внешнего источника vivo, облачной регистрации и " +
                        "проверки на вирусы, SuperGuard и списка запрета vivo. Android сам спросит разрешение «Установка неизвестных " +
                        "приложений» у того, кто ставит. Удаление остаётся как у vivo. При включении подтвердите в Vector доступ к " +
                        "установщику.",
                    "APKs install through Android's own screens, as Google Play's do: no vivo external-source prompt, cloud " +
                        "registration and virus check, SuperGuard or vivo's blocklist. Android itself asks the installing app for " +
                        "\"Install unknown apps\". Uninstalling stays vivo's. When turning this on, allow the installer in Vector."
                )
            ))),
            Group(null, listOf(PageOption(aboutPage)))
        )
    ))
}
