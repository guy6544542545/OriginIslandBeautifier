package zrx.zeroxware.island

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.lang.reflect.Field
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.roundToInt
import zrx.zeroxware.core.DiagnosticHook
import zrx.zeroxware.core.HookBridge
import zrx.zeroxware.core.HookDiagnostics
import zrx.zeroxware.core.diagnosticMethodOf
import zrx.zeroxware.core.findField

/**
 * The expanded navigation card in three columns: a larger arrow, the distance over the instruction,
 * and the remaining time over the remaining distance on the right. vivo reuses the card's views for
 * other apps, so what is changed here is put back for them.
 */
internal object RouteCardLook {
    private const val FEATURE = YandexMapsIsland.FEATURE
    /** vivo's number for the expanded island among the places a card is drawn in. */
    private const val LOCATION_EXPANDED = 2

    private const val TAG_REMAINING = "zrx_yandex_nav_telemetry"
    /** Up to this many characters the headline is set larger. */
    private const val SHORT_HEADLINE = 8

    private val stockLooks = Collections.synchronizedMap(WeakHashMap<View, StockLook>())

    /** The views of vivo's card, by the names of the template's fields. */
    private class CardFields(template: Class<*>) {
        private val root = template.field("mRootContentView")
        private val icon = template.field("mMainIcon")
        private val headline = template.field("mMainText")
        private val detail = template.field("mSubText")
        private val right = template.field("mMainRightContainer")

        fun views(host: Any): CardViews? {
            val icon = icon.get(host) as? ImageView ?: return null
            return CardViews(
                root = root.get(host) as? View ?: return null,
                row = icon.parent as? LinearLayout ?: return null,
                icon = icon,
                headline = headline.get(host) as? TextView ?: return null,
                detail = detail.get(host) as? TextView ?: return null,
                right = right.get(host) as? View ?: return null
            )
        }

        private fun Class<*>.field(name: String): Field = findField(name) ?: throw NoSuchFieldException(name)
    }

    private class CardViews(
        val root: View,
        val row: LinearLayout,
        val icon: ImageView,
        val headline: TextView,
        val detail: TextView,
        val right: View,
    ) {
        /** The column that holds [headline] and [detail]. */
        val texts = headline.parent as? LinearLayout
        private val density = root.resources.displayMetrics.density
        fun dp(value: Float) = (value * density).roundToInt()
    }

    /** What a text of vivo's card looks like before [style]. */
    private class StockText(view: TextView) {
        private val size = view.textSize
        private val colors: ColorStateList = view.textColors
        private val maxLines = view.maxLines
        private val ellipsize = view.ellipsize
        private val fontPadding = view.includeFontPadding

        fun applyTo(view: TextView) {
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            view.setTextColor(colors)
            // -1: limited by height, not lines; setting it would limit the view to no lines.
            if (maxLines > 0) view.maxLines = maxLines
            view.ellipsize = ellipsize
            view.includeFontPadding = fontPadding
        }
    }

    /** Everything [style] changes in vivo's card. */
    private class StockLook(views: CardViews) {
        private val padding = views.root.run { intArrayOf(paddingLeft, paddingTop, paddingRight, paddingBottom) }
        private val rowGravity = views.row.gravity
        private val iconWidth = views.icon.layoutParams?.width ?: 0
        private val iconHeight = views.icon.layoutParams?.height ?: 0
        private val textsGravity = views.texts?.gravity ?: 0
        private val textsStart = views.texts.margins?.marginStart ?: 0
        private val headline = StockText(views.headline)
        private val detail = StockText(views.detail)
        private val detailTop = views.detail.margins?.topMargin ?: 0

        fun applyTo(views: CardViews) {
            views.root.setPadding(padding[0], padding[1], padding[2], padding[3])
            views.row.gravity = rowGravity
            views.icon.resize(iconWidth, iconHeight)
            views.texts?.gravity = textsGravity
            views.texts.move { marginStart = textsStart }
            headline.applyTo(views.headline)
            detail.applyTo(views.detail)
            views.detail.move { topMargin = detailTop }
        }
    }

