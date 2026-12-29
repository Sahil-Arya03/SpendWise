package moneytrack.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.YearMonth
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import moneytrack.app.capture.Packages
import moneytrack.app.data.AlertDisposition
import moneytrack.app.data.AlertSource
import moneytrack.app.data.ExpenseKind
import moneytrack.app.data.ExpenseStatus
import moneytrack.app.data.SaveResult
import moneytrack.app.data.fraudReasons
import moneytrack.engine.ReviewReason
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Stage2CaptureTest {
    private val t = TestDb()

    @After fun tearDown() = t.close()

    private val canaraPaid = "Dear Customer, Rs.300.00 paid thru A/C XX5678 on 28-12-26 12:00:00 to CITY CAFE, UPI Ref 418200000004. If not done, SMS BLOCKUPI to 9901771222.-Canara Bank"

    // 1. End-to-end live pipeline
    @Test fun googlePayPaytmSbiAndCanaraNotificationsBecomeExpenses() = runBlocking {
        t.setUpUser()
        val gpay = t.post(Packages.GOOGLE_PAY, "Payment successful", "You paid ₹450.00 to Fresh Mart")
        val paytm = t.post(Packages.PAYTM, "Paid ₹80 to Tea Stall", "From A/c XX1234", T0.plusHours(1))
        val sbi = t.post(MESSAGES, SBI, sbiDebit("120.0", "BOOK HOUSE", "418200000002"), T0.plusHours(2))
        val canara = t.post(MESSAGES, CANARA, canaraPaid, T0.plusHours(3))

        val ids = listOf(gpay, paytm, sbi, canara).map { assertIs<SaveResult.Created>(it).expenseId }
        val rows = ids.map { t.repo.expense(it)!! }
        assertEquals(listOf(45000L, 8000L, 12000L, 30000L), rows.map { it.amountPaise })
        assertEquals(listOf("Fresh Mart", "Tea Stall", "BOOK HOUSE", "CITY CAFE"), rows.map { it.shop })
        // Google Pay names no account, so its default account is used.
        assertEquals(listOf("1234", "1234", "1234", "5678"), rows.map { it.accountLast4 })
        assertTrue(rows.all { it.status == ExpenseStatus.CONFIRMED && it.kind == ExpenseKind.EXPENSE })
        assertEquals("418200000004", rows[3].referenceNumber)

        val alerts = t.db.alerts().all()
        assertEquals(4, alerts.size)
        assertEquals(ids, alerts.map { it.expenseId })
        assertEquals(listOf(AlertSource.PAYMENT_APP, AlertSource.PAYMENT_APP, AlertSource.SMS_NOTIFICATION, AlertSource.SMS_NOTIFICATION), alerts.map { it.source })
        assertEquals(listOf(Packages.GOOGLE_PAY, Packages.PAYTM, SBI, CANARA), alerts.map { it.senderOrApp })
        assertEquals("Payment successful You paid ₹450.00 to Fresh Mart", alerts[0].maskedText)
        assertEquals(95000L, t.repo.observeTotals(YearMonth.from(T0)).first().spentPaise)
    }

    @Test fun onlyChosenAppsAreRead() = runBlocking {
        assertNull(t.post("com.whatsapp", "Ramesh", "You paid ₹450 to Fresh Mart"))
        // The SMS app has not been chosen yet.
        assertNull(t.post(MESSAGES, SBI, sbiDebit()))
        assertEquals(0, t.db.alerts().count())
    }

    @Test fun otpsAndPersonalMessagesAreNeverStored() = runBlocking {
        t.setUpUser()
        assertEquals(SaveResult.Ignored(null), t.post(Packages.GOOGLE_PAY, null, "123456 is your OTP for payment of Rs.500 at SHOP"))
        // A message from a saved contact is not read at all.
        assertNull(t.post(MESSAGES, "Mom", "Call me when you are free, bring Rs 500"))
        assertNull(t.post(MESSAGES, "Ramesh Kumar", "Sent you Rs 500 for dinner"))
        assertEquals(0, t.db.alerts().count())
        // An offer that names an amount is kept in Ignored Alerts so a wrong call can be found.
        val offer = assertIs<SaveResult.Ignored>(t.post(Packages.PAYTM, null, "Get cashback up to ₹100 on your next payment"))
        assertEquals(AlertDisposition.IGNORED, t.db.alerts().all().single { it.id == offer.alertId }.disposition)
        assertEquals(0, t.db.expenses().count())
    }

    @Test fun moneyReceivedAndRefundsWaitForReview() = runBlocking {
        t.setUpUser()
        val received = t.post(Packages.GOOGLE_PAY, null, "Ramesh K paid you ₹1,000").let { t.repo.expense(it!!.expenseId!!)!! }
        val refund = t.post(Packages.PAYTM, null, "Refund of ₹250 credited for your order from Book House", T0.plusHours(1)).let { t.repo.expense(it!!.expenseId!!)!! }
        assertEquals(ExpenseStatus.NEEDS_REVIEW, received.status)
        assertEquals(ExpenseStatus.NEEDS_REVIEW, refund.status)
        assertEquals(ExpenseKind.REFUND, refund.kind)
        assertTrue(ReviewReason.MONEY_IN_UNPROVEN.name in received.reviewReasons)

        // A second source confirms the money received.
        t.post(MESSAGES, SBI, "Your A/c X1234 credited by Rs.1,000.00 on 28Dec26 by RAMESH K Ref 418200000031 -SBI", T0.plusMinutes(1))
        assertEquals(ExpenseStatus.CONFIRMED, t.repo.expense(received.id)!!.status)
        assertEquals(1, t.db.expenses().all().count { it.amountPaise == 100000L })
    }

    @Test fun upiLiteTopUpIsAnOwnTransfer() = runBlocking {
        t.setUpUser()
        val id = t.post(Packages.GOOGLE_PAY, "UPI Lite", "₹500 added to UPI Lite successfully")!!.expenseId!!
        assertEquals(ExpenseKind.OWN_TRANSFER, t.repo.expense(id)!!.kind)
        // The bank's debit SMS for the same top-up joins it rather than counting as spending.
        assertEquals(SaveResult.Merged(id), t.post(MESSAGES, SBI, sbiDebit("500.0", "UPI LITE", "418200000040"), T0.plusMinutes(1)))
        assertEquals(1, t.db.expenses().count())
        assertEquals(ExpenseKind.OWN_TRANSFER, t.repo.expense(id)!!.kind)
        assertEquals(0L, t.repo.observeTotals(YearMonth.from(T0)).first().spentPaise)

        // Paying a shop from UPI Lite is still spending.
        val spend = t.post(Packages.GOOGLE_PAY, null, "You paid ₹50 to Tea Stall using UPI Lite", T0.plusHours(1))!!.expenseId!!
        assertEquals(ExpenseKind.EXPENSE, t.repo.expense(spend)!!.kind)
    }

    // 2. Deduplication across arrival orders
    @Test fun samePaymentFromThreeSourcesIsOneExpenseInEveryOrder() = runBlocking {
        val sources = listOf<suspend TestDb.() -> Unit>(
            { post(Packages.GOOGLE_PAY, "Payment successful", "You paid ₹450.00 to Fresh Mart") },
            { post(MESSAGES, SBI, sbiDebit(), T0.plusMinutes(2)) },
            { repo.ingestRow(statementRow(45000, "Fresh Mart", "418200000001"), statementAlert(), "row-1") },
        )
        for (order in permutations(listOf(0, 1, 2))) {
            TestDb().use { d ->
                d.setUpUser()
                order.forEach { sources[it](d) }
                // The same SMS read again from the inbox is a repeat, not a fourth source.
                d.repo.ingest(sms(sbiDebit(), at = T0.plusMinutes(2)))

                val e = d.db.expenses().all().single()
                val linked = d.db.alerts().all()
                assertEquals(3, linked.size, "$order")
                assertTrue(linked.all { it.expenseId == e.id }, "$order")
                assertEquals("Fresh Mart", e.shop, "$order")
                assertEquals("1234", e.accountLast4, "$order")
                assertEquals("418200000001", e.referenceNumber, "$order")
                assertEquals(ExpenseStatus.CONFIRMED, e.status, "$order")
            }
        }
        // Every pair of two sources as well.
        for (pair in listOf(listOf(0, 1), listOf(1, 0), listOf(0, 2), listOf(2, 0), listOf(1, 2), listOf(2, 1))) {
            TestDb().use { d ->
                d.setUpUser()
                pair.forEach { sources[it](d) }
                assertEquals(1, d.db.expenses().count(), "$pair")
                assertEquals(2, d.db.alerts().count(), "$pair")
            }
        }
    }

    // 3. Two real payments of the same amount
    @Test fun twoRealPaymentsOfTheSameAmountStayTwo() = runBlocking {
        t.setUpUser()
        // Same app, same amount and shop, no reference numbers.
        t.post(Packages.GOOGLE_PAY, null, "You paid ₹20 to Tea Stall", T0)
        t.post(Packages.GOOGLE_PAY, null, "You paid ₹20 to Tea Stall", T0.plusMinutes(3))
        // Same bank, same amount and shop, different reference numbers.
        t.post(MESSAGES, SBI, sbiDebit("75.0", "CITY CAFE", "418200000050"), T0.plusHours(1))
        t.post(MESSAGES, SBI, sbiDebit("75.0", "CITY CAFE", "418200000051"), T0.plusHours(1).plusMinutes(1))

        val all = t.db.expenses().all()
        assertEquals(2, all.count { it.amountPaise == 2000L })
        assertEquals(2, all.count { it.amountPaise == 7500L })
        assertEquals(4, t.db.alerts().count())
        assertEquals(19000L, t.repo.observeTotals(YearMonth.from(T0)).first().spentPaise)
    }

    // 4. Fraud quarantine
    @Test fun scamMessagesAreQuarantinedAndNeverBecomeExpenses() = runBlocking {
        t.setUpUser()
        val spoofed = assertIs<SaveResult.Suspicious>(t.post(MESSAGES, "AX-SBI1NB-S", sbiDebit()))
        val otp = assertIs<SaveResult.Suspicious>(t.post(MESSAGES, "VK-REFUND", "Your refund of Rs 900 is ready. Share the OTP to receive it."))
        val link = assertIs<SaveResult.Suspicious>(
            t.post(MESSAGES, "+919800000001", "Dear SBI user your YONO account will be blocked today. Update PAN now http://sbi-kyc.xyz/update?id=99812"),
        )

        assertEquals(0, t.db.expenses().count())
        val suspicious = t.repo.observeAlerts(AlertDisposition.SUSPICIOUS).first()
        assertEquals(setOf(spoofed.alertId, otp.alertId, link.alertId), suspicious.map { it.id }.toSet())
        assertTrue(suspicious.all { it.fraudScore >= 60 && it.expenseId == null && it.fraudReasons.isNotEmpty() })
        assertTrue("The sender name imitates a real bank sender." in suspicious.single { it.id == spoofed.alertId }.fraudReasons)
        assertTrue("It asks for an OTP, PIN, CVV or password." in suspicious.single { it.id == otp.alertId }.fraudReasons)

        // The link is reduced to its domain, so there is nothing to tap.
        val text = suspicious.single { it.id == link.alertId }.maskedText
        assertTrue("[link to sbi-kyc.xyz]" in text, text)
        assertFalse("http" in text || "/update" in text, text)
    }

    @Test fun aWarnedMessageGoesToReviewAndDoesNotJoinASavedPayment() = runBlocking {
        t.setUpUser()
        val gpay = t.post(Packages.GOOGLE_PAY, null, "You paid ₹300 to City Cafe")!!.expenseId!!
        // Canara's sender is not confirmed in this test, so the message carries a warning.
        val canaraFromUnknown = canaraPaid
        val warned = t.post(MESSAGES, "AD-CANBNX-S", canaraFromUnknown, T0.plusMinutes(1))!!.expenseId!!
        val e = t.repo.expense(warned)!!
        assertTrue(gpay != warned)
        assertEquals(ExpenseStatus.NEEDS_REVIEW, e.status)
        assertTrue(ReviewReason.FRAUD_WARNING.name in e.reviewReasons)
        assertEquals(1, t.db.alerts().all().count { it.expenseId == gpay })
    }

    // 5. Masking
    @Test fun noFullAccountCardOrPhoneNumberIsSaved() = runBlocking {
        t.setUpUser()
        t.post(MESSAGES, SBI, "Your A/c 30012345671234 debited by Rs.200.00 on 28Dec26 to CITY CAFE Ref 418200000002. Call 9876543210 if not you -SBI")
        t.post(MESSAGES, "VM-HDFCBK-S", "Rs.1,250.00 spent on Card 4111 1111 1111 9876 at BOOK HOUSE on 28-12-26. Avl limit Rs.48,750.00", T0.plusHours(1))
        t.post(MESSAGES, CANARA, "Rs.500.00 credited to A/c 1100223344555678 on 28-12-26 by 9123456789. Ref 418200000077 -Canara Bank", T0.plusHours(2))
        t.post(Packages.PAYTM, null, "Recharge of Rs.299 for 9988776655 is due tomorrow", T0.plusHours(3))
        t.post(MESSAGES, "VM-ALERTS", "Rs 5000 credited. Card 4111-1111-1111-9876 blocked, call 9800000002 urgently", T0.plusHours(4))

        val saved = t.db.alerts().all()
        assertEquals(5, saved.size)
        val secrets = listOf("30012345671234", "4111111111119876", "1100223344555678", "9876543210", "9123456789", "9988776655", "9800000002")
        for (a in saved) {
            val digits = a.maskedText.filter { it.isDigit() }
            for (s in secrets) assertFalse(s in digits || s in a.maskedText, "$s in ${a.maskedText}")
            // Only the 12-digit reference numbers may stay whole.
            for (run in Regex("[0-9][0-9 -]{7,}[0-9]").findAll(a.maskedText)) assertTrue(run.value.startsWith("4182"), "${run.value} in ${a.maskedText}")
            assertTrue(a.accountLast4 == null || a.accountLast4.length <= 4)
        }
    }

    private fun <T> permutations(items: List<T>): List<List<T>> =
        if (items.size <= 1) listOf(items) else items.flatMap { x -> permutations(items - x).map { listOf(x) + it } }
}
