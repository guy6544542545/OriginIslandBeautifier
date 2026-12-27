package zrx.zeroxware.island

object IslandCoverFlip {

    const val SETTING = "zeroxware_island_cover_flip"
    const val SETTING_STYLE = "zeroxware_island_cover_flip_style"
    const val SETTING_DUR = "zeroxware_island_cover_flip_dur"

    fun install(@Suppress("UNUSED_PARAMETER") loader: ClassLoader?) {
        // Переворот обложки запускается нативно из IslandPlayerExtras.attachFromPanel()
    }
}
