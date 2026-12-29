package moneytrack.engine

import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import kotlin.test.*

class FraudCheckTest {
    private val fakes = listOf(
        "KYC link from a phone number" to sms("Dear SBI user your YONO account will be blocked today. Update PAN now http://sbi-kyc.xyz/u", "+919800000001"),
        "KYC link from an unknown header" to sms("Dear Customer, your account is suspended. Complete KYC within 24 hours: bit.ly/3abcd", "VM-ALERTS"),
        "fake credit then asks for it back" to sms("Rs.5000 credited to your A/c XX1234 by mistake. Kindly return to 9800000001@ybl", "+919800000001"),
        "asks for OTP" to sms("Your refund of Rs 900 is ready. Share the OTP to receive it.", "VK-REFUND"),
        "PIN to receive in a payment app" to app("Enter your UPI PIN to receive ₹2,000 cashback"),
        "approve to receive in a payment app" to app("Approve this request to receive ₹2,000 from Rahul"),
        "imitated SBI sender" to sms(sbiDebit(), "AX-SBI1NB-S"),
        "imitated SBI sender with a small letter" to sms(sbiDebit(), "AX-SBlINB-S"),
        "bank alert from a phone number" to sms("Your A/c XX1234 credited with Rs.7,500.00 on 28-12-26. Ref 418200000009 -SBI", "9800000001"),
        "APK file" to sms("Your electricity bill is unpaid. Install update.apk to avoid cut", "VM-POWERX"),
        "remote control app" to sms("For refund support download AnyDesk and call us", "VM-HELPDK"),
        "cancel link on a forged debit" to sms("Rs.9,999 debited from A/c XX1234. Not you? Cancel within 15 minutes: http://sbi-secure.top/c", "AX-SBIINB-S"),
        "hidden characters in the text" to sms("Sha\u200Bre your O\u200BTP to unblock your account", "VM-SBIBNX"),
        "official name inside a false address" to sms("Dear SBI user, KYC pending. Visit http://sbi.co.in.verify-now.top/login", "VM-SBIBNX"),
        "electricity threat from a phone number" to sms("Dear customer your electricity power will be disconnected tonight. Call officer 9800000002", "9800000001"),
        "cancel link under a real sender name" to sms("Dear SBI Customer, transaction of Rs 19,999 done. If not you, cancel here sbi-cancel.in", "AX-SBIINB-S"),
        "reward points" to sms("Your SBI reward points worth Rs 9,850 expire today. Redeem at sbirewardz.co", "JX-SBIRWD"),
        "tax refund link" to sms("Income tax refund of Rs 15,490 approved. Submit account details: incometax-refund.top", "VM-ITDEPT"),
        "Paytm KYC with a mobile number" to sms("Your Paytm KYC has expired. Paytm account will be blocked. Call 9800000002", "PAYTMK"),
        "sent by mistake" to sms("Hi, I sent Rs 2000 to your UPI by mistake, please send it back to this number", "+919800000001"),
        "fancy letters" to sms("\uD835\uDDE6\uD835\uDDF5\uD835\uDDEE\uD835\uDDFF\uD835\uDDF2 your OTP now", "VM-SBIBNX"),
    )

    @TestFactory fun `fake messages are blocked and never saved as payments`() = fakes.map { (name, alert) ->
        DynamicTest.dynamicTest(name) {
            val report = FraudCheck(Settings()).check(alert)
            assertEquals(Verdict.FRAUD, report.verdict, "signals: ${report.signals}")
            assertIs<Decision.Blocked>(Ledger().take(alert))
        }
    }

    private val genuine = listOf(
        "SBI UPI debit with its helpline" to sms(sbiDebit()),
        "SBI debit warning not to share the PIN" to sms("Your A/c X1234 debited by Rs.200.00 on 28Dec26 to CITY CAFE Ref 418200000002. Never share OTP or PIN with anyone. -SBI"),
        "SBI debit with an official link" to sms("Your A/c X1234 debited by Rs.200.00 on 28Dec26. Ref 418200000003. Details: https://sbi.bank.in/help -SBI"),
        "Google Pay payment" to app("You paid ₹150.00 to Fresh Mart"),
        "Paytm payment" to app("Paid ₹80 to City Cafe", PAYTM),
        "other bank with a toll-free number" to sms("Rs.90.00 debited from A/c XX9876 to CITY CAFE on 28-12-26. Not you? Call 18001234567", "VM-OTHRBK-S"),
        "Google Pay asking for a PIN to pay" to app("Enter your UPI PIN to pay ₹500 to City Cafe"),
        "Paytm offer to scan and pay" to app("Scan any QR and get rewards on your next payment", PAYTM),
        "other bank card spend" to sms("Rs.1,250.00 spent on Card XX9876 at BOOK HOUSE on 28-12-26. Avl limit Rs.48,750.00", "VM-HDFCBK-S"),
    )

