package zrx.zeroxware.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.core.RootShell

/**
 * Real press / release of the physical keys for the Pop Out bulges and the power-hold assistant.
 *
 * With a late-loaded framework system_server never runs the module, and SystemUI only learns of
 * a volume change or a finished power press. A root shell reading the key devices with getevent
 * sees both edges of every press (~30 ms) and relays them to SystemUI as the same broadcast the
 * system_server hook would send. Only devices reporting volume keys are opened (gpio/pmic keys),
 * never the touchscreen.
 *
 * After a reboot the daemon is gone, and vivo keeps SystemUI's request ([ACTION_ENSURE]) from
 * starting this app: the broadcast is sent but the process never starts. The temporary root runs
 * the scripts in [LATE_LOAD_DIR] each time it is restored, so the app leaves one there
 * ([LATE_LOAD_SCRIPT]) that starts the daemon again once SystemUI is back. Opening the app does
 * the same ([ensureRunning]).
 */
object PopOutKeyDaemon {
    private const val TAG = "ZeroXWare"
    private const val PID_FILE = "/data/local/tmp/zeroxware_popout.pid"
    const val ACTION_ENSURE = "zrx.zeroxware.POP_OUT_ENSURE_DAEMON"

    /** BakaSU runs every script here when root comes back (Vector's own start sits in it). */
    private const val LATE_LOAD_DIR = "/data/adb/late-load.d"
    private const val LATE_LOAD_SCRIPT = "$LATE_LOAD_DIR/60-zeroxware-keys.sh"

    private fun needed(context: Context): Pair<Boolean, Boolean> {
        val r = context.contentResolver
        val assistant = Settings.Global.getInt(r, EdgeKeys.SETTING_POWER_ASSISTANT, 0) == 1
        val needed = assistant || Settings.Global.getInt(r, EdgeKeys.SETTING_ENABLED, 0) == 1
        return needed to assistant
    }

    /** A switch changed: the daemon restarts or stops, and the after-root script follows. */
    fun ensure(context: Context) {
        val (needed, assistant) = needed(context)
        // The script goes first: START exits early when it finds no key devices.
        root(lateLoad(needed) + (if (assistant) HOLD_ON else HOLD_OFF) + (if (needed) STOP + START else STOP))
    }

    /** The app opened: starts the daemon only when it should run and does not. */
    fun ensureRunning(context: Context) {
        val (needed, assistant) = needed(context)
        if (!needed) return root(lateLoad(false))
        root(lateLoad(true) + (if (assistant) HOLD_ON else "") + "\nif ! $ALIVE; then\n$STOP\n$START\nfi\n")
    }

    /**
     * vivo's long press must win before the finger lifts, or the release counts as a short press
     * and turns the screen off right after the assistant opened. The user's previous duration is
     * kept and restored when the gesture is switched off.
     */
    private const val HOLD_SETTING = "power_button_long_press_duration_ms"
    private const val HOLD_PREV = "zeroxware_power_long_press_prev"
    private const val HOLD_SAVED = "zeroxware_power_long_press_saved"
    private val HOLD_ON = """
        if [ "$(settings get global $HOLD_SAVED)" != 1 ]; then
            settings put global $HOLD_PREV "$(settings get global $HOLD_SETTING)"; settings put global $HOLD_SAVED 1
        fi
        settings put global $HOLD_SETTING 450
    """
    private val HOLD_OFF = $$"""
        if [ "$(settings get global $$HOLD_SAVED)" = 1 ]; then
            prev=$(settings get global $$HOLD_PREV)
            if [ "$prev" = null ]; then settings delete global $$HOLD_SETTING; else settings put global $$HOLD_SETTING "$prev"; fi
            settings delete global $$HOLD_PREV; settings delete global $$HOLD_SAVED
        fi
    """

    fun start() = root(STOP + START)

    fun stop() = root(STOP)

    /** Runs [script] as root in init's mount namespace (an app's own hides /data/adb's real contents). */
    private fun root(script: String) {
        Thread {
            val result = RootShell.run(script, initNamespace = true)
            if (!result.success || result.message.isNotEmpty()) Log.i(TAG, "success=${result.success} ${result.message}")
        }.start()
    }

    /**
     * The pid file outlives a reboot, and a stale number may by then belong to someone else's
     * process group: only a group whose leader is our reader (its command line names the pid
     * file) is ever signalled.
     */
    private val ALIVE = """{ [ -f $PID_FILE ] && grep -q $SCRIPT_MARK /proc/$(cat $PID_FILE)/cmdline 2>/dev/null; }"""

