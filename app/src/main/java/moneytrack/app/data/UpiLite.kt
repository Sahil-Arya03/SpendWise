package moneytrack.app.data

import moneytrack.engine.Direction
import moneytrack.engine.Kind
import moneytrack.engine.Payment
import moneytrack.engine.RawAlert

/**
 * Adding money to UPI Lite moves it between the user's own wallets, so it is saved as an own
 * transfer, not spending. Paying a shop from UPI Lite is still spending.
 */
object UpiLite {
    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private val lite = rx("\\bupi ?lite\\b")
    private val topUp = rx("\\btop[- ]?up\\b|\\badded\\b|\\badd money\\b|\\bload(?:ed)?\\b|\\brecharg\\w*")
    private val spentFromLite = rx("\\b(?:paid|sent)\\b[^.]{0,30}\\bto\\b(?![^.]{0,10}\\bupi ?lite\\b)")
    private val amount = rx("(?:₹|\\brs\\.?|\\binr)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)")

    fun isTopUp(text: String): Boolean =
        lite.containsMatchIn(text) && (topUp.containsMatchIn(text) || rx("\\bto upi ?lite\\b").containsMatchIn(text)) && !spentFromLite.containsMatchIn(text)

    /**
     * The top-up as a reading the engine can match with the bank's debit SMS. It stays an EXPENSE
     * to the engine so both alerts join; [ExpenseRepository] stores the result as an own transfer.
     */
    fun payment(raw: RawAlert): Payment? {
        val paise = amount.find(raw.text)?.groupValues?.get(1)?.replace(",", "")?.toBigDecimalOrNull()?.movePointRight(2)?.toLong() ?: return null
        return Payment(paise, Direction.OUT, Kind.EXPENSE, raw.receivedAt, shop = "UPI Lite")
    }
}
