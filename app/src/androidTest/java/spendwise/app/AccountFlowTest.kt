package spendwise.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.YearMonth
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import spendwise.app.data.AccountEntity
import spendwise.app.data.ExpenseStatus
import spendwise.app.data.SaveResult

@RunWith(AndroidJUnit4::class)
class AccountFlowTest {
    private val t = TestDb()
    private val credit = "Your A/c X1234 credited by Rs.1,000.00 on 28Dec26 by RAMESH K Ref 418200000031 -SBI"

    @After fun tearDown() = t.close()

    private suspend fun flows() = t.repo.observeAccountFlows(YearMonth.from(T0)).first()

    @Test fun creditsCountOnlyOnceConfirmed() = runBlocking {
        t.setUpUser()
        t.repo.ingest(sms(sbiDebit()))
        val id = t.repo.ingest(sms(credit, at = T0.plusHours(1))).expenseId!!
        val before = flows().single()
        assertEquals(listOf(0L, 45_000L, 100_000L, 0L), listOf(before.creditedPaise, before.debitedPaise, before.waitingInPaise, before.waitingOutPaise))

        t.repo.edit(id) { it.copy(status = ExpenseStatus.CONFIRMED) }
        val after = flows().single()
        assertEquals("SBI", after.account?.nickname)
        assertEquals(listOf(100_000L, 45_000L, 0L, 0L), listOf(after.creditedPaise, after.debitedPaise, after.waitingInPaise, after.waitingOutPaise))
    }

    @Test fun ownTransferLeavesOneAccountAndEntersTheOther() = runBlocking {
        t.setUpUser()
        t.repo.ingest(sms(sbiDebit("2000.0", "SELF", "418200000020")))
        val result = t.repo.ingest(sms("Rs.2,000.00 credited to A/c XX5678 on 28-12-26. Ref 418200000020 -Canara Bank", CANARA, T0.plusMinutes(1)))
        assertIs<SaveResult.OwnTransfer>(result)
        val flows = flows().associateBy { it.last4 }
        assertEquals(setOf("1234", "5678"), flows.keys)
        assertEquals(200_000L to 0L, flows.getValue("1234").let { it.debitedPaise + it.waitingOutPaise to it.creditedPaise + it.waitingInPaise })
        assertEquals(0L to 200_000L, flows.getValue("5678").let { it.debitedPaise + it.waitingOutPaise to it.creditedPaise + it.waitingInPaise })
    }

    @Test fun anAccountNotInSettingsIsListedAndTakesItsNameWhenAdded() = runBlocking {
        t.repo.ingest(sms(sbiDebit()))
        val raw = flows().single()
        assertNull(raw.account)
        assertEquals("1234", raw.last4)
        t.db.settings().insertAccount(AccountEntity(bank = "SBI", type = "savings", last4 = "1234", nickname = "Salary"))
        assertEquals("Salary", flows().single().account?.nickname)
    }
}
