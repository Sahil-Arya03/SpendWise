package moneytrack.engine

import kotlin.random.Random
import kotlin.test.*

class RobustnessTest {
    /** Random mixes of real alert fragments must never crash the engine or leak a long number. */
    @Test fun `random messages never crash or leak account numbers`() {
        val parts = listOf(
            "Rs.", "₹", "INR ", "1,250.00", "99999999999999999999", "0", "debited", "credited", "to", "from", "A/c ", "30001234567",
            "Ref ", "OTP", "is", "http://", ".in", "@ybl", "-SBI", "31Feb26", "29-02-27", "failed", "\u200B", "…", "$", "\\", "(", "4111-1111-1111-1234", "paid", "you", "City Cafe", ".", ",",
        )
        val r = Random(7)
        repeat(20_000) {
            val text = List(r.nextInt(1, 14)) { parts.random(r) }.joinToString(if (r.nextBoolean()) " " else "")
            val sender = listOf("AX-SBIINB-S", "9800000001", "", "??", GPAY).random(r)
            val alert = RawAlert(if (sender == GPAY) Channel.PAYMENT_APP else Channel.SMS_INBOX, sender, text, T0)
            val saved = when (val d = Engine().process(alert, emptyList(), 1)) {
                is Decision.New -> d.expense.alerts.single().maskedText
                is Decision.Blocked -> d.alert.maskedText
                is Decision.Unreadable -> d.alert.maskedText
                is Decision.Dropped -> d.alert?.maskedText
                else -> null
            }
            assertFalse(saved.orEmpty().contains("4111-1111-1111"), text)
        }
    }

    @Test fun `a very long message is handled quickly`() {
        val start = System.nanoTime()
        Engine().process(sms("paid to a ".repeat(5_000)), emptyList(), 1)
        Engine().process(sms("1 ".repeat(20_000)), emptyList(), 1)
        assertTrue(System.nanoTime() - start < 5_000_000_000)
    }
}
