package moneytrack.app

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.work.Configuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import moneytrack.app.capture.CaptureSources
import moneytrack.app.capture.InboxSmsSource
import moneytrack.app.capture.MoneyTrackWorkerFactory
import moneytrack.app.capture.NotificationCapture
import moneytrack.app.capture.SmsHistoryWorker
import moneytrack.app.capture.SmsScanner
import moneytrack.app.data.BackupManager
import moneytrack.app.data.ExpenseRepository
import moneytrack.app.data.MoneyDatabase
import moneytrack.app.data.SettingKeys
import moneytrack.app.importer.StatementImporter
import moneytrack.app.location.PlaceNames
import moneytrack.app.location.PlaceTagger
import moneytrack.app.location.PlatformLocationSource
import moneytrack.app.location.PlatformPlaceLookup
import moneytrack.app.security.AppLock
import moneytrack.app.security.KeystoreDatabaseKey

class MoneyTrackApp : Application(), Configuration.Provider {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val database: MoneyDatabase by lazy { MoneyDatabase.open(this, KeystoreDatabaseKey(this)) }
    val repository: ExpenseRepository by lazy { ExpenseRepository(database) }
    val placeNames: PlaceNames by lazy { PlaceNames(repository, database.settings(), PlatformPlaceLookup(this)) }
    val placeTagger: PlaceTagger by lazy { PlaceTagger(repository, database.settings(), PlatformLocationSource(this), names = placeNames) }
    val capture: NotificationCapture by lazy { NotificationCapture(repository, CaptureSources(database.settings()), placeTagger::onSaved, ::scanNewSms) }
    val smsScanner: SmsScanner by lazy { SmsScanner(repository, database.settings(), InboxSmsSource(contentResolver)) }
    val backups: BackupManager by lazy { BackupManager(database) }
    val appLock: AppLock by lazy { AppLock(database.settings()) }
    val importer: StatementImporter by lazy { StatementImporter(repository, database.settings()) }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(MoneyTrackWorkerFactory({ smsScanner }, { database.settings() })).build()

    /**
     * Called when the app comes to the foreground. The first time, the whole inbox is read by a
     * WorkManager job that survives the app closing; after that only new SMS are read, right here.
     */
    fun scanSmsOnOpen() {
        if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) return
        scope.launch {
            val settings = database.settings()
            if (settings.setting(SettingKeys.SMS_HISTORY_DONE) != "true") {
                SmsHistoryWorker.enqueue(this@MoneyTrackApp, settings.setting(SettingKeys.SMS_SCAN_SINCE)?.toLongOrNull())
            } else scanNewSms()
        }
    }

    /** Called when the app comes to the foreground, to name places that could not be named before. */
    fun namePlacesOnOpen() {
        scope.launch { placeNames.fillMissing() }
    }

    /** Reads SMS that arrived since the last scan. Does nothing until the first full scan has finished. */
    suspend fun scanNewSms() {
        if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) return
        val settings = database.settings()
        if (settings.setting(SettingKeys.SMS_HISTORY_DONE) != "true") return
        runCatching { smsScanner.scan(settings.setting(SettingKeys.SMS_SCAN_SINCE)?.toLongOrNull()) }
    }
}
