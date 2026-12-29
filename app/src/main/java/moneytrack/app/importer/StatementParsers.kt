package moneytrack.app.importer

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import moneytrack.engine.Direction

/*
 * Statement layouts are a best guess until real files are checked, as with the engine's Google Pay
 * and Paytm wording. The rules are deliberately loose: each row is found by its date, and the other
 * fields are looked for near it.
 */

private fun rx(p: String) = Regex(p, setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

internal fun paise(number: String): Long? = number.replace(",", "").trim().toBigDecimalOrNull()?.abs()?.movePointRight(2)?.toLong()

internal fun time(text: String): LocalTime? {
    rx("\\b([01]?[0-9]):([0-5][0-9])(?::([0-5][0-9]))? ?([ap])\\.?m\\b").find(text)?.let { m ->
        val h = m.groupValues[1].toInt() % 12 + if (m.groupValues[4].equals("p", true)) 12 else 0
        return LocalTime.of(h, m.groupValues[2].toInt())
    }
    rx("\\b([01]?[0-9]|2[0-3]):([0-5][0-9])(?::([0-5][0-9]))?\\b").find(text)?.let { m -> return LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()) }
    return null
}

private val detail = rx("^\\s*(paid to|sent to|money sent to|self transfer to|transfer to|received from|money received from|refund from|refund of [^\\n]*? from)\\s+(.+?)\\s*$")
private fun direction(word: String) = if (word.lowercase().let { it.startsWith("received") || it.startsWith("money received") || it.startsWith("refund") }) Direction.IN else Direction.OUT

/** Splits text into one chunk per row, each starting at a date such as "28 Dec, 2026". */
private fun chunks(text: String): List<Pair<LocalDate, String>> {
    val date = rx("\\b([0-3]?[0-9]) ([a-z]{3})[a-z]*,? (20[0-9]{2})\\b")
    val found = date.findAll(text).mapNotNull { m ->
        val month = months.indexOf(m.groupValues[2].lowercase()) + 1
        if (month == 0) null else runCatching { LocalDate.of(m.groupValues[3].toInt(), month, m.groupValues[1].toInt()) }.getOrNull()?.let { it to m.range }
    }.toList()
    return found.mapIndexed { i, (d, range) ->
        val end = found.getOrNull(i + 1)?.second?.first ?: text.length
        d to text.substring(range.last + 1, end)
    }
}

/** Google Pay: "28 Dec, 2026 / 12:00 PM / Paid to Fresh Mart / UPI Transaction ID: … / Paid by State Bank of India 1234 / ₹450". */
object GooglePayPdfParser {
    private val reference = rx("UPI Transaction ID\\s*:?\\s*([0-9A-Z]{6,})")
    private val account = rx("^\\s*(?:paid by|credited to|debited from)\\s+(.+?)\\s*[x*•]*([0-9]{2,4})\\s*$")
    private val amount = rx("₹\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)")

    fun looksLike(text: String) = rx("\\bgoogle pay\\b|\\bgpay\\b").containsMatchIn(text) && !rx("\\bpaytm\\b").containsMatchIn(text)

    fun parse(text: String): List<StatementRow> = chunks(text).mapNotNull { (date, chunk) ->
        val d = detail.find(chunk) ?: return@mapNotNull null
        val value = amount.findAll(chunk).lastOrNull()?.groupValues?.get(1)?.let(::paise) ?: return@mapNotNull null
        val acct = account.find(chunk)
        StatementRow(
            date = date, time = time(chunk), direction = direction(d.groupValues[1]), amountPaise = value,
            counterparty = d.groupValues[2], reference = reference.find(chunk)?.groupValues?.get(1),
            bankName = acct?.groupValues?.get(1), accountDigits = acct?.groupValues?.get(2),
            refund = d.groupValues[1].startsWith("refund", ignoreCase = true),
        )
    }
}

/** Paytm PDF: "28 Dec 2026 / 12:00 PM / Paid to Fresh Mart / UPI Ref No: … / State Bank Of India - 34 / - Rs.450". */
object PaytmPdfParser {
    private val reference = rx("UPI Ref(?:erence)?\\.? ?(?:No|Number)?\\.?\\s*:?\\s*([0-9]{6,})")
    private val account = rx("^\\s*([a-z][a-z .&]+?)\\s*-\\s*(?:[x*•]*)([0-9]{2,4})\\s*$")
    private val amount = rx("([+-])\\s*(?:rs\\.?|₹|inr)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)")

    fun looksLike(text: String) = rx("\\bpaytm\\b").containsMatchIn(text)

