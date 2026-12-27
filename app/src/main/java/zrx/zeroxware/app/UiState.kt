package zrx.zeroxware.app

import android.provider.Settings
import zrx.zeroxware.core.HookStatus
import zrx.zeroxware.core.ScopeState
import zrx.zeroxware.icons.IconPack
import zrx.zeroxware.icons.PackCoverage
import zrx.zeroxware.system.RebootNotice

/** The icon page: the packs there are, the options the app keeps for a look, and a look being put on. */
data class IconPackState(
    val packs: List<IconPack> = emptyList(),
    /** What the shown pack has icons for; null until counted. */
    val coverage: PackCoverage? = null,
    val applying: Boolean = false,
    /** 0..1 while AOSP icons are drawn. */
    val progress: Float = 0f,
    // Pack options.
    val autoRecolor: Boolean = true,
    val replaceIconBackground: Boolean = false,
    // AOSP look; a null tint keeps the glyphs uncoloured.
    val aospTint: Int? = DEFAULT_TINT,
    val aospInverted: Boolean = false,
    val aospScale: Float = 1f,
) {
    companion object {
        const val DEFAULT_TINT = 0xFFA5C8E8.toInt()
    }
}

/** Everything the settings screen shows. */
data class UiState(
    val language: String = AppLanguage.current,
    val showIntro: Boolean = true,
    val appThemeMode: Int = 0,
    val monetColors: Boolean = false,
    val uiScale: Float = 100f,
    /** Settings.Global values of every catalog key. */
    val values: Values = emptyMap(),
    /** Processes that must restart before changed options take effect. */
    val pendingRestart: Set<Restart> = emptySet(),
    /** The user put the restart off; the next change that needs one asks again. */
    val restartLater: Boolean = false,
    val restarting: Restart? = null,
    val root: Boolean? = null,
    /** Null until Vector has answered or had its time to. */
    val moduleActive: Boolean? = null,
    val scope: ScopeState = ScopeState(),
    /** A system_server feature was turned on that needs a full restart first. */
    val rebootNotice: RebootNotice? = null,
    val predictiveBack: Boolean = false,
    val icons: IconPackState = IconPackState(),
    val hookStatus: HookStatus? = null,
    val hookStatusLoading: Boolean = false,
    /** Last result line; [success] colours it and is null while a root call runs. */
    val message: String? = null,
    val success: Boolean? = null,
)
