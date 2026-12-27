package zrx.zeroxware.core

import java.util.Locale

/**
 * [ru] on a phone set to Russian, [en] on any other: for texts that hooked processes put on the
 * screen. The language picked in this app is not known there.
 */
internal fun phoneText(ru: String, en: String): String = if (Locale.getDefault().language == "ru") ru else en
