package moneytrack.app

import android.app.Notification
import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import java.security.SecureRandom
import java.time.LocalDateTime
import java.util.UUID
import moneytrack.app.capture.CaptureSources
import moneytrack.app.capture.NotificationCapture
import moneytrack.app.data.AccountEntity
import moneytrack.app.data.AlertFormatEntity
import moneytrack.app.data.ExpenseRepository
import moneytrack.app.data.MoneyDatabase
import moneytrack.app.data.PaymentAppEntity
import moneytrack.app.data.SaveResult
import moneytrack.app.data.SettingEntity
import moneytrack.app.data.SettingKeys
import moneytrack.app.data.Times
import moneytrack.app.security.DatabaseKey
import moneytrack.engine.Channel
import moneytrack.engine.Direction
import moneytrack.engine.Kind
import moneytrack.engine.Payment
import moneytrack.engine.RawAlert
import moneytrack.engine.SavedAlert

/** All names, numbers and references here are invented. */
val T0: LocalDateTime = LocalDateTime.of(2026, 12, 28, 12, 0)
const val GPAY = "com.google.android.apps.nbu.paisa.user"
const val PAYTM = "net.one97.paytm"
const val SBI = "AX-SBIINB-S"
const val CANARA = "VM-CANBNK-S"

val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

fun sms(text: String, sender: String = SBI, at: LocalDateTime = T0, channel: Channel = Channel.SMS_INBOX) =
    RawAlert(channel, sender, text, at)

fun app(text: String, sender: String = GPAY, at: LocalDateTime = T0, key: String? = "k-${UUID.randomUUID()}") =
    RawAlert(Channel.PAYMENT_APP, sender, text, at, key)

fun sbiDebit(amount: String = "450.0", shop: String = "FRESH MART", ref: String = "418200000001", acct: String = "X1234", date: String = "28Dec26") =
    "Dear UPI user A/C $acct debited by $amount on date $date trf to $shop Refno $ref. If not u? call 1800111109. -SBI"

const val MESSAGES = "com.google.android.apps.messaging"

/** A real SQLCipher database under a random key, deleted after the test. */
class TestDb : AutoCloseable {
    val name = "test-${UUID.randomUUID()}.db"
    private val secret = ByteArray(32).also { SecureRandom().nextBytes(it) }
    val key = DatabaseKey { secret.copyOf() }
    val db: MoneyDatabase = MoneyDatabase.open(context, key, name)
    val repo = ExpenseRepository(db)
    val capture = NotificationCapture(repo, CaptureSources(db.settings()))

    /** What setup records: the user's SBI and Canara accounts, Canara's confirmed sender, and the SMS app. */
    suspend fun setUpUser(): TestDb = apply {
        val s = db.settings()
        val sbi = s.insertAccount(AccountEntity(bank = "SBI", type = "savings", last4 = "1234", nickname = "SBI"))
        s.insertAccount(AccountEntity(bank = "CANARA", type = "savings", last4 = "5678", nickname = "Canara"))
        s.insertAlertFormat(AlertFormatEntity(sender = "CANBNK", pattern = null, isBuiltIn = false, timesConfirmed = 3))
        s.upsertPaymentApp(PaymentAppEntity(GPAY, enabled = true, defaultAccountId = sbi))
        s.putSetting(SettingEntity(SettingKeys.SMS_APPS, MESSAGES))
    }

    /** Posts a notification through the same path the listener service uses. */
    suspend fun post(pkg: String, title: String?, text: String, at: LocalDateTime = T0, key: String = "n-${UUID.randomUUID()}"): SaveResult? =
        capture.handle(pkg, key, Times.millis(at), notification(title, text))

    override fun close() {
        db.close()
        context.deleteDatabase(name)
    }
}

fun notification(title: String?, text: String): Notification =
    Notification.Builder(context, "test").setSmallIcon(android.R.drawable.ic_dialog_info)
        .apply { if (title != null) setContentTitle(title) }
        .setContentText(text)
        .build()

fun statementRow(amountPaise: Long, shop: String?, reference: String?, at: LocalDateTime = T0) =
    Payment(amountPaise, Direction.OUT, Kind.EXPENSE, at.toLocalDate().atTime(12, 0), hasTime = false, shop = shop, reference = reference)

fun statementAlert(at: LocalDateTime = T0) = SavedAlert(Channel.STATEMENT, GPAY, "statement row", at)
