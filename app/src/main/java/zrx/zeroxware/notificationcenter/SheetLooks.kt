package zrx.zeroxware.notificationcenter

import android.graphics.RectF
import android.view.View
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.glass.ShellGlass

/**
 * Notification cards on the sheet look as on the lock screen. The sheet's wallpaper lies in a
 * window behind the shade's, as the lock screen's does, so the cards keep vivo's content type 2
 * (what lies behind the window) and only their look changes: vivo sets a card up for its shade
 * with vivo's static `applyBlur(card)` (the smooth glass style 414) and for
 * its lock screen with `applyBlur(card, fullAodAmount)` (its lock screen glass, 4 blur passes,
 * the lock screen's dynamic colours), with the amount at 1 while the phone is awake. On the sheet
 * the shade set-up gives the lock screen one instead, the cards set up before are switched
 * when the sheet comes, and all go back to the shade look when it is gone. Heads-up cards
 * (background type 1) have a set-up of their own and keep it.
 */
internal object SheetCards {
    /**
     * Where vivo's static `applyBlur` set-ups lie: one class up to 17.1.13.6; from 17.1.13.26
     * R8 merged them into unrelated classes (the shade one into `AppScaleBlacklist`, the lock
     * screen one into `PluginCapsule`), so each is looked up in all of them by signature.
     */
    private val LOOKS = listOf(
        "com.vivo.fastrenderengine.utils.e",
        "com.vivo.keyguard.unlockanim.AppScaleBlacklist",
        "com.vivo.systemui.plugin.PluginCapsule",
    )
    private const val CARD = "com.android.systemui.statusbar.notification.row.NotificationBackgroundView"
    /** The card's full AOD amount while the phone is awake. */
    private const val AWAKE = 1f

    private var shadeLook: Method? = null
    private var lockLook: Method? = null
    private var backgroundType: Method? = null
    private var onSheet = false
    /**
     * The cards on this sheet wear the home screen's glass under Like Apple ([ShellGlass.pane]).
     * Not in the lock screen look: those masks tone the glass by what lies behind it alone, and
     * the expanded list over the light top of the wallpaper comes out lighter than the stack; the
     * cards keep vivo's lock screen glass, as on its lock screen.
     */
    private var shell = true
    /** The shade's cards (vivo set them up for it), and whether they have the lock screen look now. */
    private val cards = WeakHashMap<View, Boolean>()

    fun install(loader: ClassLoader) {
        HookDiagnostics.optional(CoverSheet.FEATURE, "card looks") {
            val card = Class.forName(CARD, false, loader)
            val looks = LOOKS.mapNotNull { runCatching { Class.forName(it, false, loader) }.getOrNull() }
            fun look(vararg types: Class<*>?) = looks.firstNotNullOfOrNull { type ->
                runCatching { type.getDeclaredMethod("applyBlur", *types) }.getOrNull()
                    ?.takeIf { Modifier.isStatic(it.modifiers) }
            }?.apply { isAccessible = true } ?: throw NoSuchMethodException("applyBlur(${types.joinToString { it?.simpleName.toString() }})")
            val shade = look(card)
            lockLook = look(card, Float::class.javaPrimitiveType)
            backgroundType = runCatching { card.getMethod("getBackgroundType") }.getOrNull()
            shadeLook = shade
            HookBridge.hookMethod(shade, object : DiagnosticHook(owner = CoverSheet.FEATURE) {
                override fun beforeSafe(param: MethodHookParam) {
                    val view = param.thisObject as? View ?: param.args[0] as? View ?: return
                    cards[view] = onSheet
                    // On the sheet the card is the home screen's glass (under Like Apple).
                    ShellGlass.pane(view, onSheet && shell)
                    if (onSheet) param.result = lockLook?.invoke(null, view, AWAKE)
                }
            })
            val content = runCatching {
                Class.forName("com.vivo.blur.VivoNotificationBlurController", false, loader).getMethod("getContentType").invoke(null)
            }.getOrNull()
            val owners = "${shade.declaringClass.name}/${lockLook?.declaringClass?.name}"
            HookDiagnostics.event(CoverSheet.FEATURE, "REGISTERED", "card looks in $owners (lock screen content type $content)")
        }
    }

