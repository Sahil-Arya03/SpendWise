package moneytrack.app.ui.review

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import moneytrack.app.MoneyTrackApp
import moneytrack.app.data.AlertDisposition
import moneytrack.app.data.AlertEntity
import moneytrack.app.data.AlertSource
import moneytrack.app.data.ExpenseEntity
import moneytrack.app.data.fraudReasons
import moneytrack.app.data.splitSet
import moneytrack.app.ui.FormDialog
import moneytrack.app.ui.dateTime
import moneytrack.app.ui.parsePaise
import moneytrack.app.ui.rupees
import moneytrack.engine.ReviewReason

class ReviewViewModel(app: MoneyTrackApp) : ViewModel() {
    private val repo = app.repository
    private fun list(d: String) = repo.observeAlerts(d).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val toCheck = repo.observeNeedsReview().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val suspicious = list(AlertDisposition.SUSPICIOUS)
    val ignored = list(AlertDisposition.IGNORED)
    val unreadable = list(AlertDisposition.UNREADABLE)

    fun confirm(id: Long) = viewModelScope.launch { repo.confirm(id) }
    fun reject(id: Long) = viewModelScope.launch { repo.reject(id) }
    fun sameAs(id: Long, other: Long) = viewModelScope.launch { repo.mergeInto(other, id) }
    fun ownTransfer(id: Long, other: Long?) = viewModelScope.launch { repo.confirmOwnTransfer(id, other) }
    fun genuine(alertId: Long) = viewModelScope.launch { repo.markGenuine(alertId) }
    fun dismiss(alertId: Long) = viewModelScope.launch { repo.dismiss(alertId) }

    /** The bank's format read correctly: teach it, then confirm this expense. */
    fun teachFormat(id: Long) = viewModelScope.launch {
        repo.observeAlertsOf(id).first().filter { it.source == AlertSource.SMS_INBOX || it.source == AlertSource.SMS_NOTIFICATION }
            .map { it.senderOrApp }.distinct().forEach { repo.confirmFormat(it) }
        repo.confirm(id)
    }

    /** An alert the app could not read becomes an expense with the amount the user types. */
    fun createFrom(alert: AlertEntity, paise: Long, shop: String) = viewModelScope.launch {
        repo.addManual(paise, LocalDateTime.ofInstant(Instant.ofEpochMilli(alert.time), ZoneId.systemDefault()), shop.ifBlank { null }, note = alert.maskedText)
        repo.dismiss(alert.id)
    }
}

@Composable
fun ReviewScreen(app: MoneyTrackApp, open: (Long) -> Unit) {
    val vm: ReviewViewModel = viewModel { ReviewViewModel(app) }
    val toCheck by vm.toCheck.collectAsStateWithLifecycle()
    val suspicious by vm.suspicious.collectAsStateWithLifecycle()
    val ignored by vm.ignored.collectAsStateWithLifecycle()
    val unreadable by vm.unreadable.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("To check (${toCheck.size})", "Suspicious (${suspicious.size})", "Ignored (${ignored.size})", "Unreadable (${unreadable.size})")

    Column(Modifier.fillMaxSize()) {
        PrimaryScrollableTabRow(selectedTabIndex = tab) { tabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) } }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            when (tab) {
                0 -> items(toCheck, key = { it.id }) { ToCheckRow(it, vm, open) }
                1 -> items(suspicious, key = { it.id }) { a ->
                    AlertRow(a, extra = "Fraud score ${a.fraudScore}", reasons = a.fraudReasons) {
                        OutlinedButton(onClick = { vm.genuine(a.id) }) { Text("Mark genuine") }
                        OutlinedButton(onClick = { vm.dismiss(a.id) }) { Text("Dismiss") }
                    }
                }
                2 -> items(ignored, key = { it.id }) { a ->
                    AlertRow(a, extra = "Ignored: ${a.dropReason?.lowercase()?.replace('_', ' ')}", reasons = emptyList()) {
                        OutlinedButton(onClick = { vm.dismiss(a.id) }) { Text("Hide") }
                    }
                }
                else -> items(unreadable, key = { it.id }) { a -> UnreadableRow(a, vm) }
            }
        }
    }
}

@Composable
private fun ToCheckRow(e: ExpenseEntity, vm: ReviewViewModel, open: (Long) -> Unit) {
    val reasons = splitSet(e.reviewReasons).mapNotNull { n -> ReviewReason.entries.firstOrNull { it.name == n } }
    val related = splitSet(e.relatedIds).mapNotNull { it.toLongOrNull() }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("review-${e.id}")) {
        Text("${e.shop ?: "Unknown"} · ${rupees(e.amountPaise)} · ${dateTime(e.time, e.hasTime)}", modifier = Modifier.clickable { open(e.id) })
        reasons.forEach { Text("• ${it.message}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        FlowRow {
            OutlinedButton(onClick = { vm.confirm(e.id) }) { Text("Confirm") }
            OutlinedButton(onClick = { vm.reject(e.id) }) { Text("Delete") }
            if (ReviewReason.POSSIBLE_DUPLICATE in reasons) related.forEach { r -> OutlinedButton(onClick = { vm.sameAs(e.id, r) }) { Text("Same as #$r") } }
            if (ReviewReason.POSSIBLE_OWN_TRANSFER in reasons) {
                related.forEach { r -> OutlinedButton(onClick = { vm.ownTransfer(e.id, r) }) { Text("Own transfer with #$r") } }
                if (related.isEmpty()) OutlinedButton(onClick = { vm.ownTransfer(e.id, null) }) { Text("Own transfer") }
            }
            if (ReviewReason.NEW_FORMAT in reasons) OutlinedButton(onClick = { vm.teachFormat(e.id) }) { Text("Read correctly: learn this format") }
        }
    }
    HorizontalDivider()
}

@Composable
private fun AlertRow(a: AlertEntity, extra: String, reasons: List<String>, actions: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("alert-${a.id}")) {
        Text("${a.senderOrApp} · ${dateTime(a.time)} · $extra", style = MaterialTheme.typography.bodySmall)
        // Masked text, links reduced to their domain, shown as plain text that cannot be tapped.
        Text(a.maskedText)
        reasons.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        FlowRow { actions() }
    }
    HorizontalDivider()
}

@Composable
private fun UnreadableRow(a: AlertEntity, vm: ReviewViewModel) {
    var creating by remember { mutableStateOf(false) }
    AlertRow(a, extra = "Could not be read", reasons = emptyList()) {
        OutlinedButton(onClick = { creating = true }) { Text("Create expense") }
        OutlinedButton(onClick = { vm.dismiss(a.id) }) { Text("Not a payment") }
    }
    if (creating) FormDialog("Create expense", listOf("Amount (₹)" to "", "Shop or person" to ""), onDismiss = { creating = false }) { (amount, shop) ->
        parsePaise(amount)?.let { vm.createFrom(a, it, shop) }
        creating = false
    }
}
