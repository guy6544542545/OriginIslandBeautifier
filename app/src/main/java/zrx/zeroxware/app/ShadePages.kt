package zrx.zeroxware.app

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Notifications
import zrx.zeroxware.glass.GlassSettings
import zrx.zeroxware.launcher.ShakeToFall
import zrx.zeroxware.notificationcenter.ClearAllButton
import zrx.zeroxware.notificationcenter.CoverSheet
import zrx.zeroxware.notificationcenter.SheetList
import zrx.zeroxware.notificationcenter.SheetLock
import zrx.zeroxware.tilt.ShadeParallax

/** The notification shade: the sheet, notifications on glass and their icons. */
internal object ShadePages {
    private fun sheet(values: Values) = values.on(CoverSheet.SETTING)

    /**
     * The sheet's own wallpaper choice, list place and clock give way to the lock screen's in its look
     * ([SheetLock]), but not in landscape, where the sheet is always its own: they stay in sight.
     */
    private val sheetOwn = Txt("При включённом «Как экран блокировки» действует только в альбомной ориентации: там лист всегда свой.",
        "With \"Like the lock screen\" on it works in landscape only: the sheet is always its own there.")

    private val sheetPage = Page(
        "cover_sheet", Txt("Центр уведомлений iOS", "iOS notification center"),
        Txt("Стеклянный лист с часами", "A sheet of glass with the clock"),
        master = SwitchOption(CoverSheet.SETTING, Txt("Центр уведомлений iOS", "iOS notification center"), null),
        intro = Txt(
            "Свайп сверху опускает лист с крупными часами и уведомлениями, свайп вверх поднимает его. Только на разблокированном " +
                "телефоне; пункт управления остаётся как у vivo.",
            "A swipe from the top brings the sheet down with a big clock and the notifications, a swipe up sends it back. Only on an " +
                "unlocked phone; the control center stays vivo's."
        ),
        groups = listOf(
            Group(Txt("Лист", "Sheet"), listOf(
                SwitchOption(
                    SheetLock.SETTING, Txt("Как экран блокировки", "Like the lock screen"),
                    Txt("Часы, виджеты, фонарик и камера", "Clock, widgets, torch and camera"), visible = ::sheet,
                    help = Txt(
                        "Лист выглядит как экран блокировки vivo: те же часы, виджеты, кнопки фонарика и камеры (нажать и подержать) и " +
                            "строка зарядки. Уведомления лежат стопкой, как там: потяните стопку вниз — она сложится в плашку с числом, " +
                            "нажатие на плашку возвращает стопку.",
                        "The sheet looks like vivo's lock screen: the same clock, widgets, torch and camera buttons (press and hold) " +
                            "and charging line. The notifications lie in a stack as there: pull the stack down to fold it into a pill " +
                            "with their count, a tap on the pill brings the stack back."
                    )
                ),
                SwitchOption(
                    CoverSheet.GLASS_ONLY, Txt("Лист без обоев", "Sheet without wallpaper"), Txt("Вместо них стекло", "Glass in its place"),
                    visible = ::sheet, help = sheetOwn
                ),
                SwitchOption(
                    CoverSheet.UNLOCK, Txt("Закрытие как разблокировка", "Closes like an unlock"),
                    Txt("Значки влетают на места", "The icons fly in"), default = true,
                    visible = { sheet(it) && (it.on(SheetLock.SETTING) || !it.on(CoverSheet.GLASS_ONLY)) },
                    help = Txt(
                        "На рабочем столе значки влетают в стиле анимации разблокировки из настроек vivo, приложение приближается на " +
                            "место.",
                        "On the home screen the icons fly in the style of vivo's unlock animation setting, an app zooms into place."
                    )
                ),
                SwitchOption(
                    CoverSheet.IMPACT, Txt("Удар при открытии", "Impact on opening"),
                    Txt("Только при очень резком свайпе вниз", "Only on a very fast downward swipe"),
                    visible = ::sheet
                ),
                ChoiceOption(
                    CoverSheet.IMPACT_STYLE, Txt("Эффект удара", "Impact effect"), null, CoverSheet.SHATTER.toString(),
                    listOf(
                        Choice(CoverSheet.SHATTER.toString(), Txt("Разбитое стекло", "Shattered glass")),
                        Choice(CoverSheet.EXPLOSION.toString(), Txt("Киношный взрыв", "Cinematic explosion"))
                    ),
                    visible = { sheet(it) && it.on(CoverSheet.IMPACT) }
                ),
                SwitchOption(
                    SheetList.BOTTOM, Txt("Уведомления снизу", "Notifications at the bottom"),
                    Txt("Список прижат к низу листа", "The list stands at the bottom"), visible = ::sheet, help = sheetOwn
                ),
                ChoiceOption(
                    CoverSheet.LANDSCAPE, Txt("Часы в альбомной ориентации", "Clock in landscape"), null,
                    CoverSheet.CLOCK_MIDDLE.toString(),
                    listOf(
                        Choice(CoverSheet.CLOCK_MIDDLE.toString(), Txt("Над списком", "Above the list")),
                        Choice(CoverSheet.CLOCK_LEFT.toString(), Txt("Слева", "On the left")),
                        Choice(CoverSheet.CLOCK_RIGHT.toString(), Txt("Справа", "On the right"))
                    ),
                    visible = ::sheet,
                    help = Txt(
                        "Слева или справа экран делится пополам: в одной половине часы и виджеты экрана блокировки под ними, в другой " +
                            "уведомления. Кнопки очистки там нет. В альбомной ориентации лист всегда свой, и с видом экрана блокировки.",
                        "On the left or on the right the screen is split in two: the clock with the lock screen's widgets under it in " +
                            "one half, the notifications in the other. There is no clear button there. In landscape the sheet is always " +
                            "its own, also with the lock screen look."
                    )
                )
            )),
            Group(Txt("Часы", "Clock"), listOf(
                SwitchOption(
                    CoverSheet.ANIME, Txt("Аниме-часы", "Anime clock"), Txt("Вместо крупных цифр", "Instead of the big digits"),
                    visible = ::sheet, help = sheetOwn
                ),
                SliderOption(
                    CoverSheet.CLOCK_SCALE, Txt("Размер часов", "Clock size"), CoverSheet.CLOCK_SCALE_DEFAULT, CoverSheet.CLOCK_SCALES, "%",
                    typed = CoverSheet.CLOCK_SCALES_TYPED, visible = ::sheet,
                    help = Txt(
                        "Крупнее 100 % — список уведомлений опускается под часы. Нажатие на время открывает часы, на дату — календарь. " +
                            "${sheetOwn.ru}",
                        "Above 100 % the notification list moves down below the clock. Tapping the time opens the clock, the date the " +
                            "calendar. ${sheetOwn.en}"
                    )
                )
            ))
        )
    )

