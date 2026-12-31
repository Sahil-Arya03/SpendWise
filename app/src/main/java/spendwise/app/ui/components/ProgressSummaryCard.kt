package spendwise.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import spendwise.app.ui.theme.SpendWiseTheme
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwIcons
import spendwise.app.ui.theme.SwShapes

data class SummaryStat(val icon: ImageVector, val value: String, val label: String, val testTag: String? = null)
data class SummarySwitch(val label: String, val on: Boolean)

/** The dark card on Home: a lime ring around the main figure, small stats beside it, and what is being tracked below. */
@Composable
fun ProgressSummaryCard(
    label: String, value: String, progress: Float, caption: String, stats: List<SummaryStat>, tracking: List<SummarySwitch>,
    modifier: Modifier = Modifier, valueTestTag: String = "",
) {
    Surface(modifier.fillMaxWidth(), shape = SwShapes.Card, color = SwColors.Ink, contentColor = Color.White) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Ring(label, value, progress, caption, valueTestTag)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) { stats.forEach { Stat(it) } }
            }
            HorizontalDivider(color = SwColors.InkTrack)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tracking.forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(7.dp).clip(SwShapes.Pill).background(if (t.on) SwColors.Lime else SwColors.Orange))
                        Text("${t.label} ${if (t.on) "on" else "off"}", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.85f))
                    }
                }
            }
        }
    }
}

@Composable
private fun Ring(label: String, value: String, progress: Float, caption: String, valueTestTag: String) {
    val shown by animateFloatAsState(progress.coerceIn(0f, 1f), label = "ring")
    Box(Modifier.size(152.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val width = 12.dp.toPx()
            val box = Size(size.width - width, size.height - width)
            drawCircle(SwColors.InkTrack, radius = box.width / 2, style = Stroke(width))
            if (shown > 0f) drawArc(SwColors.Lime, -90f, 360f * shown, useCenter = false, topLeft = Offset(width / 2, width / 2), size = box, style = Stroke(width, cap = StrokeCap.Round))
        }
        Column(Modifier.widthIn(max = 116.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = SwColors.OnInkMuted, maxLines = 1)
            // Shrinks to fit, so ten lakh rupees still shows every digit inside the ring.
            BasicText(
                value, Modifier.testTag(valueTestTag), style = MaterialTheme.typography.titleLarge.copy(color = Color.White),
                maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 19.sp),
            )
            Text(caption, style = MaterialTheme.typography.labelSmall, color = SwColors.Lime, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Stat(stat: SummaryStat) = Row(
    Modifier.semantics(mergeDescendants = true) {}.then(if (stat.testTag != null) Modifier.testTag(stat.testTag) else Modifier),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    Box(Modifier.size(36.dp).border(1.dp, SwColors.InkHairline, SwShapes.Pill), contentAlignment = Alignment.Center) { Icon(stat.icon, null, Modifier.size(17.dp)) }
    Column {
        Text(stat.value, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(stat.label, style = MaterialTheme.typography.labelSmall, color = SwColors.OnInkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Preview(widthDp = 390)
@Composable
private fun ProgressSummaryCardPreview() = SpendWiseTheme {
    ProgressSummaryCard(
        "Spent", "₹24,860.50", 0.91f, "91% confirmed",
        listOf(
            SummaryStat(SwIcons.Receipt, "64", "Transactions"),
            SummaryStat(SwIcons.Clock, "₹2,350.00", "Waiting for review: 3"),
            SummaryStat(SwIcons.Trend, "₹828.68", "Daily average"),
        ),
        listOf(SummarySwitch("Notifications", true), SummarySwitch("SMS", true), SummarySwitch("Location", false)),
        Modifier.padding(20.dp),
    )
}
