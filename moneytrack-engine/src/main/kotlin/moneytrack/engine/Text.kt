package moneytrack.engine

import java.text.Normalizer
import java.time.LocalDate

internal object Text {
    /** Turns look-alike letters into plain ones, removes invisible characters and tidies spaces. */
    fun clean(raw: String): String =
        Normalizer.normalize(raw, Normalizer.Form.NFKC)
            .replace(Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\uFEFF\\u00AD]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    private const val NUM = "([0-9][0-9,]*(?:\\.[0-9]{1,2})?)(?![0-9])"
    private val money = Regex("(?:\\bRs\\.?|\\bINR|₹)\\s*$NUM", RegexOption.IGNORE_CASE)

    /** SBI writes "debited by 305.0" with no currency sign. */
    private val bareAmount = Regex("\\b(?:debited|credited)\\s+(?:by|for|with)\\s+$NUM", RegexOption.IGNORE_CASE)
    private val notThePayment = Regex(
        "(?:bal(?:ance)?|limit|lmt|available|avl|avbl|due|outstanding)\\b[^0-9]{0,25}$", RegexOption.IGNORE_CASE,
    )

    /** The payment amount in paise, ignoring balances and card limits. */
    fun amountPaise(text: String): Long? {
        val candidates = (money.findAll(text) + bareAmount.findAll(text)).sortedBy { it.range.first }
        return candidates
            .filterNot { notThePayment.containsMatchIn(text.substring(0, it.range.first)) }
            .mapNotNull { toPaise(it.groupValues[1]) }
            .firstOrNull { it > 0 }
    }

    fun toPaise(number: String): Long? =
        number.replace(",", "").toBigDecimalOrNull()?.movePointRight(2)?.toBigInteger()
            ?.takeIf { it.bitLength() < 63 }?.toLong()

    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val wordDate = Regex("(?<![0-9A-Za-z])([0-3]?[0-9])[ -]?([A-Za-z]{3})[a-z]*[ -,]*(20[0-9]{2}|[0-9]{2})(?![0-9])")
    private val numDate = Regex("(?<![0-9])([0-3]?[0-9])[-/.]([01]?[0-9])[-/.](20[0-9]{2}|[0-9]{2})(?![0-9])")

    fun date(text: String): LocalDate? {
        for (m in wordDate.findAll(text)) {
            val month = months.indexOf(m.groupValues[2].lowercase()) + 1
            if (month > 0) build(m.groupValues[1], month, m.groupValues[3])?.let { return it }
        }
        for (m in numDate.findAll(text)) build(m.groupValues[1], m.groupValues[2].toInt(), m.groupValues[3])?.let { return it }
        return null
    }

    private fun build(day: String, month: Int, year: String): LocalDate? = runCatching {
        LocalDate.of(year.toInt().let { if (it < 100) 2000 + it else it }, month, day.toInt())
    }.getOrNull()
}
