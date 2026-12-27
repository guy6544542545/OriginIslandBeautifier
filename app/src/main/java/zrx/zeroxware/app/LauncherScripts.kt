package zrx.zeroxware.app

import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.icons.FluxIcons
import zrx.zeroxware.icons.ThemedIcons

/** The root shell scripts that restart the launcher and SystemUI and put icon pictures into vivo's theme folder. */
internal object LauncherScripts {
    /** What the icon script prints when no vivo theme is applied. */
    const val NO_THEME = "no applied theme"
    private const val HOME = "am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null"

    /**
     * Shell function `settle`: goes home and waits, at most about 8 s, until the launcher is on
     * top and on screen and no other app is. The launcher and SystemUI are killed only after it:
     * an app going home is animated by the launcher in a transition SystemUI plays, and killed
     * then, either leaves the app's input sink over the whole screen, which then takes no touches.
     * A hidden app's sink is NOT_VISIBLE; lines of the last ANR's dump are stale and left out.
     * Right after a force-stop the old launcher's sink may still be listed: the top activity
     * tells the new one is up.
     */
    val SETTLE = $$"""
        settle() {
          $$HOME || true
          sleep 0.3
          n=0
          while [ $n -lt 25 ]; do
            sinks=$(dumpsys input | sed '/time of last ANR/,$d' | grep ActivityRecordInputSink || true)
            top=$(dumpsys activity activities 2>/dev/null | grep topResumedActivity || true)
            if echo "$top" | grep -q $${HookRouter.LAUNCHER} && echo "$sinks" | grep $${HookRouter.LAUNCHER} | grep -qv NOT_VISIBLE &&
              ! echo "$sinks" | grep -v $${HookRouter.LAUNCHER} | grep -qv NOT_VISIBLE; then
              break
            fi
            sleep 0.2
            n=$((n + 1))
          done
          sleep 0.5
        }
    """.trimIndent()

    /**
     * The launcher keeps its workspace icons as bitmaps in launcher.db; with this flag it draws them
     * again on its next start. Only while the launcher is stopped.
     */
    private const val MARK_ICONS_DIRTY =
        "sed -i 's/name=\"icon_in_db_dirty\" value=\"false\"/name=\"icon_in_db_dirty\" value=\"true\"/' " +
            "/data/user_de/0/com.bbk.launcher2/shared_prefs/com.bbk.launcher2.prefs.xml 2>/dev/null;"

    /** Restarts the launcher with its icon cache marked stale and waits for it to show; needs [SETTLE]. */
    const val RELAUNCH_FRESH = "settle\nam force-stop ${HookRouter.LAUNCHER}; $MARK_ICONS_DIRTY\nsettle"

    /** Restarts SystemUI and vivo's plugin for it; needs [SETTLE]. */
    const val RESTART_SYSTEMUI = "settle\nam force-stop ${HookRouter.PLUGIN}; killall ${HookRouter.SYSTEMUI} 2>/dev/null || true"

    /** Tells this app's pictures in vivo's theme folder from a theme's own, which stand aside meanwhile. */
    const val PICTURES_MARK = ".zeroxware"
    private const val PICTURES_OLD = ".icons_zeroxware_old"

    /**
     * Takes the AOSP pictures out of the theme folder, the way [ICON_SCRIPT] puts them in; does
     * nothing without them. Needs [SETTLE].
     */
    val DROP_PICTURES = $$"""
        theme=/data/bbkcore/theme
        if [ -f "$theme/icons/$$PICTURES_MARK" ]; then
          rm -rf "$theme/icons"
          settle
          for style in 1 2 1; do
            settings put global theme_icons_style_explore "$style"
            am force-stop com.bbk.launcher2
            settle
            sleep 1.5
          done
          if [ -d "$theme/$$PICTURES_OLD" ]; then mv "$theme/$$PICTURES_OLD" "$theme/icons"; fi
        fi
    """.trimIndent()

    /**
     * $1 staged PNG folder, $2 search bar tint or "none". New icons are copied next to the
     * theme first, the old folder goes, the launcher is cycled through vivo's icon styles so
     * it forgets the theme's cached icons, then the new folder is put in place. Runs after
     * [SETTLE].
     */
    val ICON_SCRIPT = $$"""
        set -eu
        staged="$1"
        tint="$2"
        theme=/data/bbkcore/theme
        target="$theme/icons"
        pending="$theme/.icons_zeroxware_new"
        relaunch() {
          am force-stop com.bbk.launcher2
          settle
          sleep 1.5
        }
        if [ ! -d "$staged" ]; then
          echo "staged icons missing"
          exit 1
        fi
        # The icon folder only counts inside an applied theme; the stock look has none.
        if [ ! -f "$theme/description.xml" ]; then
          echo "$$NO_THEME"
          exit 2
        fi
        if [ "$tint" = none ]; then
          settings delete global zeroxware_pixel_search_aosp_tint
        else
          settings put global zeroxware_pixel_search_aosp_tint "$tint"
        fi
        # Per-app theme overrides would win over the icon folder.
        rm -f "$theme/com.bbk.launcher2"
        [ "$(settings get global zeroxware_aosp_statusbar 2>/dev/null || true)" = 1 ] || rm -f "$theme/com.android.systemui"
        rm -rf "$pending"
        mkdir -p "$pending"
        find "$staged" -maxdepth 1 -name '*.png' -type f -exec cp {} "$pending/" \;
        if [ -z "$(ls -A "$pending")" ]; then
          echo "no icons were staged"
          exit 1
        fi
        # A theme's own icons come back when this look is taken off. Builds before the mark left
        # their pictures unmarked, owned by root and open to all: those are not a theme's.
        if [ -d "$target" ] && [ ! -f "$target/$$PICTURES_MARK" ] && [ "$(stat -c %u:%a "$target")" != 0:777 ]; then
          rm -rf "$theme/$$PICTURES_OLD"
          mv "$target" "$theme/$$PICTURES_OLD"
        fi
        rm -rf "$target"
        restorecon -RF "$theme" 2>/dev/null || true
        for key in zeroxware_themed_launcher_icons $${ThemedIcons.SETTING_THEMED_GLASS} $${FluxIcons.SETTING}; do
          settings put global "$key" 0
        done
        for key in zeroxware_live_icon_pack zeroxware_live_pack_recolor zeroxware_live_pack_background zeroxware_force_monet_icons; do
          settings delete global "$key"
        done
        settle
        for style in 1 2 1; do
          settings put global theme_icons_style_explore "$style"
          relaunch
        done
        mv "$pending" "$target"
        touch "$target/$$PICTURES_MARK"
        chown -R root:root "$target"
        chmod 777 "$target"
        chmod 777 "$target"/*.png
        restorecon -RF "$target" 2>/dev/null || true
        relaunch
        echo applied
    """.trimIndent()
}
