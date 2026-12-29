package moneytrack.engine

import kotlin.test.*

class ReaderAndMaskTest {
    private fun read(a: RawAlert) = assertIs<Decision.New>(Ledger().take(a)).expense

    @Test fun `SBI amount without a currency sign`() {
        val p = read(sms(sbiDebit("305.0", "AAHAR CAFE"))).payment
        assertEquals(30500, p.amountPaise); assertEquals(Direction.OUT, p.direction)
        assertEquals("AAHAR CAFE", p.shop); assertEquals("1234", p.accountLast4); assertEquals("418200000001", p.reference)
    }

    @Test fun `credited to the beneficiary is money out`() {
        val p = read(sms("NEFT of Rs.5,000.00 from A/c X1234 credited to the beneficiary on 28-12-26. Ref 418200000005 -SBI")).payment
        assertEquals(Direction.OUT, p.direction); assertEquals(500000, p.amountPaise)
    }

    @Test fun `balance and card limit are not the amount`() {
        assertEquals(125000, Text.amountPaise("Avl bal Rs.48,750.10. Rs.1,250.00 spent at SHOP"))
        assertEquals(125000, Text.amountPaise("Rs 1250 spent. Available limit: INR 17,95,899.53"))
        assertNull(Text.amountPaise("Your available balance is Rs.48,750.10"))
    }

    @Test fun `Google Pay and Paytm wording variants`() {
        for (t in listOf("You paid ₹150 to Fresh Mart", "₹150 paid to Fresh Mart", "Payment of ₹150.00 to Fresh Mart successful", "Sent ₹150 to Fresh Mart")) {
            for (s in listOf(GPAY, PAYTM)) {
                val p = read(app(t, s)).payment
                assertEquals(15000, p.amountPaise, t); assertEquals("Fresh Mart", p.shop, t); assertEquals(Direction.OUT, p.direction, t)
            }
        }
        val got = read(app("Asha paid you ₹200"))
        assertEquals(Kind.INCOME, got.payment.kind); assertEquals("Asha", got.payment.shop)
    }

    @Test fun `messages that are not completed payments are dropped`() {
        val cases = mapOf(
            "123456 is your OTP for payment of Rs.500 at SHOP" to DropReason.OTP,
            "Your payment of ₹500 to City Cafe failed" to DropReason.FAILED,
            "Ravi has requested ₹500 from you" to DropReason.PAYMENT_REQUEST,
            "Your card bill of Rs.4,000 is due on 05-01-27" to DropReason.REMINDER,
            "Rs.199 will be debited from your A/c for autopay" to DropReason.REMINDER,
            "Get ₹50 cashback on your next recharge" to DropReason.OFFER,
        )
        for ((t, why) in cases) assertEquals(why, assertIs<Decision.Dropped>(Ledger().take(app(t)), t).reason, t)
    }

    @Test fun `ignored alerts with an amount are kept so mistakes can be found, but never an OTP`() {
        val l = Ledger()
        l.take(app("Your payment of ₹500 to City Cafe failed"))
        l.take(app("123456 is your OTP for payment of Rs.500 at SHOP"))
        assertNotNull(l.ignored[0].alert); assertNull(l.ignored[1].alert)
    }

    @Test fun `long numbers are masked and the reference is kept`() {
        val m = Masker.mask("A/c 12345678901 card 4111 1111 1111 1234 paid Rs.150000.00 to 9800000001@ybl Ref 418200000001 X123456", "418200000001")
        for (secret in listOf("12345678901", "4111", "9800000001", "123456")) assertFalse(m.contains(secret), "$secret in $m")
        assertTrue("418200000001" in m); assertTrue("150000.00" in m); assertTrue("XX8901" in m)
    }

    @Test fun `no saved alert contains a full account number or link`() {
        val e = read(sms("Your A/c 30001234567 debited by Rs.200.00 to CITY CAFE Ref 418200000006 -SBI"))
        assertFalse("30001234567" in e.alerts.single().maskedText); assertEquals("4567", e.payment.accountLast4)
        val b = assertIs<Decision.Blocked>(Ledger().take(sms("Dear SBI user, KYC expired, click http://bad.xyz/a?b=1", "9800000001")))
        assertFalse("http" in b.alert.maskedText)
    }

