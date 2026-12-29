package moneytrack.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import moneytrack.app.capture.Packages
import moneytrack.app.data.BackupCrypto
import moneytrack.app.data.BackupException
import moneytrack.app.data.BackupManager
import moneytrack.app.data.CategoryEntity
import moneytrack.app.data.SavedPlaceEntity
import moneytrack.app.data.ScanPositionEntity
import moneytrack.app.data.ShopRuleEntity
import moneytrack.app.security.AppLock
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Stage6BackupTest {
    private val t = TestDb()
    private val others = mutableListOf<TestDb>()
    private val password = "correct horse battery".toCharArray()

    @After fun tearDown() {
        others.forEach { it.close() }
        t.close()
    }

    /** A month of mixed data: every kind of row the backup must carry. */
    private suspend fun populate(d: TestDb) {
        d.setUpUser()
        val food = d.db.settings().insertCategory(CategoryEntity(name = "Food", icon = "cup"))
        d.db.settings().upsertShopRule(ShopRuleEntity("tea stall", food))
        d.db.settings().insertPlace(SavedPlaceEntity(name = "Market", latitude = 12.97, longitude = 77.59, radius = 120.0))
        d.db.settings().setScanPosition(ScanPositionEntity(lastSmsRead = 42))
        val gpay = d.post(Packages.GOOGLE_PAY, "Payment successful", "You paid ₹450.00 to Fresh Mart")!!.expenseId!!
        d.post(MESSAGES, SBI, sbiDebit(), T0.plusMinutes(2))
        d.post(Packages.GOOGLE_PAY, null, "You paid ₹20 to Tea Stall", T0.plusHours(1))
        d.post(Packages.GOOGLE_PAY, null, "Ramesh K paid you ₹1,000", T0.plusHours(2))
        d.post(MESSAGES, "AX-SBI1NB-S", sbiDebit(), T0.plusHours(3))
        d.post(Packages.PAYTM, null, "Get cashback up to ₹100 on your next payment", T0.plusHours(4))
        d.post(MESSAGES, SBI, "Your A/c 30012345671234 debited by Rs.200.00 on 28Dec26 to CITY CAFE Ref 418200000002. Call 9876543210 if not you -SBI", T0.plusHours(5))
        d.repo.edit(gpay) { it.copy(note = "card 4111 1111 1111 1111 used, call 9988776655", categoryId = food) }
        d.repo.attachLocation(gpay, 12.9716, 77.5946, null)
        d.repo.reject(d.post(Packages.GOOGLE_PAY, null, "You paid ₹99 to Book House", T0.plusHours(6))!!.expenseId!!)
    }

    private suspend fun everything(d: TestDb) = listOf(
        d.db.expenses().all().sortedBy { it.id },
        d.db.alerts().all(),
        d.db.settings().accounts(),
        d.db.settings().paymentApps(),
        d.db.settings().categories(),
        d.db.settings().alertFormats(),
        d.db.settings().places(),
        d.db.settings().lastSmsRead(),
        d.db.settings().shopRule("tea stall"),
        d.db.settings().allSettings().filterNot { it.key.startsWith("last_backup") },
    )

    // 1. Backup round trip
    @Test fun backupRestoresEverythingAndAWrongPasswordFailsCleanly() = runBlocking<Unit> {
        populate(t)
        // The note had a card number typed into it; the backup masks it, so compare against that.
        val before = everything(t)
        val file = ByteArrayOutputStream().also { BackupManager(t.db).export(password, it) }.toByteArray()

        // A new phone: an empty database. A wrong password changes nothing.
        val fresh = TestDb().also { others += it }
        assertFailsWith<BackupException.WrongPassword> { BackupManager(fresh.db).restore("wrong".toCharArray(), ByteArrayInputStream(file)) }
        assertEquals(0, fresh.db.expenses().count())
        assertEquals(0, fresh.db.alerts().count())

        BackupManager(fresh.db).restore(password, ByteArrayInputStream(file))
        val after = everything(fresh)
        assertEquals(before.size, after.size)
        for (i in before.indices) {
            if (i == 0) {
                // Everything matches except the note, whose typed card and phone numbers were masked.
                @Suppress("UNCHECKED_CAST") val e1 = before[0] as List<moneytrack.app.data.ExpenseEntity>
                @Suppress("UNCHECKED_CAST") val e2 = after[0] as List<moneytrack.app.data.ExpenseEntity>
                assertEquals(e1.map { it.copy(note = null) }, e2.map { it.copy(note = null) })
                assertEquals("card XX1111 used, call XX6655", e2.single { it.note != null }.note)
            } else assertEquals(before[i], after[i], "table $i")
        }

        // Restoring over existing data replaces it.
        t.repo.ingest(app("You paid ₹5 to Extra", at = T0.plusDays(1)))
        BackupManager(t.db).restore(password, ByteArrayInputStream(file))
        assertEquals(before[1], everything(t)[1])
        assertEquals((before[0] as List<*>).size, t.db.expenses().count())

        // Not a backup at all, or damaged.
        assertFailsWith<BackupException.NotABackup> { BackupManager(fresh.db).restore(password, ByteArrayInputStream("hello".toByteArray())) }
        val damaged = file.copyOf().also { it[it.size - 5] = (it[it.size - 5] + 1).toByte() }
        assertFailsWith<BackupException.WrongPassword> { BackupManager(fresh.db).restore(password, ByteArrayInputStream(damaged)) }
    }

    // 2. Masking in backup
    @Test fun theDecryptedBackupHoldsNoFullAccountCardOrPhoneNumber() = runBlocking {
        populate(t)
        val file = ByteArrayOutputStream().also { BackupManager(t.db).export(password, it) }.toByteArray()
        val json = String(GZIPInputStream(ByteArrayInputStream(BackupCrypto.decrypt(password, file))).readBytes())

        assertTrue("Fresh Mart" in json)
        for (secret in listOf("30012345671234", "4111111111111111", "4111 1111 1111 1111", "9876543210", "9988776655")) {
            assertFalse(secret in json, secret)
            assertFalse(secret in json.filter { it.isDigit() || it == '"' }.split('"').joinToString(" "), secret)
        }
        // In every field that holds message or user text, long digit runs are only reference numbers.
        val textFields = setOf("maskedText", "shop", "note", "before_shop", "before_note", "senderOrApp", "nickname", "name", "value", "last4", "accountLast4")
        val tables = org.json.JSONObject(json).getJSONObject("tables")
        for (table in tables.keys()) {
            val rows = tables.getJSONArray(table)
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                for (field in row.keys()) {
                    if (field !in textFields || row.isNull(field)) continue
                    val s = row.get(field).toString()
                    for (run in Regex("[0-9][0-9 -]{8,}[0-9]").findAll(s)) assertTrue(run.value.startsWith("4182"), "$table.$field: ${run.value} in $s")
                }
            }
        }
    }

    @Test fun homeIsRemindedWhenTheBackupIsOverAWeekOldWithNewExpenses() = runBlocking {
        var now = 1_800_000_000_000L
        val backups = BackupManager(t.db) { now }
        assertFalse(backups.needsReminder(), "nothing to back up yet")

        t.repo.ingest(app("You paid ₹450 to Fresh Mart"))
        assertTrue(backups.needsReminder(), "never backed up")

        backups.export(password, ByteArrayOutputStream())
        assertFalse(backups.needsReminder())
        now += 8L * 24 * 3600 * 1000
        assertFalse(backups.needsReminder(), "old, but nothing new since")
        t.repo.ingest(app("You paid ₹80 to Tea Stall", at = T0.plusHours(1)))
        assertTrue(backups.needsReminder())
        now -= 2L * 24 * 3600 * 1000
        assertFalse(backups.needsReminder(), "new expense, but backup only 6 days old")
    }

    @Test fun capturingContinuesWhileTheAppIsLocked() = runBlocking {
        t.setUpUser()
        val lock = AppLock(t.db.settings())
        lock.setEnabled(true)
        lock.onBackground()
        assertTrue(lock.locked.value)

        t.post(Packages.GOOGLE_PAY, "Payment successful", "You paid ₹450.00 to Fresh Mart")
        assertEquals(1, t.db.expenses().count())
        assertTrue(lock.locked.value)

        lock.unlocked()
        assertFalse(lock.locked.value)
        lock.setEnabled(false)
        lock.onBackground()
        lock.onForeground()
        assertFalse(lock.locked.value)
    }
}
