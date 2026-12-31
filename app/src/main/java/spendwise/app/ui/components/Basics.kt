package spendwise.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwIcons
import spendwise.app.ui.theme.SwShapes
import spendwise.app.ui.theme.SwSpace

/** The two-line screen title: dark first line, orange second line. */
@Composable
fun Headline(first: String, accent: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.headlineLarge) = Text(
    buildAnnotatedString {
        append(first)
        append("\n")
        withStyle(SpanStyle(color = SwColors.Orange)) { append(accent) }
    },
    modifier = modifier.fillMaxWidth().semantics { heading() }, style = style, color = SwColors.Ink,
)

/** A white 24dp card with an optional title. */
@Composable
fun SectionCard(title: String? = null, modifier: Modifier = Modifier, gap: Dp = 12.dp, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = SwShapes.Card, color = SwColors.Surface) {
        Column(Modifier.padding(SwSpace.CardInner), verticalArrangement = Arrangement.spacedBy(gap)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            content()
        }
    }
}

@Composable
fun BodyText(text: String, modifier: Modifier = Modifier, color: Color = SwColors.Muted) =
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = color)

private val pillPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)

@Composable
fun PrimaryPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, trailing: ImageVector? = null) =
    Button(
        onClick, modifier.defaultMinSize(minHeight = 44.dp), shape = SwShapes.Pill, contentPadding = pillPadding,
        colors = ButtonDefaults.buttonColors(containerColor = SwColors.Ink, contentColor = Color.White),
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge)
        if (trailing != null) { Spacer(Modifier.width(8.dp)); Icon(trailing, null, Modifier.size(16.dp)) }
    }

@Composable
fun SecondaryPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) = OutlinedButton(
    onClick, modifier.defaultMinSize(minHeight = 44.dp), shape = SwShapes.Pill, contentPadding = pillPadding,
    border = BorderStroke(1.dp, SwColors.Hairline),
    colors = ButtonDefaults.outlinedButtonColors(containerColor = SwColors.Surface, contentColor = SwColors.Ink),
) { Text(text, style = MaterialTheme.typography.labelLarge) }

/** For an action that removes something. */
@Composable
fun DangerPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) = Button(
    onClick, modifier.defaultMinSize(minHeight = 52.dp), shape = SwShapes.Pill, contentPadding = pillPadding,
    colors = ButtonDefaults.buttonColors(containerColor = SwColors.AlertSurface, contentColor = SwColors.Alert),
) { Text(text, style = MaterialTheme.typography.labelLarge) }

/** A round (or, with [shape], square) icon button. [badge] is hidden when it is 0. */
@Composable
fun CircleIconButton(
    icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    container: Color = SwColors.Surface, content: Color = SwColors.Ink, size: Dp = 48.dp, shape: Shape = SwShapes.Pill, badge: Int = 0,
) = Box(modifier) {
    Surface(onClick = onClick, modifier = Modifier.size(size), shape = shape, color = container, contentColor = content) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, if (badge > 0) "$description, $badge" else description, Modifier.size(20.dp))
        }
    }
    // The number is already part of the button's description.
    if (badge > 0) CountBadge(badge, Modifier.align(Alignment.TopEnd).clearAndSetSemantics {})
}

/** The small orange count, "99+" at most. */
@Composable
fun CountBadge(count: Int, modifier: Modifier = Modifier) = Box(
    modifier.defaultMinSize(minWidth = 22.dp, minHeight = 22.dp).clip(SwShapes.Pill).background(SwColors.Orange).padding(horizontal = 6.dp),
    contentAlignment = Alignment.Center,
) { Text(if (count > 99) "99+" else "$count", style = MaterialTheme.typography.labelSmall, color = SwColors.Ink, maxLines = 1) }

/** The black label used on the orange ticket. */
@Composable
fun DarkTag(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier.clip(SwShapes.Pill).background(SwColors.Ink).padding(horizontal = 12.dp, vertical = 7.dp),
    color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
)

/** A rounded grey input whose label sits inside it. */
@Composable
fun PillField(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    singleLine: Boolean = true, password: Boolean = false, keyboard: KeyboardType = if (password) KeyboardType.Password else KeyboardType.Text,
) = TextField(
    value, onChange, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = singleLine, shape = SwShapes.Field,
    textStyle = MaterialTheme.typography.titleSmall,
    visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
    keyboardOptions = KeyboardOptions(keyboardType = keyboard), colors = fieldColors(SwColors.Canvas),
)

@Composable
fun SearchPill(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) = TextField(
    value, onChange, modifier, singleLine = true, shape = SwShapes.Pill, textStyle = MaterialTheme.typography.bodyLarge,
    placeholder = { Text(placeholder, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    leadingIcon = { Icon(SwIcons.Search, null, Modifier.size(20.dp)) }, colors = fieldColors(SwColors.Surface),
)

@Composable
private fun fieldColors(container: Color) = TextFieldDefaults.colors(
    focusedContainerColor = container, unfocusedContainerColor = container, disabledContainerColor = container,
    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
    focusedLabelColor = SwColors.Muted, unfocusedLabelColor = SwColors.Muted, cursorColor = SwColors.Orange,
    focusedPlaceholderColor = SwColors.Muted, unfocusedPlaceholderColor = SwColors.Muted,
    focusedLeadingIconColor = SwColors.Ink, unfocusedLeadingIconColor = SwColors.Muted,
)

@Composable
fun InkSwitch(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) = Switch(
    checked, onChange, modifier, enabled = enabled,
    colors = SwitchDefaults.colors(
        checkedTrackColor = SwColors.Ink, checkedThumbColor = SwColors.Lime, checkedBorderColor = SwColors.Ink,
        uncheckedTrackColor = SwColors.Hairline, uncheckedThumbColor = Color.White, uncheckedBorderColor = SwColors.Hairline,
    ),
)

/** Warning text with its icon. */
@Composable
fun WarningLine(text: String, modifier: Modifier = Modifier) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Icon(SwIcons.Warning, null, Modifier.size(18.dp), tint = SwColors.Alert)
    Text(text, style = MaterialTheme.typography.bodyMedium, color = SwColors.Alert)
}

@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier, icon: ImageVector = SwIcons.Receipt) {
    Surface(modifier.fillMaxWidth(), shape = SwShapes.Card, color = SwColors.Surface) {
        Column(
            Modifier.padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(56.dp).clip(SwShapes.Pill).background(SwColors.Lime), contentAlignment = Alignment.Center) { Icon(icon, null, tint = SwColors.Ink) }
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = SwColors.Muted, textAlign = TextAlign.Center)
        }
    }
}

/** Card-shaped placeholders, shown until the database gives its first answer. */
@Composable
fun LoadingCards(modifier: Modifier = Modifier, count: Int = 3, height: Dp = 92.dp) =
    Column(modifier.fillMaxWidth().semantics { contentDescription = "Loading" }, verticalArrangement = Arrangement.spacedBy(SwSpace.Row)) {
        repeat(count) { Box(Modifier.fillMaxWidth().height(height).clip(SwShapes.Card).background(SwColors.Surface.copy(alpha = 0.6f))) }
    }
