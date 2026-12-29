package moneytrack.app.importer

import java.time.LocalDate
import java.time.LocalTime
import moneytrack.app.capture.Packages
import moneytrack.engine.Direction

enum class StatementApp(val packageName: String, val label: String) {
    GOOGLE_PAY(Packages.GOOGLE_PAY, "Google Pay"),
    PAYTM(Packages.PAYTM, "Paytm"),
}

/** One line of a statement, as read. Nothing here has been saved yet. */
data class StatementRow(
    val date: LocalDate,
    val time: LocalTime?,
    val direction: Direction,
    val amountPaise: Long,
    /** The shop or person, as the statement names them. */
    val counterparty: String?,
    val reference: String?,
    /** The bank as the statement writes it, such as "State Bank of India". */
    val bankName: String?,
    /** The last digits of the user's account the statement shows. Paytm may show only two. */
    val accountDigits: String?,
    val refund: Boolean = false,
)

data class ParsedStatement(val app: StatementApp, val rows: List<StatementRow>) {
    val from: LocalDate? get() = rows.minOfOrNull { it.date }
    val to: LocalDate? get() = rows.maxOfOrNull { it.date }
}

/** The file is not a Google Pay PDF or a Paytm Excel or PDF statement that can be read. */
class UnsupportedStatement(message: String) : Exception(message)

/** Hides long numbers such as phone numbers inside UPI IDs before anything from a statement is saved. */
object Redact {
    private val longNumber = Regex("(?<![0-9])[0-9](?:[ -]?[0-9]){5,}(?![0-9])")

    fun mask(text: String): String = longNumber.replace(text) { "XX" + it.value.filter(Char::isDigit).takeLast(4) }
}
