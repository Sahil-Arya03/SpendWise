package spendwise.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import spendwise.app.ui.theme.SpendWiseTheme
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwShapes
import spendwise.app.ui.theme.SwSpace

/** [Lime] is the Home look, with the count in its own bubble. [Dark] is the look on list screens, with an orange count. */
enum class ChipStyle { Lime, Dark }

data class ChipItem<K>(val key: K, val label: String, val count: Int)

@Composable
fun CategoryChip(label: String, count: Int, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, style: ChipStyle = ChipStyle.Lime) {
    val dark = selected && style == ChipStyle.Dark
    val fill = when {
        !selected -> SwColors.Surface
        dark -> SwColors.Ink
        else -> SwColors.Lime
    }
    Row(
        modifier.defaultMinSize(minHeight = 48.dp).padding(vertical = 2.dp).clip(SwShapes.Pill).background(fill)
            .selectable(selected, role = Role.Tab, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, Modifier.widthIn(max = 180.dp), style = MaterialTheme.typography.labelLarge, color = if (dark) Color.White else SwColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (style == ChipStyle.Lime) {
            Box(
                Modifier.defaultMinSize(minWidth = 24.dp).clip(SwShapes.Pill).background(if (selected) SwColors.Surface else SwColors.Track).padding(horizontal = 6.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) { Text("$count", style = MaterialTheme.typography.labelMedium, color = SwColors.Ink) }
        } else Text("$count", style = MaterialTheme.typography.labelMedium, color = if (dark) SwColors.Orange else SwColors.Alert)
    }
}

/** A row of chips that scrolls to the screen's edges. */
@Composable
fun <K> ChipStrip(items: List<ChipItem<K>>, selected: K, onSelect: (K) -> Unit, modifier: Modifier = Modifier, style: ChipStyle = ChipStyle.Lime) {
    LazyRow(modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = SwSpace.Edge), horizontalArrangement = Arrangement.spacedBy(SwSpace.Chip)) {
        items(items) { CategoryChip(it.label, it.count, it.key == selected, { onSelect(it.key) }, style = style) }
    }
}

@Preview(widthDp = 390)
@Composable
private fun ChipStripPreview() = SpendWiseTheme {
    ChipStrip(listOf(ChipItem(0, "All", 15), ChipItem(1, "Groceries", 4), ChipItem(2, "Food", 4), ChipItem(3, "Travel", 3)), 0, {}, Modifier.background(SwColors.Canvas).padding(vertical = 20.dp))
}
