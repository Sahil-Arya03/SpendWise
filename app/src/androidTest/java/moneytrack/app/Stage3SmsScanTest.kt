package moneytrack.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import moneytrack.app.capture.MoneyTrackWorkerFactory
import moneytrack.app.capture.Packages
import moneytrack.app.capture.Sms
import moneytrack.app.capture.SmsHistoryWorker
import moneytrack.app.capture.SmsScanner
import moneytrack.app.capture.SmsSource
import moneytrack.app.data.ExpenseKind
import moneytrack.app.data.ExpenseStatus
import moneytrack.app.data.PaymentAppEntity
import moneytrack.app.data.SaveResult
import moneytrack.app.data.ScanPositionEntity
import moneytrack.app.data.SettingKeys
import moneytrack.app.data.Times
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/** An inbox that hands out at most [pageSize] SMS per call and can fail like a killed process. */
class FakeInbox(private val all: List<Sms>, private val pageSize: Int = 10) : SmsSource {
    var crashOnCall: Int? = null
    val requestedAfter = mutableListOf<Long>()

    override fun after(lastId: Long, limit: Int): List<Sms> {
        requestedAfter += lastId
        if (crashOnCall == requestedAfter.size) throw IllegalStateException("process killed")
        return all.filter { it.id > lastId }.sortedBy { it.id }.take(minOf(limit, pageSize))
    }
}

@RunWith(AndroidJUnit4::class)
class Stage3SmsScanTest {
    private val t = TestDb()

    @After fun tearDown() = t.close()

    private fun inboxSms(id: Long, address: String, body: String, at: LocalDateTime) = Sms(id, address, body, Times.millis(at))

    /** 12 bank payments between 12 messages the scanner must skip or drop. */
    private fun seededInbox(): List<Sms> {
        var id = 0L
        return (0 until 12).flatMap { i ->
            val at = T0.minusDays(10).plusHours(i * 7L)
            val bank = if (i % 3 == 2) {
                inboxSms(++id, CANARA, "Rs.${300 + i}.00 debited from A/c XX5678 on ${at.toLocalDate().let { "%02d-%02d-%02d".format(it.dayOfMonth, it.monthValue, it.year % 100) }} to SHOP $i. UPI Ref 41830000${"%04d".format(i)} -Canara Bank", at)
            } else {
                val date = at.toLocalDate().let { "%02d%s%02d".format(it.dayOfMonth, it.month.name.take(3).lowercase().replaceFirstChar(Char::uppercase), it.year % 100) }
                inboxSms(++id, SBI, sbiDebit("${100 + i}.0", "SHOP $i", "41820000${"%04d".format(i)}", date = date), at)
            }
            val noise = when (i % 4) {
                0 -> inboxSms(++id, "+919800000005", "Reaching in 10 minutes", at.plusMinutes(5))
                1 -> inboxSms(++id, "AX-SBIOTP-S", "482913 is your OTP for txn of Rs.${i + 1}00 at SHOP. Do not share. -SBI", at.plusMinutes(5))
                2 -> inboxSms(++id, "VM-AMAZON-P", "Big sale! Flat 50% off today only", at.plusMinutes(5))
                else -> inboxSms(++id, "JD-AIRTEL-S", "Your bill of Rs.499 is due on 05-01-27", at.plusMinutes(5))
            }
            listOf(bank, noise)
        }
    }

    private fun worker(scanner: SmsScanner, since: Long = 0L) =
        TestListenableWorkerBuilder<SmsHistoryWorker>(context)
            .setWorkerFactory(MoneyTrackWorkerFactory({ scanner }, { t.db.settings() }))
            .setInputData(androidx.work.workDataOf(SmsHistoryWorker.KEY_SINCE to since))
            .build()

