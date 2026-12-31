package spendwise.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import spendwise.app.ui.theme.SpendWiseTheme
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwIcons
import spendwise.app.ui.theme.SwShapes
import spendwise.app.ui.theme.categoryColor

/** One expense in a list. The whole card opens it, not only the arrow. */
@Composable
fun TransactionCard(
    title: String, amount: String, category: String, dot: Color, subtitle: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, flag: String? = null,
) {
    Row(
        modifier.fillMaxWidth().clip(SwShapes.Card).background(SwColors.Surface).clickable(onClickLabel = "Open details", onClick = onClick)
            .padding(start = 18.dp, end = 14.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(8.dp).clip(SwShapes.Pill).background(dot))
                Text(category, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodySmall, color = SwColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (flag != null) Text(
                    flag, Modifier.clip(SwShapes.Pill).background(SwColors.AlertSurface).padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall, color = SwColors.Alert, maxLines = 1,
                )
            }
            // A long shop name is cut short. The amount never is.
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = SwColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(amount, style = MaterialTheme.typography.titleMedium, color = SwColors.Ink, maxLines = 1, softWrap = false)
            }
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = SwColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(40.dp).clip(SwShapes.Pill).background(SwColors.Canvas), contentAlignment = Alignment.Center) { Icon(SwIcons.Open, null, Modifier.size(18.dp), tint = SwColors.Ink) }
    }
}

@Preview(widthDp = 390)
@Composable
private fun TransactionCardPreview() = SpendWiseTheme {
    Column(Modifier.background(SwColors.Canvas).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TransactionCard("Fresh Mart", "₹642.00", "Groceries", categoryColor(2), "30 Dec 2026, 7:42 pm · MG Road, Bengaluru", {})
        TransactionCard("Sri Lakshmi Venkateshwara General Stores", "₹1,24,500.00", "No category", categoryColor(null), "29 Dec 2026, 6:30 pm · No place", {}, flag = "Needs review")
    }
}