    fun onSheet(on: Boolean, shellGlass: Boolean = true) {
        if (onSheet == on) return
        onSheet = on
        if (on) shell = shellGlass
        // Detached cards too: a row out of the list keeps its look and may come back into it.
        for ((card, lock) in cards.entries.toList()) {
            if (lock == on) continue
            HookDiagnostics.attempt(CoverSheet.FEATURE, "card look") {
                // A card vivo set up for the shade since may have become a heads-up one.
                if (backgroundType?.invoke(card) != 0) return@attempt
                ShellGlass.pane(card, on && shell)
                if (on) lockLook?.invoke(null, card, AWAKE) else shadeLook?.invoke(null, card)
                cards[card] = on
                card.invalidate()
            }
        }
    }
}

/**
 * vivo's button that clears the notifications is glass of what lies under it in the shade's own
 * window (content type 1 drawn on the window's underlay: `setMaterial(style, 1)` and
 * `setMaterialDrawOnHwUnderlay`, its icon too). On the sheet the wallpaper is a window of its
 * own behind the shade's and the holder blur is held at 0: with no card behind it the button
 * had nothing to bend and was clear. On the sheet vivo's own set-up of the button
 * (`updateBlurVisible`) gives it glass of what lies behind the window, as the cards; once the
 * sheet is gone it is set up as vivo has it.
 */
internal object SheetClearAll {
    private const val BUTTON = "com.vivo.systemui.statusbar.ui.NotificationClearAllImageView"
    private const val BUILDER = "com.spacesystem.materialsdk.Builder"
    private const val DELEGATOR = "com.vivo.blur.VivoMaterialBlurDelegator"
    private const val IN_WINDOW = 1
    private const val BEHIND_WINDOW = 2

    private var setUp: Method? = null
    private var onSheet = false
    /** vivo sets a button up while the sheet is on: its in-window glass becomes glass of what lies behind the window. */
    private var behind = false
    private val buttons = WeakHashMap<View, Boolean>()

    fun install(loader: ClassLoader) {
        HookDiagnostics.optional(CoverSheet.FEATURE, "clear all button look") {
            val button = Class.forName(BUTTON, false, loader)
            val update = button.getMethod("updateBlurVisible")
            val builder = Class.forName(BUILDER, false, loader)
            val delegator = Class.forName(DELEGATOR, false, loader)
            val int = Int::class.javaPrimitiveType
            val material = builder.getMethod("setMaterial", int, int)
            val force = delegator.getMethod("setMaterialForce", View::class.java, int, int)
            val underlay = delegator.getMethod("setMaterialDrawOnHwUnderlay", View::class.java, Boolean::class.javaPrimitiveType)
            HookBridge.hookMethod(update, object : DiagnosticHook(owner = CoverSheet.FEATURE) {
                override fun beforeSafe(param: MethodHookParam) {
                    (param.thisObject as? View)?.let { buttons[it] = onSheet }
                    behind = onSheet
                }

                override fun afterSafe(param: MethodHookParam) {
                    behind = false
                }
            })
            // Glass mode (Builder.setMaterial(style, 1)) and plain blur (setMaterialForce(view, 0, 1)).
            HookBridge.hookMethod(material, object : DiagnosticHook(owner = CoverSheet.FEATURE) {
                override fun beforeSafe(param: MethodHookParam) {
                    if (behind && param.args[1] == IN_WINDOW) param.args[1] = BEHIND_WINDOW
                }
            })
            HookBridge.hookMethod(force, object : DiagnosticHook(owner = CoverSheet.FEATURE) {
                override fun beforeSafe(param: MethodHookParam) {
                    if (behind && param.args[2] == IN_WINDOW) param.args[2] = BEHIND_WINDOW
                }
            })
            HookBridge.hookMethod(underlay, object : DiagnosticHook(owner = CoverSheet.FEATURE) {
                override fun beforeSafe(param: MethodHookParam) {
                    if (behind && param.args[1] == true) param.args[1] = false
                }
            })
            setUp = update
        }
    }

