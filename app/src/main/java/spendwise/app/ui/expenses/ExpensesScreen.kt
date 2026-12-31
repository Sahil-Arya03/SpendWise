package spendwise.app.ui.expenses

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import spendwise.app.SpendWiseApp
import spendwise.app.data.AccountEntity
import spendwise.app.data.CategoryEntity
import spendwise.app.data.ExpenseEntity
import spendwise.app.data.ExpenseKind
import spendwise.app.data.SavedPlaceEntity
import spendwise.app.ui.ChoiceMenu
import spendwise.app.ui.ExpenseRow
import spendwise.app.ui.Picker
import spendwise.app.ui.components.ChipItem
import spendwise.app.ui.components.ChipStrip
import spendwise.app.ui.components.ChipStyle
import spendwise.app.ui.components.CircleIconButton
import spendwise.app.ui.components.DarkTag
import spendwise.app.ui.components.DateStrip
import spendwise.app.ui.components.EmptyState
import spendwise.app.ui.components.Headline
import spendwise.app.ui.components.LoadingCards
import spendwise.app.ui.components.PillField
import spendwise.app.ui.components.PrimaryPill
import spendwise.app.ui.components.SearchPill
import spendwise.app.ui.components.SecondaryPill
import spendwise.app.ui.components.TicketCard
import spendwise.app.ui.dateTime
import spendwise.app.ui.rupees
import spendwise.app.ui.statusLabel
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwIcons
import spendwise.app.ui.theme.SwShapes
import spendwise.app.ui.theme.SwSpace
import spendwise.app.ui.theme.bottomSpace

data class ExpenseFilter(
    val shop: String = "",
    /** yyyy-mm-dd, inclusive. Blank means no limit. */
    val from: String = "",
    val to: String = "",
    val account: AccountEntity? = null,
    val category: CategoryEntity? = null,
    val place: SavedPlaceEntity? = null,
) {
    /** The one day being shown, when the range is a single day. */
    val day: LocalDate? get() = date(from)?.takeIf { it == date(to) }

    /** How many choices in the filter sheet are active. */
    val active: Int get() = listOf(from.isNotBlank() || to.isNotBlank(), account != null, category != null, place != null).count { it }

    fun matches(e: ExpenseEntity): Boolean {
        val day = dayOf(e)
        return (shop.isBlank() || e.shop.orEmpty().contains(shop.trim(), ignoreCase = true) || e.note.orEmpty().contains(shop.trim(), ignoreCase = true)) &&
            (date(from)?.let { !day.isBefore(it) } ?: true) &&
            (date(to)?.let { !day.isAfter(it) } ?: true) &&
            (account == null || e.accountId == account.id) &&
            (category == null || e.categoryId == category.id) &&
            (place == null || e.placeId == place.id)
    }

    private fun date(s: String) = runCatching { LocalDate.parse(s.trim()) }.getOrNull()
}

private fun dayOf(e: ExpenseEntity): LocalDate = Instant.ofEpochMilli(e.time).atZone(ZoneId.systemDefault()).toLocalDate()

class ExpensesViewModel(app: SpendWiseApp) : ViewModel() {
    private val settings = app.database.settings()
    val filter = MutableStateFlow(ExpenseFilter())
    val accounts = settings.observeAccounts().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val categories = settings.observeCategories().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val places = settings.observePlaces().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val waiting = app.repository.observeNeedsReview().map { it.size }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    /** Null until the first read. */
    val shown = combine(app.repository.observeActive(), filter) { list, f -> list.filter(f::matches) }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Expenses per day under every filter except the date, for the day strip. */
    val perDay = combine(app.repository.observeActive(), filter) { list, f -> list.filter(f.copy(from = "", to = "")::matches).groupingBy(::dayOf).eachCount() }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Expenses per category id under every filter except the category, for the chips. */
    val perCategory = combine(app.repository.observeActive(), filter) { list, f -> list.filter(f.copy(category = null)::matches).groupingBy { it.categoryId }.eachCount() }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    fun change(block: (ExpenseFilter) -> ExpenseFilter) = filter.update(block)
}

