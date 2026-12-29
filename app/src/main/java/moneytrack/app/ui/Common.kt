package moneytrack.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import moneytrack.app.data.ExpenseEntity
import moneytrack.app.data.ExpenseKind
import moneytrack.app.data.SavedPlaceEntity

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

@Composable
fun Heading(text: String) = Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))

@Composable
fun Row2(left: String, right: String) = Row(Modifier.fillMaxWidth()) {
    Text(left, Modifier.weight(1f))
    Spacer(Modifier.width(8.dp))
    Text(right)
}

/** A button showing the current choice that opens a list. [none] adds a "no choice" entry. */
@Composable
fun <T> Picker(label: String, options: List<T>, selected: T?, name: (T) -> String, none: String? = "None", onPick: (T?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        OutlinedButton(onClick = { open = true }) { Text("$label: ${selected?.let(name) ?: none ?: "-"}") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (none != null) DropdownMenuItem(text = { Text(none) }, onClick = { open = false; onPick(null) })
            options.forEach { o -> DropdownMenuItem(text = { Text(name(o)) }, onClick = { open = false; onPick(o) }) }
        }
    }
}

/** A dialog with labelled text fields. */
@Composable
fun FormDialog(
    title: String,
    fields: List<Pair<String, String>>,
    confirm: String = "Save",
    password: Set<Int> = emptySet(),
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit,
) {
    val values = remember { mutableStateListOf(*fields.map { it.second }.toTypedArray()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                fields.forEachIndexed { i, (label, _) ->
                    OutlinedTextField(
                        value = values[i], onValueChange = { values[i] = it }, label = { Text(label) }, singleLine = true,
                        visualTransformation = if (i in password) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(values.toList()) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
