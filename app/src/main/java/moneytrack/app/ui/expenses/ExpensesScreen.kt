package moneytrack.app.ui.expenses

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import moneytrack.app.MoneyTrackApp
import moneytrack.app.data.AccountEntity
import moneytrack.app.data.CategoryEntity
import moneytrack.app.data.ExpenseEntity
import moneytrack.app.data.SavedPlaceEntity
import moneytrack.app.ui.Picker
import moneytrack.app.ui.home.ExpenseRow
import moneytrack.app.ui.rupees

data class ExpenseFilter(
    val shop: String = "",
    /** yyyy-mm-dd, inclusive. Blank means no limit. */
    val from: String = "",
    val to: String = "",
    val account: AccountEntity? = null,
    val category: CategoryEntity? = null,
    val place: SavedPlaceEntity? = null,
) {
    fun matches(e: ExpenseEntity): Boolean {
        val day = java.time.Instant.ofEpochMilli(e.time).atZone(ZoneId.systemDefault()).toLocalDate()
        return (shop.isBlank() || e.shop.orEmpty().contains(shop.trim(), ignoreCase = true) || e.note.orEmpty().contains(shop.trim(), ignoreCase = true)) &&
            (date(from)?.let { !day.isBefore(it) } ?: true) &&
            (date(to)?.let { !day.isAfter(it) } ?: true) &&
            (account == null || e.accountId == account.id) &&
            (category == null || e.categoryId == category.id) &&
            (place == null || e.placeId == place.id)
    }

    private fun date(s: String) = runCatching { LocalDate.parse(s.trim()) }.getOrNull()
}

class ExpensesViewModel(app: MoneyTrackApp) : ViewModel() {
    private val settings = app.database.settings()
    val filter = MutableStateFlow(ExpenseFilter())
    val accounts = settings.observeAccounts().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val categories = settings.observeCategories().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val places = settings.observePlaces().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val shown = combine(app.repository.observeActive(), filter) { list, f -> list.filter(f::matches) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun change(block: (ExpenseFilter) -> ExpenseFilter) = filter.update(block)
}

@Composable
fun ExpensesScreen(app: MoneyTrackApp, open: (Long) -> Unit) {
    val vm: ExpensesViewModel = viewModel { ExpensesViewModel(app) }
    val f by vm.filter.collectAsStateWithLifecycle()
    val shown by vm.shown.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val places by vm.places.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        OutlinedTextField(f.shop, { v -> vm.change { it.copy(shop = v) } }, label = { Text("Search shop or note") }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("search"))
        Row {
            OutlinedTextField(f.from, { v -> vm.change { it.copy(from = v) } }, label = { Text("From (yyyy-mm-dd)") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(f.to, { v -> vm.change { it.copy(to = v) } }, label = { Text("To") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        Picker("Account", accounts, f.account, { it.nickname ?: "${it.bank} ${it.last4}" }, "Any") { a -> vm.change { it.copy(account = a) } }
        Picker("Category", categories, f.category, { it.name }, "Any") { c -> vm.change { it.copy(category = c) } }
        Picker("Place", places, f.place, { it.name }, "Any") { p -> vm.change { it.copy(place = p) } }
        Text("${shown.size} expenses · ${rupees(shown.sumOf { it.amountPaise })}", modifier = Modifier.padding(vertical = 8.dp))
        val placeMap = places.associateBy { it.id }
        LazyColumn(Modifier.fillMaxSize()) { items(shown, key = { it.id }) { ExpenseRow(it, placeMap, open) } }
    }
}
