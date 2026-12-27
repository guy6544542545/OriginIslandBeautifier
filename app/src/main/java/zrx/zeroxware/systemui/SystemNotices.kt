package zrx.zeroxware.systemui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.HookRouter
import zrx.zeroxware.core.phoneText

/**
 * "App X detected this screenshot" and "copied to the clipboard" notices.
 *
 * Screenshots: after every capture vivo's SmartShot asks WindowManager to wake the Android 14
 * screen capture callbacks of the visible apps (IWindowManager.notifyScreenshotListeners), and
 * gets those apps back. SmartShot then hands the list to SystemUI ([ACTION_SCREENSHOT_DETECTED],
 * guarded by STATUS_BAR_SERVICE, which SmartShot holds), where the island hook shows it. The hook
 * sits on SmartShot's side of the binder call: on a late-loaded root system_server gets no hooks.
 *
 * Clipboard: vivo kept AOSP's ClipboardListener and its overlay in SystemUI but emptied its
 * start(), so nothing listens. SystemUI either shows its own island card or, in the AOSP mode,
 * feeds the clip to that listener again: the Android copy preview with edit and share.
 */
internal object SystemNotices {
    private const val TAG = "SystemNotices"

    /** 0 off, 1 island card, 2 plain notification. */
    const val SETTING_SCREENSHOT = "zeroxware_screenshot_notice"
    /** 0 off, 1 island card, 2 AOSP copy preview. */
    const val SETTING_CLIPBOARD = "zeroxware_clipboard_notice"

    const val OFF = 0
    const val ISLAND = 1
    const val AOSP = 2

    const val ACTION_SCREENSHOT_DETECTED = "zrx.zeroxware.action.SCREENSHOT_DETECTED"
    const val EXTRA_PACKAGES = "packages"
    /** Held by SmartShot (and system apps); other apps cannot fake the screenshot list. */
    const val SENDER_PERMISSION = "android.permission.STATUS_BAR_SERVICE"

    private const val CLIPBOARD_LISTENER = "com.android.systemui.clipboardoverlay.ClipboardListener"
    private const val MAX_PREVIEW = 60

    /** AOSP's ClipboardListener once SystemUI built it; see [installClipboardListener]. */
    @Volatile private var aospListener: Any? = null

    fun mode(resolver: ContentResolver, key: String) = Settings.Global.getInt(resolver, key, OFF)

    /** In SmartShot: passes on the list of apps that were told about the screenshot. */
    fun installSmartShot() {
        val proxy = HookDiagnostics.findClass("android.view.IWindowManager\$Stub\$Proxy")
        HookBridge.hookAllMethods(proxy, "notifyScreenshotListeners", object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                val apps = (param.result as? List<*>)?.mapNotNull { (it as? ComponentName)?.packageName }?.distinct().orEmpty()
                HookDiagnostics.event(TAG, "CALLBACK", "screenshot listeners: ${apps.joinToString()}")
                if (apps.isEmpty()) return
                val context = HookDiagnostics.currentApplication() ?: return
                if (mode(context.contentResolver, SETTING_SCREENSHOT) == OFF) return
                context.sendBroadcast(Intent(ACTION_SCREENSHOT_DETECTED)
                    .setPackage(HookRouter.SYSTEMUI)
                    .putExtra(EXTRA_PACKAGES, apps.toTypedArray())
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND))
            }
        })
    }

    /** In SystemUI: keeps the AOSP listener vivo builds but never starts. */
    fun installClipboardListener(loader: ClassLoader) {
        val type = runCatching { HookDiagnostics.findClass(CLIPBOARD_LISTENER, false, loader) }.getOrNull() ?: return
        HookBridge.hookAllConstructors(type, object : DiagnosticHook() {
            override fun afterSafe(param: MethodHookParam) {
                aospListener = param.thisObject
                HookDiagnostics.event(TAG, "APPLIED", "AOSP clipboard listener kept")
            }
        })
    }

    /** Shows AOSP's copy preview for the current clip; false when SystemUI never built the listener. */
    fun showAospClipboard(): Boolean {
        val listener = aospListener ?: return false
        return runCatching {
            (listener as ClipboardManager.OnPrimaryClipChangedListener).onPrimaryClipChanged()
            true
        }.onFailure { HookDiagnostics.event(TAG, "CALLBACK_ERROR", "AOSP clipboard overlay", it) }.getOrDefault(false)
    }

    /** The app that put the current clip, from ClipboardManager's hidden getPrimaryClipSource(). */
    fun clipSource(clipboard: ClipboardManager): String? = runCatching {
        clipboard.javaClass.getMethod("getPrimaryClipSource").invoke(clipboard) as? String
    }.getOrNull()

    /** A one-line preview of [clip]; dots for clips the copying app marked sensitive (passwords). */
    fun preview(context: Context, clip: ClipData): String? {
        val sensitive = clip.description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true
        if (sensitive) return "••••••••"
        val item = clip.getItemAt(0) ?: return null
        if (item.uri != null && item.text == null) {
            val image = clip.description?.hasMimeType("image/*") == true
            return if (image) phoneText("Изображение", "Image") else phoneText("Файл", "File")
        }
        val text = runCatching { item.coerceToText(context) }.getOrNull()?.toString()?.replace(Regex("\\s+"), " ")?.trim()
        return text?.takeIf { it.isNotEmpty() }?.let { if (it.length > MAX_PREVIEW) it.take(MAX_PREVIEW - 1) + "…" else it }
    }

    fun appLabel(context: Context, pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)
}
