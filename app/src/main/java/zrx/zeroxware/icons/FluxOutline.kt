package zrx.zeroxware.icons

import android.graphics.Path
import androidx.core.graphics.PathParser
import kotlin.math.max
import kotlin.math.min

/**
 * The shapes of Flux icons (`getMaskByConfig`), in OnePlus's [SIDE] x [SIDE] space: a rounded
 * square with OnePlus's smooth corners or one of its designed shapes.
 */
internal object FluxOutline {
    const val SIDE = 150f

    const val ROUND = "round"
    const val SQUARE = "square"
    const val OCTAGON = "octagon"
    const val LEAF = "leaf"
    const val STICKER = "sticker"
    const val PECULIAR = "peculiar"
    /** OnePlus's default: icon shape 0 with the radius at its default 25, a rounded square. */
    const val DEFAULT = SQUARE
    /** The shapes in the order of OnePlus's panel. */
    val ALL = listOf(ROUND, SQUARE, OCTAGON, LEAF, STICKER, PECULIAR)

    /** OnePlus's corner range (`UXIconConfigUtils`: min 25, default 25, max 75 = circle). */
    const val RADIUS_DEFAULT = 25
    private const val RADIUS_CIRCLE = 75
    val RADII = 25..RADIUS_CIRCLE
    /** Past a circle there is nothing. */
    val RADII_TYPED = 0..RADIUS_CIRCLE

    /** The shape [kind]; [radius] rounds the corners of a [SQUARE]. */
    fun path(kind: String, radius: Int): Path = when (kind) {
        OCTAGON -> PathParser.createPathFromPathData(OCTAGON_PATH)
        LEAF -> PathParser.createPathFromPathData(LEAF_PATH)
        STICKER -> PathParser.createPathFromPathData(STICKER_PATH)
        PECULIAR -> PathParser.createPathFromPathData(PECULIAR_PATH)
        SQUARE -> if (radius >= RADIUS_CIRCLE) circle() else smoothRect(SIDE, SIDE, radius.coerceIn(RADII_TYPED).toFloat())
        else -> circle()
    }

    private fun circle(): Path = PathParser.createPathFromPathData(CIRCLE_PATH)

    /**
     * OnePlus's rounded rectangle with continuous corners (`UxRoundRectUtil`, used where the
     * framework's `OplusPath.addSmoothRoundRect` is missing), [radius] in the 150 space.
     */
    fun smoothRect(width: Float, height: Float, radius: Float): Path {
        val r = max(0f, radius)
        val halfW = width / 2f
        val halfH = height / 2f
        val ratio = r / min(halfW, halfH)
        val tighten = if (ratio > 0.5f) 1f - min(1f, (ratio - 0.5f) / 0.4f) * 0.13877845f else 1f
        val loosen = if (ratio > 0.6f) 1f + min(1f, (ratio - 0.6f) / 0.3f) * 0.042454004f else 1f
        val k = r / 100f
        val reach = k * 128.19f * tighten
        val handle = k * 83.62f * loosen
        val a = k * 67.45f; val b = k * 4.64f; val c = k * 51.16f; val d = k * 13.36f; val e = k * 34.86f; val f = k * 22.07f
        return Path().apply {
            moveTo(halfW, 0f)
            // top right
            lineTo(max(halfW, width - reach), 0f)
            cubicTo(width - handle, 0f, width - a, b, width - c, d)
            cubicTo(width - e, f, width - f, e, width - d, c)
            cubicTo(width - b, a, width, handle, width, min(halfH, reach))
            // bottom right
            lineTo(width, max(halfH, height - reach))
            cubicTo(width, height - handle, width - b, height - a, width - d, height - c)
            cubicTo(width - f, height - e, width - e, height - f, width - c, height - d)
            cubicTo(width - a, height - b, width - handle, height, max(halfW, width - reach), height)
            // bottom left
            lineTo(min(halfW, reach), height)
            cubicTo(handle, height, a, height - b, c, height - d)
            cubicTo(e, height - f, f, height - e, d, height - c)
            cubicTo(b, height - a, 0f, height - handle, 0f, max(halfH, height - reach))
            // top left
            lineTo(0f, min(halfH, reach))
            cubicTo(0f, handle, b, a, d, c)
            cubicTo(f, e, e, f, c, d)
            cubicTo(a, b, handle, 0f, min(halfW, reach), 0f)
            close()
        }
    }