@Composable
fun ExpensesScreen(app: SpendWiseApp, open: (Long) -> Unit, openReview: () -> Unit = {}, openSettings: () -> Unit = {}) {
    val vm: ExpensesViewModel = viewModel { ExpensesViewModel(app) }
    val f by vm.filter.collectAsStateWithLifecycle()
    val shown by vm.shown.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val places by vm.places.collectAsStateWithLifecycle()
    val waiting by vm.waiting.collectAsStateWithLifecycle()
    val perDay by vm.perDay.collectAsStateWithLifecycle()
    val perCategory by vm.perCategory.collectAsStateWithLifecycle()
    var filtering by remember { mutableStateOf(false) }
    var week by rememberSaveable { mutableLongStateOf(mondayOf(f.day ?: LocalDate.now()).toEpochDay()) }

    val list = shown
    val placeMap = remember(places) { places.associateBy { it.id } }
    val categoryMap = remember(categories) { categories.associateBy { it.id } }
    val biggest = remember(list) { list.orEmpty().filter { it.kind == ExpenseKind.EXPENSE }.maxByOrNull { it.amountPaise } }
    val edge = Modifier.padding(horizontal = SwSpace.Edge)

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(top = 12.dp, bottom = bottomSpace()), verticalArrangement = Arrangement.spacedBy(SwSpace.Row),
    ) {
        item {
            Column(edge, verticalArrangement = Arrangement.spacedBy(SwSpace.Section)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AccountPill(accounts, f.account, { a -> vm.change { it.copy(account = a) } }, Modifier.weight(1f))
                    CircleIconButton(SwIcons.User, "Settings", openSettings)
                    CircleIconButton(SwIcons.Bell, "Waiting for review", openReview, badge = waiting)
                }
                when {
                    list == null -> Headline("Your expenses,", "one moment.")
                    list.isEmpty() && f == ExpenseFilter() -> Headline("No expenses", "recorded yet.")
                    list.isEmpty() -> Headline("No expenses", "match this.")
                    else -> Headline("${list.size} ${if (list.size == 1) "expense" else "expenses"},", "${rupees(list.sumOf { it.amountPaise })} in all.")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SearchPill(f.shop, { v -> vm.change { it.copy(shop = v) } }, "Search shop or note", Modifier.weight(1f).testTag("search"))
                    CircleIconButton(SwIcons.Filter, "More filters", { filtering = true }, container = SwColors.Ink, content = Color.White, size = 56.dp, shape = SwShapes.Square, badge = f.active)
                }
                DateStrip(
                    LocalDate.ofEpochDay(week), f.day, perDay,
                    // Tapping the chosen day again shows every day.
                    onSelect = { d -> vm.change { if (it.day == d) it.copy(from = "", to = "") else it.copy(from = d.toString(), to = d.toString()) } },
                    onMove = { week += it * 7 },
                )
                if (biggest != null) TicketCard(
                    rupees(biggest.amountPaise), biggest.shop ?: "Unknown", dateTime(biggest.time, biggest.hasTime), action = "View", onAction = { open(biggest.id) },
                ) {
                    DarkTag("Biggest expense")
                    biggest.categoryId?.let(categoryMap::get)?.let { DarkTag(it.name) }
                    DarkTag(statusLabel(biggest.status))
                }
            }
        }
        item {
            val chips = listOf(ChipItem<Long?>(null, "All", perCategory.values.sum())) +
                categories.map { ChipItem<Long?>(it.id, it.name, perCategory[it.id] ?: 0) }.filter { it.count > 0 || it.key == f.category?.id }.sortedByDescending { it.count }
            ChipStrip(chips, f.category?.id, { id -> vm.change { it.copy(category = id?.let(categoryMap::get)) } }, Modifier.padding(vertical = 6.dp), ChipStyle.Dark)
        }
        when {
            list == null -> item { LoadingCards(edge) }
            list.isEmpty() && f == ExpenseFilter() -> item { EmptyState("Nothing here yet.", "Payments appear here as their alerts arrive.", edge) }
            list.isEmpty() -> item {
                Column(edge, verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    EmptyState("No matching expenses.", "Try another day, category or search.", icon = SwIcons.Search)
                    SecondaryPill("Clear all filters", { vm.change { ExpenseFilter() } })
                }
            }
        }
        items(list.orEmpty(), key = { it.id }) { ExpenseRow(it, placeMap, categoryMap, open, edge) }
    }

    if (filtering) FilterSheet(f, vm::change, accounts, categories, places, list?.size ?: 0) { filtering = false }
}

private fun mondayOf(day: LocalDate): LocalDate = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

private fun shortName(a: AccountEntity) = a.nickname ?: "${a.bank} ${a.last4}"

@Composable
private fun AccountPill(accounts: List<AccountEntity>, selected: AccountEntity?, onPick: (AccountEntity?) -> Unit, modifier: Modifier) {
    var choosing by remember { mutableStateOf(false) }
    Box(modifier) {
        Surface(onClick = { choosing = true }, shape = SwShapes.Pill, color = SwColors.Surface) {
            Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(selected?.let(::shortName) ?: "All accounts", Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(SwIcons.Down, null, Modifier.size(16.dp))
            }
        }
        ChoiceMenu(choosing, { choosing = false }, accounts, ::shortName, "All accounts", onPick)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheet(
    f: ExpenseFilter, change: ((ExpenseFilter) -> ExpenseFilter) -> Unit, accounts: List<AccountEntity>, categories: List<CategoryEntity>,
    places: List<SavedPlaceEntity>, matching: Int, close: () -> Unit,
) = ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), shape = SwShapes.Sheet, containerColor = SwColors.Surface) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = SwSpace.Edge).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Filters", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            // The search text stays: it is not one of the choices in this sheet.
            SecondaryPill("Clear all", { change { ExpenseFilter(shop = it.shop) } })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillField(f.from, { v -> change { it.copy(from = v) } }, "From (yyyy-mm-dd)", Modifier.weight(1f))
            PillField(f.to, { v -> change { it.copy(to = v) } }, "To", Modifier.weight(1f))
        }
        Picker("Account", accounts, f.account, ::shortName, "Any") { a -> change { it.copy(account = a) } }
        Picker("Category", categories, f.category, { it.name }, "Any") { c -> change { it.copy(category = c) } }
        Picker("Place", places, f.place, { it.name }, "Any") { p -> change { it.copy(place = p) } }
        PrimaryPill("Show $matching ${if (matching == 1) "expense" else "expenses"}", close, Modifier.fillMaxWidth())
    }
}
