package moneytrack.app.data

import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import moneytrack.engine.Bank
import moneytrack.engine.Channel
import moneytrack.engine.Direction
import moneytrack.engine.Expense
import moneytrack.engine.FraudReport
import moneytrack.engine.Kind
import moneytrack.engine.Payment
import moneytrack.engine.RawAlert
import moneytrack.engine.ReviewReason
import moneytrack.engine.SavedAlert
import moneytrack.engine.Signal
import moneytrack.engine.Status

internal object Times {
    fun millis(t: LocalDateTime): Long = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    fun local(millis: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())
}

object Fingerprints {
    /** Identifies one delivered alert. The text is hashed, so the original never needs storing. */
    fun of(alert: RawAlert): String =
        sha256(listOf(alert.channel.name, alert.sender, Times.millis(alert.receivedAt).toString(), alert.notificationKey.orEmpty(), alert.text))

    fun sha256(parts: List<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        parts.forEach { digest.update(it.toByteArray()); digest.update(0) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

internal object Codes {
    fun source(c: Channel): String = when (c) {
        Channel.PAYMENT_APP -> AlertSource.PAYMENT_APP
        Channel.SMS_NOTIFICATION -> AlertSource.SMS_NOTIFICATION
        Channel.SMS_INBOX -> AlertSource.SMS_INBOX
        Channel.STATEMENT -> AlertSource.STATEMENT
        Channel.MANUAL -> AlertSource.MANUAL
    }

    fun channel(source: String): Channel = when (source) {
        AlertSource.PAYMENT_APP -> Channel.PAYMENT_APP
        AlertSource.SMS_NOTIFICATION -> Channel.SMS_NOTIFICATION
        AlertSource.SMS_INBOX -> Channel.SMS_INBOX
        AlertSource.STATEMENT -> Channel.STATEMENT
        else -> Channel.MANUAL
    }

    fun kind(k: Kind): String = when (k) {
        Kind.EXPENSE -> ExpenseKind.EXPENSE
        Kind.INCOME -> ExpenseKind.INCOME
        Kind.REFUND -> ExpenseKind.REFUND
        Kind.OWN_TRANSFER -> ExpenseKind.OWN_TRANSFER
    }

    fun kind(k: String): Kind = when (k) {
        ExpenseKind.INCOME -> Kind.INCOME
        ExpenseKind.REFUND -> Kind.REFUND
        ExpenseKind.OWN_TRANSFER -> Kind.OWN_TRANSFER
        else -> Kind.EXPENSE
    }

    fun status(s: Status): String = when (s) {
        Status.CONFIRMED -> ExpenseStatus.CONFIRMED
        Status.NEEDS_REVIEW -> ExpenseStatus.NEEDS_REVIEW
        Status.REJECTED -> ExpenseStatus.REJECTED
    }

    fun status(s: String): Status = when (s) {
        ExpenseStatus.CONFIRMED -> Status.CONFIRMED
        ExpenseStatus.REJECTED -> Status.REJECTED
        else -> Status.NEEDS_REVIEW
    }

    fun reasons(csv: String): Set<ReviewReason> = splitSet(csv).mapNotNull { n -> ReviewReason.entries.firstOrNull { it.name == n } }.toSet()
    fun signals(csv: String): Set<Signal> = splitSet(csv).mapNotNull { n -> Signal.entries.firstOrNull { it.name == n } }.toSet()
    fun bank(name: String?): Bank? = name?.let { n -> Bank.entries.firstOrNull { it.name == n } }
}

/** A saved alert row. [payment] is what this alert alone said, when it could be read. */
internal fun alertRow(
    alert: SavedAlert,
    fingerprint: String,
    disposition: String,
    payment: Payment?,
    expenseId: Long? = null,
    importId: Long? = null,
    matchReason: String? = null,
    dropReason: String? = null,
) = AlertEntity(
    expenseId = expenseId,
    source = Codes.source(alert.channel),
    senderOrApp = alert.sender,
    time = Times.millis(alert.receivedAt),
    maskedText = alert.maskedText,
    fingerprint = fingerprint,
    formatId = null,
    importId = importId,
    matchReason = matchReason,
    disposition = disposition,
    notificationKey = alert.notificationKey,
    fraudSignals = joinSet(alert.fraud.signals.map { it.name }),
    fraudScore = alert.fraud.score,
    dropReason = dropReason,
    amountPaise = payment?.amountPaise,
    direction = payment?.direction?.name,
    paymentKind = payment?.kind?.let(Codes::kind),
    paymentTime = payment?.at?.let(Times::millis),
    hasTime = payment?.hasTime ?: false,
    dateWritten = payment?.dateWritten ?: false,
    shop = payment?.shop,
    bank = payment?.bank?.name,
    accountLast4 = payment?.accountLast4,
    reference = payment?.reference,
)

internal fun AlertEntity.toEngine() = SavedAlert(
    channel = Codes.channel(source),
    sender = senderOrApp,
    maskedText = maskedText,
    receivedAt = Times.local(time),
    notificationKey = notificationKey,
    fraud = FraudReport(Codes.signals(fraudSignals)),
)

/**
 * The engine's view of a saved expense. Amount, shop, account and time come from the alerts, not
 * from user edits, because later alerts are matched against what the sources said.
 */
internal fun ExpenseEntity.toEngine(alerts: List<AlertEntity>): Expense {
    val m = MergePolicy.combine(alerts)
    // The engine's own transfer pairing is kept; otherwise the kind the alerts read, so a UPI Lite
    // top-up or a user's change of kind still matches the bank's debit alert.
    val engineKind = if (alerts.any { it.matchReason == MATCH_OWN_TRANSFER }) Kind.OWN_TRANSFER
    else Codes.kind(alerts.first { it.paymentKind != null }.paymentKind!!)
    return Expense(
        id = id,
        payment = Payment(
            amountPaise = m.amountPaise,
            direction = Direction.valueOf(m.direction),
            kind = engineKind,
            at = Times.local(m.time),
            hasTime = m.hasTime,
            dateWritten = m.dateWritten,
            shop = m.shop,
            bank = Codes.bank(m.bank),
            accountLast4 = m.accountLast4,
            reference = m.reference,
        ),
        alerts = alerts.map { it.toEngine() },
        status = Codes.status(status),
        reviewReasons = Codes.reasons(reviewReasons),
        relatedIds = splitSet(relatedIds).mapNotNull { it.toLongOrNull() }.toSet(),
    )
}

/** Enough of an expense for the engine's Totals, which only reads kind, amount and status. */
internal fun ExpenseEntity.forTotals() = Expense(
    id = id,
    payment = Payment(amountPaise, Direction.valueOf(direction), Codes.kind(kind), Times.local(time)),
    alerts = emptyList(),
    status = Codes.status(status),
)

/** [AlertEntity.matchReason] values. */
internal const val MATCH_SAME = "same_payment"
internal const val MATCH_OWN_TRANSFER = "own_transfer"

/** Why a message was judged suspicious, strongest reason first. */
val AlertEntity.fraudReasons: List<String> get() = FraudReport(Codes.signals(fraudSignals)).reasons
internal const val MATCH_SPLIT = "split_by_user"
internal const val MATCH_USER = "joined_by_user"

object SenderNames {
    private val header = Regex("(?:[A-Za-z]{2}-)?([A-Za-z0-9]{3,11})(?:-[PSTG])?")

    /** "AX-SBIINB-S" → "SBIINB". Anything else is returned as it is. */
    fun core(sender: String): String = header.matchEntire(sender.trim())?.groupValues?.get(1)?.uppercase() ?: sender.trim()
}
