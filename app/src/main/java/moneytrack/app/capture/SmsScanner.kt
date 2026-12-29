package moneytrack.app.capture

import android.content.ContentResolver
import android.provider.Telephony
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moneytrack.app.data.ExpenseRepository
import moneytrack.app.data.SaveResult
import moneytrack.app.data.SettingsDao
import moneytrack.engine.Channel
import moneytrack.engine.RawAlert

/** One inbox SMS. [id] is the inbox row id, which only grows. */
data class Sms(val id: Long, val address: String, val body: String, val date: Long)

/** Reads inbox SMS with an id above [lastId], oldest first. */
fun interface SmsSource {
    fun after(lastId: Long, limit: Int): List<Sms>
}

class InboxSmsSource(private val resolver: ContentResolver) : SmsSource {
    override fun after(lastId: Long, limit: Int): List<Sms> {
        val columns = arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE)
        return resolver.query(Telephony.Sms.Inbox.CONTENT_URI, columns, "${Telephony.Sms._ID} > ?", arrayOf(lastId.toString()), "${Telephony.Sms._ID} ASC")
            ?.use { c ->
                buildList {
                    while (size < limit && c.moveToNext()) add(Sms(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty(), c.getLong(3)))
                }
            }.orEmpty()
    }
}

data class ScanSummary(val read: Int, val saved: Int, val stopped: Boolean)

/**
 * Reads SBI and Canara Bank SMS from the inbox into the repository. [scan_position] moves forward
 * after every message, and every alert has a unique fingerprint, so an interrupted scan picks up
 * where it stopped and a message read twice is never saved twice.
 */
class SmsScanner(
    private val repository: ExpenseRepository,
    private val settings: SettingsDao,
    private val source: SmsSource,
) {
    private val lock = Mutex()

    /** Messages older than [since] (epoch ms) are passed over but still count as read. */
    suspend fun scan(since: Long? = null, batchSize: Int = 200, shouldStop: () -> Boolean = { false }): ScanSummary =
        lock.withLock { scanLocked(since, batchSize, shouldStop) }

    private suspend fun scanLocked(since: Long?, batchSize: Int, shouldStop: () -> Boolean): ScanSummary {
        var position = settings.lastSmsRead() ?: 0L
        var read = 0
        var saved = 0
        val formats = settings.alertFormats().map { it.sender.uppercase() }.toSet()
        while (true) {
            val batch = withContext(Dispatchers.IO) { source.after(position, batchSize) }
            if (batch.isEmpty()) return ScanSummary(read, saved, stopped = false)
            for (sms in batch) {
                if (shouldStop()) return ScanSummary(read, saved, stopped = true)
                if ((since == null || sms.date >= since) && isBankSender(sms.address, formats)) {
                    val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(sms.date), ZoneId.systemDefault())
                    val result = repository.ingest(RawAlert(Channel.SMS_INBOX, sms.address, sms.body, at))
                    if (result !is SaveResult.Duplicate && result !is SaveResult.Repeat) saved++
                }
                position = sms.id
                settings.advanceScan(sms.id)
                read++
            }
        }
    }

    companion object {
        private val header = Regex("(?:[A-Za-z]{2}-)?([A-Za-z0-9]{3,11})(?:-[PSTG])?")

        /**
         * SBI and Canara Bank headers, and senders the user confirmed. Look-alikes such as SBI1NB
         * are read too, so the fraud check can list them as suspicious.
         */
        fun isBankSender(address: String, confirmed: Set<String> = emptySet()): Boolean {
            val core = header.matchEntire(address.trim())?.groupValues?.get(1)?.uppercase() ?: return false
            return core.startsWith("SBI") || core.startsWith("CAN") || core in confirmed
        }
    }
}
