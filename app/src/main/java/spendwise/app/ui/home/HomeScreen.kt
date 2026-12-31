package spendwise.app.ui.home

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import spendwise.app.SpendWiseApp
import spendwise.app.data.AccountFlow
import spendwise.app.data.CategoryEntity
import spendwise.app.data.ExpenseEntity
import spendwise.app.data.ExpenseKind
import spendwise.app.data.ExpenseStatus
import spendwise.app.ui.ChoiceMenu
import spendwise.app.ui.ExpenseRow
import spendwise.app.ui.FormDialog
import spendwise.app.ui.Row2
import spendwise.app.ui.components.BodyText
import spendwise.app.ui.components.ChipItem
import spendwise.app.ui.components.ChipStrip
import spendwise.app.ui.components.CircleIconButton
import spendwise.app.ui.components.EmptyState
import spendwise.app.ui.components.Headline
import spendwise.app.ui.components.LoadingCards
import spendwise.app.ui.components.PrimaryPill
import spendwise.app.ui.components.ProgressSummaryCard
import spendwise.app.ui.components.SecondaryPill
import spendwise.app.ui.components.SectionCard
import spendwise.app.ui.components.SummaryStat
import spendwise.app.ui.components.SummarySwitch
import spendwise.app.ui.components.WarningLine
import spendwise.app.ui.parsePaise
import spendwise.app.ui.rupees
import spendwise.app.ui.settings.accountName
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwIcons
import spendwise.app.ui.theme.SwShapes
import spendwise.app.ui.theme.SwSpace
import spendwise.app.ui.theme.bottomSpace
import spendwise.app.ui.theme.categoryColor
import spendwise.app.ui.theme.meshBackground
import spendwise.engine.Totals

