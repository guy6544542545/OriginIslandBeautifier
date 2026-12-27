package zrx.zeroxware.core

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import zrx.zeroxware.app.Txt

/** What Vector has said of the module. */
data class ScopeState(
    /** Vector has the module switched on and answers for it. */
    val connected: Boolean = false,
    /** Its scope, in the names of [ScopeTargets.required]. */
    val granted: List<String> = emptyList(),
    /** What the switched-on features need and [granted] lacks. */
    val missing: List<String> = emptyList(),
    /** Vector's command line answers: the card's button adds [missing] through it. */
    val byCli: Boolean = false,
    /** What went wrong with the scope, if anything did. */
    val problem: Txt? = null
) {
    val complete get() = connected && problem == null && missing.isEmpty()
}

/**
 * What the module's switched-on features need in its scope ([ScopeTargets.required]) and what of it
 * is missing. No sqlite access and no grant nobody asked for: Vector marks every target "requested
 * by this module" from `META-INF/xposed/scope.list`, and the user ticks it there or presses the
 * card's button.
 *
 * Vector's own request ([XposedService.requestScope]) never shows on vivo: its daemon dies building
 * the notification (vivo's `Notification.Builder` reads `Settings.Secure` through a null context)
 * and no callback comes. So the card's button adds what is missing through [VectorCli], with the
 * service as without it; Vector's request is the fallback.
 *
 * Vector hands the module its service by calling the module's provider on behalf of the system
 * (uid 1000). Its daemon started by the temporary root's late-load as uid 2000 cannot ("Calling
 * uid: 2000 doesn't match source uid: 1000"), so then the service never comes and the app reads
 * the module and its scope through the command line too, while the app is on screen.
 */
object LsposedScopeSync {
    private const val TAG = "ZeroXWareScope"
    private const val PREFS = "scope"
    private const val KNOWN = "granted"
    private const val SETTLE_MS = 500L
    private const val CLI_GAP_MS = 2_000L
    private const val CONSENT_MS = 30_000L

    private val mutableState = MutableStateFlow(ScopeState())
    val state = mutableState.asStateFlow()

    @Volatile private var service: XposedService? = null
    private var context: Context? = null
    private var started = false
    /** What Vector was last asked for, and the number of that request; an answered one is no longer current. */
    @Volatile private var lastRequest = emptyList<String>()
    @Volatile private var requestId = 0
    @Volatile private var lastCli = 0L
    private val worker = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = Runnable { requestMissing() }

    /** Whether the app's screen is up: only then is Vector's command line asked, see [viaCli]. */
    @Volatile var visible = false

