package spendwise.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import spendwise.app.ui.theme.SpendWiseTheme
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwIcons
import spendwise.app.ui.theme.SwShapes

private val dayName = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)
private val dayAndMonth = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val spokenDay = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)

/** Seven days from [start]. The chosen day is a black pill with its [counts] entry in orange. */
@Composable
fun DateStrip(
    start: LocalDate, selected: LocalDate?, counts: Map<LocalDate, Int>, onSelect: (LocalDate) -> Unit, onMove: (weeks: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${start.format(dayAndMonth)} – ${start.plusDays(6).format(dayAndMonth)}", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            CircleIconButton(SwIcons.Previous, "Previous week", { onMove(-1) }, container = Color.Transparent)
            CircleIconButton(SwIcons.Next, "Next week", { onMove(1) }, container = Color.Transparent)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            repeat(7) { i ->
                val day = start.plusDays(i.toLong())
                Day(day, counts[day] ?: 0, day == selected, { onSelect(day) }, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Day(day: LocalDate, count: Int, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Column(
        modifier.clip(SwShapes.Pill).background(if (selected) SwColors.Ink else Color.Transparent)
            .selectable(selected, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "${day.format(spokenDay)}, $count expenses" }
            .padding(top = 12.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val quiet = if (selected) SwColors.OnInkMuted else SwColors.Muted
        // The description above says all of this in words.
        Text(day.format(dayName), Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelSmall, color = quiet, maxLines = 1)
        Text("${day.dayOfMonth}", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleMedium, color = if (selected) Color.White else SwColors.Ink, maxLines = 1)
        Box(Modifier.defaultMinSize(minHeight = 24.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            if (selected) CountBadge(count) else Text(if (count == 0) "–" else "$count", style = MaterialTheme.typography.labelSmall, color = quiet, maxLines = 1)
        }
    }
}

@Preview(widthDp = 390)
@Composable
private fun DateStripPreview() = SpendWiseTheme {
    val monday = LocalDate.of(2026, 12, 28)
    DateStrip(monday, monday.plusDays(2), mapOf(monday to 5, monday.plusDays(1) to 2, monday.plusDays(2) to 4), {}, {}, Modifier.background(SwColors.Canvas).padding(20.dp))
}