    @TestFactory fun `genuine messages are not flagged`() = genuine.map { (name, alert) ->
        DynamicTest.dynamicTest(name) {
            assertEquals(emptySet(), FraudCheck(Settings()).check(alert).signals)
        }
    }

    @Test fun `a Canara message from an unconfirmed sender goes to review until the sender is trusted`() {
        val text = "Rs.300.00 debited from A/c XX5678 on 28-12-26 to CITY CAFE. UPI Ref 418200000004. If not you call 18001030 -Canara Bank"
        val first = Ledger().apply { take(sms(text, "AD-CANBNK-S")) }.only
        assertEquals(Status.NEEDS_REVIEW, first.status)
        assertTrue(ReviewReason.FRAUD_WARNING in first.reviewReasons)

        val later = Ledger(Settings(trustedSenders = setOf("CANBNK"), confirmedFormats = setOf("CANBNK"))).apply { take(sms(text, "AD-CANBNK-S")) }.only
        assertEquals(Status.CONFIRMED, later.status)
        assertEquals(Bank.CANARA, later.payment.bank)
    }

    @Test fun `a suspicious message cannot confirm or change a saved payment`() {
        val l = Ledger()
        l.take(app("You paid ₹300 to City Cafe"))
        val before = l.only
        l.take(sms("Rs.300.00 debited from A/c XX5678 to CITY CAFE. Ref 418200000004 -Canara Bank", "AD-CANBNX-S"))
        assertEquals(before, l.expenses[1L])
        assertEquals(setOf(1L), l.expenses[2L]!!.relatedIds)
        assertEquals(30000, l.totals.spentPaise)
    }

    @Test fun `every blocked message says why`() = fakes.forEach { (_, a) ->
        assertTrue(FraudCheck(Settings()).check(a).reasons.isNotEmpty())
    }

    @Test fun `a sender you block is always blocked`() {
        assertIs<Decision.Blocked>(Ledger(Settings(blockedSenders = setOf("SBIINB"))).take(sms(sbiDebit())))
    }

    @Test fun `a plain message from a friend is dropped and nothing is kept`() {
        val d = Ledger().take(sms("I sent the 500 for dinner, thanks!", "+919800000001"))
        assertEquals(Decision.Dropped(DropReason.PERSONAL, null), d)
    }

    @Test fun `advertising with a link is dropped, not sent to review`() {
        val d = Ledger().take(sms("Get a loan up to Rs 5,00,000! Apply: http://quickloan.example.com", "VM-LOANXX-P"))
        assertEquals(DropReason.OFFER, assertIs<Decision.Dropped>(d).reason)
    }

    @Test fun `an ordinary contact number is flagged until you confirm it`() {
        val t = "Rs.90.00 sent from A/C *9876 to CITY CAFE on 28-12-26 Ref 418200000050. Not you? SMS BLOCK to 9800000099"
        assertEquals(setOf(Signal.UNKNOWN_NUMBER), FraudCheck(Settings()).check(sms(t, "VM-OTHRBK-S")).signals)
        assertEquals(emptySet(), FraudCheck(Settings(trustedNumbers = setOf("9800000099"))).check(sms(t, "VM-OTHRBK-S")).signals)
    }

    /** Known limit, kept as a test so nobody assumes otherwise. */
    @Test fun `a perfect copy of a real debit alert cannot be detected by text alone`() {
        val e = Ledger().apply { take(sms(sbiDebit())) }.only
        assertEquals(Status.CONFIRMED, e.status); assertFalse(e.verified)
    }

    @Test fun `a perfect copy of a money received alert still does not count`() {
        val e = Ledger().apply { take(sms("Your A/c X1234 credited by Rs.5,000.00 on 28Dec26 Ref 418200000060 -SBI")) }.only
        assertEquals(Status.NEEDS_REVIEW, e.status)
    }
}
