package spendwise.app.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import spendwise.app.security.DatabaseKey
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        ExpenseEntity::class, AlertEntity::class, AccountEntity::class, PaymentAppEntity::class,
        CategoryEntity::class, ShopRuleEntity::class, AlertFormatEntity::class, SavedPlaceEntity::class,
        StatementImportEntity::class, ScanPositionEntity::class, SettingEntity::class, ImportSnapshotEntity::class,
    ],
    version = 2,
    // 2 adds expense.areaName.
    autoMigrations = [AutoMigration(from = 1, to = 2)],
    exportSchema = true,
)
abstract class SpendWiseDatabase : RoomDatabase() {
    abstract fun expenses(): ExpenseDao
    abstract fun alerts(): AlertDao
    abstract fun settings(): SettingsDao

    companion object {
        const val NAME = "spendwise.db"

        init {
            System.loadLibrary("sqlcipher")
        }

        /** Opens the SQLCipher-encrypted database. Without the right [key] the file cannot be read. */
        fun open(context: Context, key: DatabaseKey, name: String = NAME): SpendWiseDatabase =
            Room.databaseBuilder(context.applicationContext, SpendWiseDatabase::class.java, name)
                .openHelperFactory(SupportOpenHelperFactory(key.passphrase()))
                .build()
    }
}
