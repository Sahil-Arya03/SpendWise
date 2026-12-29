package moneytrack.engine

import java.time.LocalDateTime

/** All names, numbers and references here are invented. */
internal val T0: LocalDateTime = LocalDateTime.of(2026, 12, 28, 12, 0)
internal const val GPAY = Senders.GOOGLE_PAY
internal const val PAYTM = Senders.PAYTM

internal fun sms(text: String, sender: String = "AX-SBIINB-S", at: LocalDateTime = T0, channel: Channel = Channel.SMS_INBOX) =
    RawAlert(channel, sender, text, at)

internal fun app(text: String, sender: String = GPAY, at: LocalDateTime = T0, key: String? = null) =
    RawAlert(Channel.PAYMENT_APP, sender, text, at, key)

internal fun sbiDebit(amount: String = "450.0", shop: String = "FRESH MART", ref: String = "418200000001", acct: String = "X1234", date: String = "28Dec26") =
    "Dear UPI user A/C $acct debited by $amount on date $date trf to $shop Refno $ref. If not u? call 1800111109. -SBI"

/** Applies decisions the way the app will, so tests can follow a whole day of alerts. */
internal class Ledger(settings: Settings = Settings()) {
    private val engine = Engine(settings)
    val expenses = linkedMapOf<Long, Expense>()
    val blocked = mutableListOf<SavedAlert>()
    val ignored = mutableListOf<Decision.Dropped>()

    fun take(alert: RawAlert): Decision = apply(engine.process(alert, expenses.values.toList(), expenses.size + 1L))
    fun statement(p: Payment, sender: String = GPAY): Decision =
        apply(engine.add(p, SavedAlert(Channel.STATEMENT, sender, "statement row", p.at), expenses.values.toList(), expenses.size + 1L))

    private fun apply(d: Decision): Decision {
        when (d) {
            is Decision.New -> expenses[d.expense.id] = d.expense
            is Decision.Merge -> expenses[d.expenseId] = d.updated
            is Decision.OwnTransfer -> expenses[d.expenseId] = d.updated
            is Decision.Blocked -> blocked += d.alert
            is Decision.Dropped -> ignored += d
            is Decision.Repeat, is Decision.Unreadable -> Unit
        }
        return d
    }

    val totals get() = Totals.of(expenses.values.toList())
    val only get() = expenses.values.single()
}
