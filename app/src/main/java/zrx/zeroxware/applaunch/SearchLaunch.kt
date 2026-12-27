package zrx.zeroxware.applaunch

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.widget.ImageView
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.util.concurrent.atomic.AtomicReference
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.core.SettingCache
import zrx.zeroxware.core.pixels

/** Global Search owns the icon view, while the launcher owns the window transition. */
internal object SearchLaunch {
    const val SETTING = "zeroxware_app_search_launch"
    private const val FEATURE = AppLaunchMotion.FEATURE
    private const val ACTION = "zrx.zeroxware.SEARCH_LAUNCH"
    private const val MAX_AGE_MS = 1000L
    private const val MAX_SIDE = 384

    private class Origin(val rect: RectF, val icon: Bitmap, val at: Long)
    private val pending = AtomicReference<Origin>()
    private var registered = false

    /** Both the grid cell and the whole app result row handle the click, not the ImageView. */
    fun installSearch() {
        HookBridge.hookMethod(View::class.java.getDeclaredMethod("performClick"), object : DiagnosticHook(owner = FEATURE) {
            override fun beforeSafe(param: MethodHookParam) {
                val row = param.thisObject as? View ?: return
                if (row.id == View.NO_ID || !SettingCache.on(SETTING)) return
                val name = runCatching { row.resources.getResourceEntryName(row.id) }.getOrNull()
                fun child(id: String): View? {
                    val key = row.resources.getIdentifier(id, "id", HookRouter.GLOBAL_SEARCH)
                    return if (key == 0) null else row.findViewById(key)
                }
                val icon = when (name) {
                    "favorite_app_item" -> child("favorite_app_icon")
                    "list_view_item" -> if (child("app_title") != null && child("locate") != null) child("icon") else null
                    else -> null
                } as? ImageView ?: return
                send(icon)
            }
        })
    }

    private fun send(view: ImageView) {
        if (!view.isShown || view.drawable == null || view.width !in 1..MAX_SIDE || view.height !in 1..MAX_SIDE) return
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(image))
        // Search includes transparent padding on all four sides. Fit the window to the plate.
        val pixels = image.pixels() ?: return
        var left = image.width
        var top = image.height
        var right = 0
        var bottom = 0
        for (i in pixels.indices) {
            if (pixels[i] ushr 24 < 32) continue
            val x = i % image.width
            val y = i / image.width
            left = minOf(left, x)
            top = minOf(top, y)
            right = maxOf(right, x + 1)
            bottom = maxOf(bottom, y + 1)
        }
        if (right <= left || bottom <= top) return
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val icon = Bitmap.createBitmap(image, left, top, right - left, bottom - top)
        val intent = Intent(ACTION).setPackage(HookRouter.LAUNCHER)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND or Intent.FLAG_RECEIVER_REGISTERED_ONLY)
            .putExtra("at", SystemClock.uptimeMillis())
            .putExtra("x", location[0] + left).putExtra("y", location[1] + top).putExtra("icon", icon)
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true)
        view.context.sendBroadcast(intent, null, options.toBundle())
        HookDiagnostics.event(FEATURE, "APPLIED", "search icon ${icon.width}x${icon.height}")
    }

    /** Register once on the launcher's application, never retain a launcher activity. */
    fun register(context: Context) {
        if (registered) return
        context.applicationContext.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (sentFromPackage != HookRouter.GLOBAL_SEARCH || intent.action != ACTION) return
                HookDiagnostics.attempt(FEATURE, "receive search icon") {
                    val icon = intent.getParcelableExtra("icon", Bitmap::class.java) ?: return@attempt
                    if (icon.width !in 1..MAX_SIDE || icon.height !in 1..MAX_SIDE) return@attempt
                    val x = intent.getIntExtra("x", -1).toFloat()
                    val y = intent.getIntExtra("y", -1).toFloat()
                    val rect = RectF(x, y, x + icon.width, y + icon.height)
                    pending.set(Origin(rect, icon, intent.getLongExtra("at", 0)))
                }
            }
        }, IntentFilter(ACTION), Context.RECEIVER_EXPORTED)
        registered = true
    }

    /** Only consume a click for vivo's own GlobalSearchTransitManager scene on this display. */
    fun take(vivo: VivoTransition): Bitmap? {
        val origin = pending.get() ?: return null
        if (!vivo.open || !vivo.hasWindow || vivo.type != VivoTransition.TYPE_ICON) return null
        if (!pending.compareAndSet(origin, null) || SystemClock.uptimeMillis() - origin.at !in 0..MAX_AGE_MS) return null
        if (!SettingCache.on(SETTING) || vivo.target?.contains(origin.rect) != true) return null
        val start = vivo.start ?: return null
        val loader = GenieStart.home?.get()?.classLoader ?: return null
        val manager = HookDiagnostics.findClass("apptransition.v", false, loader, FEATURE)
        if (manager.getMethod("isAnimFromGlobalSearch").invoke(manager.getField("INSTANCE").get(null)) != true) return null
        // GlobalSearchAnimCreateHelper gives both the window and IconAnimData this same RectF.
        start.set(origin.rect)
        return origin.icon
    }
}
