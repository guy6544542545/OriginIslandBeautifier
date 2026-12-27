package zrx.zeroxware.icons

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Drawable
import android.util.Xml
import java.io.InputStream
import org.xmlpull.v1.XmlPullParser

/**
 * The ADW / Nova `appfilter.xml` of an installed icon pack: which drawable of the pack stands for
 * which activity. Packs keep it in assets or in res/raw.
 */
internal class IconPackFilter private constructor(
    /** Flattened component name to drawable name. */
    val byComponent: Map<String, String>,
    /** Package name to the first drawable listed for any of its activities. */
    val byPackage: Map<String, String>,
    /** Drawable named by the pack's `<iconmask img=...>`, if any. */
    val maskName: String?,
) {
    companion object {
        /** Reads the filter of [packageName] through its package context [pack]; null when it has none. */
        fun read(pack: Context, packageName: String): IconPackFilter? {
            val stream = open(pack, packageName) ?: return null
            val components = LinkedHashMap<String, String>()
            val packages = LinkedHashMap<String, String>()
            var mask: String? = null
            runCatching {
                stream.use {
                    val xml = Xml.newPullParser()
                    xml.setInput(it, "UTF-8")
                    var event = xml.eventType
                    while (event != XmlPullParser.END_DOCUMENT) {
                        if (event == XmlPullParser.START_TAG) when (xml.name.lowercase()) {
                            "iconmask" -> mask = attr(xml, "img")
                            "item" -> {
                                val target = attr(xml, "component")?.let(::componentOf)
                                val drawable = attr(xml, "drawable")
                                if (target != null && !drawable.isNullOrBlank()) {
                                    components[target.flattenToString()] = drawable
                                    packages.putIfAbsent(target.packageName, drawable)
                                }
                            }
                        }
                        event = xml.next()
                    }
                }
            }
            return IconPackFilter(components, packages, mask)
        }

        private fun open(pack: Context, packageName: String): InputStream? =
            runCatching { pack.assets.open("appfilter.xml") }.getOrNull()
                ?: pack.resources.getIdentifier("appfilter", "raw", packageName).takeIf { it != 0 }
                    ?.let { runCatching { pack.resources.openRawResource(it) }.getOrNull() }

        private fun attr(xml: XmlPullParser, name: String): String? =
            (0 until xml.attributeCount).firstOrNull { xml.getAttributeName(it).equals(name, ignoreCase = true) }
                ?.let(xml::getAttributeValue)

        /** `ComponentInfo{pkg/.Activity}` or `pkg/cls` as a component; relative class names are expanded. */
        private fun componentOf(raw: String): ComponentName? =
            ComponentName.unflattenFromString(raw.trim().removePrefix("ComponentInfo{").removeSuffix("}"))
                ?.takeIf { isPackageName(it.packageName) }

        /** Dotted Java-style package name; also what the theme folder accepts as a file name. */
        fun isPackageName(name: String): Boolean = PACKAGE.matches(name)

        private val PACKAGE = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")

        /** The pack's drawable (or mipmap) called [name], or null. */
        fun drawable(pack: Context, packageName: String, name: String): Drawable? {
            val res = pack.resources
            val id = res.getIdentifier(name, "drawable", packageName).takeIf { it != 0 }
                ?: res.getIdentifier(name, "mipmap", packageName).takeIf { it != 0 }
                ?: return null
            return runCatching { res.getDrawable(id, pack.theme) }.getOrNull()
        }
    }
}
