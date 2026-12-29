package moneytrack.app.data

/** What the alerts of one expense say together, before any user edit is applied. */
data class MachineFields(
    val amountPaise: Long,
    val direction: String,
    val time: Long,
    val hasTime: Boolean,
    val dateWritten: Boolean,
    val shop: String?,
    val accountLast4: String?,
    val bank: String?,
    val reference: String?,
)

/**
 * Rebuilds an expense's fields from all its linked alerts, so the result never depends on the order
 * the alerts arrived in.
 *
 * - Shop: payment app, then statement, then bank SMS. Payment apps show the name the shop chose.
 * - Account: bank SMS, then statement, then the payment app's default account.
 * - Time: the earliest alert that knows the time of day.
 *
 * Fields the user edited are applied on top by [ExpenseRepository] and always win.
 */
object MergePolicy {
    private val shopOrder = listOf(AlertSource.PAYMENT_APP, AlertSource.STATEMENT, AlertSource.SMS_NOTIFICATION, AlertSource.SMS_INBOX, AlertSource.MANUAL)
    private val accountOrder = listOf(AlertSource.SMS_NOTIFICATION, AlertSource.SMS_INBOX, AlertSource.STATEMENT, AlertSource.PAYMENT_APP, AlertSource.MANUAL)
    private val referenceOrder = listOf(AlertSource.STATEMENT, AlertSource.SMS_NOTIFICATION, AlertSource.SMS_INBOX, AlertSource.PAYMENT_APP, AlertSource.MANUAL)

    fun combine(alerts: List<AlertEntity>): MachineFields {
        val read = alerts.filter { it.amountPaise != null }.sortedBy { it.time }
        require(read.isNotEmpty()) { "An expense needs at least one readable alert" }
        val timed = read.filter { it.hasTime && it.paymentTime != null }
        val time = (timed.ifEmpty { read }).minOf { it.paymentTime ?: it.time }

        return MachineFields(
            amountPaise = read.first().amountPaise!!,
            direction = read.first().direction!!,
            time = time,
            hasTime = timed.isNotEmpty(),
            dateWritten = read.any { it.dateWritten },
            shop = firstBy(read, shopOrder) { it.shop },
            accountLast4 = firstBy(read, accountOrder) { it.accountLast4 },
            bank = firstBy(read, accountOrder) { it.bank },
            reference = firstBy(read, referenceOrder) { it.reference },
        )
    }

    private fun firstBy(alerts: List<AlertEntity>, order: List<String>, field: (AlertEntity) -> String?): String? =
        alerts.filter { field(it) != null }.minByOrNull { order.indexOf(it.source).let { i -> if (i < 0) order.size else i } }?.let(field)
}
