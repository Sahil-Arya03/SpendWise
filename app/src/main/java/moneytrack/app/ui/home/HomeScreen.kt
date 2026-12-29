package moneytrack.app.ui.home

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.LocalDateTime
import java.time.YearMonth
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import moneytrack.app.MoneyTrackApp
import moneytrack.app.data.ExpenseEntity
import moneytrack.app.data.ExpenseKind
import moneytrack.app.data.ExpenseStatus
import moneytrack.app.data.SavedPlaceEntity
import moneytrack.app.ui.FormDialog
import moneytrack.app.ui.Heading
import moneytrack.app.ui.Row2
import moneytrack.app.ui.dateTime
import moneytrack.app.ui.parsePaise
import moneytrack.app.ui.placeLabel
import moneytrack.app.ui.rupees
import moneytrack.engine.Totals

class HomeViewModel(private val app: MoneyTrackApp) : ViewModel() {
    private val repo = app.repository
    private val settings = app.database.settings()
    val month: YearMonth = YearMonth.now()

    val totals = repo.observeTotals(month).stateIn(viewModelScope, SharingStarted.Eagerly, Totals(0, 0, 0))
    val recent = repo.observeActive().map { it.take(15) }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val places = settings.observePlaces().map { list -> list.associateBy { it.id } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** Confirmed spending this month by category, largest first. */
    val byCategory = combine(repo.observeMonth(month), settings.observeCategories()) { expenses, categories ->
        val names = categories.associate { it.id to it.name }
        expenses.filter { it.status == ExpenseStatus.CONFIRMED && it.kind == ExpenseKind.EXPENSE }
            .groupBy { it.categoryId?.let(names::get) ?: "No category" }
            .map { (name, list) -> name to list.sumOf { it.amountPaise } }
            .sortedByDescending { it.second }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Rechecked whenever the expense list changes. */
    val backupReminder = repo.observeActive().map { app.backups.needsReminder() }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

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

@Composable
fun HomeScreen(app: MoneyTrackApp, open: (Long) -> Unit) {
    val vm: HomeViewModel = viewModel { HomeViewModel(app) }
    val totals by vm.totals.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val byCategory by vm.byCategory.collectAsStateWithLifecycle()
    val places by vm.places.collectAsStateWithLifecycle()
    val remind by vm.backupReminder.collectAsStateWithLifecycle()
    val status = trackingStatus(LocalContext.current)
    var adding by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize().padding(16.dp).testTag("home")) {
        item {
            Text("Spent in ${vm.month.month.name.lowercase().replaceFirstChar(Char::uppercase)}", style = MaterialTheme.typography.titleMedium)
            Text(rupees(totals.spentPaise), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.testTag("month-total"))
            // Shown beside the total so the total never looks complete when it is not.
            Text("Waiting for review: ${totals.waitingCount} (${rupees(totals.waitingPaise)})", modifier = Modifier.testTag("waiting"))
            Button(onClick = { adding = true }, modifier = Modifier.padding(vertical = 8.dp)) { Text("Add expense") }
            if (remind) Text("Your last backup is over 7 days old and new expenses were added. Back up in Settings.", color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("backup-reminder"))
            Heading("Tracking")
            Text("Notifications: ${if (status.notifications) "on" else "off"} · SMS: ${if (status.sms) "on" else "off"} · Location: ${if (status.location) "on" else "off"}")
            Heading("By category")
            if (byCategory.isEmpty()) Text("Nothing confirmed yet this month.")
            byCategory.forEach { (name, paise) -> Row2(name, rupees(paise)) }
            Heading("Recent")
            if (recent.isEmpty()) Text("No expenses yet.")
        }
        items(recent, key = { it.id }) { e -> ExpenseRow(e, places, open) }
    }

    if (adding) FormDialog("Add expense", listOf("Amount (₹)" to "", "Shop or person" to "", "Note" to ""), onDismiss = { adding = false }) { (amount, shop, note) ->
        parsePaise(amount)?.let { vm.addExpense(it, shop, note) }
        adding = false
    }
}

@Composable
fun ExpenseRow(e: ExpenseEntity, places: Map<Long, SavedPlaceEntity>, open: (Long) -> Unit) {
    Column(Modifier.fillMaxWidth().clickable { open(e.id) }.padding(vertical = 8.dp).testTag("expense-${e.id}")) {
        Row2(e.shop ?: "Unknown", rupees(e.amountPaise))
        val place = placeLabel(e, e.placeId?.let(places::get))
        Text("${dateTime(e.time, e.hasTime)} · ${e.status.replace('_', ' ')} · $place", style = MaterialTheme.typography.bodySmall)
    }
    HorizontalDivider()
}
