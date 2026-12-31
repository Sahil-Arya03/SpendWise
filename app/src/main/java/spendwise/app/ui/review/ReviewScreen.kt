package spendwise.app.ui.review

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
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
import spendwise.app.SpendWiseApp
import spendwise.app.data.AlertDisposition
import spendwise.app.data.AlertEntity
import spendwise.app.data.AlertSource
import spendwise.app.data.ExpenseEntity
import spendwise.app.data.fraudReasons
import spendwise.app.data.splitSet
import spendwise.app.ui.FormDialog
import spendwise.app.ui.components.BodyText
import spendwise.app.ui.components.ChipItem
import spendwise.app.ui.components.ChipStrip
import spendwise.app.ui.components.ChipStyle
import spendwise.app.ui.components.EmptyState
import spendwise.app.ui.components.Headline
import spendwise.app.ui.components.LoadingCards
import spendwise.app.ui.components.PrimaryPill
import spendwise.app.ui.components.SecondaryPill
import spendwise.app.ui.components.SectionCard
import spendwise.app.ui.components.WarningLine
import spendwise.app.ui.dateTime
import spendwise.app.ui.parsePaise
import spendwise.app.ui.signedRupees
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwIcons
import spendwise.app.ui.theme.SwShapes
import spendwise.app.ui.theme.SwSpace
import spendwise.app.ui.theme.bottomSpace
import spendwise.engine.ReviewReason

/** The lists are null until their first read. */
class ReviewViewModel(app: SpendWiseApp) : ViewModel() {
    private val repo = app.repository
    private fun list(d: String) = repo.observeAlerts(d).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val toCheck = repo.observeNeedsReview().stateIn(viewModelScope, SharingStarted.Eagerly, null)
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
fun ReviewScreen(app: SpendWiseApp, open: (Long) -> Unit) {
    val vm: ReviewViewModel = viewModel { ReviewViewModel(app) }
    val toCheck by vm.toCheck.collectAsStateWithLifecycle()
    val suspicious by vm.suspicious.collectAsStateWithLifecycle()
    val ignored by vm.ignored.collectAsStateWithLifecycle()
    val unreadable by vm.unreadable.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("To check" to toCheck, "Suspicious" to suspicious, "Ignored" to ignored, "Unreadable" to unreadable)
        .mapIndexed { i, (name, list) -> ChipItem(i, name, list?.size ?: 0) }
    val current: List<Any>? = when (tab) { 0 -> toCheck; 1 -> suspicious; 2 -> ignored; else -> unreadable }
    val edge = Modifier.padding(horizontal = SwSpace.Edge)

    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(top = 12.dp, bottom = bottomSpace()), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Box(edge.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) { Text("Review", style = MaterialTheme.typography.titleSmall) } }
        item {
            val n = toCheck?.size
            when (n) {
                null -> Headline("Payments", "to check.", edge)
                0 -> Headline("All clear,", "nothing is waiting.", edge)
                else -> Headline(if (n == 1) "1 payment" else "$n payments", "waiting for you.", edge)
            }
        }
        item { ChipStrip(tabs, tab, { tab = it }, Modifier.padding(vertical = 6.dp), ChipStyle.Dark) }
        when {
            current == null -> item { LoadingCards(edge, height = 140.dp) }
            current.isEmpty() -> item {
                val (title, body) = emptyTexts[tab]
                EmptyState(title, body, edge, SwIcons.Shield)
            }
        }
        when (tab) {
            0 -> items(toCheck.orEmpty(), key = { it.id }) { ToCheckRow(it, vm, open, edge) }
            1 -> items(suspicious.orEmpty(), key = { it.id }) { a ->
                AlertRow(a, extra = "Fraud score ${a.fraudScore}", reasons = a.fraudReasons, modifier = edge) {
                    PrimaryPill("Mark genuine", { vm.genuine(a.id) })
                    SecondaryPill("Dismiss", { vm.dismiss(a.id) })
                }
            }
            2 -> items(ignored.orEmpty(), key = { it.id }) { a ->
                AlertRow(a, extra = "Ignored: ${a.dropReason?.lowercase()?.replace('_', ' ')}", reasons = emptyList(), modifier = edge) {
                    SecondaryPill("Hide", { vm.dismiss(a.id) })
                }
            }
            else -> items(unreadable.orEmpty(), key = { it.id }) { a -> UnreadableRow(a, vm, edge) }
        }
    }
}

