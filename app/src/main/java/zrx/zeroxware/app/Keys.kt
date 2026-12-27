package zrx.zeroxware.app

object Keys {
    const val THEMED_ICONS = "zeroxware_themed_launcher_icons"
    const val GLASS_KEEP_ICONS = "zeroxware_glass_keep_icons"
    const val GLASS_DOCK_DIM = "zeroxware_glass_dock_dim"
    const val GLASS_WIDGETS = "zeroxware_glass_widgets"
    const val GLASS_NOTIFICATIONS = "zeroxware_glass_notifications"
    const val GLASS_NOTIF_SYSTEM = "zeroxware_glass_notif_system"
    const val GLASS_NOTIF_AVATARS = "zeroxware_glass_notif_avatars"
    const val GLASS_NOTIF_MEDIA = "zeroxware_glass_notif_media"
    const val MONET_SCALE = "zeroxware_monet_icon_scale"
    const val ISLAND_PLAYBACK_MODE = "zeroxware_island_playback_mode"
    const val ISLAND_LIKE = "zeroxware_island_spotify_like"
    const val PLAYER_LYRICS = "zeroxware_player_lyrics"
    const val LOCK_CLOCK_ANIME = "zeroxware_lock_clock_anime"
    const val LOCK_CLOCK_SCALE = "zeroxware_lock_clock_scale"
    const val LOCK_CLOCK_OFFSET = "zeroxware_lock_clock_offset"
    const val LOCK_CLOCK_DATE = "zeroxware_lock_clock_date"
    const val LOCK_NOTIFICATIONS_ALWAYS = "zeroxware_lock_notifications_always"
    const val LOCK_NOTIFICATIONS_OVERLAP = "zeroxware_lock_notifications_overlap"
    const val AOSP_VOLUME = "zeroxware_aosp_volume"
    const val AOSP_POWER_MENU = "zeroxware_aosp_power_menu"
    /**
     * Android's own setting for power + volume up (`Settings.Global.KEY_CHORD_POWER_VOLUME_UP`):
     * 0 nothing (vivo's default), 1 mute, 2 the power menu. `KeyGestureController` reads it live.
     */
    const val POWER_VOLUME_UP = "key_chord_power_volume_up"
    const val POWER_VOLUME_UP_MENU = "2"
    /** Stamp of the own About phone banner; 0 or missing keeps vivo's. */
    const val ABOUT_BANNER = "zeroxware_about_banner"
}