    @Test fun `an unreadable payment is reported, not lost`() {
        assertIs<Decision.Unreadable>(Ledger().take(sms("USD 11.80 spent on Card XX9876 at BOOKS. Avl limit INR 17,95,899.53", "VM-HDFCBK-S")))
    }

    @Test fun `an unknown bank needs review until its format is confirmed`() {
        val t = "Rs.1,250.00 spent on Card XX9876 at BOOK HOUSE on 28-12-26"
        assertEquals(setOf(ReviewReason.NEW_FORMAT), read(sms(t, "VM-HDFCBK-S")).reviewReasons)
        assertEquals(Status.CONFIRMED, Ledger(Settings(confirmedFormats = setOf("HDFCBK"))).apply { take(sms(t, "VM-HDFCBK-S")) }.only.status)
    }

    @Test fun `more payment app wording`() {
        val out = mapOf(
            "Payment successful ₹150 to City Cafe" to "City Cafe", "City Cafe received ₹150" to "City Cafe",
            "₹150.00 debited from State Bank of India XX1234 to City Cafe" to "City Cafe", "Money sent! ₹150 to Ravi Kumar" to "Ravi Kumar",
        )
        for ((t, shop) in out) read(app(t)).payment.let { assertEquals(Direction.OUT, it.direction, t); assertEquals(shop, it.shop, t); assertEquals(15000, it.amountPaise, t) }
        for (t in listOf("Ravi sent you ₹200", "You received ₹200 from Ravi")) read(app(t)).payment.let { assertEquals(Direction.IN, it.direction, t); assertEquals("Ravi", it.shop, t) }
    }

    /** Canara Bank wording here is a best guess until a real alert is available. */
    @Test fun `Canara Bank wording, unconfirmed`() {
        val s = "AD-CANBNK-S"
        val upi = read(sms("Dear Customer, Rs.300.00 paid thru A/C XX5678 on 28-12-26 12:00:00 to CITY CAFE, UPI Ref 418200000004. If not done, SMS BLOCKUPI to 9901771222.-Canara Bank", s)).payment
        assertEquals(listOf<Any?>(30000L, "CITY CAFE", "5678", "418200000004", Bank.CANARA), listOf(upi.amountPaise, upi.shop, upi.accountLast4, upi.reference, upi.bank))
        val credit = read(sms("An amount of INR 1,200.00 has been CREDITED to XXXX5678 on 28/12/2026 towards NEFT by Sender EMPLOYER. Total Avail.bal INR 9,000.00. - Canara Bank", s)).payment
        assertEquals(listOf<Any?>(120000L, Direction.IN, "EMPLOYER", "5678"), listOf(credit.amountPaise, credit.direction, credit.shop, credit.accountLast4))
    }

    @Test fun `cash taken out is not spending`() {
        val l = Ledger(); l.take(sms("Rs.500 withdrawn at SBI ATM S1AB from A/cX1234 on 28Dec26. Available Balance Rs.4000. -SBI"))
        assertEquals(Kind.OWN_TRANSFER, l.only.payment.kind); assertEquals("1234", l.only.payment.accountLast4); assertEquals(0, l.totals.spentPaise)
    }

    @Test fun `a phone number inside a UPI ID is masked in the shop name`() {
        assertEquals("XX0001@ybl", read(app("You paid ₹150 to 9800000001@ybl")).payment.shop)
    }

    @Test fun `every sample keeps long numbers out of saved text`() {
        val texts = listOf(sbiDebit(), "Rs 25000 has been credited to your account 30001234567. If not done by you call 9800000002")
        for (t in texts) {
            val e = read(sms(t)); val kept = e.payment.reference
            val runs = Regex("[0-9]{9,}").findAll(e.alerts.single().maskedText + " " + e.payment.shop.orEmpty()).map { it.value }.toList()
            assertEquals(listOfNotNull(kept).filter { it in runs }, runs.distinct(), t)
        }
    }
}
