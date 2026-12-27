package zrx.zeroxware.app

import android.content.SharedPreferences
import android.util.Base64
import org.json.JSONObject
import zrx.zeroxware.BuildConfig

/**
 * Every setting of the module in one JSON file: the Settings.Global keys the hooks read, Android's
 * own keys the catalog switches ([ANDROID_KEYS]), and the app's own preferences (icon packs, look).
 * Importing writes the global keys back through root, each value base64-wrapped so names with
 * tabs, quotes or line breaks survive the shell.
 */
object SettingsBackup {
    private const val FORMAT = "zeroxware-settings"
    private const val VERSION = 1
    private const val PREFIX = "zeroxware_"
    private val KEY = Regex("[a-z0-9_]+")

    /** Android's own Settings.Global keys that catalog switches write: no `zeroxware_` prefix. */
    private val ANDROID_KEYS = setOf(Keys.POWER_VOLUME_UP)

    private fun ours(key: String) = key.matches(KEY) && (key.startsWith(PREFIX) || key in ANDROID_KEYS)

    /** `settings list global` lines of the module's keys, as one map. */
    fun parseGlobal(listing: String): Map<String, String> = listing.lineSequence()
        .mapNotNull { line -> line.indexOf('=').takeIf { it > 0 }?.let { line.substring(0, it) to line.substring(it + 1) } }
        .filter { (key, _) -> ours(key) }
        .toMap(sortedMapOf())

    fun export(global: Map<String, String>, preferences: SharedPreferences): String {
        val json = JSONObject()
        json.put("format", FORMAT)
        json.put("version", VERSION)
        json.put("app", BuildConfig.VERSION_NAME)
        json.put("global", JSONObject(global as Map<*, *>))
        val prefs = JSONObject()
        preferences.all.forEach { (key, value) ->
            val type = when (value) {
                is Boolean -> "boolean"
                is Int -> "int"
                is Long -> "long"
                is Float -> "float"
                is String -> "string"
                else -> return@forEach
            }
            prefs.put(key, JSONObject().put("type", type).put("value", value))
        }
        json.put("app_prefs", prefs)
        return json.toString(2)
    }

    class Parsed(val global: Map<String, String>, val prefs: JSONObject?)

    fun parse(text: String): Parsed {
        val json = JSONObject(text)
        require(json.optString("format") == FORMAT) { t("Это не файл настроек ZeroXWare", "Not a ZeroXWare settings file") }
        val global = json.optJSONObject("global") ?: JSONObject()
        val values = LinkedHashMap<String, String>()
        global.keys().forEach { key ->
            if (ours(key)) values[key] = global.get(key).toString()
        }
        return Parsed(values, json.optJSONObject("app_prefs"))
    }

    /** Root shell lines that set [values]; a value of "null" deletes its key. */
    fun importCommand(values: Map<String, String>): String = values.entries.joinToString("\n") { (key, value) ->
        if (value == "null") "settings delete global $key"
        else {
            val encoded = Base64.encodeToString(value.toByteArray(), Base64.NO_WRAP)
            "settings put global $key \"\$(echo '$encoded' | base64 -d)\""
        }
    }

    fun restorePreferences(prefs: JSONObject, preferences: SharedPreferences) {
        val editor = preferences.edit()
        prefs.keys().forEach { key ->
            val entry = prefs.optJSONObject(key) ?: return@forEach
            when (entry.optString("type")) {
                "boolean" -> editor.putBoolean(key, entry.optBoolean("value"))
                "int" -> editor.putInt(key, entry.optInt("value"))
                "long" -> editor.putLong(key, entry.optLong("value"))
                "float" -> editor.putFloat(key, entry.optDouble("value").toFloat())
                "string" -> editor.putString(key, entry.optString("value"))
            }
        }
        editor.apply()
    }
}