/** Confirmed spending in one category. [id] is null for expenses without one. */
data class CategorySpend(val id: Long?, val name: String, val paise: Long)

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(private val app: SpendWiseApp) : ViewModel() {
    private val repo = app.repository
    private val settings = app.database.settings()

    /** The month on screen. This month unless the user picks an earlier one. */
    val month = MutableStateFlow(YearMonth.now())
    val months: List<YearMonth> = List(6) { YearMonth.now().minusMonths(it.toLong()) }

    val totals = month.flatMapLatest(repo::observeTotals).stateIn(viewModelScope, SharingStarted.Eagerly, Totals(0, 0, 0))
    val count = month.flatMapLatest(repo::observeMonth).map { it.size }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    /** The latest 15 whatever their month, or everything in an earlier month. Null until first read. */
    val recent = month.flatMapLatest { if (it == YearMonth.now()) repo.observeActive().map { list -> list.take(15) } else repo.observeMonth(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val waiting = repo.observeNeedsReview().map { it.size }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    val places = settings.observePlaces().map { list -> list.associateBy { it.id } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val categories = settings.observeCategories().map { list -> list.associateBy { it.id } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Confirmed spending in the month by category, largest first. */
    val byCategory = combine(month.flatMapLatest(repo::observeMonth), settings.observeCategories()) { expenses, categories ->
        val names = categories.associate { it.id to it.name }
        expenses.filter { it.status == ExpenseStatus.CONFIRMED && it.kind == ExpenseKind.EXPENSE }
            .groupBy { e -> e.categoryId?.takeIf { it in names } }
            .map { (id, list) -> CategorySpend(id, id?.let(names::get) ?: "No category", list.sumOf { it.amountPaise }) }
            .sortedByDescending { it.paise }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val byAccount = month.flatMapLatest(repo::observeAccountFlows).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Rechecked whenever the expense list changes. */
    val backupReminder = repo.observeActive().map { app.backups.needsReminder() }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun showMonth(m: YearMonth) { month.value = m }

    fun addExpense(amount: Long, shop: String, note: String) = viewModelScope.launch {
        repo.addManual(amount, LocalDateTime.now(), shop.ifBlank { null }, note = note)
    }
}

data class TrackingStatus(val notifications: Boolean, val sms: Boolean, val location: Boolean)

fun trackingStatus(context: Context) = TrackingStatus(
    notifications = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context),
    sms = context.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED,
    location = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED,
)

/** Access is granted outside the app and Android sends no update, so it is read again on every return to the screen. */
@Composable
fun rememberTrackingStatus(): TrackingStatus {
    val context = LocalContext.current
    var status by remember(context) { mutableStateOf(trackingStatus(context)) }
    LifecycleResumeEffect(context) {
        status = trackingStatus(context)
        onPauseOrDispose {}
    }
    return status
}

/** What the Home chips filter by. */
private const val ALL = -1L
private const val NO_CATEGORY = -2L
private const val FIRST_SHOWN = 5
private val monthYear = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val monthName = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)

@Composable
fun HomeScreen(app: SpendWiseApp, open: (Long) -> Unit, openExpenses: () -> Unit = {}, openReview: () -> Unit = {}, openSettings: () -> Unit = {}) {
    val vm: HomeViewModel = viewModel { HomeViewModel(app) }
    val month by vm.month.collectAsStateWithLifecycle()
    val totals by vm.totals.collectAsStateWithLifecycle()
    val count by vm.count.collectAsStateWithLifecycle()
    val waiting by vm.waiting.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val byCategory by vm.byCategory.collectAsStateWithLifecycle()
    val byAccount by vm.byAccount.collectAsStateWithLifecycle()
    val places by vm.places.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val remind by vm.backupReminder.collectAsStateWithLifecycle()
    val status = rememberTrackingStatus()
    var adding by remember { mutableStateOf(false) }
    var chosen by rememberSaveable(month) { mutableLongStateOf(ALL) }
    var expanded by rememberSaveable(month, chosen) { mutableStateOf(false) }

    val list = recent
    val chips = remember(list, categories) { categoryChips(list.orEmpty(), categories) }
    // The last expense of a chosen category can go away while the screen is open.
    val filter = if (chips.any { it.key == chosen }) chosen else ALL
    val matching = list.orEmpty().filter { filter == ALL || chipKey(it, categories) == filter }
    val shown = if (expanded) matching else matching.take(FIRST_SHOWN)
    val current = month == YearMonth.now()

    LazyColumn(
        // The tag marks the loaded screen, so nothing reads it as empty while the database is still opening.
        Modifier.fillMaxSize().meshBackground().statusBarsPadding().testTag(if (list == null) "home-loading" else "home"),
        contentPadding = PaddingValues(top = 12.dp, bottom = bottomSpace()), verticalArrangement = Arrangement.spacedBy(SwSpace.Row),
    ) {
        item {
            Column(Modifier.padding(horizontal = SwSpace.Edge), verticalArrangement = Arrangement.spacedBy(SwSpace.Section)) {
                HomeHeader(month, waiting, remind, vm.months, vm::showMonth, openExpenses, openReview, openSettings)
                val name = month.format(monthName)
                val first = when {
                    totals.spentPaise > 0 -> "You spent ${rupees(totals.spentPaise)}"
                    totals.spentPaise < 0 -> "You got back ${rupees(-totals.spentPaise)}"
                    else -> "Nothing spent"
                }
                val second = when {
                    !current -> "in $name."
                    totals.spentPaise == 0L -> "in $name yet."
                    else -> "in $name so far."
                }
                Headline(first, second, style = MaterialTheme.typography.headlineMedium)
                Summary(month, totals, count, status)
            }
        }
        if (matching.isNotEmpty()) item { ChipStrip(chips, filter, { chosen = it }, Modifier.padding(top = 6.dp)) }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = SwSpace.Edge), verticalAlignment = Alignment.CenterVertically) {
                Text(if (current) "Recent" else month.format(monthName), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                PrimaryPill("Add expense", { adding = true }, icon = SwIcons.Plus)
            }
        }
        when {
            list == null -> item { LoadingCards(Modifier.padding(horizontal = SwSpace.Edge)) }
            list.isEmpty() -> item {
                if (current) EmptyState("No expenses yet.", "Your next payment alert appears here by itself. You can also add one by hand.", Modifier.padding(horizontal = SwSpace.Edge))
                else EmptyState("Nothing in ${month.format(monthYear)}.", "Pick another month at the top.", Modifier.padding(horizontal = SwSpace.Edge))
            }
        }
        items(shown, key = { it.id }) { ExpenseRow(it, places, categories, open, Modifier.padding(horizontal = SwSpace.Edge)) }
        if (matching.size > FIRST_SHOWN) item {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                SecondaryPill(if (expanded) "Show fewer" else "Show ${matching.size - FIRST_SHOWN} more", { expanded = !expanded })
            }
        }
        // Below the list, so it never pushes the latest payment off a short screen. The Settings button is marked too.
        if (remind) item { BackupReminder(openSettings, Modifier.padding(horizontal = SwSpace.Edge)) }
        if (byAccount.isNotEmpty()) item { ByAccount(byAccount, Modifier.padding(horizontal = SwSpace.Edge).padding(top = 10.dp)) }
        item { ByCategory(byCategory, Modifier.padding(horizontal = SwSpace.Edge).padding(top = 10.dp)) }
    }

    if (adding) FormDialog("Add expense", listOf("Amount (₹)" to "", "Shop or person" to "", "Note" to ""), amounts = setOf(0), onDismiss = { adding = false }) { (amount, shop, note) ->
        parsePaise(amount)?.let { vm.addExpense(it, shop, note) }
        adding = false
    }
}

private fun chipKey(e: ExpenseEntity, categories: Map<Long, CategoryEntity>) = e.categoryId?.takeIf { it in categories } ?: NO_CATEGORY

private fun categoryChips(list: List<ExpenseEntity>, categories: Map<Long, CategoryEntity>): List<ChipItem<Long>> {
    val counts = list.groupingBy { chipKey(it, categories) }.eachCount()
    val named = counts.filterKeys { it != NO_CATEGORY }.map { (id, n) -> ChipItem(id, categories.getValue(id).name, n) }.sortedByDescending { it.count }
    return listOf(ChipItem(ALL, "All", list.size)) + named + listOfNotNull(counts[NO_CATEGORY]?.let { ChipItem(NO_CATEGORY, "No category", it) })
}