    // 1. Resumable WorkManager scan
    @Test fun historyScanResumesAfterAnInterruptionWithoutDuplicates() = runBlocking {
        t.setUpUser()
        val sms = seededInbox()
        assertEquals(24, sms.size)

        // The first run is killed while asking for its second page.
        val crashing = FakeInbox(sms).apply { crashOnCall = 2 }
        assertEquals(ListenableWorker.Result.retry(), worker(SmsScanner(t.repo, t.db.settings(), crashing)).doWork())
        assertEquals(10L, t.db.settings().lastSmsRead())
        val afterFirst = t.db.expenses().count()
        assertEquals(5, afterFirst)
        assertTrue(t.db.settings().setting(SettingKeys.SMS_HISTORY_DONE) == null)

        // WorkManager runs it again; it carries on from message 10.
        val healthy = FakeInbox(sms)
        assertEquals(ListenableWorker.Result.success(), worker(SmsScanner(t.repo, t.db.settings(), healthy)).doWork())
        assertEquals(10L, healthy.requestedAfter.first())
        assertEquals(24L, t.db.settings().lastSmsRead())
        assertEquals("true", t.db.settings().setting(SettingKeys.SMS_HISTORY_DONE))
        assertEquals(12, t.db.expenses().count())
        assertEquals(12, t.db.alerts().count())

        // Even reading the whole inbox again from the start saves nothing twice.
        t.db.settings().setScanPosition(ScanPositionEntity(lastSmsRead = 0))
        assertEquals(ListenableWorker.Result.success(), worker(SmsScanner(t.repo, t.db.settings(), FakeInbox(sms))).doWork())
        assertEquals(12, t.db.expenses().count())
        assertEquals(12, t.db.alerts().count())
        assertEquals(t.db.alerts().all().map { it.fingerprint }.toSet().size, 12)
        assertTrue(t.db.expenses().all().all { it.status == ExpenseStatus.CONFIRMED })
    }

    @Test fun scanStopsWhenAskedAndTheNextScanFinishesTheJob() = runBlocking {
        t.setUpUser()
        val sms = seededInbox()
        var seen = 0
        val first = SmsScanner(t.repo, t.db.settings(), FakeInbox(sms)).scan(shouldStop = { ++seen > 7 })
        assertTrue(first.stopped)
        assertEquals(7L, t.db.settings().lastSmsRead())
        val second = SmsScanner(t.repo, t.db.settings(), FakeInbox(sms)).scan()
        assertEquals(17, second.read)
        assertEquals(12, t.db.alerts().count())
    }

    @Test fun messagesBeforeTheChosenRangeAreSkipped() = runBlocking {
        t.setUpUser()
        val sms = seededInbox()
        val since = Times.millis(T0.minusDays(10).plusHours(7 * 6L))
        SmsScanner(t.repo, t.db.settings(), FakeInbox(sms)).scan(since)
        assertEquals(6, t.db.expenses().count())
        assertEquals(24L, t.db.settings().lastSmsRead())
    }

    // 2. Late SMS merge
    @Test fun aBankSmsHoursLaterJoinsTheGooglePayExpense() = runBlocking {
        t.setUpUser()
        val id = assertIs<SaveResult.Created>(t.post(Packages.GOOGLE_PAY, "Payment successful", "You paid ₹450.00 to Fresh Mart")).expenseId
        val inbox = FakeInbox(listOf(inboxSms(1, SBI, sbiDebit(), T0.plusHours(3))))
        SmsScanner(t.repo, t.db.settings(), inbox).scan()

        val e = t.db.expenses().all().single()
        assertEquals(id, e.id)
        assertEquals(2, t.db.alerts().all().count { it.expenseId == id })
        assertEquals("Fresh Mart", e.shop)
        assertEquals(Times.millis(T0), e.time)
        assertEquals("418200000001", e.referenceNumber)
    }

