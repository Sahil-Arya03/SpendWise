package spendwise.app.ui.setup

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.provider.Telephony
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.ZonedDateTime
import kotlinx.coroutines.launch
import spendwise.app.SpendWiseApp
import spendwise.app.data.SettingEntity
import spendwise.app.data.SettingKeys
import spendwise.app.ui.MainActivity
import spendwise.app.ui.components.BodyText
import spendwise.app.ui.components.CircleIconButton
import spendwise.app.ui.components.Headline
import spendwise.app.ui.components.PrimaryPill
import spendwise.app.ui.components.SecondaryPill
import spendwise.app.ui.components.SectionCard
import spendwise.app.ui.home.rememberTrackingStatus
import spendwise.app.ui.settings.SettingsScreen
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwIcons
import spendwise.app.ui.theme.SwShapes
import spendwise.app.ui.theme.SwSpace

private val titles = listOf("Privacy", "Notification access", "SMS", "Accounts", "Location", "App lock and backup")

private val headlines = listOf(
    "Every payment," to "listed for you.", "Catch payments" to "as they happen.", "Fill the gaps" to "from bank SMS.",
    "Add your" to "accounts and apps.", "Remember where" to "you paid.", "Lock it," to "back it up.",
)

/** Six steps, each of which can be skipped and done later from Settings. */
@Composable
fun SetupScreen(app: SpendWiseApp, done: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val finish: () -> Unit = {
        scope.launch {
            app.database.settings().putSetting(SettingEntity(MainActivity.SETUP_DONE, "true"))
            done()
        }
    }
    val next: () -> Unit = { if (step < titles.lastIndex) step++ else finish() }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = SwSpace.Edge, vertical = 12.dp).testTag("setup"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.padding(top = 8.dp).clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(titles.size) { i -> Box(Modifier.weight(1f).height(6.dp).clip(SwShapes.Pill).background(if (i <= step) SwColors.Ink else SwColors.Hairline)) }
        }
        Text("Step ${step + 1} of ${titles.size}: ${titles[step]}", style = MaterialTheme.typography.bodySmall, color = SwColors.Muted)
        Headline(headlines[step].first, headlines[step].second)
        // The Settings screen shown in steps 4 and 6 scrolls on its own; the other steps scroll here.
        val scroll = if (step == 3 || step == titles.lastIndex) Modifier else Modifier.verticalScroll(key(step) { rememberScrollState() })
        Column(Modifier.weight(1f).fillMaxWidth().then(scroll), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (step) {
                0 -> Privacy()
                1 -> NotificationAccess()
                2 -> Sms(app)
                3 -> SettingsScreen(app, runSetup = {}, embedded = true)
                4 -> Location()
                else -> LockAndBackup(app)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (step > 0) CircleIconButton(SwIcons.Back, "Back", { step-- })
            SecondaryPill("Skip", next, Modifier.weight(1f).testTag("skip"))
            PrimaryPill(if (step == titles.lastIndex) "Finish" else "Next", next, Modifier.weight(2f).testTag("next"))
        }
    }
}

@Composable
private fun Point(icon: ImageVector, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Box(Modifier.size(36.dp).clip(SwShapes.Pill).background(SwColors.Canvas), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(18.dp)) }
    Text(text, Modifier.weight(1f).padding(top = 6.dp), style = MaterialTheme.typography.bodyLarge)
}

/** Whether a permission is granted, as a dot and words. */
@Composable
private fun Granted(text: String, yes: Boolean) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Box(Modifier.size(8.dp).clip(SwShapes.Pill).background(if (yes) SwColors.Lime else SwColors.Orange))
    Text(text, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun Privacy() {
    BodyText("SpendWise reads payment alerts from Google Pay, Paytm and your bank's SMS to list your spending.")
    SectionCard(gap = 16.dp) {
        Point(SwIcons.Home, "Your payments stay on this phone. The app has no internet permission.")
        Point(SwIcons.Search, "To show area names, a payment's coordinates are sent to the phone's address lookup, usually Google. You can turn this off under Saved places in Settings.")
        Point(SwIcons.Receipt, "Only the parts of a message needed to show a payment are kept, with long numbers hidden.")
        Point(SwIcons.Shield, "OTPs and personal messages are never stored.")
        Point(SwIcons.Lock, "The data is encrypted with a key kept in the phone's secure hardware.")
    }
}

@Composable
private fun NotificationAccess() {
    val context = LocalContext.current
    val on = rememberTrackingStatus().notifications
    SectionCard {
        BodyText("Allow notification access so payments are recorded the moment Google Pay, Paytm or your bank alerts you.", color = SwColors.Ink)
        Granted("Access is ${if (on) "on" else "off"}.", on)
        PrimaryPill("Open notification access", { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }, Modifier.fillMaxWidth())
    }
    SectionCard("If Android blocks it") {
        BodyText("If Android says this is a restricted setting: open App info below, tap the ⋮ menu, choose \"Allow restricted settings\", then try again.")
        SecondaryPill("Open App info", {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        })
    }
}

@Composable
private fun Sms(app: SpendWiseApp) {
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
    val allowed = rememberTrackingStatus().sms
    SectionCard {
        BodyText("Reading SBI and Canara Bank SMS fills in payments the apps missed. Only bank SMS are read.", color = SwColors.Ink)
        Text("How far back to read: $months ${if (months == 1) "month" else "months"}", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 3, 6, 12).forEach { m ->
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(SwShapes.Pill).background(if (m == months) SwColors.Lime else SwColors.Canvas)
                        .selectable(m == months, role = Role.RadioButton) { months = m }.semantics { contentDescription = if (m == 1) "1 month" else "$m months" },
                    contentAlignment = Alignment.Center,
                ) { Text("$m", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleSmall) }
            }
        }
        PrimaryPill("Allow SMS and start reading", { ask.launch(Manifest.permission.READ_SMS) }, Modifier.fillMaxWidth())
        Granted("SMS: ${if (allowed) "allowed" else "not allowed"}", allowed)
    }
}

@Composable
private fun Location() {
    val whileUsing = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    val always = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val allowed = rememberTrackingStatus().location
    SectionCard {
        BodyText("With location on, each live payment is tagged with where it happened, asked once and right after the payment is saved.", color = SwColors.Ink)
        PrimaryPill("1. Allow while using the app", { whileUsing.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }, Modifier.fillMaxWidth())
        BodyText("Payments usually arrive while the app is closed, so Android also needs \"Allow all the time\".", color = SwColors.Ink)
        PrimaryPill("2. Allow all the time", { always.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }, Modifier.fillMaxWidth())
        Granted("Location: ${if (allowed) "allowed" else "not allowed"}", allowed)
    }
}

@Composable
private fun LockAndBackup(app: SpendWiseApp) {
    BodyText("Turn on the app lock and make your first backup in the App lock and Backup sections below.")
    BodyText("A backup is a file encrypted with a password you choose. Keep the password safe: without it the backup cannot be opened.")
    SettingsScreen(app, runSetup = {}, embedded = true)
}
