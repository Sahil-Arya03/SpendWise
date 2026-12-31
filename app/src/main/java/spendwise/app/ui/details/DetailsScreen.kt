package spendwise.app.ui.details

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import spendwise.app.SpendWiseApp
import spendwise.app.data.EditableField
import spendwise.app.data.ExpenseEntity
import spendwise.app.data.ExpenseKind
import spendwise.app.data.ExpenseStatus
import spendwise.app.ui.FormDialog
import spendwise.app.ui.Picker
import spendwise.app.ui.Row2
import spendwise.app.ui.components.BodyText
import spendwise.app.ui.components.CircleIconButton
import spendwise.app.ui.components.DangerPill
import spendwise.app.ui.components.DarkTag
import spendwise.app.ui.components.LoadingCards
import spendwise.app.ui.components.PillField
import spendwise.app.ui.components.PrimaryPill
import spendwise.app.ui.components.SecondaryPill
import spendwise.app.ui.components.SectionCard
import spendwise.app.ui.components.TicketCard
import spendwise.app.ui.components.WarningLine
import spendwise.app.ui.dateTime
import spendwise.app.ui.kindLabel
import spendwise.app.ui.parsePaise
import spendwise.app.ui.placeLabel
import spendwise.app.ui.rupees
import spendwise.app.ui.statusLabel
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwIcons
import spendwise.app.ui.theme.SwShapes
import spendwise.app.ui.theme.SwSpace
import spendwise.app.ui.theme.bottomSpace
import spendwise.engine.ReviewReason

class DetailsViewModel(app: SpendWiseApp, val id: Long) : ViewModel() {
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
fun DetailsScreen(app: SpendWiseApp, id: Long, open: (Long) -> Unit, close: () -> Unit) {
    val vm: DetailsViewModel = viewModel(key = "details-$id") { DetailsViewModel(app, id) }
    val e = vm.expense.collectAsStateWithLifecycle().value
    if (e == null) {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = SwSpace.Edge, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(SwSpace.Section)) {
            TopRow(close)
            LoadingCards(height = 196.dp)
        }
        return
    }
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

    // The scrolling area ends above the floating bar, so focus and scroll-to never leave a control under it.
    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(bottom = bottomSpace()).verticalScroll(rememberScrollState())
            .padding(horizontal = SwSpace.Edge, vertical = 12.dp).testTag("details"),
        verticalArrangement = Arrangement.spacedBy(SwSpace.Section),
    ) {
        TopRow(close)
        TicketCard(rupees(e.amountPaise), e.shop ?: "Unknown", dateTime(e.time, e.hasTime)) {
            DarkTag(kindLabel(e.kind))
            DarkTag(statusLabel(e.status), Modifier.testTag("status"))
        }

        val reasons = reasonMessages(e.reviewReasons)
        if (reasons.isNotEmpty() || e.status == ExpenseStatus.NEEDS_REVIEW) SectionCard("Please check") {
            reasons.forEach { WarningLine(it) }
            if (e.status == ExpenseStatus.NEEDS_REVIEW) PrimaryPill("Confirm", { vm.confirm() }, Modifier.fillMaxWidth())
        }

        SectionCard("Payment") {
            Row2("Reference", e.referenceNumber ?: "-")
            Row2("Account", e.accountLast4?.let { "XX$it" } ?: "-")
            Row2("Location", placeLabel(e, saved))
            if (e.edited.isNotEmpty()) Row2("Changed by you", e.edited.joinToString { fieldNames[it] ?: it })
            if (saved != null || e.latitude != null) {
                SecondaryPill(if (saved != null) "Rename this place" else "Name this place", { naming = true }, Modifier.testTag("name-place"))
            }
        }

        SectionCard("Edit") {
            PillField(shop, { shop = it }, "Shop or person")
            PillField(amount, { amount = it }, "Amount (₹)", keyboard = KeyboardType.Decimal)
            PillField(note, { note = it }, "Note", singleLine = false)
            PrimaryPill("Save changes", {
                vm.edit { it.copy(shop = shop.ifBlank { null }, amountPaise = parsePaise(amount) ?: it.amountPaise, note = note.ifBlank { null }) }
            }, Modifier.fillMaxWidth())
            Picker("Category", categories, categories.firstOrNull { it.id == e.categoryId }, { it.name }) { c -> vm.edit { it.copy(categoryId = c?.id) } }
            Picker("Account", accounts, accounts.firstOrNull { it.id == e.accountId }, { it.nickname ?: "${it.bank} ${it.last4}" }) { a -> vm.edit { it.copy(accountId = a?.id) } }
            Picker("Place", places, saved, { it.name }) { p -> vm.edit { it.copy(placeId = p?.id) } }
            Picker("Kind", listOf(ExpenseKind.EXPENSE, ExpenseKind.INCOME, ExpenseKind.REFUND, ExpenseKind.OWN_TRANSFER), e.kind, ::kindLabel, none = null) { k -> if (k != null) vm.edit { it.copy(kind = k) } }
        }

        SectionCard("Alerts for this payment (${alerts.size})") {
            alerts.forEach { a ->
                Column(
                    Modifier.fillMaxWidth().clip(SwShapes.Square).background(SwColors.Canvas).padding(horizontal = 16.dp, vertical = 14.dp).testTag("alert-${a.id}"),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("${a.source.replace('_', ' ')} · ${a.senderOrApp} · ${dateTime(a.time)}", style = MaterialTheme.typography.bodySmall, color = SwColors.Muted)
                    // Masked text only, shown as plain text: nothing in it can be tapped.
                    BodyText(a.maskedText, color = SwColors.Ink)
                    if (alerts.size > 1 && a.amountPaise != null) {
                        SecondaryPill("Not the same payment: split off", { vm.split(a.id, open) }, Modifier.testTag("split-${a.id}"))
                    }
                }
            }
        }

        if (e.status != ExpenseStatus.REJECTED) DangerPill("Delete expense", { vm.delete(close) }, Modifier.fillMaxWidth().testTag("delete"))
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

@Composable
private fun TopRow(close: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    CircleIconButton(SwIcons.Back, "Back", close)
    Text("Expense", style = MaterialTheme.typography.titleSmall)
}

private val fieldNames = mapOf(
    EditableField.KIND to "Kind", EditableField.AMOUNT to "Amount", EditableField.TIME to "Time", EditableField.SHOP to "Shop",
    EditableField.REFERENCE to "Reference", EditableField.ACCOUNT to "Account", EditableField.CATEGORY to "Category",
    EditableField.PLACE to "Place", EditableField.NOTE to "Note", EditableField.STATUS to "Status",
)

private fun reasonMessages(reasons: String): List<String> =
    reasons.split(',').filter { it.isNotBlank() }.mapNotNull { n -> ReviewReason.entries.firstOrNull { it.name == n }?.message }
