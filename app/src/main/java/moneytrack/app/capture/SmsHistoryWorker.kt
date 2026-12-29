package moneytrack.app.capture

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlin.coroutines.cancellation.CancellationException
import moneytrack.app.data.SettingEntity
import moneytrack.app.data.SettingKeys
import moneytrack.app.data.SettingsDao

/**
 * The first, large read of the SMS inbox. WorkManager runs it again if the app is closed or the
 * phone restarts part way, and the scan carries on from the saved position. It runs once, never on
 * a timer.
 */
class SmsHistoryWorker(
    context: Context,
    params: WorkerParameters,
    private val scanner: SmsScanner,
    private val settings: SettingsDao,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        val since = inputData.getLong(KEY_SINCE, 0L).takeIf { it > 0 }
        val summary = scanner.scan(since, shouldStop = { isStopped })
        if (summary.stopped) Result.retry()
        else {
            settings.putSetting(SettingEntity(SettingKeys.SMS_HISTORY_DONE, "true"))
            Result.success()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.retry()
    }

    companion object {
        const val NAME = "sms-history-scan"
        const val KEY_SINCE = "since"

        /** Starts the history scan unless it is already queued or running. */
        fun enqueue(context: Context, since: Long?) {
            val request = OneTimeWorkRequestBuilder<SmsHistoryWorker>().setInputData(workDataOf(KEY_SINCE to (since ?: 0L))).build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}

class MoneyTrackWorkerFactory(
    private val scanner: () -> SmsScanner,
    private val settings: () -> SettingsDao,
) : WorkerFactory() {
    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker? =
        when (workerClassName) {
            SmsHistoryWorker::class.java.name -> SmsHistoryWorker(appContext, workerParameters, scanner(), settings())
            else -> null
        }
}
