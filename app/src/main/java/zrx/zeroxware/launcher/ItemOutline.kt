package zrx.zeroxware.launcher

import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import kotlin.math.min

/** A rounded rectangle of a launcher item, in the item's own coordinates. */
internal typealias RoundRect = Pair<RectF, Float>

/**
 * The visible parts of a launcher item: the icon tile and the label for icons and folders, the
 * card for widgets.
 */
internal class ItemOutline(private val view: View) {
    private val density = view.resources.displayMetrics.density
    private val w = view.width.toFloat()
    private val h = view.height.toFloat()

    fun parts(): List<RoundRect> = when {
        view is TextView -> icon(view)
        view is ViewGroup && view.javaClass.name.contains("FolderIcon") -> folder(view)
        else -> null
    } ?: listOf(card())

    private fun icon(view: TextView): List<RoundRect>? {
        val icon = view.compoundDrawables[1] ?: return null
        val width = (icon.bounds.width().takeIf { it > 0 } ?: icon.intrinsicWidth).toFloat()
        val height = (icon.bounds.height().takeIf { it > 0 } ?: icon.intrinsicHeight).toFloat()
        if (width <= 0f || height <= 0f || width > w * 1.05f || height > h) return null
        val space = w - view.compoundPaddingLeft - view.compoundPaddingRight
        val left = view.compoundPaddingLeft + (space - width) / 2f
        val top = view.paddingTop.toFloat()
        val tile = RectF(left, top, left + width, top + height)
        tile.intersect(0f, 0f, w, h)
        return listOfNotNull(rounded(tile), label(view, tile.bottom + view.compoundDrawablePadding, h, 0f))
    }

    private fun folder(view: ViewGroup): List<RoundRect>? {
        val tile = RectF()
        var label: RoundRect? = null
        for (child in view.shownChildren()) {
            if (child is TextView && !child.text.isNullOrBlank() && label == null) {
                label = label(child, child.top + child.paddingTop.toFloat(), child.bottom.toFloat(), child.left.toFloat())
            } else {
                tile.union(child.left.toFloat(), child.top.toFloat(), child.right.toFloat(), child.bottom.toFloat())
            }
        }
        if (!tile.intersect(0f, 0f, w, h) || tile.width() <= 2f || tile.height() <= 2f) return null
        return listOfNotNull(rounded(tile), label?.takeIf { it.first.top >= tile.bottom - 2f })
    }

    private fun rounded(tile: RectF): RoundRect = tile to min(tile.width(), tile.height()) * 0.24f

    /** The label's text as a pill under the tile; null for hidden or empty labels. */
    private fun label(text: TextView, top: Float, limit: Float, offsetX: Float): RoundRect? {
        val content = text.text?.toString()?.takeIf { it.isNotBlank() } ?: return null
        if (text.currentTextColor ushr 24 == 0) return null
        val lines = text.layout?.lineCount?.coerceIn(1, 2) ?: 1
        val height = min(text.lineHeight * lines.toFloat(), limit - top)
        if (height < 4f * density) return null
        val room = (text.width - text.compoundPaddingLeft - text.compoundPaddingRight).toFloat()
        val width = min(text.paint.measureText(content), room).coerceAtMost(w)
        val center = offsetX + text.width / 2f
        val rect = RectF(center - width / 2f, top, center + width / 2f, top + height)
        if (!rect.intersect(0f, 0f, w, limit)) return null
        return if (rect.width() > 4f * density) rect to height / 2f else null
    }

    /** A widget's card: the host view is padded past it, so its content counts. */
    private fun card(): RoundRect {
        val card = RectF(0f, 0f, w, h)
        if (view is ViewGroup) {
            val content = RectF()
            for (child in view.shownChildren()) {
                content.union(child.left.toFloat(), child.top.toFloat(), child.right.toFloat(), child.bottom.toFloat())
            }
            val padded = RectF(view.paddingLeft.toFloat(), view.paddingTop.toFloat(), w - view.paddingRight, h - view.paddingBottom)
            if (content.intersect(padded) && content.width() > w * 0.4f && content.height() > h * 0.4f) card.set(content)
        }
        return card to min(20f * density, min(card.width(), card.height()) / 4f)
    }

    private fun ViewGroup.shownChildren() =
        (0 until childCount).map(::getChildAt).filter { it.visibility == View.VISIBLE && it.width > 0 && it.height > 0 }
}
