package moneytrack.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Values of [ExpenseEntity.status]. Only [CONFIRMED] counts toward totals. */
object ExpenseStatus {
    const val NEEDS_REVIEW = "needs_review"
    const val CONFIRMED = "confirmed"
    /** A deleted expense. The row stays so a later scan or import cannot bring it back. */
    const val REJECTED = "rejected"
}

/** Values of [ExpenseEntity.kind]. */
object ExpenseKind {
    const val EXPENSE = "expense"
    const val INCOME = "income"
    const val REFUND = "refund"
    const val OWN_TRANSFER = "own_transfer"
}

/** Values of [AlertEntity.source]. */
object AlertSource {
    const val PAYMENT_APP = "payment_app"
    const val SMS_NOTIFICATION = "sms_notification"
    const val SMS_INBOX = "sms_inbox"
    const val STATEMENT = "statement"
    const val MANUAL = "manual"
}

/** What became of an alert. Only [LINKED] alerts belong to an expense. */
object AlertDisposition {
    const val LINKED = "linked"
    /** Fraud score 60 or more. Listed under Suspicious Messages, never an expense. */
    const val SUSPICIOUS = "suspicious"
    /** Not a payment but names an amount, kept so a wrong decision can be found. */
    const val IGNORED = "ignored"
    /** Looks like a payment but could not be read. The user fills in the details. */
    const val UNREADABLE = "unreadable"
    /** Handled by the user in Review: marked genuine or dismissed. Kept so it is never stored again. */
    const val DISMISSED = "dismissed"
}

/** Field names recorded in [ExpenseEntity.editedFields]. A field the user edited is never overwritten. */
object EditableField {
    const val KIND = "kind"
    const val AMOUNT = "amountPaise"
    const val TIME = "time"
    const val SHOP = "shop"
    const val REFERENCE = "referenceNumber"
    const val ACCOUNT = "accountId"
    const val CATEGORY = "categoryId"
    const val PLACE = "placeId"
    const val NOTE = "note"
    const val STATUS = "status"
}

@Entity(
    tableName = "expense",
    indices = [Index("time"), Index("status"), Index("referenceNumber")],
)
data class ExpenseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val amountPaise: Long,
    /** Epoch milliseconds. */
    val time: Long,
    val shop: String?,
    val referenceNumber: String?,
    val accountId: Long?,
    val categoryId: Long?,
    val placeId: Long?,
    val latitude: Double?,
    val longitude: Double?,
    /** The street or area the phone's address lookup gave for the coordinates. A saved place's name wins over it. */
    val areaName: String? = null,
    val status: String,
    val note: String?,
    /** Comma-separated [EditableField] names. */
    val editedFields: String = "",
    // What the engine needs to match later alerts against this expense.
    val direction: String,
    val hasTime: Boolean,
    val dateWritten: Boolean,
    val bank: String?,
    val accountLast4: String?,
    /** Comma-separated engine ReviewReason names. */
    val reviewReasons: String = "",
    /** Comma-separated ids of expenses this one may duplicate or pair with. */
    val relatedIds: String = "",
) {
    val edited: Set<String> get() = splitSet(editedFields)
}

@Entity(
    tableName = "alert",
    indices = [Index("fingerprint", unique = true), Index("expenseId"), Index("importId"), Index("disposition")],
)
data class AlertEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val expenseId: Long?,
    /** An [AlertSource] value. */
    val source: String,
    val senderOrApp: String,
    /** Epoch milliseconds when the phone received it. */
    val time: Long,
    /** The only copy of the text that is ever saved: long numbers and link targets are hidden. */
    val maskedText: String,
    /** Hash of the original alert. Unique, so the same alert can never be stored twice. */
    val fingerprint: String,
    val formatId: Long?,
    val importId: Long?,
    val matchReason: String?,
    /** An [AlertDisposition] value. */
    val disposition: String,
    val notificationKey: String?,
    /** Comma-separated engine Signal names. */
    val fraudSignals: String = "",
    val fraudScore: Int = 0,
    val dropReason: String?,
    // What this alert alone said, so merged fields can be rebuilt by source precedence.
    val amountPaise: Long?,
    val direction: String?,
    val paymentKind: String?,
    val paymentTime: Long?,
    val hasTime: Boolean,
    val dateWritten: Boolean,
    val shop: String?,
    val bank: String?,
    val accountLast4: String?,
    val reference: String?,
)

@Entity(tableName = "account")
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** An engine Bank name: SBI, CANARA or OTHER. */
    val bank: String,
    val type: String,
    val last4: String,
    val nickname: String?,
)

@Entity(tableName = "payment_app")
data class PaymentAppEntity(
    /** The Android package name, such as net.one97.paytm. */
    @PrimaryKey val appName: String,
    val enabled: Boolean,
    val defaultAccountId: Long?,
)

@Entity(tableName = "category")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val icon: String?,
)

@Entity(tableName = "shop_rule")
data class ShopRuleEntity(
    @PrimaryKey val cleanedShopName: String,
    val categoryId: Long,
)

@Entity(tableName = "alert_format", indices = [Index("sender")])
data class AlertFormatEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sender: String,
    val pattern: String?,
    val isBuiltIn: Boolean,
    val timesConfirmed: Int,
)

@Entity(tableName = "saved_place")
data class SavedPlaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    /** Metres. */
    val radius: Double,
)

@Entity(tableName = "statement_import", indices = [Index("fileFingerprint")])
data class StatementImportEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val app: String,
    val fileFingerprint: String,
    val dateRange: String,
    val importTime: Long,
)

/** A single row holding how far the SMS inbox has been read. */
@Entity(tableName = "scan_position")
data class ScanPositionEntity(
    @PrimaryKey val id: Int = 0,
    /** The highest SMS inbox _id already read. */
    val lastSmsRead: Long,
)

/** Small user settings that have no table of their own, such as blocked senders. */
@Entity(tableName = "setting")
data class SettingEntity(
    @PrimaryKey val key: String,
    @ColumnInfo(name = "value") val value: String,
)

internal fun splitSet(csv: String): Set<String> = csv.split(',').filter { it.isNotBlank() }.toSet()
internal fun joinSet(values: Collection<Any>): String = values.map { it.toString() }.sorted().joinToString(",")

/** An expense as it was just before an import first changed it, so Undo Import can put it back. */
@Entity(tableName = "import_snapshot", primaryKeys = ["importId", "expenseId"])
data class ImportSnapshotEntity(
    val importId: Long,
    val expenseId: Long,
    @androidx.room.Embedded(prefix = "before_") val before: ExpenseEntity,
)