private val emptyTexts = listOf(
    "Nothing to check." to "Payments SpendWise is unsure about appear here.",
    "No suspicious messages." to "Alerts with signs of fraud are kept here and never counted.",
    "Nothing ignored." to "Offers, failed payments and reminders that name an amount appear here.",
    "Everything could be read." to "Alerts that look like payments but could not be read appear here.",
)

@Composable
private fun Actions(content: @Composable () -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun ToCheckRow(e: ExpenseEntity, vm: ReviewViewModel, open: (Long) -> Unit, modifier: Modifier) {
    val reasons = splitSet(e.reviewReasons).mapNotNull { n -> ReviewReason.entries.firstOrNull { it.name == n } }
    val related = splitSet(e.relatedIds).mapNotNull { it.toLongOrNull() }
    SectionCard(modifier = modifier.testTag("review-${e.id}")) {
        Row(
            Modifier.fillMaxWidth().clip(SwShapes.Square).clickable(onClickLabel = "Open details") { open(e.id) },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(e.shop ?: "Unknown", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(dateTime(e.time, e.hasTime), style = MaterialTheme.typography.bodySmall, color = SwColors.Muted)
            }
            Text(signedRupees(e), style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Box(Modifier.size(40.dp).clip(SwShapes.Pill).background(SwColors.Canvas), contentAlignment = Alignment.Center) { Icon(SwIcons.Open, null, Modifier.size(18.dp)) }
        }
        reasons.forEach { WarningLine(it.message) }
        Actions {
            PrimaryPill("Confirm", { vm.confirm(e.id) })
            SecondaryPill("Delete", { vm.reject(e.id) })
            if (ReviewReason.POSSIBLE_DUPLICATE in reasons) related.forEach { r -> SecondaryPill("Same as #$r", { vm.sameAs(e.id, r) }) }
            if (ReviewReason.POSSIBLE_OWN_TRANSFER in reasons) {
                related.forEach { r -> SecondaryPill("Own transfer with #$r", { vm.ownTransfer(e.id, r) }) }
                if (related.isEmpty()) SecondaryPill("Own transfer", { vm.ownTransfer(e.id, null) })
            }
            if (ReviewReason.NEW_FORMAT in reasons) SecondaryPill("Read correctly: learn this format", { vm.teachFormat(e.id) })
        }
    }
}

@Composable
private fun AlertRow(a: AlertEntity, extra: String, reasons: List<String>, modifier: Modifier, actions: @Composable () -> Unit) {
    SectionCard(modifier = modifier.testTag("alert-${a.id}")) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(a.senderOrApp, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${dateTime(a.time)} · $extra", style = MaterialTheme.typography.bodySmall, color = SwColors.Muted)
        }
        // Masked text, links reduced to their domain, shown as plain text that cannot be tapped.
        BodyText(a.maskedText, color = SwColors.Ink)
        reasons.forEach { WarningLine(it) }
        Actions(actions)
    }
}

@Composable
private fun UnreadableRow(a: AlertEntity, vm: ReviewViewModel, modifier: Modifier) {
    var creating by remember { mutableStateOf(false) }
    AlertRow(a, extra = "Could not be read", reasons = emptyList(), modifier = modifier) {
        PrimaryPill("Create expense", { creating = true })
        SecondaryPill("Not a payment", { vm.dismiss(a.id) })
    }
    if (creating) FormDialog("Create expense", listOf("Amount (₹)" to "", "Shop or person" to ""), amounts = setOf(0), onDismiss = { creating = false }) { (amount, shop) ->
        parsePaise(amount)?.let { vm.createFrom(a, it, shop) }
        creating = false
    }
}