    @Synchronized fun start(app: Context) {
        if (started) return
        started = true
        context = app.applicationContext
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(value: XposedService) {
                Log.i(TAG, "Service bound")
                service = value
                requestAgain()
            }

            override fun onServiceDied(value: XposedService) {
                if (service !== value) return
                service = null
                mutableState.value = ScopeState()
            }
        })
        app.contentResolver.registerContentObserver(Settings.Global.CONTENT_URI, true, object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = refreshIn(SETTLE_MS)
        })
    }

    private fun refreshIn(delay: Long) {
        handler.removeCallbacks(refresh)
        handler.postDelayed(refresh, delay)
    }

    fun requestAgain() {
        lastRequest = emptyList()
        requestMissing()
    }

    /** The card's button: what is missing is added now. */
    fun grantMissing() = requestMissing(grant = true)

    /** Reads the scope and asks for what it lacks; [grant] adds it ([grantMissing]). */
    fun requestMissing(grant: Boolean = false) = worker.execute {
        val app = context ?: return@execute
        val vector = service
        if (vector == null) {
            if (grant || visible) viaCli(app, grant)
            return@execute
        }
        runCatching { viaService(app, vector, grant) }.onFailure {
            Log.e(TAG, "Scope request failed", it)
            mutableState.value = ScopeState(service != null, problem = Txt("Ошибка Vector: ${it.message}", "Vector error: ${it.message}"))
        }
    }

    /**
     * The module's state from [VectorCli], for when Vector's service does not come. Settings change
     * all the time and a call is costly, so reads come at most every [CLI_GAP_MS] and only while
     * the app is on screen; [grant] is served at once. Unused packages are not removed here, that is
     * left to the service.
     */
    private fun viaCli(app: Context, grant: Boolean) {
        val wait = lastCli + CLI_GAP_MS - SystemClock.elapsedRealtime()
        if (!grant && wait > 0) return refreshIn(wait)
        lastCli = SystemClock.elapsedRealtime()
        // No root or no command line: the state stays as it is.
        val enabled = VectorCli.isEnabled(app.packageName) ?: return
        if (!enabled) {
            mutableState.value = ScopeState(byCli = true)
            return
        }
        val scope = settle(app, grant) { VectorCli.scope(app.packageName) } ?: return
        mutableState.value = ScopeState(true, scope.granted, scope.missing, byCli = true)
    }

    private fun viaService(app: Context, vector: XposedService, grant: Boolean) {
        val unused = ScopeTargets.unused(app, vector.scope).filter(VectorCli::isPackage)
        if (unused.isNotEmpty()) {
            Log.i(TAG, "removeScope=$unused")
            runCatching { vector.removeScope(unused) }.onFailure { Log.w(TAG, "removeScope failed", it) }
        }
        val scope = settle(app, grant) { ScopeTargets.granted(vector.scope) } ?: return
        mutableState.value = ScopeState(true, scope.granted, scope.missing, byCli = VectorCli.works)
        // Vector's own request: once for each set of missing packages, and for a press the command
        // line could not serve. Never shown on vivo.
        if (scope.missing.isEmpty() || scope.added || !grant && scope.missing == lastRequest) return
        lastRequest = scope.missing
        askVector(vector, scope)
    }

    private class Scope(val granted: List<String>, val missing: List<String>, val added: Boolean)

    /** The scope [read] gives, with what is missing added when [grant]; null when it cannot be read. */
    private fun settle(app: Context, grant: Boolean, read: () -> List<String>?): Scope? {
        var granted = read() ?: return null
        // The scope before the add is the one to compare with: only what the add brings is
        // restarted, also when nothing was seen before.
        restartGranted(app, granted)
        var missing = missing(app, granted)
        val added = grant && missing.isNotEmpty() && VectorCli.add(app.packageName, missing)
        if (added) {
            granted = read() ?: return null
            restartGranted(app, granted)
            missing = missing(app, granted)
        }
        Log.i(TAG, "granted=$granted missing=$missing")
        return Scope(granted, missing, added)
    }

    private fun missing(app: Context, granted: List<String>) = ScopeTargets.required(app).filter { it !in granted }

    private fun askVector(vector: XposedService, scope: Scope) {
        val request = ++requestId
        fun problem(text: Txt) {
            mutableState.value = ScopeState(true, scope.granted, mutableState.value.missing, problem = text)
        }
        Log.i(TAG, "requestScope=${scope.missing}")
        vector.requestScope(ScopeTargets.requestNames(scope.missing), object : XposedService.OnScopeEventListener {
            override fun onScopeRequestApproved(approved: List<String>) {
                ++requestId
                Log.i(TAG, "Scope approved: $approved")
                requestMissing()
            }

            override fun onScopeRequestFailed(message: String) {
                ++requestId
                Log.e(TAG, message)
                problem(Txt("Vector: $message", "Vector: $message"))
            }
        })
        handler.postDelayed({
            if (request != requestId || service !== vector) return@postDelayed
            Log.w(TAG, "Scope consent callback timed out; no grant assumed")
            problem(Txt("Vector не подтвердил запрос. Проверьте уведомление Vector или scope модуля в менеджере; нажмите для повтора",
                "Vector has not confirmed the request. Check its notification or the module's scope in the manager; tap to ask again"))
        }, CONSENT_MS)
    }

    /**
     * A keyboard, the installer or the Google app running when the scope took it in gets the module
     * from its next start: every running process of it is killed now. Vector's own approval callback
     * never comes when its request could not be shown (vivo), so newly granted packages are found by
     * comparing the scope with the one seen last ([KNOWN]). The first scope seen (a new install,
     * cleared data, an update from a build without [KNOWN]) has nothing to compare with: it is only
     * remembered, or every keyboard and the Google app would be killed for nothing. An empty read
     * (the service just bound, the command line without rows) is not remembered either: at the next
     * read the whole scope would look new.
     */
    private fun restartGranted(app: Context, granted: List<String>) {
        if (granted.isEmpty()) return
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val known = prefs.getStringSet(KNOWN, null)
        prefs.edit { putStringSet(KNOWN, granted.toSet()) }
        if (known == null) return
        val stale = ScopeTargets.restartAfterGrant(app, granted - known).filter(VectorCli::isPackage)
        if (stale.isEmpty()) return
        Log.i(TAG, "restart after grant: $stale")
        // Killed, not force-stopped: a force-stop of the current keyboard makes the system pick
        // another one as the default (InputMethodManagerService resets it); a killed one is bound
        // again as it was. An app's other processes are named `package:name`, which pidof does not
        // match, and the Google app runs several.
        val names = stale.joinToString("|") { "$it|$it:*" }
        val script = "ps -A -o PID,NAME | while read -r pid name; do case \"\$name\" in $names) kill -9 \$pid;; esac; done"
        RootShell.run(script).let { if (!it.success) Log.w(TAG, "restart after grant failed: ${it.message}") }
    }
}
