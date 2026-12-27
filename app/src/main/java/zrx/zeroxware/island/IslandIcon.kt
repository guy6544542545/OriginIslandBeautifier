package zrx.zeroxware.island

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Origin Island: the pill around the camera. */
internal val IslandIcon: ImageVector by lazy {
    ImageVector.Builder("Island", 24.dp, 24.dp, 24f, 24f).apply {
        path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
            moveTo(6.5f, 7.5f)
            horizontalLineTo(17.5f)
            arcTo(4.5f, 4.5f, 0f, false, true, 17.5f, 16.5f)
            horizontalLineTo(6.5f)
            arcTo(4.5f, 4.5f, 0f, false, true, 6.5f, 7.5f)
            close()
            moveTo(12f, 9.75f)
            arcTo(2.25f, 2.25f, 0f, false, false, 12f, 14.25f)
            arcTo(2.25f, 2.25f, 0f, false, false, 12f, 9.75f)
            close()
        }
    }.build()
}
