package moneytrack.engine

import kotlin.test.*

class MatchingTest {
    private val own = Settings(ownAccounts = mapOf("1234" to Bank.SBI, "5678" to Bank.CANARA), trustedSenders = setOf("CANBNK"), confirmedFormats = setOf("CANBNK"))
    private fun paise(rupees: Int) = rupees * 100L

    @Test fun `three sources give one expense in any order`() {
        val row = Payment(paise(450), Direction.OUT, Kind.EXPENSE, T0.plusMinutes(1), shop = "Fresh Mart", reference = "418200000001")
        val steps = listOf<Ledger.() -> Unit>(
            { take(app("You paid ₹450 to Fresh Mart")) }, { take(sms(sbiDebit(), at = T0.plusMinutes(2))) }, { statement(row) },
        )
        for (order in listOf(listOf(0, 1, 2), listOf(0, 2, 1), listOf(1, 0, 2), listOf(1, 2, 0), listOf(2, 0, 1), listOf(2, 1, 0))) {
            val l = Ledger().apply { order.forEach { steps[it](this) } }
            assertEquals(3, l.only.alerts.size, "$order"); assertTrue(l.only.verified)
            assertEquals("1234", l.only.payment.accountLast4); assertEquals(paise(450), l.totals.spentPaise)
        }
    }

    @Test fun `an SMS three hours late still joins when the shop matches`() {
        val l = Ledger()
        l.take(app("You paid ₹450 to Fresh Mart")); l.take(sms(sbiDebit(), at = T0.plusHours(3)))
        assertEquals(paise(450), l.totals.spentPaise); assertEquals(2, l.only.alerts.size)
    }

    @Test fun `a late SMS with a different name asks instead of counting twice`() {
        val l = Ledger()
        l.take(app("You paid ₹450 to Fresh Mart")); l.take(sms(sbiDebit(shop = "RAMESH K"), at = T0.plusHours(3)))
        assertEquals(paise(450), l.totals.spentPaise); assertEquals(paise(450), l.totals.waitingPaise)
        assertTrue(ReviewReason.POSSIBLE_DUPLICATE in l.expenses[2L]!!.reviewReasons)
    }

    @Test fun `two real payments of the same amount are not merged`() {
        val l = Ledger()
        l.take(app("You paid ₹20 to Tea Stall", key = "a")); l.take(app("You paid ₹20 to Tea Stall", at = T0.plusMinutes(3), key = "b"))
        assertEquals(paise(40), l.totals.spentPaise)
    }

    @Test fun `two same-amount payments with their own SMS stay two`() {
        val l = Ledger()
        l.take(app("You paid ₹20 to Tea Stall", key = "a")); l.take(app("You paid ₹20 to Book House", at = T0.plusMinutes(2), key = "b"))
        l.take(sms(sbiDebit("20.0", "BOOK HOUSE", "418200000011"), at = T0.plusMinutes(3)))
        l.take(sms(sbiDebit("20.0", "TEA STALL", "418200000012"), at = T0.plusMinutes(4)))
        assertEquals(2, l.expenses.size); assertTrue(l.expenses.values.all { it.alerts.size == 2 })
        assertEquals(paise(40), l.totals.spentPaise)
    }

    @Test fun `same amount at the same time to different shops asks`() {
        val l = Ledger()
        l.take(app("You paid ₹450 to Fresh Mart")); l.take(sms(sbiDebit(shop = "BOOK HOUSE"), at = T0.plusMinutes(1)))
        assertEquals(Status.NEEDS_REVIEW, l.expenses[2L]!!.status)
    }

    @Test fun `different references are never merged`() {
        val l = Ledger()
        l.take(sms(sbiDebit(ref = "418200000001"))); l.take(sms(sbiDebit(ref = "418200000002"), at = T0.plusMinutes(1)))
        assertEquals(paise(900), l.totals.spentPaise)
    }

    @Test fun `one SMS seen as a notification and in the inbox counts once`() {
        val l = Ledger()
        val noRef = "Your A/c X1234 debited by Rs.200.00 on 28Dec26 at CITY CAFE. -SBI"
        l.take(sms(noRef, channel = Channel.SMS_NOTIFICATION)); assertIs<Decision.Repeat>(l.take(sms(noRef)))
        assertFalse(l.only.verified)
    }

    @Test fun `the same notification shown again counts once`() {
        val l = Ledger()
        l.take(app("You paid ₹450 to Fresh Mart", key = "k1"))
        assertIs<Decision.Repeat>(l.take(app("You paid ₹450 to Fresh Mart", at = T0.plusMinutes(1), key = "k1")))
    }