    /**
     * Names the reader's script in its command line: a reader started by an older build (without
     * it) counts as not running, and opening the app replaces it with this one.
     */
    private const val SCRIPT_MARK = "zeroxware_keys_v2"

    private val STOP = $$"""
        if [ -f $$PID_FILE ]; then
            pg=$(cat $$PID_FILE)
            if grep -q zeroxware_popout /proc/$pg/cmdline 2>/dev/null; then kill -TERM -$pg 2>/dev/null || kill -TERM $pg 2>/dev/null; fi
            rm -f $$PID_FILE
        fi
    """

    // One getevent per device (it opens a single path; without one it would read the touchscreen).
    // Key codes: 0x72 VOLUMEDOWN, 0x73 VOLUMEUP, 0x74 POWER -> EdgeKeys keys 1, 0, 2.
    // 0x50000000 = FLAG_RECEIVER_FOREGROUND | FLAG_RECEIVER_REGISTERED_ONLY.
    // Each edge is sent before the next is read (~20 ms a broadcast): sent in the background, a
    // short tap's release could reach SystemUI before its press, and the dent stayed in.
    private val START = $$"""
        devs=""
        for d in /dev/input/event*; do getevent -pl $d 2>/dev/null | grep -qE 'KEY_VOLUME(UP|DOWN)' && devs="$devs $d"; done
        [ -n "$devs" ] || { echo "no key devices"; exit 1; }
        setsid sh -c '
            : $$SCRIPT_MARK
            echo $$ > $$PID_FILE
            for dev in '"$devs"'; do
                getevent -q $dev | while read -r t c v; do
                    [ "$t" = 0001 ] || continue
                    case "$c" in 0073) k=0;; 0072) k=1;; 0074) k=2;; *) continue;; esac
                    case "$v" in 00000001) d=true;; 00000000) d=false;; *) continue;; esac
                    cmd activity broadcast -a $${EdgeKeys.ACTION_KEY} -p $${HookRouter.SYSTEMUI} -f 0x50000000 --ei key $k --ez down $d >/dev/null 2>&1
                done &
            done
            wait
        ' </dev/null >/dev/null 2>&1 &
    """

    /**
     * Writes or removes [LATE_LOAD_SCRIPT]. The script returns at once (root restore waits for
     * it): a detached copy of itself waits until zygote has been restarted and SystemUI answers,
     * then starts the reader if a switch still asks for it.
     */
    private fun lateLoad(wanted: Boolean): String {
        if (!wanted) return "\nrm -f $LATE_LOAD_SCRIPT\n"
        val assistant = EdgeKeys.SETTING_POWER_ASSISTANT
        // Built line by line: the shebang and the here-document end must start their lines.
        val body = listOf(
            "#!/system/bin/sh",
            "# ZeroXWare: starts the Pop Out / power-hold key reader each time root is restored.",
            "# Written by the ZeroXWare app; it removes this file when both switches are off.",
            "if [ \"\$1\" != wait ]; then",
            "    setsid /system/bin/sh \"\$0\" wait </dev/null >/dev/null 2>&1 &",
            "    exit 0",
            "fi",
            "sleep 20",
            "n=0",
            "until [ -n \"\$(pidof com.android.systemui)\" ] && [ -n \"\$(settings get global $assistant 2>/dev/null)\" ]; do",
            "    n=\$((n + 1)); [ \$n -gt 90 ] && exit 0; sleep 2",
            "done",
            "sleep 5",
            "[ \"\$(settings get global $assistant)\" = 1 ] || [ \"\$(settings get global ${EdgeKeys.SETTING_ENABLED})\" = 1 ] || exit 0",
            "if $ALIVE; then exit 0; fi",
            STOP,
            START,
        ).joinToString("\n")
        return listOf(
            "",
            "if [ -d $LATE_LOAD_DIR ]; then",
            "cat > $LATE_LOAD_SCRIPT.tmp <<'ZEROXWARE_EOF'",
            body,
            "ZEROXWARE_EOF",
            "chmod 700 $LATE_LOAD_SCRIPT.tmp && mv -f $LATE_LOAD_SCRIPT.tmp $LATE_LOAD_SCRIPT",
            "fi",
            "",
        ).joinToString("\n")
    }
}

/** SystemUI asks for the daemon on every start, so it survives SystemUI and app restarts. */
class PopOutDaemonReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == PopOutKeyDaemon.ACTION_ENSURE) PopOutKeyDaemon.ensure(context)
    }
}
