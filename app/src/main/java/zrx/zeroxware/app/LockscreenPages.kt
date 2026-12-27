package zrx.zeroxware.app

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LockClock
import androidx.compose.material.icons.rounded.Notifications
import zrx.zeroxware.island.LockIslandHook
import zrx.zeroxware.tilt.ShadeParallax

internal object LockscreenPages {
    private fun animeClock(values: Values) = values.on(Keys.LOCK_CLOCK_ANIME)

    private val lockClockPage = Page(
        "lock_clock", Txt("Аниме-часы", "Anime clock"), Txt("Пиксельные девочки держат цифры", "Pixel-art girls hold the digits"),
        master = SwitchOption(Keys.LOCK_CLOCK_ANIME, Txt("Аниме-часы", "Anime clock"), null),
        header = "clock_preview",
        groups = listOf(Group(null, listOf(
            SwitchOption(Keys.LOCK_CLOCK_DATE, Txt("Дата над часами", "Date above the clock"), null, visible = ::animeClock),
            SliderOption(Keys.LOCK_CLOCK_SCALE, Txt("Размер", "Size"), 100, 50..160, "%", visible = ::animeClock),
            SliderOption(Keys.LOCK_CLOCK_OFFSET, Txt("Сдвиг по высоте", "Vertical shift"), 0, -120..120, " dp", visible = ::animeClock)
        ), Txt("Часы встают на место часов выбранного стиля OriginOS.", "The clock takes the place of the chosen OriginOS clock style.")))
    )

    val section = Section(Icons.Rounded.LockClock, Page(
        "lockscreen", Txt("Экран блокировки", "Lock screen"), Txt("Часы, наклон, уведомления", "Clock, tilt, notifications"),
        groups = listOf(
            Group(Txt("Вид", "Look"), listOf(
                PageOption(lockClockPage),
                SwitchOption(
                    ShadeParallax.SETTING_LOCK, Txt("Экран от наклона", "Screen follows tilt"),
                    Txt("Часы, виджеты, кнопки, уведомления", "Clock, widgets, buttons, notifications"),
                    help = Txt(
                        "Работает и в центре уведомлений: там смещаются шапка с часами и список.",
                        "Works in the notification center too: its header with the clock and the list shift there."
                    )
                ),
                SliderOption(
                    ShadeParallax.SETTING_LOCK_STRENGTH, Txt("Смещение экрана", "Screen shift"), 100, 25..300, "%",
                    visible = { it.on(ShadeParallax.SETTING_LOCK) }
                ),
                SwitchOption(
                    LockIslandHook.SETTING, Txt("Замок в островке", "Lock in the island"),
                    Txt("Замок и скан лица вокруг камеры", "Lock and face scan around the camera"),
                    help = Txt(
                        "Как на iPhone: пока телефон заблокирован, островок показывает замок, при сканировании лица — кольцо, при " +
                            "неудаче замок покачивается. Значок лица vivo и подсказки над часами скрываются.",
                        "Like the iPhone: while the phone is locked the island shows a lock, a ring while the face is scanned, and the " +
                            "lock shakes when it fails. vivo's face icon and its tips above the clock are hidden."
                    )
                )
            )),
            Group(Txt("Уведомления", "Notifications"), listOf(
                SwitchOption(
                    Keys.LOCK_NOTIFICATIONS_ALWAYS, Txt("Не убирать уведомления", "Keep notifications"),
                    Txt("Остаются и после разблокировки", "They stay after an unlock"),
                    help = Txt(
                        "Остальные правила vivo сохраняются: переключатель у приложения, тихие уведомления, фокус-режим и скрытие деталей.",
                        "vivo's other rules stay: the app's own switch, silent notifications, focus mode and hidden details."
                    )
                ),
                SwitchOption(
                    Keys.LOCK_NOTIFICATIONS_OVERLAP, Txt("Список поверх часов", "List over the clock"),
                    Txt("Длинный список не обрезается", "A long list is not cut off")
                )
            ))
        )
    ))
}
