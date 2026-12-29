package moneytrack.app

import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import moneytrack.app.capture.Packages
import moneytrack.app.data.AlertSource
import moneytrack.app.data.SaveResult
import moneytrack.app.importer.LoadedStatement
import moneytrack.app.importer.StatementApp
import moneytrack.app.importer.StatementImporter
import moneytrack.app.importer.UnsupportedStatement
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/** Writes text lines into a real PDF, as Google Pay's statement would hold them. */
fun pdf(lines: List<String>): ByteArray {
    val doc = PdfDocument()
    val paint = Paint().apply { textSize = 10f }
    lines.chunked(60).forEachIndexed { i, pageLines ->
        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
        pageLines.forEachIndexed { n, line -> page.canvas.drawText(line, 30f, 40f + n * 13f, paint) }
        doc.finishPage(page)
    }
    return ByteArrayOutputStream().also { doc.writeTo(it); doc.close() }.toByteArray()
}

/** A minimal .xlsx with shared strings, laid out like Paytm's export. */
fun xlsx(rows: List<List<String>>): ByteArray {
    val strings = rows.flatten().distinct()
    fun col(i: Int) = ('A' + i).toString()
    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    val sheet = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
        rows.forEachIndexed { r, row ->
            append("<row r=\"${r + 1}\">")
            row.forEachIndexed { c, v -> append("<c r=\"${col(c)}${r + 1}\" t=\"s\"><v>${strings.indexOf(v)}</v></c>") }
            append("</row>")
        }
        append("</sheetData></worksheet>")
    }
    val shared = """<?xml version="1.0" encoding="UTF-8"?><sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""" +
        strings.joinToString("") { "<si><t>${esc(it)}</t></si>" } + "</sst>"
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        fun put(name: String, text: String) { zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }
        put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"/>""")
        put("xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheets><sheet name="Passbook" sheetId="1"/></sheets></workbook>""")
        put("xl/sharedStrings.xml", shared)
        put("xl/worksheets/sheet1.xml", sheet)
    }
    return out.toByteArray()
}

data class GPayRow(val date: String, val time: String, val details: String, val ref: String?, val account: String, val amount: String)

fun gpayStatement(rows: List<GPayRow>): ByteArray = pdf(
    listOf("Google Pay", "Transaction statement", "Transaction statement period 01 December 2026 - 31 December 2026", "Date & time  Transaction details  Amount") +
        rows.flatMap { r -> listOfNotNull(r.date, r.time, r.details, r.ref?.let { "UPI Transaction ID: $it" }, r.account, "₹${r.amount}") },
)

@RunWith(AndroidJUnit4::class)
class Stage5ImportTest {
    private val t = TestDb()
    private val importer = StatementImporter(t.repo, t.db.settings())
    private val temp = mutableListOf<File>()

    @After fun tearDown() {
        temp.forEach { it.delete() }
        t.close()
    }

    /** Loads [bytes] as the file picker would hand them over: a stream plus a seekable descriptor. */
    private fun load(bytes: ByteArray): LoadedStatement {
        val file = File(context.cacheDir, "picked-${UUID.randomUUID()}").also { it.writeBytes(bytes); temp += it }
        return importer.load(bytes) { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }
    }

    private val sbiAccount = "Paid by State Bank of India 1234"
    private fun sevenRows() = listOf(
        GPayRow("28 Dec, 2026", "12:00 PM", "Paid to Fresh Mart", "418200000001", sbiAccount, "450"),
        GPayRow("28 Dec, 2026", "1:00 PM", "Paid to Tea Stall", "418200000002", sbiAccount, "80"),
        GPayRow("27 Dec, 2026", "9:15 AM", "Paid to Book House", "418200000003", sbiAccount, "1,250.50"),
        GPayRow("26 Dec, 2026", "7:40 PM", "Paid to City Cafe", "418200000004", sbiAccount, "300"),
        GPayRow("25 Dec, 2026", "11:05 AM", "Paid to 9876543210@ybl", "418200000005", sbiAccount, "60"),
        GPayRow("24 Dec, 2026", "6:30 PM", "Paid to Metro Card", "418200000006", sbiAccount, "500"),
        GPayRow("23 Dec, 2026", "8:00 AM", "Paid to Milk Booth", "418200000007", sbiAccount, "42"),
    )

    @Test fun googlePayPdfIsReadIntoRows() {
        val loaded = load(gpayStatement(sevenRows()))
        assertEquals(StatementApp.GOOGLE_PAY, loaded.statement.app)
        val rows = loaded.statement.rows
        assertEquals(7, rows.size)
        assertEquals(125050L, rows[2].amountPaise)
        assertEquals("Book House", rows[2].counterparty)
        assertEquals("418200000003", rows[2].reference)
        assertEquals("1234", rows[2].accountDigits)
        assertEquals(java.time.LocalTime.of(9, 15), rows[2].time)
    }

