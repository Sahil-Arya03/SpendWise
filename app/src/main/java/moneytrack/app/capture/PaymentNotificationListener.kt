package moneytrack.app.capture

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import moneytrack.app.MoneyTrackApp

/** Reads payment notifications as they arrive. It keeps working while the app is locked. */
class PaymentNotificationListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val capture = (application as MoneyTrackApp).capture
        scope.launch {
            // Only the error type is logged, never the notification text.
            runCatching { capture.handle(sbn.packageName, sbn.key, sbn.postTime, sbn.notification) }
                .onFailure { android.util.Log.w("PaymentListener", "Could not record a notification: ${it::class.java.name}") }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