    fun onSheet(on: Boolean) {
        if (onSheet == on) return
        onSheet = on
        val update = setUp ?: return
        for ((button, look) in buttons.entries.toList()) {
            if (look == on) continue
            HookDiagnostics.attempt(CoverSheet.FEATURE, "clear all button look") {
                update.invoke(button)
                button.invalidate()
            }
        }
    }
}

/**
 * vivo's glass material on the pane, set up as the launcher sets up its glass folders and icons
 * (its glass theme): content type 2 (what lies behind the shade's window: the app or the home
 * screen), the lens of 140 / 60, a light inner edge, the theme's tint layers over a barely
 * blurred backdrop, refreshed at 120 fps (left at vivo's default the glass lags behind the
 * moving pane and looks jerky) with 4 blur passes. The region is the whole view, so it moves
 * with the pane.
 */
internal object PaneGlass {
    private val f = Float::class.javaPrimitiveType!!
    private val i = Int::class.javaPrimitiveType!!
    private var alphaSetter: Method? = null
    private var alphaAsked = false

    fun apply(view: View, radius: Float, night: Boolean): Boolean = runCatching {
        fun call(name: String, vararg args: Any) {
            val types = args.map { if (it is Float) f else i }.toTypedArray()
            View::class.java.getMethod(name, *types).invoke(view, *args)
        }
        ShellGlass.pane(view)
        View::class.java.getMethod("setMaterial", i, i).invoke(view, 0, 2)
        HookDiagnostics.optional(CoverSheet.FEATURE, "View.setMaterialFPS") { call("setMaterialFPS", 120) }
        runCatching { call("chooseMaterialBlurIteration", 4) }
        call("setGlassEffectCustomized", 140f, 60f)
        call("setGlassEffectInnerStrokeLight", -1, 0.45f, 0f, 1f, 1f, 4, 0.4f)
        if (night) {
            call("setMaterialCustomized", 0.02f, 40f, 0x000000, 0.35f, 2, 0xBFBFBF, 0.08f, 0, 0xFFFFFF, 0f, 0, 1f, 0)
        } else {
            call("setMaterialCustomized", 0.02f, 20f, 0xE6E6E6, 0.1f, 0, 0x262626, 0.1f, 7, 0xFFFFFF, 0f, 0, 1f, 0)
        }
        call("setMaterialCornerRadius", radius)
        View::class.java.getMethod("setMaterialRegion", RectF::class.java, f)
            .invoke(view, RectF(0f, 0f, view.width.toFloat(), view.height.toFloat()), radius)
        view.invalidate()
    }.onFailure { HookDiagnostics.event(CoverSheet.FEATURE, "NOT_APPLIED", "pane glass material", it) }.isSuccess

    /** Drops the material: unseen it would still sample and blur on every frame. */
    fun clear(view: View) {
        HookDiagnostics.attempt(CoverSheet.FEATURE, "pane glass off") { View::class.java.getMethod("clearMaterial").invoke(view) }
    }

    /** The material is drawn past View.alpha and has an alpha of its own; the view's own drawing keeps its alpha. */
    fun alpha(view: View, alpha: Float) {
        if (!alphaAsked) {
            alphaAsked = true
            alphaSetter = runCatching { View::class.java.getMethod("setMaterialAlpha", f) }.getOrNull()
        }
        alphaSetter?.let { runCatching { it.invoke(view, alpha.coerceIn(0f, 1f)) } }
    }
}