    // 1. Idempotent re-import
    @Test fun importingTheSameFileTwiceWarnsAndAddsNothing() = runBlocking {
        t.setUpUser()
        val bytes = xlsx(
            listOf(
                listOf("Paytm Statement for 01 Dec 2026 to 31 Dec 2026"),
                listOf("Date", "Time", "Transaction Details", "Other Transaction Details (UPI ID or A/c No)", "Your Account", "Amount", "UPI Ref No.", "Order ID", "Remarks"),
                listOf("28/12/2026", "12:00:00", "Paid to Fresh Mart", "freshmart@ybl", "State Bank Of India - 34", "-450.00", "418200000001", "", ""),
                listOf("27/12/2026", "18:30:00", "Received from Ramesh K", "ramesh@okaxis", "State Bank Of India - 34", "+1,000.00", "418200000010", "", ""),
                listOf("26/12/2026", "09:10:00", "Paid to Tea Stall", "teastall@paytm", "Canara Bank - 78", "-20.00", "418200000011", "", ""),
            ),
        )
        val first = load(bytes)
        assertEquals(StatementApp.PAYTM, first.statement.app)
        val preview = importer.preview(first)
        assertEquals(3, preview.new)
        assertTrue(preview.earlierImports.isEmpty())
        assertEquals(0, t.db.alerts().count(), "a preview saves nothing")

        val committed = importer.commit(first)
        assertNotNull(committed.importId)
        assertEquals(3, t.db.expenses().count())
        // Paytm shows two digits; they are matched to the user's own accounts.
        assertEquals(setOf("1234", "5678"), t.db.expenses().all().map { it.accountLast4 }.toSet())
        assertTrue(t.db.alerts().all().all { it.source == AlertSource.STATEMENT && it.importId == committed.importId })

        val again = load(bytes)
        val warning = importer.preview(again)
        assertEquals(1, warning.earlierImports.size)
        assertEquals(0, warning.new)
        assertEquals(3, warning.alreadySaved)

        val second = importer.commit(again)
        assertEquals(0, second.new)
        assertEquals(3, t.db.expenses().count())
        assertEquals(3, t.db.alerts().count())
    }

    // 2. Cross-source merge
    @Test fun statementRowAddsTheReferenceToALiveGooglePayPayment() = runBlocking {
        t.setUpUser()
        val id = assertIs<SaveResult.Created>(t.post(Packages.GOOGLE_PAY, "Payment successful", "You paid ₹450.00 to Fresh Mart")).expenseId
        assertNull(t.repo.expense(id)!!.referenceNumber)

        val outcome = importer.commit(load(gpayStatement(sevenRows().take(1))))
        assertEquals(SaveResult.Merged(id), outcome.rows.single().result)
        val e = t.repo.expense(id)!!
        assertEquals("418200000001", e.referenceNumber)
        assertEquals(1, t.db.expenses().count())
        assertEquals(2, t.db.alerts().all().count { it.expenseId == id })
    }

    // 3. Undo import
    @Test fun undoRemovesTheFiveNewRowsAndRestoresTheTwoMatchedExpenses() = runBlocking {
        t.setUpUser()
        t.post(Packages.GOOGLE_PAY, "Payment successful", "You paid ₹450.00 to Fresh Mart", T0)
        t.post(Packages.GOOGLE_PAY, "Payment successful", "You paid ₹80.00 to Tea Stall", T0.plusHours(1))
        val expensesBefore = t.db.expenses().all()
        val alertsBefore = t.db.alerts().all()

        val loaded = load(gpayStatement(sevenRows()))
        val preview = importer.preview(loaded)
        assertEquals(5, preview.new)
        assertEquals(2, preview.alreadySaved)

        val outcome = importer.commit(loaded)
        assertEquals(7, t.db.expenses().count())
        assertEquals(9, t.db.alerts().count())
        assertTrue(t.db.expenses().all().all { it.referenceNumber != null })

        importer.undo(outcome.importId!!)
        assertEquals(expensesBefore.sortedBy { it.id }, t.db.expenses().all().sortedBy { it.id })
        assertEquals(alertsBefore.sortedBy { it.id }, t.db.alerts().all().sortedBy { it.id })
        assertTrue(t.db.settings().importsOf(loaded.fileFingerprint).isEmpty())
        assertTrue(t.db.expenses().snapshotsOf(outcome.importId!!).isEmpty())
    }

    @Test fun undoKeepsWhatTheUserEditedAfterTheImport() = runBlocking {
        t.setUpUser()
        val id = t.post(Packages.GOOGLE_PAY, "Payment successful", "You paid ₹450.00 to Fresh Mart")!!.expenseId!!
        val outcome = importer.commit(load(gpayStatement(sevenRows().take(2))))
        t.repo.edit(id) { it.copy(note = "weekly groceries") }

        importer.undo(outcome.importId!!)
        val e = t.repo.expense(id)!!
        assertEquals("weekly groceries", e.note)
        assertNull(e.referenceNumber)
        assertEquals(1, t.db.expenses().count())
    }

    @Test fun phoneNumbersInUpiIdsAreHidden() = runBlocking {
        t.setUpUser()
        importer.commit(load(gpayStatement(sevenRows())))
        val all = t.db.alerts().all().joinToString { it.maskedText } + t.db.expenses().all().joinToString { it.shop.orEmpty() }
        assertFalse("9876543210" in all)
        assertTrue("XX3210@ybl" in all)
    }

    @Test fun paytmPdfIsReadToo() {
        val loaded = load(
            pdf(listOf("Paytm", "Passbook statement", "28 Dec 2026", "12:00 PM", "Paid to Fresh Mart", "UPI ID: freshmart@ybl", "UPI Ref No: 418200000001", "State Bank Of India - 34", "- Rs.450")),
        )
        assertEquals(StatementApp.PAYTM, loaded.statement.app)
        val row = loaded.statement.rows.single()
        assertEquals(45000L, row.amountPaise)
        assertEquals("418200000001", row.reference)
        assertEquals("34", row.accountDigits)
    }

    @Test fun unsupportedFilesAreRejected() {
        assertFailsWith<UnsupportedStatement> { load("Date,Amount\n28/12/2026,450".toByteArray()) }
        assertFailsWith<UnsupportedStatement> { load(xlsx(listOf(listOf("Name", "Phone"), listOf("Ramesh", "98")))) }
        assertFailsWith<UnsupportedStatement> { load(pdf(listOf("Electricity bill", "Amount due Rs.500"))) }
        assertFailsWith<UnsupportedStatement> { load(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 1, 2, 3)) }
    }
}
