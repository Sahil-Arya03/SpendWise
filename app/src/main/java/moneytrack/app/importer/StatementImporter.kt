package moneytrack.app.importer

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moneytrack.app.data.AccountEntity
import moneytrack.app.data.ExpenseRepository
import moneytrack.app.data.Fingerprints
import moneytrack.app.data.ImportOutcome
import moneytrack.app.data.SettingsDao
import moneytrack.app.data.StatementImportEntity
import moneytrack.app.data.StatementRowInput
import moneytrack.engine.Bank
import moneytrack.engine.Channel
import moneytrack.engine.Direction
import moneytrack.engine.Kind
import moneytrack.engine.Payment
import moneytrack.engine.SavedAlert

/** A statement read into memory. The file itself is never copied or kept. */
class LoadedStatement(val statement: ParsedStatement, val fileFingerprint: String)

data class ImportPreview(
    val app: StatementApp,
    val rows: Int,
    val new: Int,
    val alreadySaved: Int,
    val needsReview: Int,
    /** Earlier imports of this exact file. Not empty means the user should be warned. */
    val earlierImports: List<StatementImportEntity>,
)

/**
 * Imports Google Pay PDF and Paytm Excel or PDF statements picked with the system file picker, so no
 * storage permission is needed. Rows become the same alerts that notifications and SMS produce.
 */
class StatementImporter(
    private val repository: ExpenseRepository,
    private val settings: SettingsDao,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun load(resolver: ContentResolver, uri: Uri): LoadedStatement = withContext(Dispatchers.IO) {
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: throw UnsupportedStatement("The file could not be opened.")
        load(bytes) { resolver.openFileDescriptor(uri, "r") ?: throw UnsupportedStatement("The file could not be opened.") }
    }

    /** [openPdf] gives a seekable descriptor for the same file, needed only for a PDF. */
    fun load(bytes: ByteArray, openPdf: () -> ParcelFileDescriptor): LoadedStatement {
        val statement = when {
            XlsxReader.isXlsx(bytes) -> ParsedStatement(StatementApp.PAYTM, PaytmExcelParser.parse(XlsxReader.sheets(bytes)))
            PdfText.isPdf(bytes) -> {
                val text = openPdf().use { PdfText.pages(it) }.joinToString("\n")
                when {
                    PaytmPdfParser.looksLike(text) -> ParsedStatement(StatementApp.PAYTM, PaytmPdfParser.parse(text))
                    GooglePayPdfParser.looksLike(text) -> ParsedStatement(StatementApp.GOOGLE_PAY, GooglePayPdfParser.parse(text))
                    else -> throw UnsupportedStatement("This PDF is not a Google Pay or Paytm statement.")
                }
            }
            else -> throw UnsupportedStatement("Only Google Pay PDF statements and Paytm Excel or PDF statements can be imported.")
        }
        if (statement.rows.isEmpty()) throw UnsupportedStatement("No payments were found in this ${statement.app.label} statement.")
        return LoadedStatement(statement, sha(bytes))
    }

    suspend fun preview(loaded: LoadedStatement): ImportPreview {
        val outcome = repository.importRows(header(loaded), inputs(loaded.statement), dryRun = true)
        return ImportPreview(
            app = loaded.statement.app, rows = loaded.statement.rows.size,
            new = outcome.new, alreadySaved = outcome.alreadySaved, needsReview = outcome.needsReview,
            earlierImports = settings.importsOf(loaded.fileFingerprint),
        )
    }

    /** Saves every row in one transaction. */
    suspend fun commit(loaded: LoadedStatement): ImportOutcome = repository.importRows(header(loaded), inputs(loaded.statement), dryRun = false)

    suspend fun undo(importId: Long) = repository.undoImport(importId)

    private fun header(loaded: LoadedStatement) = StatementImportEntity(
        app = loaded.statement.app.name, fileFingerprint = loaded.fileFingerprint,
        dateRange = "${loaded.statement.from}..${loaded.statement.to}", importTime = now(),
    )

    private suspend fun inputs(s: ParsedStatement): List<StatementRowInput> {
        val accounts = settings.accounts()
        val seen = mutableMapOf<String, Int>()
        return s.rows.map { row ->
            val bank = bankOf(row.bankName)
            val at = row.date.atTime(row.time ?: LocalTime.NOON)
            val payment = Payment(
                amountPaise = row.amountPaise,
                direction = row.direction,
                kind = when {
                    row.direction == Direction.OUT -> Kind.EXPENSE
                    row.refund -> Kind.REFUND
                    else -> Kind.INCOME
                },
                at = at, hasTime = row.time != null, dateWritten = true,
                shop = row.counterparty?.let(Redact::mask),
                bank = bank,
                accountLast4 = accountLast4(row.accountDigits, bank, accounts),
                reference = row.reference,
            )
            // Two identical rows in one file are two payments, so the occurrence is part of the fingerprint.
            val key = listOf(s.app.name, row.date, row.time, row.direction, row.amountPaise, row.reference, row.counterparty).joinToString("|")
            val occurrence = seen.merge(key, 1, Int::plus)!!
            StatementRowInput(payment, SavedAlert(Channel.STATEMENT, s.app.packageName, describe(s.app, row), at), Fingerprints.sha256(listOf("statement", key, occurrence.toString())))
        }
    }

    private fun describe(app: StatementApp, row: StatementRow): String {
        val what = (if (row.direction == Direction.OUT) "Paid to " else "Received from ") + (row.counterparty ?: "unknown")
        val amount = "₹" + row.amountPaise.toBigDecimal().movePointLeft(2).toPlainString()
        val account = row.accountDigits?.let { "A/c XX$it" }
        val masked = Redact.mask(listOfNotNull("${app.label} statement", what, amount, account).joinToString(" · "))
        return listOfNotNull(masked, row.reference?.let { "Ref $it" }).joinToString(" · ")
    }

    private fun bankOf(name: String?): Bank? = when {
        name == null -> null
        name.contains("state bank", true) || Regex("\\bsbi\\b", RegexOption.IGNORE_CASE).containsMatchIn(name) -> Bank.SBI
        name.contains("canara", true) -> Bank.CANARA
        else -> Bank.OTHER
    }

    /** Paytm may show only two digits; they are matched to one of the user's accounts when that is certain. */
    private fun accountLast4(digits: String?, bank: Bank?, accounts: List<AccountEntity>): String? {
        if (digits == null) return null
        if (digits.length >= 3) return digits.takeLast(4)
        return accounts.filter { it.last4.endsWith(digits) && (bank == null || it.bank == bank.name) }.singleOrNull()?.last4
    }

    private fun sha(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
