package spendwise.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import spendwise.app.ui.theme.SpendWiseTheme
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwIcons
import spendwise.app.ui.theme.SwShapes
import spendwise.app.ui.theme.SwSpace

/** [Dark]: black bar, active tab an orange pill with its name. [Light]: white bar, active tab a black circle. */
enum class BottomBarStyle { Dark, Light }

data class BottomBarItem(val label: String, val icon: ImageVector)

/** The hovering bar. [selected] is null on a screen that belongs to no tab. */
@Composable
fun FloatingBottomBar(
    items: List<BottomBarItem>, selected: Int?, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, style: BottomBarStyle = BottomBarStyle.Dark,
) {
    val dark = style == BottomBarStyle.Dark
    Surface(
        modifier.navigationBarsPadding().padding(horizontal = SwSpace.Edge, vertical = 16.dp).fillMaxWidth(),
        shape = SwShapes.Pill, color = if (dark) SwColors.Ink else SwColors.Surface, shadowElevation = 12.dp,
    ) {
        Row(Modifier.selectableGroup().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            items.forEachIndexed { i, item -> BarTab(item, i == selected, dark) { onSelect(i) } }
        }
    }
}

@Composable
private fun BarTab(item: BottomBarItem, selected: Boolean, dark: Boolean, onClick: () -> Unit) {
    val named = selected && dark
    val fill = when {
        !selected -> Color.Transparent
        dark -> SwColors.Orange
        else -> SwColors.Ink
    }
    val tint = when {
        named -> SwColors.Ink
        selected || dark -> Color.White
        else -> SwColors.Muted
    }
    Row(
        Modifier.testTag("tab-${item.label}").height(48.dp).defaultMinSize(minWidth = 48.dp).clip(SwShapes.Pill).background(fill)
            .selectable(selected, role = Role.Tab, onClick = onClick).padding(horizontal = if (named) 18.dp else 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Icon(item.icon, if (named) null else item.label, Modifier.size(22.dp), tint = tint)
        if (named) Text(item.label, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1)
    }
}

@Preview(widthDp = 390)
@Composable
private fun FloatingBottomBarPreview() = SpendWiseTheme {
    val items = listOf(BottomBarItem("Home", SwIcons.Home), BottomBarItem("Expenses", SwIcons.Receipt), BottomBarItem("Review", SwIcons.Shield), BottomBarItem("Settings", SwIcons.Sliders))
    Column(Modifier.background(SwColors.Canvas)) {
        FloatingBottomBar(items, 0, {})
        FloatingBottomBar(items, 2, {}, style = BottomBarStyle.Light)
    }
}
