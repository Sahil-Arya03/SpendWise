package moneytrack.engine

import java.time.LocalTime

internal data class Reading(val payment: Payment, val provenFormat: Boolean)

/**
 * Turns alert text into a [Payment].
 *
 * The SBI reader follows published samples. The Google Pay, Paytm and Canara Bank wording has not
 * been seen on the user's phone yet, so those rules are deliberately loose and need real samples.
 */
internal class Reader(private val settings: Settings) {
    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private val out = rx("\\b(?:debited|paid|sent|spent|withdrawn|transferred|purchase of|payment of|deducted|payment (?:is )?(?:successful|done|complete\\w*))\\b")
    private val cash = rx("\\bwithdrawn\\b|\\bcash withdrawal\\b")
    /** Payment apps may say "City Cafe received ₹150" about a payment you made. */
    private val shopReceived = rx("^(?!you\\b|payment\\b|money\\b|received\\b|₹|rs\\b|inr\\b)([A-Za-z0-9][^₹]{0,48}?) (?:has )?received (?:₹|rs|inr)")
    private val into = rx("\\b(?:credited|received|deposited|refunded|reversed|paid you|sent you)\\b")
    private val toYou = rx("\\b(?:paid|sent) you\\b|\\b(?:sent|paid|transferred) to your\\b|\\bpayment of\\b[^.]{0,20}(?:\\.[0-9]{1,2})? received\\b")
    /** "Credited to the beneficiary" describes the other person's account, so money went out. */
    private val beneficiary = rx("\\bcredited to (?:the )?beneficiary\\b")
    private val refund = rx("\\b(?:refund(?:ed)?|reversed|reversal|credited back)\\b")

    private val account = rx("(?:\\b(?:a/c|acct?|account|card)(?![a-wyz])\\.?(?: (?:no\\.?|ending|with|in))*[ :.-]*)[x*\\u2022. ]*([0-9]{3,18})\\b|\\b[x*\\u2022]{1,}([0-9]{3,6})\\b")
    private val reference = rx("\\b(?:ref(?:erence)?(?: ?(?:no|number|id))?|utr(?: no)?|rrn|upi ?ref(?: ?no)?|refno|txn ?id|transaction id|imps|neft|upi)\\b\\.?[ :.#/-]*([0-9A-Z]*[0-9]{6,}[0-9A-Z]*)")

    private val stop = "(?= (?:on|via|ref\\w*|upi|using|from|a/c|avl|bal|if|not|dt|dated|for|at|with|thru|txn|successful\\w*|has|was|is)\\b|[.;,(|]|[ ]?-[ ]?(?:sbi|canara)|\$)"
    private val name = "([A-Za-z0-9][A-Za-z0-9 &'@._*/-]{0,48}?)"
    private val shopRules = listOf(
        rx("\\btrf to $name$stop"),
        rx("\\b(?:paid|sent|payment)(?: of)?(?: (?:₹|rs\\.?|inr) ?[0-9,.]+)?(?: successfully)? to $name$stop"),
        rx("\\b(?:sent|paid thru|debited|payment successful)\\b.{0,80}? to (?!a/c|ac\\b|acct|your\\b)$name$stop"),
        rx("\\bspent\\b.{0,60}? at $name$stop"),
        rx("^$name (?:paid|sent) you\\b"),
        rx("\\breceived (?:₹|rs\\.?|inr) ?[0-9,.]+ from $name$stop"),
        rx("\\b(?:transfer(?:red)?|credited|debited)\\b.{0,60}?\\b(?:to|by|from) (?:sender )?(?!you\\b|transfer\\b|x+[0-9]|your\\b|a/c|ac\\b|acct|account|the\\b|rs|inr|₹|[0-9])$name$stop"),
    )

    fun read(alert: RawAlert, text: String): Reading? {
        val amount = Text.amountPaise(text) ?: return null
        val isRefund = refund.containsMatchIn(text)
        val receiver = if (alert.channel == Channel.PAYMENT_APP) shopReceived.find(text)?.groupValues?.get(1) else null
        val direction = (if (receiver != null) Direction.OUT else direction(text, isRefund)) ?: return null
        val bank = bankOf(alert, text)
        val senderName = Senders.name(alert.sender)

        val date = Text.date(text)
        // The message has a date but usually no time. The arrival time is right only if they agree.
        val sameDay = date == null || alert.receivedAt.sameDay(date)
        val at = if (sameDay) alert.receivedAt else date.atTime(LocalTime.NOON)

        val payment = Payment(
            amountPaise = amount,
            direction = direction,
            kind = when {
                // Cash taken out is moved, not spent. Cash spending is entered by hand.
                direction == Direction.OUT && cash.containsMatchIn(text) -> Kind.OWN_TRANSFER
                direction == Direction.OUT -> Kind.EXPENSE
                isRefund -> Kind.REFUND
                else -> Kind.INCOME
            },
            at = at,
            hasTime = sameDay,
            dateWritten = date != null,
            shop = receiver ?: shopRules.firstNotNullOfOrNull { r -> r.find(text)?.groupValues?.get(1) }?.trim(' ', '.', '-')?.takeIf { it.isNotEmpty() }?.let { Masker.mask(it, null) },
            bank = bank,
            accountLast4 = accountIn(text) ?: settings.defaultAccounts[alert.sender],
            reference = referenceIn(text),
        )
        val proven = alert.channel == Channel.PAYMENT_APP || senderName in settings.confirmedFormats || bank == Bank.SBI
        return Reading(payment, proven)
    }

    fun referenceIn(text: String): String? = reference.find(text)?.groupValues?.get(1)

    private fun accountIn(text: String): String? =
        account.find(text)?.let { m -> m.groupValues.drop(1).first { it.isNotEmpty() } }?.takeLast(4)

    private fun direction(text: String, isRefund: Boolean): Direction? {
        if (toYou.containsMatchIn(text)) return Direction.IN
        if (beneficiary.containsMatchIn(text)) return Direction.OUT
        if (isRefund) return Direction.IN
        val o = out.find(text)?.range?.first
        val i = into.find(text)?.range?.first
        return when {
            o == null && i == null -> null
            o == null -> Direction.IN
            i == null -> Direction.OUT
            else -> if (o < i) Direction.OUT else Direction.IN
        }
    }

    private fun bankOf(alert: RawAlert, text: String): Bank? {
        if (alert.channel == Channel.PAYMENT_APP) return null
        Senders.known[Senders.name(alert.sender)]?.let { return it }
        return when {
            rx("canara").containsMatchIn(text) || rx("^CAN").containsMatchIn(Senders.name(alert.sender)) -> Bank.CANARA
            rx("\\bsbi\\b|state bank of india").containsMatchIn(text) -> Bank.SBI
            else -> Bank.OTHER
        }
    }
}