    /** Lays out the cards of vivo's navigation [template]. */
    fun install(template: Class<*>) {
        val method = runCatching {
            template.diagnosticMethodOf(
                FEATURE, "applyContent",
                StatusBarNotification::class.java, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
            )
        }.getOrNull() ?: return
        val fields = runCatching { CardFields(template) }
            .onFailure { HookDiagnostics.event(FEATURE, "NOT_APPLIED", "expanded card: $it") }.getOrNull() ?: return
        HookBridge.hookMethod(method, object : DiagnosticHook(owner = FEATURE) {
            override fun afterSafe(param: MethodHookParam) {
                val views = fields.views(param.thisObject ?: return) ?: return
                val card = param.args[0] as? StatusBarNotification
                if (card != null && YandexMapsIsland.isFromYandex(card) && param.args[1] == LOCATION_EXPANDED) {
                    if (views.root !in stockLooks) stockLooks[views.root] = StockLook(views)
                    style(views)
                    showRemaining(views, RouteCard.remaining(card.notification))
                } else {
                    views.row.findViewWithTag<View>(TAG_REMAINING)?.visibility = View.GONE
                    stockLooks.remove(views.root)?.applyTo(views)
                }
            }
        })
        HookDiagnostics.event(FEATURE, "REGISTERED", "DrivingNaviSuperXTemplate.applyContent")
    }

    private fun style(views: CardViews) = with(views) {
        root.setPadding(dp(22f), dp(20f), dp(34f), dp(20f))
        row.gravity = Gravity.CENTER_VERTICAL
        icon.resize(dp(52f), dp(52f))
        texts?.gravity = Gravity.CENTER_VERTICAL
        texts.move { marginStart = dp(14f) }
        headline.dress(size = if (headline.length() <= SHORT_HEADLINE) 26f else 21f, color = Color.WHITE, lines = 1)
        detail.dress(size = 15f, color = 0xB3FFFFFF.toInt(), lines = 2)
        detail.move { topMargin = dp(3f) }
    }

    /** Up to two [lines] on the right: the time and the distance left. */
    private fun showRemaining(views: CardViews, lines: List<String>) {
        val column = views.row.findViewWithTag(TAG_REMAINING) ?: addRemaining(views)
        column.visibility = if (lines.isEmpty()) View.GONE else View.VISIBLE
        for (i in 0 until column.childCount) {
            val line = column.getChildAt(i) as TextView
            line.visibility = if (i < lines.size) View.VISIBLE else View.GONE
            if (i < lines.size) line.text = lines[i]
        }
    }

    private fun addRemaining(views: CardViews): LinearLayout {
        val column = LinearLayout(views.row.context).apply {
            tag = TAG_REMAINING
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = views.dp(12f)
                gravity = Gravity.CENTER_VERTICAL
            }
        }
        fun addLine(size: Float, color: Int, weight: Int, top: Int) = column.addView(TextView(column.context).apply {
            dress(size, color, lines = 1)
            typeface = Typeface.create(views.headline.typeface ?: Typeface.SANS_SERIF, weight, false)
            gravity = Gravity.END
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = top })
        addLine(size = 19f, color = 0xF2FFFFFF.toInt(), weight = 600, top = 0)
        addLine(size = 14f, color = 0x99FFFFFF.toInt(), weight = 500, top = views.dp(3f))
        views.row.addView(column, views.row.indexOfChild(views.right).takeIf { it >= 0 } ?: views.row.childCount)
        return column
    }

    private fun TextView.dress(size: Float, color: Int, lines: Int) {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
        setTextColor(color)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }

    private val View?.margins get() = this?.layoutParams as? ViewGroup.MarginLayoutParams

    /** Changes this view's margins; setting the params again asks for a layout pass. */
    private inline fun View?.move(change: ViewGroup.MarginLayoutParams.() -> Unit) {
        val params = margins ?: return
        val start = params.marginStart
        val top = params.topMargin
        params.change()
        if (params.marginStart != start || params.topMargin != top) this?.layoutParams = params
    }

    private fun View.resize(width: Int, height: Int) {
        val params = layoutParams ?: return
        if (params.width == width && params.height == height) return
        params.width = width
        params.height = height
        layoutParams = params
    }
}
