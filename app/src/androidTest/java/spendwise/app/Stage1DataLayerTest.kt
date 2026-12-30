package spendwise.app

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.security.SecureRandom
import java.time.YearMonth
import java.util.UUID
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import spendwise.app.data.CategoryEntity
import spendwise.app.data.EditableField
import spendwise.app.data.ExpenseRepository
import spendwise.app.data.ExpenseStatus
import spendwise.app.data.SpendWiseDatabase
import spendwise.app.data.SaveResult
import spendwise.app.security.DatabaseKey
import spendwise.app.security.KeystoreDatabaseKey
import spendwise.engine.Channel
import spendwise.engine.Direction
import spendwise.engine.Kind
import spendwise.engine.Payment
import spendwise.engine.SavedAlert
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Stage1DataLayerTest {
    private val t = TestDb()
    private val repo get() = t.repo

    @After fun tearDown() = t.close()

    // 1. Encryption & persistence
    @Test fun keystoreKeyEncryptsTheDatabaseAndNothingElseOpensIt() = runBlocking {
        val id = UUID.randomUUID()
        val name = "enc-$id.db"
        val keyFile = "enc-$id.key"
        val key = KeystoreDatabaseKey(context, alias = "test.wrap.$id", fileName = keyFile)
        val passphrase = key.passphrase()
        try {
            SpendWiseDatabase.open(context, key, name).also { db ->
                assertIs<SaveResult.Created>(ExpenseRepository(db).ingest(app("You paid ₹450 to Fresh Mart")))
                db.close()
            }

            // The key on disk is wrapped by Keystore, so it is not the passphrase itself.
            val stored = File(context.noBackupFilesDir, keyFile).readBytes()
            assertFalse(stored.toList().windowed(passphrase.size).any { it == passphrase.toList() })
            // A fresh instance unwraps the same key through Keystore.
            assertContentEquals(passphrase, KeystoreDatabaseKey(context, alias = "test.wrap.$id", fileName = keyFile).passphrase())

            // The same key opens it again with the data intact.
            SpendWiseDatabase.open(context, KeystoreDatabaseKey(context, alias = "test.wrap.$id", fileName = keyFile), name).also { db ->
                assertEquals(1, db.expenses().count())
                assertEquals(1, db.alerts().count())
                assertEquals("Fresh Mart", db.expenses().all().single().shop)
                db.close()
            }

            // A wrong key cannot read it.
            val wrong = ByteArray(32).also { SecureRandom().nextBytes(it) }
            SpendWiseDatabase.open(context, DatabaseKey { wrong.copyOf() }, name).also { db ->
                assertFails { db.expenses().count() }
                db.close()
            }

            // Plain Android SQLite cannot read it either.
            val path = context.getDatabasePath(name)
            assertFails {
                SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY).use { it.rawQuery("SELECT * FROM expense", null).use { c -> c.count } }
            }

            // No plaintext header or content in the file.
            val bytes = String(path.readBytes(), Charsets.ISO_8859_1)
            assertFalse(bytes.startsWith("SQLite format 3"))
            assertFalse(bytes.contains("Fresh Mart"))
        } finally {
            context.deleteDatabase(name)
            File(context.noBackupFilesDir, keyFile).delete()
        }
    }

    // 2. Duplicate alert guard
    @Test fun sameFingerprintIsStoredOnce() = runBlocking {
        val alert = app("You paid ₹450 to Fresh Mart", key = "same")
        assertIs<SaveResult.Created>(repo.ingest(alert))
        assertEquals(SaveResult.Duplicate, repo.ingest(alert))

        // The unique index also refuses a direct insert of the same fingerprint.
        val row = t.db.alerts().all().single()
        assertEquals(-1L, t.db.alerts().insert(row.copy(id = 0)))

        assertEquals(1, t.db.alerts().count())
        assertEquals(1, t.db.expenses().count())
    }

    // 3. Deleted expense guard
    @Test fun rejectedExpenseStaysRejected() = runBlocking {
        val id = assertIs<SaveResult.Created>(repo.ingest(app("You paid ₹450 to Fresh Mart"))).expenseId
        repo.reject(id)

        // The bank SMS and the statement row for the same payment arrive later.
        assertEquals(SaveResult.Repeat(id), repo.ingest(sms(sbiDebit(), at = T0.plusMinutes(2))))
        val row = Payment(45000, Direction.OUT, Kind.EXPENSE, T0.toLocalDate().atTime(12, 0), hasTime = false, shop = "Fresh Mart", reference = "418200000001")
        assertEquals(SaveResult.Repeat(id), repo.ingestRow(row, SavedAlert(Channel.STATEMENT, GPAY, "statement row", T0), "row-1"))

        assertEquals(1, t.db.expenses().count())
        assertEquals(ExpenseStatus.REJECTED, repo.expense(id)!!.status)
        assertEquals(0L, repo.observeTotals(YearMonth.from(T0)).first().spentPaise)
    }

    // 4. User edit precedence
    @Test fun userEditedShopAndCategorySurviveALaterAlert() = runBlocking {
        val groceries = t.db.settings().insertCategory(CategoryEntity(name = "Groceries", icon = null))
        val id = assertIs<SaveResult.Created>(repo.ingest(sms(sbiDebit()))).expenseId
        assertEquals("FRESH MART", repo.expense(id)!!.shop)

        repo.edit(id) { it.copy(shop = "Corner Grocer", categoryId = groceries) }
        // A payment app normally names the shop best, but the user's choice wins.
        assertEquals(SaveResult.Merged(id), repo.ingest(app("You paid ₹450 to Fresh Mart", at = T0.plusMinutes(1))))

        val e = repo.expense(id)!!
        assertEquals("Corner Grocer", e.shop)
        assertEquals(groceries, e.categoryId)
        assertTrue(EditableField.SHOP in e.edited && EditableField.CATEGORY in e.edited)
        assertEquals("1234", e.accountLast4)
        assertEquals(2, t.db.alerts().count())
    }

    @Test fun withoutEditsSourcesFollowPrecedenceInAnyOrder() = runBlocking {
        for (smsFirst in listOf(true, false)) {
            TestDb().use { d ->
                val gpay = app("You paid ₹450 to Fresh Mart", at = T0.plusMinutes(if (smsFirst) 1 else 0))
                val bank = sms(sbiDebit(), at = T0.plusMinutes(if (smsFirst) 0 else 1))
                val first = d.repo.ingest(if (smsFirst) bank else gpay)
                d.repo.ingest(if (smsFirst) gpay else bank)
                val e = assertNotNull(d.repo.expense(first.expenseId!!))
                assertEquals(1, d.db.expenses().count())
                assertEquals("Fresh Mart", e.shop, "shop, smsFirst=$smsFirst")
                assertEquals("1234", e.accountLast4, "account, smsFirst=$smsFirst")
                assertEquals("418200000001", e.referenceNumber)
                assertEquals(spendwise.app.data.Times.millis(T0), e.time, "earliest time, smsFirst=$smsFirst")
                assertEquals(ExpenseStatus.CONFIRMED, e.status)
            }
        }
    }

    @Test fun statementNamesTheShopBetterThanBankSms() = runBlocking {
        val id = repo.ingest(sms(sbiDebit())).expenseId!!
        val row = Payment(45000, Direction.OUT, Kind.EXPENSE, T0.toLocalDate().atTime(12, 0), hasTime = false, shop = "Fresh Mart Retail", reference = "418200000001")
        assertEquals(SaveResult.Merged(id), repo.ingestRow(row, SavedAlert(Channel.STATEMENT, GPAY, "statement row", T0), "row-1"))
        assertEquals("Fresh Mart Retail", repo.expense(id)!!.shop)
        assertEquals("1234", repo.expense(id)!!.accountLast4)
    }

    @Test fun onlyConfirmedExpensesCountTowardTotals() = runBlocking {
        repo.ingest(app("You paid ₹450 to Fresh Mart"))
        // Money received waits for a second source.
        val inId = repo.ingest(app("Ramesh K paid you ₹1,000", at = T0.plusHours(1))).expenseId!!
        val outId = repo.ingest(app("You paid ₹200 to Book House", at = T0.plusHours(2))).expenseId!!
        repo.reject(outId)

        val totals = repo.observeTotals(YearMonth.from(T0)).first()
        assertEquals(45000L, totals.spentPaise)
        assertEquals(ExpenseStatus.NEEDS_REVIEW, repo.expense(inId)!!.status)
        assertEquals(1, totals.waitingCount)
    }
}
