package spendwise.app.data

import spendwise.engine.Direction

/**
 * Money in and out of one account. [account] is null when the user has not added it in Settings, and
 * [last4] is null when the alerts did not name an account. Only confirmed payments are in
 * [creditedPaise] and [debitedPaise]; the rest wait for review.
 */
data class AccountFlow(
    val account: AccountEntity?,
    val bank: String?,
    val last4: String?,
    val creditedPaise: Long,
    val debitedPaise: Long,
    val waitingInPaise: Long,
    val waitingOutPaise: Long,
)

private data class AccountKey(val account: AccountEntity?, val bank: String?, val last4: String?)
private data class Side(val key: AccountKey, val direction: Direction, val paise: Long, val confirmed: Boolean)

/** [transferAlerts] holds the alerts of own transfers by expense id, as one such expense covers two accounts. */
fun accountFlows(expenses: List<ExpenseEntity>, transferAlerts: Map<Long, List<AlertEntity>>, accounts: List<AccountEntity>): List<AccountFlow> {
    fun key(bank: String?, last4: String?): AccountKey {
        if (last4 == null) return AccountKey(null, null, null)
        // The account may have been added after the payment was saved, so it is looked up again here.
        val known = accounts.firstOrNull { it.last4 == last4 && it.bank == bank } ?: accounts.firstOrNull { it.last4 == last4 }
            ?: accounts.singleOrNull { it.last4.takeLast(3) == last4.takeLast(3) }
        return if (known != null) AccountKey(known, known.bank, known.last4) else AccountKey(null, bank, last4)
    }

    fun keyOf(e: ExpenseEntity): AccountKey {
        val chosen = accounts.firstOrNull { it.id == e.accountId }
        return when {
            chosen != null -> AccountKey(chosen, chosen.bank, chosen.last4)
            EditableField.ACCOUNT in e.edited -> AccountKey(null, null, null)
            else -> key(e.bank, e.accountLast4)
        }
    }

    val sides = expenses.filter { it.status != ExpenseStatus.REJECTED }.flatMap { e ->
        val confirmed = e.status == ExpenseStatus.CONFIRMED
        val both = if (e.kind != ExpenseKind.OWN_TRANSFER) emptyList() else transferAlerts[e.id].orEmpty()
            .filter { it.direction != null && it.accountLast4 != null }
            .map { Side(key(it.bank, it.accountLast4), Direction.valueOf(it.direction!!), e.amountPaise, confirmed) }
            .distinctBy { it.key to it.direction }
        if (both.map { it.direction }.toSet().size == 2) both
        else {
            // The user can correct the kind, so it decides the direction wherever it can.
            val direction = when (e.kind) {
                ExpenseKind.EXPENSE -> Direction.OUT
                ExpenseKind.INCOME, ExpenseKind.REFUND -> Direction.IN
                else -> Direction.valueOf(e.direction)
            }
            listOf(Side(keyOf(e), direction, e.amountPaise, confirmed))
        }
    }

    return sides.groupBy { it.key }.map { (key, list) ->
        fun sum(direction: Direction, confirmed: Boolean) = list.filter { it.direction == direction && it.confirmed == confirmed }.sumOf { it.paise }
        AccountFlow(
            key.account, key.bank, key.last4, creditedPaise = sum(Direction.IN, true), debitedPaise = sum(Direction.OUT, true),
            waitingInPaise = sum(Direction.IN, false), waitingOutPaise = sum(Direction.OUT, false),
        )
    }.sortedWith(compareBy({ it.last4 == null }, { it.bank }, { it.last4 }))
}
