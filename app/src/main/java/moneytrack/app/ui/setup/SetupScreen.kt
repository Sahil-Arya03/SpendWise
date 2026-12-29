package moneytrack.app.ui.setup

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.provider.Telephony
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.time.ZonedDateTime
import kotlinx.coroutines.launch
import moneytrack.app.MoneyTrackApp
import moneytrack.app.data.SettingEntity
import moneytrack.app.data.SettingKeys
import moneytrack.app.ui.MainActivity
import moneytrack.app.ui.home.trackingStatus
import moneytrack.app.ui.settings.SettingsScreen

private val titles = listOf("Privacy", "Notification access", "SMS", "Accounts", "Location", "App lock and backup")

/** Six steps, each of which can be skipped and done later from Settings. */
@Composable
fun SetupScreen(app: MoneyTrackApp, done: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val finish: () -> Unit = {
        scope.launch {
            app.database.settings().putSetting(SettingEntity(MainActivity.SETUP_DONE, "true"))
            done()
        }
    }
    val next: () -> Unit = { if (step < titles.lastIndex) step++ else finish() }

    Column(Modifier.fillMaxSize().padding(16.dp).testTag("setup")) {
        Text("Step ${step + 1} of ${titles.size}: ${titles[step]}", style = MaterialTheme.typography.titleLarge)
        // Not scrollable itself: the Settings screen shown in steps 4 and 6 scrolls on its own.
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            when (step) {
                0 -> Privacy()
                1 -> NotificationAccess()
                2 -> Sms(app)
                3 -> SettingsScreen(app, runSetup = {})
                4 -> Location()
                else -> LockAndBackup(app)
            }
        }
        Row {
            if (step > 0) TextButton(onClick = { step-- }) { Text("Back") }
            TextButton(onClick = next, modifier = Modifier.testTag("skip")) { Text("Skip") }
            Button(onClick = next, modifier = Modifier.testTag("next")) { Text(if (step == titles.lastIndex) "Finish" else "Next") }
        }
    }
}

@Composable
private fun Privacy() {
    Text("Money Track reads payment alerts from Google Pay, Paytm and your bank's SMS to list your spending.")
    Text("• Your payments stay on this phone. The app has no internet permission.")
    Text("• To show area names, a payment's coordinates are sent to the phone's address lookup, usually Google. You can turn this off under Saved places in Settings.")
    Text("• Only the parts of a message needed to show a payment are kept, with long numbers hidden.")
    Text("• OTPs and personal messages are never stored.")
    Text("• The data is encrypted with a key kept in the phone's secure hardware.")
}

@Composable
private fun NotificationAccess() {
    val context = LocalContext.current
    Text("Allow notification access so payments are recorded the moment Google Pay, Paytm or your bank alerts you.")
    Text("Access is ${if (trackingStatus(context).notifications) "on" else "off"}.")
    Button(onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("Open notification access") }
    Text(
        "If Android says this is a restricted setting: open App info below, tap the ⋮ menu, choose \"Allow restricted settings\", then try again.",
        modifier = Modifier.padding(top = 12.dp),
    )
    OutlinedButton(onClick = {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }) { Text("Open App info") }
}

@Composable
private fun Sms(app: MoneyTrackApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var months by rememberSaveable { mutableIntStateOf(3) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scope.launch {
            val settings = app.database.settings()
            val since = ZonedDateTime.now().minusMonths(months.toLong()).toInstant().toEpochMilli()
            settings.putSetting(SettingEntity(SettingKeys.SMS_SCAN_SINCE, since.toString()))
            Telephony.Sms.getDefaultSmsPackage(context)?.let { settings.putSetting(SettingEntity(SettingKeys.SMS_APPS, it)) }
            app.scanSmsOnOpen()
        }
    }
    Text("Reading SBI and Canara Bank SMS fills in payments the apps missed. Only bank SMS are read.")
    Text("How far back to read: $months months")
    Row { listOf(1, 3, 6, 12).forEach { m -> TextButton(onClick = { months = m }) { Text(if (m == months) "[$m]" else "$m") } } }
    Button(onClick = { ask.launch(Manifest.permission.READ_SMS) }) { Text("Allow SMS and start reading") }
    Text("SMS: ${if (trackingStatus(context).sms) "allowed" else "not allowed"}")
}

@Composable
private fun Location() {
    val context = LocalContext.current
    val whileUsing = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    val always = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    Text("With location on, each live payment is tagged with where it happened, asked once and right after the payment is saved.")
    Button(onClick = { whileUsing.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }) { Text("1. Allow while using the app") }
    Text("Payments usually arrive while the app is closed, so Android also needs \"Allow all the time\".", modifier = Modifier.padding(top = 8.dp))
    Button(onClick = { always.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }) { Text("2. Allow all the time") }
    Text("Location: ${if (trackingStatus(context).location) "allowed" else "not allowed"}")
}

@Composable
private fun LockAndBackup(app: MoneyTrackApp) {
    Text("Turn on the app lock and make your first backup in the App lock and Backup sections below.")
    Text("A backup is a file encrypted with a password you choose. Keep the password safe: without it the backup cannot be opened.")
    SettingsScreen(app, runSetup = {})
}