    // 3. Own transfer detection
    @Test fun sbiDebitAndCanaraCreditWithOneReferenceAreAnOwnTransfer() = runBlocking {
        t.setUpUser()
        val inbox = FakeInbox(
            listOf(
                inboxSms(1, SBI, sbiDebit("2000.0", "RAVI KUMAR", "418200000020"), T0),
                inboxSms(2, CANARA, "Rs.2,000.00 credited to A/c XX5678 on 28-12-26. Ref 418200000020 -Canara Bank", T0.plusMinutes(1)),
            ),
        )
        SmsScanner(t.repo, t.db.settings(), inbox).scan()

        val e = t.db.expenses().all().single()
        assertEquals(ExpenseKind.OWN_TRANSFER, e.kind)
        assertEquals(ExpenseStatus.CONFIRMED, e.status)
        assertEquals(2, t.db.alerts().count())
        val totals = t.repo.observeTotals(YearMonth.from(T0)).first()
        assertEquals(0L, totals.spentPaise)
        assertEquals(0, totals.waitingCount)
    }

    // Canara Bank sends no SMS for UPI payments under ₹200.
    @Test fun aSmallGooglePayPaymentWithNoBankSmsStillCounts() = runBlocking {
        t.setUpUser()
        val canara = t.db.settings().accounts().single { it.last4 == "5678" }
        t.db.settings().upsertPaymentApp(PaymentAppEntity(GPAY, enabled = true, defaultAccountId = canara.id))

        val id = t.post(Packages.GOOGLE_PAY, null, "You paid ₹150 to Tea Stall")!!.expenseId!!
        SmsScanner(t.repo, t.db.settings(), FakeInbox(listOf(inboxSms(1, SBI, sbiDebit("75.0", "BOOK HOUSE", "418200000090"), T0.plusHours(1))))).scan()

        val e = t.repo.expense(id)!!
        assertEquals(ExpenseStatus.CONFIRMED, e.status)
        assertEquals("5678", e.accountLast4)
        assertEquals(canara.id, e.accountId)
        assertEquals(22500L, t.repo.observeTotals(YearMonth.from(T0)).first().spentPaise)

        // The statement later lists it with a reference number.
        assertEquals(SaveResult.Merged(id), t.repo.ingestRow(statementRow(15000, "Tea Stall", "418300009999"), statementAlert(), "row-1"))
        assertEquals("418300009999", t.repo.expense(id)!!.referenceNumber)
        assertEquals(2, t.db.expenses().count())
    }

    /** Android 15 can hide an SMS notification's text from listeners. The inbox is read instead. */
    @Test fun aHiddenSmsNotificationIsPickedUpFromTheInbox() = runBlocking {
        t.setUpUser()
        val inbox = FakeInbox(listOf(inboxSms(1, SBI, sbiDebit(), T0)))
        var scans = 0
        val capture = moneytrack.app.capture.NotificationCapture(
            t.repo, moneytrack.app.capture.CaptureSources(t.db.settings()),
            unreadableSms = { scans++; SmsScanner(t.repo, t.db.settings(), inbox).scan() },
        )
        val hidden = notification("Messages", "Sensitive notification content hidden")
        assertEquals(null, capture.handle(MESSAGES, "n1", Times.millis(T0), hidden))

        assertEquals(1, scans)
        val e = t.db.expenses().all().single()
        assertEquals("FRESH MART", e.shop)
        assertEquals(1, t.db.alerts().count())
        // Nothing of the hidden notification itself is stored.
        assertTrue(t.db.alerts().all().none { "Sensitive" in it.maskedText })
    }

    @Test fun onlySbiAndCanaraSendersAreRead() {
        assertTrue(SmsScanner.isBankSender("AX-SBIINB-S"))
        assertTrue(SmsScanner.isBankSender("VM-CANBNK"))
        assertTrue(SmsScanner.isBankSender("SBIPSG"))
        assertTrue(SmsScanner.isBankSender("AX-SBI1NB-S"))
        assertTrue(!SmsScanner.isBankSender("VM-HDFCBK-S"))
        assertTrue(!SmsScanner.isBankSender("+919800000005"))
        assertTrue(SmsScanner.isBankSender("VM-HDFCBK-S", setOf("HDFCBK")))
    }

}
