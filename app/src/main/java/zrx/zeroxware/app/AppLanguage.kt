package zrx.zeroxware.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.util.Locale

/** The app's own language, Russian or English. Texts carry both ([Txt], [t]) and show [current]. */
object AppLanguage {
    const val ENGLISH = "en"
    const val RUSSIAN = "ru"

    var current by mutableStateOf(RUSSIAN)
        private set

    private fun saved(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** The saved choice; without one, English on an English phone and Russian everywhere else. */
    fun init(context: Context) {
        current = saved(context).getString("app_language", null)
            ?: Locale.getDefault().language.takeIf { it == ENGLISH }
            ?: RUSSIAN
    }

    fun set(context: Context, language: String) {
        current = language
        saved(context).edit { putString("app_language", language) }
    }
}

/** A UI string in both app languages. */
class Txt(val ru: String, val en: String) {
    override fun toString() = if (AppLanguage.current == AppLanguage.RUSSIAN) ru else en
}

fun t(ru: String, en: String) = if (AppLanguage.current == AppLanguage.RUSSIAN) ru else en