    private val notificationGlassPage = Page(
        "notification_glass", Txt("Стекло в уведомлениях", "Glass in notifications"),
        Txt("Значки, аватарки, медиапревью", "Icons, avatars, media previews"),
        groups = listOf(
            Group(Txt("На стеклянной подложке", "On a glass plate"), listOf(
                SwitchOption(
                    Keys.GLASS_NOTIFICATIONS, Txt("Значки приложений", "App icons"),
                    Txt("Строка состояния, шторка, блокировка", "Status bar, shade, lock screen"), restart = Restart.SYSTEMUI
                ),
                SwitchOption(
                    Keys.GLASS_NOTIF_SYSTEM, Txt("Значки системы", "System icons"),
                    Txt("Зарядка, USB, загрузки", "Charging, USB, downloads"), restart = Restart.SYSTEMUI
                )
            )),
            Group(Txt("Монохромные и прозрачные", "Monochrome and see-through"), listOf(
                SwitchOption(Keys.GLASS_NOTIF_AVATARS, Txt("Аватарки", "Avatars"), null, restart = Restart.SYSTEMUI),
                SwitchOption(Keys.GLASS_NOTIF_MEDIA, Txt("Медиапревью", "Media previews"), null, restart = Restart.SYSTEMUI)
            ))
        )
    )

    val section = Section(Icons.Rounded.Notifications, Page(
        "shade", Txt("Шторка", "Shade"), Txt("Уведомления и пункт управления", "Notifications and control center"),
        groups = listOf(
            Group(Txt("Центр уведомлений", "Notification center"), listOf(
                PageOption(sheetPage),
                PageOption(notificationGlassPage),
                SwitchOption(
                    ClearAllButton.SETTING, Txt("Скрыть кнопку очистки", "Hide the clear button"),
                    Txt("Крестик под списком", "The cross under the list")
                )
            )),
            Group(Txt("Пункт управления", "Control center"), listOf(
                SwitchOption(
                    ShadeParallax.SETTING_PANEL, Txt("Плитки от наклона", "Tiles follow tilt"),
                    Txt("Смещаются, как значки стола", "They shift like the home screen icons")
                ),
                SliderOption(
                    ShadeParallax.SETTING_PANEL_STRENGTH, Txt("Смещение плиток", "Tile shift"), 100, 25..300, "%",
                    visible = { it.on(ShadeParallax.SETTING_PANEL) }
                ),
                SwitchOption(
                    ShakeToFall.SETTING_CONTROL_CENTER, Txt("Падение плиток", "Falling tiles"),
                    Txt("Встряхните телефон", "Shake the phone"),
                    help = Txt(
                        "Пока плитки лежат, свайпы не закрывают панель: верните их встряхиванием или двойным касанием либо закройте " +
                            "жестом домой от самого края.",
                        "While the tiles lie there swipes keep the panel open: shake or double tap to put them back, or close with a " +
                            "home gesture from the very edge."
                    )
                )
            )),
            Group(Txt("Фон", "Backdrop"), listOf(
                SliderOption(
                    GlassSettings.SHADE_BLUR, Txt("Размытие шторки", "Shade blur"), 100, 0..200, "%",
                    help = Txt(
                        "Фон шторки и пункта управления, поверх общего размытия стекла.",
                        "The shade and control center backdrop, on top of the glass blur."
                    )
                ),
                SwitchOption(
                    GlassSettings.SHADE_NO_ZOOM, Txt("Не отдалять экран", "No zoom out"),
                    Txt("Экран за шторкой остаётся на месте", "The screen behind stays in place")
                )
            ))
        )
    ))
}
