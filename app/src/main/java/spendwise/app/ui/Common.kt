package spendwise.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import spendwise.app.data.CategoryEntity
import spendwise.app.data.ExpenseEntity
import spendwise.app.data.ExpenseKind
import spendwise.app.data.ExpenseStatus
import spendwise.app.data.SavedPlaceEntity
import spendwise.app.ui.components.PillField
import spendwise.app.ui.components.PrimaryPill
import spendwise.app.ui.components.TransactionCard
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwIcons
import spendwise.app.ui.theme.SwShapes
import spendwise.app.ui.theme.categoryColor

private val indian = Locale.Builder().setLanguage("en").setRegion("IN").build()
private val dateTimeFormat = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)
private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

fun rupees(paise: Long): String = "₹" + String.format(indian, "%,.2f", paise / 100.0)

fun dateTime(millis: Long, withTime: Boolean = true): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(if (withTime) dateTimeFormat else dateFormat)

/** "₹450.50" or "450" → paise. */
fun parsePaise(text: String): Long? = text.replace(Regex("[₹,\\s]"), "").toBigDecimalOrNull()?.movePointRight(2)?.toLong()?.takeIf { it > 0 }

fun kindLabel(kind: String) = when (kind) {
    ExpenseKind.INCOME -> "Money received"
    ExpenseKind.REFUND -> "Refund"
    ExpenseKind.OWN_TRANSFER -> "Own transfer"
    else -> "Spent"
}

/** The user's own name for the place, else the area name. Coordinates are never shown. */
fun placeLabel(e: ExpenseEntity, saved: SavedPlaceEntity?): String =
    saved?.name ?: e.areaName ?: if (e.latitude != null) "Place not named yet" else "No place"

fun statusLabel(status: String) = when (status) {
    ExpenseStatus.NEEDS_REVIEW -> "Needs review"
    ExpenseStatus.REJECTED -> "Deleted"
    else -> "Confirmed"
}

/** Money coming in gets a plus sign, so it never reads as spending. */
fun signedRupees(e: ExpenseEntity): String =
    (if (e.kind == ExpenseKind.INCOME || e.kind == ExpenseKind.REFUND) "+" else "") + rupees(e.amountPaise)

/** One expense as a card. Also says when it still needs review, because then it is in no total. */
@Composable
fun ExpenseRow(e: ExpenseEntity, places: Map<Long, SavedPlaceEntity>, categories: Map<Long, CategoryEntity>, open: (Long) -> Unit, modifier: Modifier = Modifier) {
    val category = e.categoryId?.let(categories::get)
    TransactionCard(
        title = e.shop ?: "Unknown", amount = signedRupees(e), category = category?.name ?: "No category", dot = categoryColor(category?.id),
        subtitle = "${dateTime(e.time, e.hasTime)} · ${placeLabel(e, e.placeId?.let(places::get))}",
        onClick = { open(e.id) }, modifier = modifier.testTag("expense-${e.id}"),
        flag = if (e.status == ExpenseStatus.NEEDS_REVIEW) statusLabel(e.status) else null,
    )
}

@Composable
fun Row2(left: String, right: String, modifier: Modifier = Modifier) = Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    Text(left, style = MaterialTheme.typography.bodyLarge, color = SwColors.Muted)
    Text(right, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), textAlign = TextAlign.End)
}

/** A pill showing the current choice that opens a list. [none] adds a "no choice" entry. */
@Composable
fun <T> Picker(label: String, options: List<T>, selected: T?, name: (T) -> String, none: String? = "None", onPick: (T?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Surface(onClick = { open = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = SwShapes.Pill, color = SwColors.Canvas) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = SwColors.Muted)) { append("$label: ") }
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(selected?.let(name) ?: none ?: "-") }
                    },
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Icon(SwIcons.Down, null, Modifier.size(18.dp))
            }
        }
        ChoiceMenu(open, { open = false }, options, name, none, onPick)
    }
}

/** The list a [Picker] or a header dropdown opens. */
@Composable
fun <T> ChoiceMenu(open: Boolean, close: () -> Unit, options: List<T>, name: (T) -> String, none: String?, onPick: (T?) -> Unit) =
    DropdownMenu(expanded = open, onDismissRequest = close, shape = SwShapes.Field, containerColor = SwColors.Surface) {
        if (none != null) DropdownMenuItem(text = { Text(none) }, onClick = { close(); onPick(null) })
        options.forEach { o -> DropdownMenuItem(text = { Text(name(o)) }, onClick = { close(); onPick(o) }) }
    }

/** A dialog with labelled text fields. Fields listed in [amounts] open the number keyboard. */
@Composable
fun FormDialog(
    title: String,
    fields: List<Pair<String, String>>,
    confirm: String = "Save",
    password: Set<Int> = emptySet(),
    amounts: Set<Int> = emptySet(),
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit,
) {
    val values = remember { mutableStateListOf(*fields.map { it.second }.toTypedArray()) }
    AlertDialog(
        onDismissRequest = onDismiss, shape = SwShapes.Dialog, containerColor = SwColors.Surface, titleContentColor = SwColors.Ink,
        title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                fields.forEachIndexed { i, (label, _) ->
                    if (i in amounts) PillField(values[i], { values[i] = it }, label, keyboard = KeyboardType.Decimal)
                    else PillField(values[i], { values[i] = it }, label, password = i in password)
                }
            }
        },
        confirmButton = { PrimaryPill(confirm, { onConfirm(values.toList()) }) },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", style = MaterialTheme.typography.labelLarge, color = SwColors.Ink) } },
    )
}
