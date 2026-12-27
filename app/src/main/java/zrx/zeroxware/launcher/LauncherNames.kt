package zrx.zeroxware.launcher

import android.graphics.drawable.Drawable

/**
 * Obfuscated names in vivo's launcher (com.bbk.launcher2). Each launcher build may shift them: 17.0.0.402
 * (firmware 17.1.11.8) moved most (c9.c -> d9.c, ItemIcon.C7 -> I7, model x9 -> w9, ...), 17.0.0.422
 * (firmware 17.1.13.6) moved many back to the older names and some to new ones (MaterialEffectManager
 * c9.d, its utils bn.l, ItemIcon.J7, DragLayer.S1). 17.0.0.454 (firmware 17.1.13.26) keeps every class
 * of 17.0.0.422 and shifts a few methods by one letter (ItemIcon J7 -> K7, i8 -> j8, N6 -> O6, o8 -> p8,
 * DragLayer S1 -> Y1, MorphItemIcon ma -> pa, the morph presenter's j4 -> k4, IconWindow q -> r).
 * 17.0.0.473 shifts ItemIcon and MorphItemIcon again but keeps Y1, k4 and r. Old names often
 * belong to other classes or methods in another build, so names are picked by the
 * launcher's generation, not by trying them in turn.
 */
internal object LauncherNames {
    /** Launchers before 17.0.0.402. */
    const val OLD = 0
    /** 17.0.0.402. */
    const val G402 = 1
    /** 17.0.0.422 and 17.0.0.424. */
    const val G422 = 2
    /** 17.0.0.454. */
    const val G454 = 3
    /** 17.0.0.473. */
    const val G473 = 4

    private const val ITEM_ICON = "com.bbk.launcher2.icon.ItemIcon"
    private const val MORPH_ICON = "com.bbk.launcher2.icon.morph.MorphItemIcon"
    private const val MODEL = "com.bbk.launcher2.launcherCommon.mode.e"
    private const val ATTRIBUTES = "com.bbk.launcher2.launcherCommon.mode.a"

    @Volatile
    private var generation: Int? = null

    fun generation(loader: ClassLoader?): Int = generation ?: run {
        fun has(vararg names: String) = names.all { runCatching { Class.forName(it, false, loader) }.isSuccess }
        when {
            // Both appear only from 17.0.0.422 on (e1.b and v1.g exist there too, as other classes).
            has("c9.d", "bn.l") -> when {
                hasIconBindings(loader, "qa", "k8") -> G473
                hasIconBindings(loader, "pa", "j8") -> G454
                else -> G422
            }
            has("e1.b", "v1.g") -> G402
            else -> OLD
        }.also { generation = it }
    }

    /** The same classes ship across builds. Both binding signatures identify the icon implementation. */
    private fun hasIconBindings(loader: ClassLoader?, morph: String, span: String): Boolean = runCatching {
        fun type(name: String) = Class.forName(name, false, loader)
        val model = type(MODEL)
        type(MORPH_ICON).getDeclaredMethod(morph, model, type(ATTRIBUTES), Boolean::class.javaPrimitiveType).returnType == Void.TYPE &&
            type(ITEM_ICON).getDeclaredMethod(span, Drawable::class.java, model).returnType == Void.TYPE
    }.getOrDefault(false)

    /** Whether the launcher is 17.0.0.402 or newer. */
    fun renamed(loader: ClassLoader?): Boolean = generation(loader) >= G402

    /** Whether the launcher has the classes of 17.0.0.422 (17.0.0.422 and newer). */
    fun since422(loader: ClassLoader?): Boolean = generation(loader) >= G422

    /** Later generations inherit the previous name unless it moved. */
    fun pick(
        loader: ClassLoader?, old: String, g402: String, g422: String, g454: String = g422, g473: String = g454,
    ): String = when (generation(loader)) {
        G473 -> g473
        G454 -> g454
        G422 -> g422
        G402 -> g402
        else -> old
    }

    /** Model getters (launcherCommon.mode.f): component, span X, span Y. */
    fun componentGetter(loader: ClassLoader?) = pick(loader, "M2", "N2", "O2")
    fun spanXGetter(loader: ClassLoader?) = pick(loader, "x9", "w9", "A9")
    fun spanYGetter(loader: ClassLoader?) = pick(loader, "m9", "l9", "p9")

    /** The launcher's bridge to SurfaceFlinger's app window animations (log tag "AnimationServer"). */
    fun animationServer(loader: ClassLoader?) = pick(loader, "u.m", "v.m", "u.m")

    /** IconWindow (the icon layer SurfaceFlinger flies) and its updateBuffer(Bitmap, SurfaceControl, String, boolean, boolean). */
    fun iconWindow(loader: ClassLoader?) = pick(loader, "u.f", "v.f", "u.f")
    fun iconWindowUpload(loader: ClassLoader?) = pick(loader, "q", "q", "q", "r")

    /** ItemIcon.setItemIconDrawableAlpha(int, boolean). */
    fun iconAlpha(loader: ClassLoader?) = pick(loader, "C7", "I7", "J7", "K7", "L7")

    /** ItemIcon's binding of a spanning icon's picture, (Drawable, e). */
    fun spanBind(loader: ClassLoader?) = pick(loader, "d8", "h8", "i8", "j8", "k8")
}