    fun parse(text: String): List<StatementRow> = chunks(text).mapNotNull { (date, chunk) ->
        val d = detail.find(chunk) ?: return@mapNotNull null
        val money = amount.findAll(chunk).lastOrNull() ?: return@mapNotNull null
        val acct = account.findAll(chunk).firstOrNull { !detail.matches(it.value) }
        StatementRow(
            date = date, time = time(chunk),
            direction = if (money.groupValues[1] == "+") Direction.IN else if (money.groupValues[1] == "-") Direction.OUT else direction(d.groupValues[1]),
            amountPaise = paise(money.groupValues[2]) ?: return@mapNotNull null,
            counterparty = d.groupValues[2], reference = reference.find(chunk)?.groupValues?.get(1),
            bankName = acct?.groupValues?.get(1), accountDigits = acct?.groupValues?.get(2),
            refund = d.groupValues[1].startsWith("refund", ignoreCase = true),
        )
    }
}

/**
 * Paytm's Excel export, the preferred source: one row per payment under headers such as Date, Time,
 * Transaction Details, Your Account, Amount and UPI Ref No.
 */
object PaytmExcelParser {
    private class Columns(val date: Int, val time: Int?, val details: Int, val account: Int?, val amount: Int, val reference: Int?)

    fun parse(sheets: List<List<List<String>>>): List<StatementRow> {
        for (sheet in sheets) {
            val headerAt = sheet.indexOfFirst { columnsOf(it) != null }
            if (headerAt < 0) continue
            val c = columnsOf(sheet[headerAt])!!
            return sheet.drop(headerAt + 1).mapNotNull { row -> row(row, c) }
        }
        throw UnsupportedStatement("This spreadsheet does not look like a Paytm statement.")
    }

    private fun columnsOf(header: List<String>): Columns? {
        fun find(vararg names: String) = header.indexOfFirst { h -> names.any { h.trim().lowercase().startsWith(it) } }.takeIf { it >= 0 }
        return Columns(
            date = find("date") ?: return null,
            time = find("time"),
            details = find("transaction details") ?: return null,
            account = find("your account"),
            amount = find("amount") ?: return null,
            reference = find("upi ref"),
        )
    }

    private fun row(cells: List<String>, c: Columns): StatementRow? {
        fun cell(i: Int?) = i?.let { cells.getOrNull(it)?.trim() }.orEmpty()
        val date = date(cell(c.date)) ?: return null
        val details = cell(c.details)
        val d = detail.find(details)
        val rawAmount = cell(c.amount)
        val value = paise(rawAmount.replace(Regex("[^0-9.,]"), "")) ?: return null
        if (value == 0L) return null
        val sign = rawAmount.trim().firstOrNull()
        val acct = Regex("^(.*?)\\s*-\\s*[x*•]*([0-9]{2,4})\\s*$", RegexOption.IGNORE_CASE).find(cell(c.account))
        return StatementRow(
            date = date,
            time = cell(c.time).let { t -> t.toDoubleOrNull()?.takeIf { it < 1 }?.let { LocalTime.ofSecondOfDay((it * 86_400).toLong().coerceIn(0, 86_399)) } ?: time(t) },
            direction = when (sign) { '+' -> Direction.IN; '-' -> Direction.OUT; else -> d?.let { direction(it.groupValues[1]) } ?: Direction.OUT },
            amountPaise = value,
            counterparty = d?.groupValues?.get(2) ?: details.ifBlank { null },
            reference = cell(c.reference).filter(Char::isLetterOrDigit).ifBlank { null },
            bankName = acct?.groupValues?.get(1)?.ifBlank { null },
            accountDigits = acct?.groupValues?.get(2),
            refund = details.contains("refund", ignoreCase = true),
        )
    }

    private val formats = listOf("dd/MM/yyyy", "d/M/yyyy", "dd-MM-yyyy", "d MMM yyyy", "dd MMM yyyy", "d MMM, yyyy", "yyyy-MM-dd")
        .map { DateTimeFormatter.ofPattern(it, Locale.ENGLISH) }

    private fun date(text: String): LocalDate? {
        // Excel may keep a date as a day count from 30 Dec 1899.
        text.toDoubleOrNull()?.takeIf { it > 20_000 }?.let { return LocalDate.of(1899, 12, 30).plusDays(it.toLong()) }
        val t = text.substringBefore(' ').takeIf { it.contains('/') || it.contains('-') } ?: text
        return formats.firstNotNullOfOrNull { f -> runCatching { LocalDate.parse(t.trim(), f) }.getOrNull() }
    }
}
