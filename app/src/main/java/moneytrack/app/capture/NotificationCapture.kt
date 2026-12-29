package moneytrack.app.capture

import android.app.Notification
import android.os.Bundle
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import moneytrack.app.data.ExpenseRepository
import moneytrack.app.data.SaveResult
import moneytrack.app.data.SettingKeys
import moneytrack.app.data.SettingsDao
import moneytrack.app.data.splitSet
import moneytrack.engine.Channel
import moneytrack.engine.RawAlert

object Packages {
    const val GOOGLE_PAY = "com.google.android.apps.nbu.paisa.user"
    const val PAYTM = "net.one97.paytm"
    val paymentApps = setOf(GOOGLE_PAY, PAYTM)
}

/** Which apps' notifications are read, and as what. Everything else is ignored unseen. */
class CaptureSources(private val settings: SettingsDao) {
    suspend fun channelFor(packageName: String): Channel? {
        // Google Pay, Paytm and any bank app the user added are payment-app alerts, unless switched off.
        settings.paymentApps().firstOrNull { it.appName == packageName }?.let { return if (it.enabled) Channel.PAYMENT_APP else null }
        if (packageName in Packages.paymentApps) return Channel.PAYMENT_APP
        // SMS apps the user picked show bank SMS. The notification title is the SMS sender.
        if (packageName in splitSet(settings.setting(SettingKeys.SMS_APPS).orEmpty())) return Channel.SMS_NOTIFICATION
        return null
    }
}

/** Turns a posted notification into an alert and hands it to the repository. */
class NotificationCapture(
    private val repository: ExpenseRepository,
    private val sources: CaptureSources,
    /** Runs after the alert is safely saved, such as asking for the location once. */
    private val afterSave: suspend (SaveResult) -> Unit = {},
    /** Runs when an SMS app showed a message that could not be read, such as a hidden one. */
    private val unreadableSms: suspend () -> Unit = {},
) {
    suspend fun handle(packageName: String, key: String?, postTime: Long, notification: Notification): SaveResult? {
        // A group summary repeats the alerts inside it.
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        val channel = sources.channelFor(packageName) ?: return null
        val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(postTime), ZoneId.systemDefault())
        val alert = toAlert(channel, packageName, key, at, notification.extras)
        if (alert == null) {
            // Android 15 hides some SMS text from listeners ("Sensitive notification content hidden"),
            // so an SMS that cannot be read here is looked for in the inbox instead.
            if (channel == Channel.SMS_NOTIFICATION) unreadableSms()
            return null
        }
        return repository.ingest(alert).also { afterSave(it) }
    }

    companion object {
        fun toAlert(channel: Channel, packageName: String, key: String?, at: LocalDateTime, extras: Bundle): RawAlert? {
            val title = (extras.getCharSequence(Notification.EXTRA_TITLE_BIG) ?: extras.getCharSequence(Notification.EXTRA_TITLE))?.toString()?.trim()
            val messages = messages(extras)
            val texts = listOfNotNull(
                extras.getCharSequence(Notification.EXTRA_TEXT),
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
                extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString(" "),
            ).map { it.toString().trim() } + messages
            val longest = texts.filter { it.isNotBlank() }.maxByOrNull { it.length }

            return if (channel == Channel.SMS_NOTIFICATION) {
                // A saved contact's name in the title means a personal message. It is never read.
                if (title == null || !looksLikeSmsSender(title)) return null
                // An SMS conversation can hold older messages; the newest one is the alert.
                val body = messages.lastOrNull() ?: longest ?: return null
                RawAlert(channel, title, body, at, key)
            } else {
                // Payment apps split the alert between title and text, as in "City Cafe" / "received ₹150".
                val text = when {
                    longest == null -> title ?: return null
                    title.isNullOrBlank() || longest.contains(title) -> longest
                    else -> "$title $longest"
                }
                RawAlert(channel, packageName, text, at, key)
            }
        }

        private val smsHeader = Regex("(?:[A-Za-z]{2}-)?[A-Z0-9]{6}(?:-[PSTG])?")
        private val phoneNumber = Regex("\\+?[0-9 ()-]{8,}")

        /** A business SMS header such as AX-SBIINB-S, or an unsaved phone number. */
        fun looksLikeSmsSender(title: String): Boolean = smsHeader.matches(title) || phoneNumber.matches(title)

        private fun messages(extras: Bundle): List<String> =
            extras.getParcelableArray(Notification.EXTRA_MESSAGES, android.os.Parcelable::class.java).orEmpty()
                .mapNotNull { (it as? Bundle)?.getCharSequence("text")?.toString()?.trim() }
                .filter { it.isNotBlank() }
    }
}
