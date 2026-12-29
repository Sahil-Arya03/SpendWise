package moneytrack.engine

import java.time.LocalDate
import java.time.LocalDateTime

/** Where an alert was seen. Two channels in the same [Family] are not independent proof. */
enum class Channel(val family: Family) {
    PAYMENT_APP(Family.PAYMENT_APP),
    SMS_NOTIFICATION(Family.BANK_SMS),
    SMS_INBOX(Family.BANK_SMS),
    STATEMENT(Family.STATEMENT),
    MANUAL(Family.MANUAL),
}

enum class Family { PAYMENT_APP, BANK_SMS, STATEMENT, MANUAL }

/**
 * An alert exactly as the phone delivered it. It is held in memory only and never saved.
 * [sender] is the Android app name for payment apps, and the SMS header or phone number for SMS.
 */
data class RawAlert(
    val channel: Channel,
    val sender: String,
    val text: String,
    val receivedAt: LocalDateTime,
    /** Android's key for a notification, used to spot the same one being shown again. */
    val notificationKey: String? = null,
)

enum class Direction { OUT, IN }
enum class Kind { EXPENSE, INCOME, REFUND, OWN_TRANSFER }
enum class Bank { SBI, CANARA, OTHER }

/** What a reader understood from one alert. Only amount and direction are required. */
data class Payment(
    val amountPaise: Long,
    val direction: Direction,
    val kind: Kind,
    val at: LocalDateTime,
    /** False when only the date is known, as in a statement row without a time. */
    val hasTime: Boolean = true,
    /** True when the message itself states the date, so it is not just the arrival date. */
    val dateWritten: Boolean = false,
    val shop: String? = null,
    val bank: Bank? = null,
    val accountLast4: String? = null,
    val reference: String? = null,
)

/** The safe copy of an alert that may be saved. Long numbers and link targets are hidden. */
data class SavedAlert(
    val channel: Channel,
    val sender: String,
    val maskedText: String,
    val receivedAt: LocalDateTime,
    val notificationKey: String? = null,
    val fraud: FraudReport = FraudReport.CLEAN,
)

enum class Status { CONFIRMED, NEEDS_REVIEW, REJECTED }

enum class ReviewReason(val message: String) {
    FRAUD_WARNING("This message has warning signs of fraud."),
    MONEY_IN_UNPROVEN("Money received is not counted until a second source or you confirm it."),
    NEW_FORMAT("First time reading this bank's format. Please check the details."),
    POSSIBLE_DUPLICATE("This may be the same payment as another one."),
    POSSIBLE_OWN_TRANSFER("This may be a transfer between your own accounts."),
    UNREADABLE("This looks like a payment, but it could not be read."),
}

data class Expense(
    val id: Long,
    val payment: Payment,
    val alerts: List<SavedAlert>,
    val status: Status,
    val reviewReasons: Set<ReviewReason> = emptySet(),
    /** Other expenses this one may duplicate or pair with. */
    val relatedIds: Set<Long> = emptySet(),
) {
    val families: Set<Family> get() = alerts.map { it.channel.family }.toSet()

    /** True when two independent sources agree, or a statement you downloaded lists it. */
    val verified: Boolean get() = Family.STATEMENT in families || families.size >= 2
}

/** What the user has told the app. Nothing here is guessed. */
data class Settings(
    /** Last 4 digits of the user's own accounts. */
    val ownAccounts: Map<String, Bank> = emptyMap(),
    /** SMS senders the user has confirmed as genuine, such as "CANBNK". */
    val trustedSenders: Set<String> = emptySet(),
    /** Contact numbers the user has confirmed, such as another bank's number for blocking UPI. */
    val trustedNumbers: Set<String> = emptySet(),
    val blockedSenders: Set<String> = emptySet(),
    /** Senders whose format the user has confirmed enough times. */
    val confirmedFormats: Set<String> = emptySet(),
    /** Account to assume for each payment app when an alert does not name one. */
    val defaultAccounts: Map<String, String> = emptyMap(),
)

enum class DropReason { OTP, OFFER, FAILED, PAYMENT_REQUEST, REMINDER, NOT_A_PAYMENT, PERSONAL }

sealed interface Decision {
    /** Judged fraudulent. Never becomes an expense and is listed under Suspicious messages. */
    data class Blocked(val alert: SavedAlert) : Decision

    /**
     * Not a payment. [alert] is kept for the "Ignored alerts" list only when the message named an
     * amount, so a wrong decision can be found. Personal messages always have null here.
     */
    data class Dropped(val reason: DropReason, val alert: SavedAlert?) : Decision

    /** The same alert seen again. Nothing changes. */
    data class Repeat(val expenseId: Long) : Decision

    data class Merge(val expenseId: Long, val updated: Expense) : Decision

    /** Two sides of a transfer between the user's own accounts. */
    data class OwnTransfer(val expenseId: Long, val updated: Expense) : Decision

    data class New(val expense: Expense) : Decision

    /** A payment-like alert that could not be read. The user fills in the details. */
    data class Unreadable(val alert: SavedAlert) : Decision
}

internal fun LocalDateTime.sameDay(date: LocalDate) = toLocalDate() == date
