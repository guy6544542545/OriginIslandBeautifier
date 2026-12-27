package zrx.zeroxware.icons

import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics
import zrx.zeroxware.core.byDay

/** Apps' icons straight from their resources, before vivo themes them, at the highest density. */
internal object AppIcons {
    /** The icon of [component], or null for one that is not there or has none. */
    fun of(context: Context, component: ComponentName): Drawable? = runCatching {
        val activity = activity(context, component) ?: return null
        load(context, activity.applicationInfo, activity.iconResource)
    }.getOrNull()

    /**
     * The icon of a whole package, for those without a launcher activity (watch plugins and the
     * like), whose layers vivo's flattened bitmap would lose.
     */
    fun of(context: Context, packageName: String): Drawable? = application(context, packageName)?.let {
        runCatching { load(context, it, it.icon) }.getOrNull()
    }

    fun activity(context: Context, component: ComponentName): ActivityInfo? =
        runCatching { context.packageManager.getActivityInfo(component, PackageManager.MATCH_DISABLED_COMPONENTS) }.getOrNull()

    fun application(context: Context, packageName: String): ApplicationInfo? =
        runCatching { context.packageManager.getApplicationInfo(packageName, PackageManager.MATCH_DISABLED_COMPONENTS) }.getOrNull()

    /** The icon [id] of [app], its day one when [byDay]: an app may keep another for the night. */
    fun load(context: Context, app: ApplicationInfo, id: Int, byDay: Boolean = false): Drawable? {
        if (id == 0) return null
        val pm = context.packageManager
        val resources = if (byDay) pm.getResourcesForApplication(app, context.resources.configuration.byDay()) else pm.getResourcesForApplication(app)
        return resources.getDrawableForDensity(id, DisplayMetrics.DENSITY_XXXHIGH, null)
    }
}