    // OnePlus System Launcher 16.6 strings ux_icon_mask_*.
    private const val CIRCLE_PATH = "M75,0 C116.421356,-7.6089797e-15 150,33.5786438 150,75 C150,116.421356 116.421356,150 75,150 C33.5786438,150 5.07265313e-15,116.421356 0,75 C-5.07265313e-15,33.5786438 33.5786438,7.6089797e-15 75,0 Z"
    private const val OCTAGON_PATH = "M46.3603897,0 L103.63961,0 C111.596105,0 119.226722,3.16070521 124.852814,8.78679656 L141.213203,25.1471863 C146.839295,30.7732776 150,38.403895 150,46.3603897 L150,103.63961 C150,111.596105 146.839295,119.226722 141.213203,124.852814 L124.852814,141.213203 C119.226722,146.839295 111.596105,150 103.63961,150 L46.3603897,150 C38.403895,150 30.7732776,146.839295 25.1471863,141.213203 L8.78679656,124.852814 C3.16070521,119.226722 0,111.596105 0,103.63961 L0,46.3603897 C0,38.403895 3.16070521,30.7732776 8.78679656,25.1471863 L25.1471863,8.78679656 C30.7732776,3.16070521 38.403895,0 46.3603897,0 Z"
    private const val LEAF_PATH = "M17.9471964,-7.25088215e-16 L87.2699042,2.33848066e-15 C107.917432,-1.4544086e-15 116.272994,2.32064028 124.421143,6.67831759 C132.569291,11.0359949 138.964005,17.4307093 143.321682,25.5788574 C147.67936,33.7270056 150,42.0825683 150,62.7300958 L150,132.052804 C150,138.293435 149.350221,140.556438 148.130071,142.83792 C146.909921,145.119401 145.119401,146.909921 142.83792,148.130071 C140.556438,149.350221 138.293435,150 132.052804,150 L62.7300958,150 C42.0825683,150 33.7270056,147.67936 25.5788574,143.321682 C17.4307093,138.964005 11.0359949,132.569291 6.67831759,124.421143 C2.32064028,116.272994 9.69605733e-16,107.917432 -1.5589871e-15,87.2699042 L4.83392144e-16,17.9471964 C-2.80864756e-16,11.7065652 0.649779278,9.44356156 1.86992893,7.16208008 C3.09007857,4.88059859 4.88059859,3.09007857 7.16208008,1.86992893 C9.44356156,0.649779278 11.7065652,4.21297134e-16 17.9471964,-7.25088215e-16 Z"
    private const val PECULIAR_PATH = "M150,75 C150,125 125,150 75,150 C25,150 0,125 0,75 C0,25 25,0 75,0 C125,0 150,25 150,75 Z"
    private const val STICKER_PATH = "M0.018876876,75.0431218 L0.0381324632,66.963451 L0.275321394,56.430058 L0.672137474,48.8189936 L1.2285807,42.6786009 L1.94815387,37.4724527 L2.83185778,32.9353375 L3.88369561,28.9141334 L5.10767056,25.3122635 L6.5087866,22.063675 L8.09354893,19.1228317 L9.86946352,16.4557066 L11.8465383,14.0367792 L14.036783,11.846534 L16.4557097,9.86945869 L19.1228342,8.09354365 L22.0636767,6.50878091 L25.3122643,5.10766451 L28.9141334,3.88368925 L32.9353364,2.83185115 L37.4724504,1.94814702 L42.6785973,1.22857366 L48.8189884,0.672130291 L56.4300509,0.275314109 C60.7770993,0.154151336 64.2882294,0.0750883393 66.9634412,0.0381251177 C69.638653,0.00116189603 72.3142453,-0.00525663468 74.990218,0.0188695255 L83.0742742,0.0381251177 L93.6076644,0.275314109 L101.218727,0.672130291 L107.359118,1.22857366 L112.564765,1.94814702 L117.102379,2.83185115 L121.123582,3.88368925 L124.725451,5.10766451 L127.974039,6.50878091 L130.914881,8.09354365 L133.582006,9.86945869 L136.000932,11.846534 L138.191177,14.0367792 L140.168252,16.4557066 L141.944166,19.1228317 L143.528929,22.063675 L144.930045,25.3122635 L146.15402,28.9141334 L147.205858,32.9353375 L148.089561,37.4724527 L148.809135,42.6786009 L149.365578,48.8189936 L149.762394,56.430058 L149.999583,66.963451 L150.018877,75.0028116 L149.999583,83.0742881 L149.762394,93.607681 L149.365578,101.218745 L148.809135,107.359138 L148.089561,112.565286 L147.205858,117.102402 L146.15402,121.123606 L144.930045,124.725476 L143.528929,127.974064 L141.944166,130.914907 L140.168252,133.582032 L138.191177,136.00096 L136.000932,138.191205 L133.582006,140.16828 L130.914881,141.944195 L127.974039,143.528958 L124.725451,144.930075 L121.123582,146.15405 L117.102379,147.205888 L112.565265,148.089592 L107.359118,148.809165 L101.218727,149.365609 L93.6076644,149.762425 L83.0742742,149.999614 L75.0372602,150.01887 L66.9634412,149.999614 L56.4300509,149.762425 L48.8189884,149.365609 L42.6785973,148.809165 L37.4724504,148.089592 L32.9353364,147.205888 L28.9141334,146.15405 L25.3122643,144.930075 L22.0636767,143.528958 L19.1228342,141.944195 L16.4557097,140.16828 L14.036783,138.191205 L11.8465383,136.00096 L9.86946352,133.582032 L8.09354893,130.914907 L6.5087866,127.974064 L5.10767056,124.725476 L3.88369561,121.123606 L2.83185778,117.102402 L1.94815387,112.565286 L1.2285807,107.359138 L0.672137474,101.218745 L0.275321394,93.607681 L0.0381324632,83.0742881 L0.018876876,75.0431218 Z"
}
