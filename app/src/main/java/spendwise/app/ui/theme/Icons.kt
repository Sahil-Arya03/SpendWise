package spendwise.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The outline icons the app uses, drawn here so no icon library is needed. */
object SwIcons {
    val Home by icon("M4 11 L12 4 L20 11 V19 A1 1 0 0 1 19 20 H5 A1 1 0 0 1 4 19 Z M10 20 V14 H14 V20")
    val Receipt by icon("M6 3 H18 V21 L15 19 L12 21 L9 19 L6 21 Z M9 8 H15 M9 12 H15")
    val Shield by icon("M12 3 L19 6 V11 C19 16 16 19.5 12 21 C8 19.5 5 16 5 11 V6 Z M9 12 L11 14 L15 10")
    val Sliders by icon("M4 7 H13 M17 7 H20 M4 17 H7 M11 17 H20 M15 5 A2 2 0 1 1 15 9 A2 2 0 1 1 15 5 M9 15 A2 2 0 1 1 9 19 A2 2 0 1 1 9 15")
    val Search by icon("M11 4 A7 7 0 1 1 11 18 A7 7 0 1 1 11 4 M16 16 L20 20")
    val Bell by icon("M6 16 V11 A6 6 0 0 1 18 11 V16 L20 18 H4 Z M10 21 H14")
    val User by icon("M12 4 A4 4 0 1 1 12 12 A4 4 0 1 1 12 4 M4 20 C5 16 8 15 12 15 C16 15 19 16 20 20")
    val Open by icon("M7 17 L17 7 M9 7 H17 V15")
    val Back by icon("M19 12 H5 M11 6 L5 12 L11 18")
    val Down by icon("M6 9 L12 15 L18 9")
    val Previous by icon("M15 6 L9 12 L15 18")
    val Next by icon("M9 6 L15 12 L9 18")
    val Filter by icon("M4 7 H20 M7 12 H17 M10 17 H14")
    val Plus by icon("M12 5 V19 M5 12 H19")
    val Clock by icon("M12 4 A8 8 0 1 1 12 20 A8 8 0 1 1 12 4 M12 8 V12 L15 14")
    val Trend by icon("M4 17 L10 11 L14 15 L20 8 M15 8 H20 V13")
    val Lock by icon("M6 11 H18 V20 H6 Z M8.5 11 V8 A3.5 3.5 0 0 1 15.5 8 V11")
    val Warning by icon("M12 4 L21 19 H3 Z M12 10 V14 M12 16.5 V17")

    private fun icon(path: String): Lazy<ImageVector> = lazy {
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                pathData = addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            ).build()
    }
}
