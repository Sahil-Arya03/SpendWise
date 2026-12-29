package moneytrack.engine

import java.time.Duration

internal sealed interface Match {
    data object None : Match
    data class Repeat(val expense: Expense) : Match
    data class Same(val expense: Expense) : Match
    data class OwnTransfer(val expense: Expense) : Match
    data class Unsure(val candidates: List<Expense>, val reason: ReviewReason) : Match
}

/** Decides whether a payment is already saved. When it cannot be sure it asks, and never guesses. */
internal class Matcher(private val settings: Settings) {
    private val near = Duration.ofMinutes(10)
    /** A bank SMS can arrive hours late, so a late one is matched by shop name or sent to review. */
    private val late = Duration.ofHours(48)
    private val transferGap = Duration.ofMinutes(30)

    fun find(p: Payment, alert: SavedAlert, saved: List<Expense>): Match {
        saved.firstOrNull { e -> e.alerts.any { isRepeat(it, alert) } }?.let { return Match.Repeat(it) }

        // A shared reference number is the strongest evidence.
        if (p.reference != null) {
            val sameRef = saved.filter { it.payment.reference.equals(p.reference, ignoreCase = true) && it.payment.amountPaise == p.amountPaise }
            sameRef.firstOrNull { it.payment.direction == p.direction }?.let { return Match.Same(it) }
            sameRef.firstOrNull { it.payment.direction != p.direction && differentOwnAccounts(it.payment, p) }?.let { return Match.OwnTransfer(it) }
        }

        val family = alert.channel.family
        val candidates = saved.filter { e ->
            e.payment.amountPaise == p.amountPaise && e.payment.direction == p.direction &&
                e.payment.kind == p.kind && family !in e.families && compatible(e.payment, p) && withinReach(e, p, alert)
        }
        if (candidates.isNotEmpty()) return choose(p, alert, candidates)

        val otherSide = saved.filter { e ->
            e.payment.amountPaise == p.amountPaise && e.payment.direction != p.direction &&
                e.payment.kind in setOf(Kind.EXPENSE, Kind.INCOME) && p.kind in setOf(Kind.EXPENSE, Kind.INCOME) &&
                differentOwnAccounts(e.payment, p) && !referencesDiffer(e.payment, p) && gap(e, p, alert) <= transferGap
        }
        return if (otherSide.isEmpty()) Match.None else Match.Unsure(otherSide, ReviewReason.POSSIBLE_OWN_TRANSFER)
    }

    private fun choose(p: Payment, alert: SavedAlert, candidates: List<Expense>): Match {
        fun conflict(e: Expense) = sameShop(e.payment.shop, p.shop) == false
        fun named(e: Expense) = sameShop(e.payment.shop, p.shop) == true
        fun close(e: Expense) = p.hasTime && e.payment.hasTime && gap(e, p, alert) <= near

        // Best evidence first: close in time with the same shop, then the same shop that day.
        candidates.filter { close(it) && named(it) }.let { if (it.size == 1) return Match.Same(it.single()) }
        candidates.filter { named(it) && sameDate(it.payment, p) }.let { if (it.size == 1) return Match.Same(it.single()) }

        val only = candidates.singleOrNull() ?: return Match.Unsure(candidates, ReviewReason.POSSIBLE_DUPLICATE)
        // A statement row with only a date joins the single payment that fits that day.
        val dateOnly = !p.hasTime && alert.channel == Channel.STATEMENT
        return if ((close(only) || dateOnly) && !conflict(only)) Match.Same(only)
        else Match.Unsure(listOf(only), ReviewReason.POSSIBLE_DUPLICATE)
    }

    private fun sameDate(a: Payment, b: Payment) = a.at.toLocalDate() == b.at.toLocalDate()

    private fun gap(e: Expense, p: Payment, alert: SavedAlert): Duration =
        if (p.hasTime && e.payment.hasTime) Duration.between(e.payment.at, p.at).abs()
        else Duration.between(e.alerts.minOf { it.receivedAt }, alert.receivedAt).abs()

    private fun withinReach(e: Expense, p: Payment, alert: SavedAlert): Boolean =
        if (!p.hasTime || !e.payment.hasTime) e.payment.at.toLocalDate() == p.at.toLocalDate()
        else if ((p.dateWritten || e.payment.dateWritten) && !sameDate(e.payment, p)) gap(e, p, alert) <= near
        else gap(e, p, alert) <= if (alert.channel == Channel.STATEMENT || Family.STATEMENT in e.families) near else late

    private fun compatible(a: Payment, b: Payment) =
        !referencesDiffer(a, b) && (a.accountLast4 == null || b.accountLast4 == null || a.accountLast4.takeLast(3) == b.accountLast4.takeLast(3))

    private fun referencesDiffer(a: Payment, b: Payment) =
        a.reference != null && b.reference != null && !a.reference.equals(b.reference, ignoreCase = true)

    private fun differentOwnAccounts(a: Payment, b: Payment): Boolean {
        val x = a.accountLast4 ?: return false
        val y = b.accountLast4 ?: return false
        return x != y && x in settings.ownAccounts && y in settings.ownAccounts
    }

    /** The same notification shown again, or one SMS seen both as a notification and in the inbox. */
    private fun isRepeat(a: SavedAlert, b: SavedAlert): Boolean {
        if (a.channel.family != b.channel.family) return false
        val close = Duration.between(a.receivedAt, b.receivedAt).abs() <= near
        if (a.channel == b.channel) {
            return a.notificationKey != null && a.notificationKey == b.notificationKey && a.maskedText == b.maskedText
        }
        if (!close || Senders.name(a.sender) != Senders.name(b.sender)) return false
        val (short, long) = listOf(a.maskedText.trimEnd('.', '…', ' '), b.maskedText).sortedBy { it.length }
        return long.startsWith(short) && (short.length >= 40 || short.length == long.trimEnd('.', ' ').length)
    }

    companion object {
        private val noise = setOf("upi", "pos", "pvt", "ltd", "limited", "private", "india", "the", "mr", "mrs", "ms")

        /** True or false when both names are usable, null when they cannot be compared. */
        fun sameShop(a: String?, b: String?): Boolean? {
            val x = words(a)
            val y = words(b)
            if (x.isEmpty() || y.isEmpty()) return null
            val (short, long) = listOf(x.joinToString(""), y.joinToString("")).sortedBy { it.length }
            if (short.length < 3) return null
            return x.intersect(y).any { it.length >= 3 } || long.startsWith(short)
        }

        private fun words(s: String?): Set<String> {
            // A UPI ID such as 98XXXX@ybl says nothing about the shop's displayed name.
            if (s == null || s.contains('@')) return emptySet()
            return s.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() && it !in noise }.toSet()
        }
    }
}
