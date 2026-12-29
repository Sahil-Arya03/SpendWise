package moneytrack.app.ui.details

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import moneytrack.app.MoneyTrackApp
import moneytrack.app.data.ExpenseEntity
import moneytrack.app.data.ExpenseKind
import moneytrack.app.data.ExpenseStatus
import moneytrack.app.ui.FormDialog
import moneytrack.app.ui.Heading
import moneytrack.app.ui.Picker
import moneytrack.app.ui.Row2
import moneytrack.app.ui.dateTime
import moneytrack.app.ui.kindLabel
import moneytrack.app.ui.parsePaise
import moneytrack.app.ui.placeLabel
import moneytrack.app.ui.rupees
import moneytrack.engine.ReviewReason

class DetailsViewModel(app: MoneyTrackApp, val id: Long) : ViewModel() {
    private val repo = app.repository
    private val settings = app.database.settings()
    val expense = repo.observeExpense(id).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val alerts = repo.observeAlertsOf(id).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val accounts = settings.observeAccounts().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val categories = settings.observeCategories().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val places = settings.observePlaces().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Every change made here is recorded as a user edit, so no later alert overwrites it. */
    fun edit(change: (ExpenseEntity) -> ExpenseEntity) = viewModelScope.launch { repo.edit(id, change) }
    fun namePlace(name: String, radius: Double) = viewModelScope.launch { repo.namePlaceOf(id, name, radius) }
    fun renamePlace(placeId: Long, name: String) = viewModelScope.launch { settings.renamePlace(placeId, name.trim()) }
    fun confirm() = viewModelScope.launch { repo.confirm(id) }
    fun delete(done: () -> Unit) = viewModelScope.launch { repo.reject(id); done() }
    fun split(alertId: Long, opened: (Long) -> Unit) = viewModelScope.launch { opened(repo.split(id, alertId)) }
}

@Composable
fun DetailsScreen(app: MoneyTrackApp, id: Long, open: (Long) -> Unit, close: () -> Unit) {
    val vm: DetailsViewModel = viewModel(key = "details-$id") { DetailsViewModel(app, id) }
    val e = vm.expense.collectAsStateWithLifecycle().value ?: return
    val alerts by vm.alerts.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val places by vm.places.collectAsStateWithLifecycle()
    val saved = places.firstOrNull { it.id == e.placeId }

    var shop by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var naming by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(e.id, e.shop, e.amountPaise, e.note) {
        shop = e.shop.orEmpty(); amount = e.amountPaise.toBigDecimal().movePointLeft(2).toPlainString(); note = e.note.orEmpty()
    }

    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()).testTag("details")) {
        Text("${rupees(e.amountPaise)} · ${kindLabel(e.kind)}", style = MaterialTheme.typography.headlineSmall)
        Text("Status: ${e.status.replace('_', ' ')}", modifier = Modifier.testTag("status"))
        reasonMessages(e.reviewReasons).forEach { Text("• $it", color = MaterialTheme.colorScheme.error) }
        Row2("When", dateTime(e.time, e.hasTime))
        Row2("Reference", e.referenceNumber ?: "-")
        Row2("Account", e.accountLast4?.let { "XX$it" } ?: "-")
        Row2("Location", placeLabel(e, saved))
        if (saved != null || e.latitude != null) {
            OutlinedButton(onClick = { naming = true }, modifier = Modifier.testTag("name-place")) { Text(if (saved != null) "Rename this place" else "Name this place") }
        }
        if (e.edited.isNotEmpty()) Row2("Changed by you", e.edited.joinToString())

        Heading("Edit")
        OutlinedTextField(shop, { shop = it }, label = { Text("Shop or person") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(amount, { amount = it }, label = { Text("Amount (₹)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(note, { note = it }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = {
            vm.edit { it.copy(shop = shop.ifBlank { null }, amountPaise = parsePaise(amount) ?: it.amountPaise, note = note.ifBlank { null }) }
        }) { Text("Save changes") }
        Picker("Category", categories, categories.firstOrNull { it.id == e.categoryId }, { it.name }) { c -> vm.edit { it.copy(categoryId = c?.id) } }
        Picker("Account", accounts, accounts.firstOrNull { it.id == e.accountId }, { it.nickname ?: "${it.bank} ${it.last4}" }) { a -> vm.edit { it.copy(accountId = a?.id) } }
        Picker("Place", places, saved, { it.name }) { p -> vm.edit { it.copy(placeId = p?.id) } }
        Picker("Kind", listOf(ExpenseKind.EXPENSE, ExpenseKind.INCOME, ExpenseKind.REFUND, ExpenseKind.OWN_TRANSFER), e.kind, ::kindLabel, none = null) { k -> if (k != null) vm.edit { it.copy(kind = k) } }

        Row(Modifier.padding(vertical = 8.dp)) {
            if (e.status == ExpenseStatus.NEEDS_REVIEW) Button(onClick = { vm.confirm() }, modifier = Modifier.padding(end = 8.dp)) { Text("Confirm") }
            if (e.status != ExpenseStatus.REJECTED) OutlinedButton(onClick = { vm.delete(close) }, modifier = Modifier.testTag("delete")) { Text("Delete") }
        }

        Heading("Alerts for this payment (${alerts.size})")
        alerts.forEach { a ->
            Column(Modifier.padding(vertical = 6.dp).testTag("alert-${a.id}")) {
                Text("${a.source.replace('_', ' ')} · ${a.senderOrApp} · ${dateTime(a.time)}", style = MaterialTheme.typography.bodySmall)
                // Masked text only, shown as plain text: nothing in it can be tapped.
                Text(a.maskedText)
                if (alerts.size > 1 && a.amountPaise != null) {
                    OutlinedButton(onClick = { vm.split(a.id, open) }, modifier = Modifier.testTag("split-${a.id}")) { Text("Not the same payment: split off") }
                }
            }
            HorizontalDivider()
        }
    }

    if (naming) {
        if (saved != null) {
            FormDialog("Rename this place", listOf("Name" to saved.name), onDismiss = { naming = false }) { (name) ->
                if (name.isNotBlank()) vm.renamePlace(saved.id, name)
                naming = false
            }
        } else {
            FormDialog("Name this place", listOf("Name" to "", "Radius (m)" to "100"), onDismiss = { naming = false }) { (name, r) ->
                if (name.isNotBlank()) vm.namePlace(name, r.toDoubleOrNull() ?: 100.0)
                naming = false
            }
        }
    }
}

private fun reasonMessages(reasons: String): List<String> =
    reasons.split(',').filter { it.isNotBlank() }.mapNotNull { n -> ReviewReason.entries.firstOrNull { it.name == n }?.message }
