package spendwise.app.data

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

sealed class BackupException(message: String) : Exception(message) {
    class WrongPassword : BackupException("The password is wrong, or the file has been changed.")
    class NotABackup : BackupException("This file is not a SpendWise backup.")
}

/** Password-based encryption for backup files: PBKDF2 to derive the key, then AES-256-GCM. */
object BackupCrypto {
    private val MAGIC = "SWBK1".toByteArray()
    /** Written before the app was renamed to SpendWise. The rest of the format is the same. */
    private val OLD_MAGIC = "MTBK1".toByteArray()
    private const val ITERATIONS = 210_000
    private const val SALT = 16
    private const val IV = 12

    fun encrypt(password: CharArray, plain: ByteArray): ByteArray {
        val salt = ByteArray(SALT).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt, ITERATIONS)) }
        val header = ByteBuffer.allocate(MAGIC.size + SALT + 4 + IV).put(MAGIC).put(salt).putInt(ITERATIONS).put(cipher.iv).array()
        cipher.updateAAD(header)
        return header + cipher.doFinal(plain)
    }

    fun decrypt(password: CharArray, data: ByteArray): ByteArray {
        val headerSize = MAGIC.size + SALT + 4 + IV
        val magic = data.copyOf(MAGIC.size)
        if (data.size <= headerSize || !(magic.contentEquals(MAGIC) || magic.contentEquals(OLD_MAGIC))) throw BackupException.NotABackup()
        val buf = ByteBuffer.wrap(data)
        buf.position(MAGIC.size)
        val salt = ByteArray(SALT).also { buf.get(it) }
        val iterations = buf.int
        val iv = ByteArray(IV).also { buf.get(it) }
        if (iterations !in 10_000..10_000_000) throw BackupException.NotABackup()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(128, iv))
            updateAAD(data, 0, headerSize)
        }
        return try {
            cipher.doFinal(data, headerSize, data.size - headerSize)
        } catch (e: AEADBadTagException) {
            throw BackupException.WrongPassword()
        }
    }

    private fun key(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}

/**
 * Exports and restores everything the app holds: expenses, masked alerts and settings. The database
 * never holds full account or card numbers, and free text is masked once more on the way out.
 */
class BackupManager(private val db: SpendWiseDatabase, private val now: () -> Long = System::currentTimeMillis) {
    private val settings = db.settings()

    suspend fun export(password: CharArray, out: OutputStream) {
        val payload = withContext(Dispatchers.IO) {
            db.withTransaction {
                JSONObject().put("version", FORMAT).put("createdAt", now()).put("tables", JSONObject().apply { TABLES.forEach { put(it, dump(it)) } })
            }
        }
        val zipped = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(payload.toString().toByteArray()) } }.toByteArray()
        withContext(Dispatchers.IO) { out.write(BackupCrypto.encrypt(password, zipped)); out.flush() }
        settings.putSetting(SettingEntity(LAST_BACKUP_AT, now().toString()))
        settings.putSetting(SettingEntity(LAST_BACKUP_EXPENSE_ID, (maxExpenseId() ?: 0L).toString()))
    }

    /** Replaces everything with the backup. A wrong password changes nothing. */
    suspend fun restore(password: CharArray, input: InputStream) {
        val payload = withContext(Dispatchers.IO) {
            val plain = BackupCrypto.decrypt(password, input.readBytes())
            val json = runCatching { GZIPInputStream(ByteArrayInputStream(plain)).use { it.readBytes() } }.getOrElse { throw BackupException.NotABackup() }
            runCatching { JSONObject(String(json)) }.getOrElse { throw BackupException.NotABackup() }
        }
        val tables = payload.optJSONObject("tables") ?: throw BackupException.NotABackup()
        db.withTransaction {
            val w = db.openHelper.writableDatabase
            TABLES.reversed().forEach { w.execSQL("DELETE FROM $it") }
            for (table in TABLES) {
                val rows = tables.optJSONArray(table) ?: continue
                for (i in 0 until rows.length()) w.insert(table, SQLiteDatabase.CONFLICT_REPLACE, values(rows.getJSONObject(i)))
            }
        }
        settings.putSetting(SettingEntity(LAST_BACKUP_AT, payload.getLong("createdAt").toString()))
        settings.putSetting(SettingEntity(LAST_BACKUP_EXPENSE_ID, (maxExpenseId() ?: 0L).toString()))
    }

    suspend fun lastBackupAt(): Long? = settings.setting(LAST_BACKUP_AT)?.toLongOrNull()

    /** True when the last backup is over 7 days old, or missing, and expenses were added since. */
    suspend fun needsReminder(): Boolean {
        val newest = maxExpenseId() ?: return false
        val last = lastBackupAt() ?: return true
        val backedUpTo = settings.setting(LAST_BACKUP_EXPENSE_ID)?.toLongOrNull() ?: 0L
        return now() - last > REMIND_AFTER && newest > backedUpTo
    }

    private suspend fun maxExpenseId(): Long? = withContext(Dispatchers.IO) {
        db.query("SELECT MAX(id) FROM expense", null).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
    }

    private fun dump(table: String): JSONArray = JSONArray().apply {
        db.query("SELECT * FROM $table", null).use { c ->
            while (c.moveToNext()) {
                val row = JSONObject()
                for (i in 0 until c.columnCount) row.put(c.getColumnName(i), value(c, i, table))
                put(row)
            }
        }
    }

    private fun value(c: Cursor, i: Int, table: String): Any = when (c.getType(i)) {
        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
        else -> c.getString(i).let { text -> if (c.getColumnName(i) in FREE_TEXT[table].orEmpty()) maskOnce(text, c, table) else text }
    }

    /** A last check that no long number leaves the phone, keeping the alert's own reference number. */
    private fun maskOnce(text: String, c: Cursor, table: String): String {
        val reference = if (table == "alert") c.getColumnIndex("reference").takeIf { it >= 0 && !c.isNull(it) }?.let(c::getString) else null
        return longNumber.replace(text) { m -> if (reference != null && m.value == reference) m.value else "XX" + m.value.filter(Char::isDigit).takeLast(4) }
    }

    private fun values(row: JSONObject): ContentValues = ContentValues().apply {
        for (key in row.keys()) when (val v = row.get(key)) {
            JSONObject.NULL -> putNull(key)
            is Int -> put(key, v.toLong())
            is Long -> put(key, v)
            is Double -> put(key, v)
            is Number -> put(key, v.toDouble())
            is Boolean -> put(key, if (v) 1L else 0L)
            else -> put(key, v.toString())
        }
    }

    companion object {
        const val FORMAT = 1
        const val LAST_BACKUP_AT = "last_backup_at"
        const val LAST_BACKUP_EXPENSE_ID = "last_backup_expense_id"
        const val REMIND_AFTER = 7L * 24 * 60 * 60 * 1000

        /** Parents before children, so a restore inserts in this order. */
        val TABLES = listOf(
            "account", "payment_app", "category", "shop_rule", "alert_format", "saved_place", "statement_import",
            "scan_position", "setting", "expense", "alert", "import_snapshot",
        )

        /** Text columns that could hold numbers a person typed or a message carried. */
        private val FREE_TEXT = mapOf(
            "alert" to setOf("maskedText", "shop"),
            "expense" to setOf("shop", "note"),
            "import_snapshot" to setOf("before_shop", "before_note"),
        )

        /** Nine or more digits: longer than any reference kept apart, as long as account and card numbers. */
        private val longNumber = Regex("(?<![0-9])[0-9](?:[ -]?[0-9]){8,}(?![0-9])")
    }
}
