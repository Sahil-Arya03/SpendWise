package moneytrack.engine

/**
 * The whole pipeline: fraud check, filter, read, mask, match, decide.
 * It has no Android code and saves nothing. The app applies the returned [Decision].
 */
class Engine(private val settings: Settings = Settings()) {
    private val fraudCheck = FraudCheck(settings)
    private val reader = Reader(settings)
    private val matcher = Matcher(settings)

    /** [saved] is the recent expenses to compare with. [nextId] is used if a new one is created. */
    fun process(alert: RawAlert, saved: List<Expense>, nextId: Long): Decision {
        // 1. Fraud first. A fake message must never reach the reader or the matcher.
        if (fraudCheck.looksPersonal(alert)) return Decision.Dropped(DropReason.PERSONAL, null)
        val fraud = fraudCheck.check(alert)
        val text = Text.clean(alert.text)
        if (fraud.verdict == Verdict.FRAUD) return Decision.Blocked(save(alert, text, null, fraud))

        // 2. Is it a completed payment?
        Filter.reasonToDrop(alert, text)?.let { reason ->
            val keep = reason != DropReason.PERSONAL && reason != DropReason.OTP && Text.amountPaise(text) != null
            return Decision.Dropped(reason, if (keep) save(alert, text, null, fraud) else null)
        }

        // 3. Read, then mask. The reference number is found first so masking can keep it.
        val reading = reader.read(alert, text) ?: return Decision.Unreadable(save(alert, text, reader.referenceIn(text), fraud))
        return place(reading.payment, save(alert, text, reading.payment.reference, fraud), reading.provenFormat, saved, nextId)
    }

    /** For statement rows and manual entries, which arrive already split into fields. */
    fun add(payment: Payment, alert: SavedAlert, saved: List<Expense>, nextId: Long): Decision =
        place(payment, alert, provenFormat = true, saved, nextId)

    private fun place(p: Payment, alert: SavedAlert, provenFormat: Boolean, saved: List<Expense>, nextId: Long): Decision {
        val warned = alert.fraud.verdict == Verdict.SUSPICIOUS
        val reasons = mutableSetOf<ReviewReason>()
        if (warned) reasons += ReviewReason.FRAUD_WARNING
        if (!provenFormat) reasons += ReviewReason.NEW_FORMAT

        var related = emptySet<Long>()
        when (val match = matcher.find(p, alert, saved)) {
            is Match.Repeat -> return Decision.Repeat(match.expense.id)
            // A rejected expense stays rejected, so a rescan does not bring it back.
            is Match.Same -> if (match.expense.status == Status.REJECTED) return Decision.Repeat(match.expense.id)
            // A warned message may not confirm, change or join a saved payment without the user.
            else if (warned) { reasons += ReviewReason.POSSIBLE_DUPLICATE; related = setOf(match.expense.id) }
            else return Decision.Merge(match.expense.id, merge(match.expense, p, alert))
            is Match.OwnTransfer ->
                if (warned) { reasons += ReviewReason.POSSIBLE_OWN_TRANSFER; related = setOf(match.expense.id) }
                else return Decision.OwnTransfer(match.expense.id, asTransfer(match.expense, alert))
            is Match.Unsure -> { reasons += match.reason; related = match.candidates.map { it.id }.toSet() }
            Match.None -> Unit
        }

        val trustedAlone = alert.channel.family == Family.STATEMENT || alert.channel.family == Family.MANUAL
        if (p.direction == Direction.IN && !trustedAlone) reasons += ReviewReason.MONEY_IN_UNPROVEN
        val status = if (reasons.isEmpty()) Status.CONFIRMED else Status.NEEDS_REVIEW
        return Decision.New(Expense(nextId, p, listOf(alert), status, reasons, related))
    }

    private fun merge(e: Expense, p: Payment, alert: SavedAlert): Expense {
        val old = e.payment
        val from = alert.channel.family
        val merged = old.copy(
            at = when {
                old.hasTime && p.hasTime -> minOf(old.at, p.at)
                p.hasTime -> p.at
                else -> old.at
            },
            hasTime = old.hasTime || p.hasTime,
            dateWritten = old.dateWritten || p.dateWritten,
            // Payment apps name the shop best, and the bank SMS names the account best.
            shop = if (from == Family.PAYMENT_APP) p.shop ?: old.shop else old.shop ?: p.shop,
            accountLast4 = if (from == Family.BANK_SMS) p.accountLast4 ?: old.accountLast4 else old.accountLast4 ?: p.accountLast4,
            bank = if (from == Family.BANK_SMS) p.bank ?: old.bank else old.bank ?: p.bank,
            reference = old.reference ?: p.reference,
        )
        val joined = e.copy(payment = merged, alerts = e.alerts + alert)
        // A second independent source settles these two doubts, but never a fraud warning.
        val left = if (joined.verified) e.reviewReasons - ReviewReason.MONEY_IN_UNPROVEN - ReviewReason.NEW_FORMAT else e.reviewReasons
        return joined.copy(reviewReasons = left, status = if (left.isEmpty()) Status.CONFIRMED else e.status)
    }

    private fun asTransfer(e: Expense, alert: SavedAlert): Expense {
        val left = e.reviewReasons - ReviewReason.MONEY_IN_UNPROVEN - ReviewReason.POSSIBLE_OWN_TRANSFER
        return e.copy(
            payment = e.payment.copy(kind = Kind.OWN_TRANSFER), alerts = e.alerts + alert,
            reviewReasons = left, status = if (left.isEmpty()) Status.CONFIRMED else Status.NEEDS_REVIEW,
        )
    }

    private fun save(alert: RawAlert, text: String, reference: String?, fraud: FraudReport) =
        SavedAlert(alert.channel, alert.sender, Masker.mask(text, reference), alert.receivedAt, alert.notificationKey, fraud)
}

/** Home screen numbers. Waiting money is shown beside the total, so the total never looks complete when it is not. */
data class Totals(val spentPaise: Long, val waitingPaise: Long, val waitingCount: Int) {
    companion object {
        fun of(expenses: List<Expense>): Totals {
            val spent = expenses.filter { it.status == Status.CONFIRMED }.sumOf {
                when (it.payment.kind) {
                    Kind.EXPENSE -> it.payment.amountPaise
                    Kind.REFUND -> -it.payment.amountPaise
                    Kind.INCOME, Kind.OWN_TRANSFER -> 0L
                }
            }
            val waiting = expenses.filter { it.status == Status.NEEDS_REVIEW }
            return Totals(spent, waiting.filter { it.payment.kind == Kind.EXPENSE }.sumOf { it.payment.amountPaise }, waiting.size)
        }
    }
}
