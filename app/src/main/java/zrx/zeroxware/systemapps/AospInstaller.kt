package zrx.zeroxware.systemapps

import android.content.Context
import android.content.res.ColorStateList
import android.widget.ProgressBar
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.reflect.Modifier
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.findField

/**
 * Installs through Android's own installer screens instead of vivo's.
 *
 * vivo's installer (`com.android.packageinstaller`) still carries AOSP's second-generation flow
 * (`com.google.packageinstaller.v2.ui.InstallLaunch`) and sends a request there itself, but only
 * for a "special source" (Google's and CTS installers): at the end of `InstallStart.onCreate`,
 * `if (v && SDK >= 37 && isVersionTwoEnabled) -> InstallLaunch`, with the caller's name, uid and
 * source info in the extras. Every other install goes to vivo's intercept screen
 * (`PackageInterceptActivity`): the external-source prompt, the cloud registration / virus check
 * with its long wait, the "continue install" box.
 *
 * With [SETTING] on, `v` is set right after `b(Z)` (the device-policy check, the last call before
 * that branch; `v` is read nowhere in between), so vivo forwards everything there. AOSP's flow then
 * checks on its own the "unknown apps" permission of the caller, session ownership and device
 * policy. vivo's own checks (cloud scan, SuperGuard, its blocklist, child and health controls)
 * are skipped. Uninstalling stays vivo's.
 *
 * The names are this build's (12.4.2.x, R8): a missing method or field skips the feature with a
 * diagnostic record, and vivo's flow stays.
 *
 * AOSP's screens draw their progress bars with Material Components in the light theme only
 * (`PackageUtil.isMaterialDesignEnabled`: not night). At night they take plain `ProgressBar`s
 * styled `?android:progressBarStyleHorizontal`, which vivo's dark dialog theme draws as a thick
 * grey striped band; they get the framework's Material drawables instead ([fixProgressBars]).
 */
object AospInstaller {
    const val PACKAGE = "com.android.packageinstaller"
    const val SETTING = "zeroxware_aosp_installer"
    private const val FEATURE = "AospInstaller"
    private const val START = "com.android.packageinstaller.InstallStart"
    private const val LAUNCH = "com.google.packageinstaller.v2.ui.InstallLaunch"
    /** `InstallStart.v`: the request comes from a special source, sent to [LAUNCH]. */
    private const val SPECIAL = "v"
    /** `InstallStart.b(boolean)`: checkDevicePolicyRestrictions, called just before the branch. */
    private const val POLICY = "b"
    /** AOSP's one dialog for every install stage; its bars are kept in these fields. */
    private const val SCREEN = "com.google.packageinstaller.v2.ui.fragments.InstallationFragment"
    private val BARS = listOf("mIndeterminateProgressBar", "mProgressBar")

    fun install(loader: ClassLoader) {
        val start = runCatching { HookDiagnostics.findClass(START, false, loader) }.getOrElse {
            return HookDiagnostics.event(FEATURE, "CLASS_MISSING", START, it)
        }
        // Without AOSP's screens in this build there is nothing to forward to.
        runCatching { HookDiagnostics.findClass(LAUNCH, false, loader) }.onFailure {
            return HookDiagnostics.event(FEATURE, "CLASS_MISSING", LAUNCH, it)
        }
        val boolean = Boolean::class.javaPrimitiveType
        val special = start.declaredFields.firstOrNull { it.name == SPECIAL && it.type == boolean && !Modifier.isStatic(it.modifiers) }
        val policy = start.declaredMethods.firstOrNull {
            it.name == POLICY && it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(boolean)) &&
                !Modifier.isStatic(it.modifiers)
        }
        if (special == null || policy == null) return HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "$START#$POLICY(Z) / $SPECIAL:Z")
        special.isAccessible = true
        HookBridge.hookMethod(policy, object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                if (!SettingCache.on(SETTING)) return
                if (special.getBoolean(param.thisObject)) return
                special.setBoolean(param.thisObject, true)
                HookDiagnostics.applied(FEATURE, "install request sent to AOSP's installer")
            }
        })
        HookDiagnostics.guarded(FEATURE, "progress bars") { fixProgressBars(loader) }
    }

    private fun fixProgressBars(loader: ClassLoader) {
        val screen = HookDiagnostics.findClass(SCREEN, false, loader)
        val fields = BARS.mapNotNull(screen::findField)
        if (fields.size != BARS.size) return HookDiagnostics.event(FEATURE, "UNSUPPORTED_SIGNATURE", "$SCREEN progress bar fields: ${fields.size}")
        HookBridge.hookAllMethods(screen, "onCreateDialog", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                fields.forEach { field -> (field.get(param.thisObject) as? ProgressBar)?.let(::materialBar) }
            }
        })
    }

    /**
     * A plain bar (the Material Components one of the light theme is left alone) gets the
     * framework's Material drawables: a thin track with the moving segments, or the filled share
     * of it, in the dialog's accent.
     */
    private fun materialBar(bar: ProgressBar) {
        if (bar.javaClass != ProgressBar::class.java) return
        val context = bar.context
        fun drawable(name: String) = context.resources.getIdentifier(name, "drawable", "android").takeIf { it != 0 }
            ?.let { runCatching { context.getDrawable(it) }.getOrNull() }
        val accent = accent(context)
        if (bar.isIndeterminate) {
            bar.indeterminateDrawable = drawable("progress_indeterminate_horizontal_material") ?: return
            accent?.let { bar.indeterminateTintList = it }
        } else {
            bar.progressDrawable = drawable("progress_horizontal_material") ?: return
            accent?.let {
                bar.progressTintList = it
                bar.progressBackgroundTintList = it
            }
        }
        HookDiagnostics.applied(FEATURE, "Material progress bar")
    }

    private fun accent(context: Context): ColorStateList? {
        val values = context.obtainStyledAttributes(intArrayOf(android.R.attr.colorAccent))
        return try {
            values.getColorStateList(0)
        } finally {
            values.recycle()
        }
    }
}
