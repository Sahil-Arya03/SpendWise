package moneytrack.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ExpenseDao {
    @Insert
    suspend fun insert(expense: ExpenseEntity): Long

    @Update
    suspend fun update(expense: ExpenseEntity)

    @Query("SELECT * FROM expense WHERE id = :id")
    suspend fun get(id: Long): ExpenseEntity?

    @Query("SELECT * FROM expense WHERE id = :id")
    fun observe(id: Long): Flow<ExpenseEntity?>

    /** Expenses the engine compares a new alert with, rejected ones included so they stay rejected. */
    @Query("SELECT * FROM expense WHERE time BETWEEN :from AND :to OR (referenceNumber IS NOT NULL AND referenceNumber = :reference COLLATE NOCASE)")
    suspend fun near(from: Long, to: Long, reference: String?): List<ExpenseEntity>

    @Query("SELECT * FROM expense WHERE time >= :from AND time < :to AND status != 'rejected' ORDER BY time DESC")
    fun observeBetween(from: Long, to: Long): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expense WHERE status != 'rejected' ORDER BY time DESC")
    fun observeActive(): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expense WHERE status = :status ORDER BY time DESC")
    fun observeByStatus(status: String): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expense ORDER BY time DESC")
    suspend fun all(): List<ExpenseEntity>

    @Query("SELECT COUNT(*) FROM expense")
    suspend fun count(): Int

    @Query("SELECT id FROM expense WHERE latitude IS NOT NULL AND placeId IS NULL AND areaName IS NULL AND status != 'rejected' ORDER BY time DESC")
    suspend fun withoutPlaceName(): List<Long>

    /** The area name already found for a spot within about 20 metres. */
    @Query("SELECT areaName FROM expense WHERE areaName IS NOT NULL AND ABS(latitude - :latitude) < 0.0002 AND ABS(longitude - :longitude) < 0.0002 LIMIT 1")
    suspend fun knownArea(latitude: Double, longitude: Double): String?

    @Query("UPDATE expense SET areaName = :name WHERE id = :id")
    suspend fun setArea(id: Long, name: String)

    /** Only Undo Import removes rows, and only rows that import created. A user's delete is a rejection. */
    @Query("DELETE FROM expense WHERE id = :id")
    suspend fun deleteImported(id: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun snapshot(snapshot: ImportSnapshotEntity): Long

    @Query("SELECT * FROM import_snapshot WHERE importId = :importId")
    suspend fun snapshotsOf(importId: Long): List<ImportSnapshotEntity>

    @Query("DELETE FROM import_snapshot WHERE importId = :importId")
    suspend fun deleteSnapshots(importId: Long)
}

@Dao
interface AlertDao {
    /** Returns -1 when an alert with the same fingerprint is already saved. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(alert: AlertEntity): Long

    @Update
    suspend fun update(alert: AlertEntity)

    @Query("SELECT * FROM alert WHERE id = :id")
    suspend fun get(id: Long): AlertEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM alert WHERE fingerprint = :fingerprint)")
    suspend fun exists(fingerprint: String): Boolean

    @Query("SELECT * FROM alert WHERE expenseId IN (:expenseIds) AND disposition = 'linked' ORDER BY time")
    suspend fun linkedTo(expenseIds: List<Long>): List<AlertEntity>

    @Query("SELECT * FROM alert WHERE expenseId = :expenseId ORDER BY time")
    fun observeLinked(expenseId: Long): Flow<List<AlertEntity>>

    @Query("SELECT * FROM alert WHERE disposition = :disposition ORDER BY time DESC")
    fun observeByDisposition(disposition: String): Flow<List<AlertEntity>>

    @Query("SELECT * FROM alert ORDER BY id")
    suspend fun all(): List<AlertEntity>

    @Query("SELECT COUNT(*) FROM alert")
    suspend fun count(): Int

    @Query("SELECT * FROM alert WHERE importId = :importId")
    suspend fun ofImport(importId: Long): List<AlertEntity>

    @Query("DELETE FROM alert WHERE importId = :importId")
    suspend fun deleteImport(importId: Long)
}

@Dao
interface SettingsDao {
    @Query("SELECT * FROM account") suspend fun accounts(): List<AccountEntity>
    @Query("SELECT * FROM account") fun observeAccounts(): Flow<List<AccountEntity>>
    @Insert suspend fun insertAccount(account: AccountEntity): Long
    @Update suspend fun updateAccount(account: AccountEntity)

    @Query("SELECT * FROM payment_app") suspend fun paymentApps(): List<PaymentAppEntity>
    @Query("SELECT * FROM payment_app ORDER BY appName") fun observePaymentApps(): Flow<List<PaymentAppEntity>>
    @Upsert suspend fun upsertPaymentApp(app: PaymentAppEntity)

    @Query("SELECT * FROM category ORDER BY name") suspend fun categories(): List<CategoryEntity>
    @Query("SELECT * FROM category ORDER BY name") fun observeCategories(): Flow<List<CategoryEntity>>
    @Insert suspend fun insertCategory(category: CategoryEntity): Long

    @Query("SELECT * FROM shop_rule WHERE cleanedShopName = :name") suspend fun shopRule(name: String): ShopRuleEntity?
    @Upsert suspend fun upsertShopRule(rule: ShopRuleEntity)

    @Query("SELECT * FROM alert_format") suspend fun alertFormats(): List<AlertFormatEntity>
    @Insert suspend fun insertAlertFormat(format: AlertFormatEntity): Long
    @Update suspend fun updateAlertFormat(format: AlertFormatEntity)

    @Query("SELECT * FROM saved_place") suspend fun places(): List<SavedPlaceEntity>
    @Insert suspend fun insertPlace(place: SavedPlaceEntity): Long
    @Query("UPDATE saved_place SET name = :name WHERE id = :id") suspend fun renamePlace(id: Long, name: String)
    @Query("SELECT * FROM saved_place ORDER BY name") fun observePlaces(): Flow<List<SavedPlaceEntity>>
    @Query("SELECT * FROM alert_format ORDER BY sender") fun observeAlertFormats(): Flow<List<AlertFormatEntity>>
    @Query("SELECT * FROM setting WHERE `key` = :key") fun observeSetting(key: String): Flow<SettingEntity?>

    @Query("SELECT * FROM statement_import WHERE fileFingerprint = :fingerprint") suspend fun importsOf(fingerprint: String): List<StatementImportEntity>
    @Insert suspend fun insertImport(import: StatementImportEntity): Long
    @Query("SELECT * FROM statement_import ORDER BY importTime DESC") fun observeImports(): Flow<List<StatementImportEntity>>
    @Query("DELETE FROM statement_import WHERE id = :id") suspend fun deleteImport(id: Long)

    @Query("SELECT lastSmsRead FROM scan_position WHERE id = 0") suspend fun lastSmsRead(): Long?
    @Upsert suspend fun setScanPosition(position: ScanPositionEntity)

    /** Moves the scan position forward only, so two scans running close together never move it back. */
    @Query("INSERT OR REPLACE INTO scan_position (id, lastSmsRead) VALUES (0, MAX(:smsId, COALESCE((SELECT lastSmsRead FROM scan_position WHERE id = 0), 0)))")
    suspend fun advanceScan(smsId: Long)

    @Query("SELECT value FROM setting WHERE `key` = :key") suspend fun setting(key: String): String?
    @Query("SELECT * FROM setting ORDER BY `key`") suspend fun allSettings(): List<SettingEntity>
    @Upsert suspend fun putSetting(setting: SettingEntity)
}