@Composable
private fun HomeHeader(
    month: YearMonth, waiting: Int, remind: Boolean, months: List<YearMonth>, showMonth: (YearMonth) -> Unit,
    openExpenses: () -> Unit, openReview: () -> Unit, openSettings: () -> Unit,
) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    var choosing by remember { mutableStateOf(false) }
    CircleIconButton(SwIcons.User, "Settings", openSettings, badge = if (remind) 1 else 0)
    Column(Modifier.weight(1f)) {
        val hour = LocalTime.now().hour
        Text(if (hour < 12) "Good morning" else if (hour < 17) "Good afternoon" else "Good evening", style = MaterialTheme.typography.bodySmall, color = SwColors.Muted, maxLines = 1)
        Box {
            Row(
                Modifier.clip(SwShapes.Pill).clickable(onClickLabel = "Choose a month", role = Role.DropdownList) { choosing = true }.heightIn(min = 28.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(month.format(monthYear), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(SwIcons.Down, null, Modifier.size(16.dp))
            }
            ChoiceMenu(choosing, { choosing = false }, months, { it.format(monthYear) }, none = null) { if (it != null) showMonth(it) }
        }
    }
    CircleIconButton(SwIcons.Search, "Search expenses", openExpenses, container = SwColors.Ink, content = Color.White)
    CircleIconButton(SwIcons.Bell, "Waiting for review", openReview, badge = waiting)
}

/** The ring is the confirmed share of this month's money, so the total never looks complete when it is not. */
@Composable
private fun Summary(month: YearMonth, totals: Totals, count: Int, status: TrackingStatus) {
    val spent = totals.spentPaise.coerceAtLeast(0)
    val all = spent + totals.waitingPaise
    val share = if (all > 0) spent.toFloat() / all else 0f
    val days = if (month == YearMonth.now()) LocalDate.now().dayOfMonth else month.lengthOfMonth()
    ProgressSummaryCard(
        label = "Spent", value = rupees(totals.spentPaise), progress = share,
        caption = if (all > 0) "${(share * 100).toInt()}% confirmed" else "nothing yet",
        stats = listOf(
            SummaryStat(SwIcons.Receipt, "$count", if (count == 1) "Transaction" else "Transactions"),
            SummaryStat(SwIcons.Clock, rupees(totals.waitingPaise), "Waiting for review: ${totals.waitingCount}", testTag = "waiting"),
            SummaryStat(SwIcons.Trend, rupees(spent / days), "Daily average"),
        ),
        tracking = listOf(SummarySwitch("Notifications", status.notifications), SummarySwitch("SMS", status.sms), SummarySwitch("Location", status.location)),
        valueTestTag = "month-total",
    )
}

@Composable
private fun BackupReminder(openSettings: () -> Unit, modifier: Modifier) = Surface(onClick = openSettings, modifier = modifier.fillMaxWidth().testTag("backup-reminder"), shape = SwShapes.Card, color = SwColors.AlertSurface) {
    WarningLine("Your last backup is over 7 days old and new expenses were added. Back up in Settings.", Modifier.padding(horizontal = 18.dp, vertical = 14.dp))
}

private fun flowName(f: AccountFlow) = when {
    f.account != null -> accountName(f.account)
    f.last4 == null -> "Account not known"
    else -> "${f.bank?.takeIf { it != "OTHER" } ?: "Account"} XX${f.last4}"
}

/** Money seen moving in the month. It is not a balance: the app only knows about payments it was told of. */
@Composable
private fun ByAccount(flows: List<AccountFlow>, modifier: Modifier) = SectionCard("By account", modifier.testTag("by-account"), gap = 18.dp) {
    flows.forEach { f ->
        Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(flowName(f), style = MaterialTheme.typography.titleSmall)
            Row2("Credited", rupees(f.creditedPaise))
            Row2("Debited", rupees(f.debitedPaise))
            val waiting = listOfNotNull(
                f.waitingInPaise.takeIf { it > 0 }?.let { "${rupees(it)} credited" },
                f.waitingOutPaise.takeIf { it > 0 }?.let { "${rupees(it)} debited" },
            )
            if (waiting.isNotEmpty()) BodyText("Waiting for review: ${waiting.joinToString(", ")}")
        }
    }
}

@Composable
private fun ByCategory(spends: List<CategorySpend>, modifier: Modifier) = SectionCard("By category", modifier, gap = 14.dp) {
    if (spends.isEmpty()) BodyText("Nothing confirmed yet this month.")
    val most = spends.maxOfOrNull { it.paise } ?: 1L
    spends.forEach { s ->
        Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(s.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(rupees(s.paise), style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
            Box(Modifier.fillMaxWidth().height(8.dp).clip(SwShapes.Pill).background(SwColors.Track)) {
                Box(Modifier.fillMaxWidth(s.paise.toFloat() / most).height(8.dp).clip(SwShapes.Pill).background(categoryColor(s.id)))
            }
        }
    }
}