    @Test fun `a transfer between own accounts with one reference is not spending`() {
        val l = Ledger(own)
        l.take(sms("Your A/c X1234 debited by Rs.2,000.00 on 28Dec26 Ref 418200000020 -SBI"))
        l.take(sms("Rs.2,000.00 credited to A/c XX5678 on 28-12-26. Ref 418200000020 -Canara Bank", "AD-CANBNK-S", T0.plusMinutes(1)))
        assertEquals(Kind.OWN_TRANSFER, l.only.payment.kind); assertEquals(Status.CONFIRMED, l.only.status); assertEquals(0, l.totals.spentPaise)
    }

    @Test fun `a likely own transfer without a reference asks`() {
        val l = Ledger(own)
        l.take(sms("Your A/c X1234 debited by Rs.2,000.00 on 28Dec26 -SBI"))
        l.take(sms("Rs.2,000.00 credited to A/c XX5678 on 28-12-26. -Canara Bank", "AD-CANBNK-S", T0.plusMinutes(1)))
        assertTrue(ReviewReason.POSSIBLE_OWN_TRANSFER in l.expenses[2L]!!.reviewReasons)
    }

    @Test fun `money received waits until a second source agrees`() {
        val l = Ledger(own)
        l.take(sms("Rs.500.00 credited to A/c XX5678 on 28-12-26 by ASHA. Ref 418200000030 -Canara Bank", "AD-CANBNK-S"))
        assertEquals(setOf(ReviewReason.MONEY_IN_UNPROVEN), l.only.reviewReasons)
        l.take(app("Asha paid you ₹500", at = T0.plusMinutes(1)))
        assertEquals(Status.CONFIRMED, l.only.status); assertTrue(l.only.verified)
    }

    @Test fun `an unproven refund does not lower spending`() {
        val l = Ledger()
        l.take(app("You paid ₹450 to Fresh Mart")); l.take(sms("Rs.450.00 refunded to your A/c X1234 on 28Dec26 Ref 418200000040 -SBI", at = T0.plusHours(1)))
        assertEquals(paise(450), l.totals.spentPaise); assertEquals(1, l.totals.waitingCount)
    }

    @Test fun `a rejected expense does not come back on a rescan`() {
        val l = Ledger()
        l.take(sms(sbiDebit())); l.expenses[1L] = l.only.copy(status = Status.REJECTED)
        assertIs<Decision.Repeat>(l.take(sms(sbiDebit()))); assertEquals(1, l.expenses.size)
    }

    @Test fun `a statement row with only a date joins the single payment that day`() {
        val l = Ledger()
        l.take(app("You paid ₹450 to Fresh Mart"))
        l.statement(Payment(paise(450), Direction.OUT, Kind.EXPENSE, T0.toLocalDate().atStartOfDay(), hasTime = false, shop = "Fresh Mart"))
        assertTrue(l.only.verified)
    }

    @Test fun `an SMS scanned a day later still joins by its written date`() {
        val l = Ledger()
        l.take(app("You paid ₹450 to Fresh Mart")); l.take(sms(sbiDebit(), at = T0.plusDays(1)))
        assertEquals(2, l.only.alerts.size)
    }

    @Test fun `a daily payment to the same shop is not merged across days`() {
        val l = Ledger()
        l.take(app("You paid ₹20 to Tea Stall"))
        l.take(sms(sbiDebit("20.0", "TEA STALL", date = "29Dec26"), at = T0.plusDays(1)))
        assertEquals(paise(40), l.totals.spentPaise)
    }

    @Test fun `the nearer of two payments to the same shop is chosen`() {
        val l = Ledger()
        l.take(app("You paid ₹20 to Tea Stall", key = "a")); l.take(app("You paid ₹20 to Tea Stall", at = T0.plusHours(5), key = "b"))
        l.take(sms(sbiDebit("20.0", "TEA STALL"), at = T0.plusHours(5).plusMinutes(1)))
        assertEquals(1, l.expenses[1L]!!.alerts.size); assertEquals(2, l.expenses[2L]!!.alerts.size)
    }

    @Test fun `a payment just before midnight joins an SMS just after it`() {
        val l = Ledger(); val late = T0.toLocalDate().atTime(23, 58)
        l.take(app("You paid ₹450 to Fresh Mart", at = late)); l.take(sms(sbiDebit(date = "29Dec26"), at = late.plusMinutes(4)))
        assertEquals(2, l.only.alerts.size)
    }
}
