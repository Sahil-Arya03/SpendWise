package spendwise.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import spendwise.app.ui.theme.SpendWiseTheme
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwIcons

/**
 * One half of a ticket. Its outer corners are round and a quarter circle is cut from each corner on
 * the seam, so two halves stacked make the side notches wherever the seam falls, at any text size.
 */
class TicketHalfShape(private val top: Boolean, private val corner: Dp = 24.dp, private val notch: Dp = 11.dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val round = CornerRadius(corner.toPx())
        val none = CornerRadius.Zero
        val half = Path().apply {
            addRoundRect(
                RoundRect(
                    Rect(Offset.Zero, size), topLeft = if (top) round else none, topRight = if (top) round else none,
                    bottomRight = if (top) none else round, bottomLeft = if (top) none else round,
                ),
            )
        }
        val seam = if (top) size.height else 0f
        val cuts = Path().apply {
            addOval(Rect(Offset(0f, seam), notch.toPx()))
            addOval(Rect(Offset(size.width, seam), notch.toPx()))
        }
        Outline.Generic(Path.combine(PathOperation.Difference, half, cuts))
    }
}

/** The orange ticket with side notches, for the one expense worth pointing at. Without [action] it has no button. */
@Composable
fun TicketCard(
    amount: String, title: String, subtitle: String, modifier: Modifier = Modifier,
    action: String? = null, onAction: () -> Unit = {}, tags: @Composable () -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().background(SwColors.Orange, TicketHalfShape(top = true)).padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { tags() }
            // White on this orange is 3:1, enough for a 34sp bold figure. Everything smaller is ink.
            BasicText(
                amount, style = MaterialTheme.typography.displaySmall.copy(color = Color.White), maxLines = 1, softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 20.sp, maxFontSize = 34.sp),
            )
        }
        Box(Modifier.fillMaxWidth().background(SwColors.Orange, TicketHalfShape(top = false))) {
            Canvas(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(1.dp)) {
                drawLine(
                    SwColors.Ink.copy(alpha = 0.35f), Offset.Zero, Offset(size.width, 0f), strokeWidth = 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())),
                )
            }
            Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = SwColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = SwColors.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (action != null) PrimaryPill(action, onAction, trailing = SwIcons.Open)
            }
        }
    }
}

@Preview(widthDp = 390)
@Composable
private fun TicketCardPreview() = SpendWiseTheme {
    TicketCard("₹1,845.00", "Power bill", "30 Dec 2026, 8:12 am", Modifier.background(SwColors.Canvas).padding(20.dp), action = "View") {
        DarkTag("Biggest expense")
        DarkTag("Bills")
        DarkTag("Confirmed")
    }
}
