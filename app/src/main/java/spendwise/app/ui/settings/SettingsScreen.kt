package spendwise.app.ui.settings

import android.net.Uri
import android.provider.Telephony
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import spendwise.app.SpendWiseApp
import spendwise.app.capture.Packages
import spendwise.app.data.AccountEntity
import spendwise.app.data.CategoryEntity
import spendwise.app.data.PaymentAppEntity
import spendwise.app.data.SettingEntity
import spendwise.app.data.SettingKeys
import spendwise.app.data.splitSet
import spendwise.app.importer.ImportPreview
import spendwise.app.importer.LoadedStatement
import spendwise.app.location.PlatformLocationSource
import spendwise.app.security.AppLock
import spendwise.app.ui.FormDialog
import spendwise.app.ui.Picker
import spendwise.app.ui.Row2
import spendwise.app.ui.components.BodyText
import spendwise.app.ui.components.Headline
import spendwise.app.ui.components.InkSwitch
import spendwise.app.ui.components.PrimaryPill
import spendwise.app.ui.components.SecondaryPill
import spendwise.app.ui.components.SectionCard
import spendwise.app.ui.components.WarningLine
import spendwise.app.ui.dateTime
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwShapes
import spendwise.app.ui.theme.SwSpace
import spendwise.app.ui.theme.bottomSpace
import spendwise.app.ui.theme.categoryColor
import spendwise.engine.Bank

class SettingsViewModel(private val app: SpendWiseApp) : ViewModel() {
    private val settings = app.database.settings()
    private fun <T> Flow<T>.state(initial: T) = stateIn(viewModelScope, SharingStarted.Eagerly, initial)

    val accounts = settings.observeAccounts().state(emptyList())
    val apps = settings.observePaymentApps().state(emptyList())
    val categories = settings.observeCategories().state(emptyList())
    val places = settings.observePlaces().state(emptyList())
    val imports = settings.observeImports().state(emptyList())
    val smsApps = settings.observeSetting(SettingKeys.SMS_APPS).map { splitSet(it?.value.orEmpty()) }.state(emptySet())
    val placeLookup = settings.observeSetting(SettingKeys.PLACE_LOOKUP).map { it?.value != "false" }.state(true)
    val lockEnabled = settings.observeSetting(AppLock.KEY).map { it?.value == "true" }.state(false)
    val lastBackup = settings.observeSetting("last_backup_at").map { it?.value?.toLongOrNull() }.state(null)
    val message = MutableStateFlow<String?>(null)
    val pending = MutableStateFlow<Pair<LoadedStatement, ImportPreview>?>(null)

    private fun run(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: Exception) { message.value = e.message ?: e.toString() }
    }

    fun addAccount(bank: Bank, type: String, last4: String, nickname: String) = run {
        val digits = last4.filter(Char::isDigit).takeLast(4)
        require(digits.length >= 3) { "Enter the last 3 or 4 digits only." }
        settings.insertAccount(AccountEntity(bank = bank.name, type = type.ifBlank { "savings" }, last4 = digits, nickname = nickname.ifBlank { null }))
    }

    fun setApp(packageName: String, enabled: Boolean, defaultAccountId: Long?) = run { settings.upsertPaymentApp(PaymentAppEntity(packageName, enabled, defaultAccountId)) }
    fun setSmsApps(packages: Set<String>) = run { settings.putSetting(SettingEntity(SettingKeys.SMS_APPS, packages.sorted().joinToString(","))) }
    fun addCategory(name: String) = run { if (name.isNotBlank()) settings.insertCategory(CategoryEntity(name = name.trim(), icon = null)) }

    fun addPlace(name: String, lat: Double, lon: Double, radius: Double) = run {
        app.repository.savePlace(name, lat, lon, radius)
    }

    fun addPlaceHere(name: String, radius: Double) = run {
        val source = PlatformLocationSource(app)
        val fix = withTimeoutOrNull(20_000) { source.fresh() } ?: source.lastKnown() ?: error("No location available. Allow location access first.")
        app.repository.savePlace(name, fix.latitude, fix.longitude, radius)
    }

    fun pickStatement(uri: Uri) = run {
        val loaded = app.importer.load(app.contentResolver, uri)
        pending.value = loaded to app.importer.preview(loaded)
    }

    fun commitImport() = run {
        val (loaded, _) = pending.value ?: return@run
        pending.value = null
        val outcome = app.importer.commit(loaded)
        message.value = "Imported: ${outcome.new} new, ${outcome.alreadySaved} already saved, ${outcome.needsReview} to review."
    }

    fun undoImport(id: Long) = run { app.importer.undo(id); message.value = "Import undone." }

    fun backup(uri: Uri, password: String) = run {
        require(password.length >= 8) { "Use a password of at least 8 characters." }
        withContext(Dispatchers.IO) { app.contentResolver.openOutputStream(uri)!!.use { app.backups.export(password.toCharArray(), it) } }
        message.value = "Backup saved."
    }

    fun restore(uri: Uri, password: String) = run {
        withContext(Dispatchers.IO) { app.contentResolver.openInputStream(uri)!!.use { app.backups.restore(password.toCharArray(), it) } }
        message.value = "Backup restored."
    }

    fun setPlaceLookup(enabled: Boolean) = run {
        settings.putSetting(SettingEntity(SettingKeys.PLACE_LOOKUP, enabled.toString()))
        if (enabled) app.namePlacesOnOpen()
    }

    fun setLock(enabled: Boolean) = run { app.appLock.setEnabled(enabled) }
}

/** [embedded] is true inside setup, which has its own title and leaves its own room for the system bars. */
@Composable
fun SettingsScreen(app: SpendWiseApp, runSetup: () -> Unit, embedded: Boolean = false) {
    val vm: SettingsViewModel = viewModel { SettingsViewModel(app) }
    val context = LocalContext.current
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val places by vm.places.collectAsStateWithLifecycle()
    val imports by vm.imports.collectAsStateWithLifecycle()
    val smsApps by vm.smsApps.collectAsStateWithLifecycle()
    val placeLookup by vm.placeLookup.collectAsStateWithLifecycle()
    val lockEnabled by vm.lockEnabled.collectAsStateWithLifecycle()
    val lastBackup by vm.lastBackup.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<Uri?>(null) }

    val pickStatement = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::pickStatement) }
    val createBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> picked = uri; if (uri != null) dialog = "backup" }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> picked = uri; if (uri != null) dialog = "restore" }

    // Outside setup the scrolling area ends above the floating bar, so no control can end up under it.
    val frame = if (embedded) Modifier else Modifier.statusBarsPadding().padding(bottom = bottomSpace()).padding(horizontal = SwSpace.Edge)
    Column(
        Modifier.fillMaxSize().then(frame).verticalScroll(rememberScrollState()).padding(vertical = 12.dp).testTag("settings"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!embedded) {
            Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) { Text("Settings", style = MaterialTheme.typography.titleSmall) }
            Headline("Your data stays", "on this phone.", Modifier.padding(bottom = 8.dp))
        }
        message?.let { m ->
            Surface(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, shape = SwShapes.Card, color = SwColors.Lime) {
                Text(m, Modifier.padding(horizontal = 18.dp, vertical = 14.dp), style = MaterialTheme.typography.labelLarge, color = SwColors.Ink)
            }
        }

        SectionCard("Payment apps") {
            listOf(Packages.GOOGLE_PAY to "Google Pay", Packages.PAYTM to "Paytm").plus(
                apps.map { it.appName }.filterNot { it in Packages.paymentApps }.map { it to it },
            ).forEach { (pkg, label) ->
                val row = apps.firstOrNull { it.appName == pkg }
                val enabled = row?.enabled ?: (pkg in Packages.paymentApps)
                SwitchRow(label) { InkSwitch(enabled, { vm.setApp(pkg, it, row?.defaultAccountId) }, it) }
                Picker("Default account", accounts, accounts.firstOrNull { it.id == row?.defaultAccountId }, ::accountName) { a -> vm.setApp(pkg, enabled, a?.id) }
            }
            SecondaryPill("Add a bank app", { dialog = "bankApp" })
        }

        SectionCard("SMS apps") {
            BodyText(if (smsApps.isEmpty()) "None chosen" else smsApps.joinToString())
            SecondaryPill("Use the default SMS app", { Telephony.Sms.getDefaultSmsPackage(context)?.let { vm.setSmsApps(smsApps + it) } })
        }

        SectionCard("Accounts") {
            if (accounts.isEmpty()) BodyText("None yet")
            accounts.forEach { Row2(accountName(it), it.type) }
            SecondaryPill("Add account", { dialog = "account" })
        }

        SectionCard("Categories") {
            if (categories.isEmpty()) BodyText("None yet")
            else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { categories.forEach { CategoryTag(it) } }
            SecondaryPill("Add category", { dialog = "category" })
        }

        SectionCard("Saved places") {
            places.forEach { Row2(it.name, "within ${it.radius.toInt()} m") }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryPill("Save current place", { dialog = "placeHere" })
                SecondaryPill("Enter a place", { dialog = "place" })
            }
            SwitchRow("Find area names automatically", "Sends a payment's coordinates, and nothing else about it, to the phone's address lookup (usually Google).") {
                InkSwitch(placeLookup, { on -> vm.setPlaceLookup(on) }, it.testTag("place-lookup"))
            }
        }

        SectionCard("Statement import") {
            BodyText("Google Pay PDF, or Paytm Excel (best) or PDF. The file is read and not kept.")
            PrimaryPill("Import statement", {
                pickStatement.launch(arrayOf("application/pdf", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/octet-stream"))
            })
            imports.forEach { i ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BodyText("${i.app} · ${i.dateRange} · ${dateTime(i.importTime)}", Modifier.weight(1f), SwColors.Ink)
                    SecondaryPill("Undo", { vm.undoImport(i.id) })
                }
            }
        }

        SectionCard("Backup") {
            Row2("Last backup", lastBackup?.let { dateTime(it) } ?: "never")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryPill("Back up", { createBackup.launch("spendwise-backup.swbk") })
                SecondaryPill("Restore", { openBackup.launch(arrayOf("*/*")) })
            }
        }

        SectionCard("App lock") {
            val activity = context as? android.app.Activity
            SwitchRow("Ask for fingerprint, face or screen lock") {
                InkSwitch(lockEnabled, { on -> vm.setLock(on) }, it, enabled = lockEnabled || (activity != null && AppLock.canLock(activity)))
            }
        }

        // Pointless inside setup itself, where it did nothing.
        if (!embedded) TextButton(onClick = runSetup, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Run setup again", style = MaterialTheme.typography.labelLarge, color = SwColors.Ink)
        }
    }

    pending?.let { (_, preview) ->
        AlertDialog(
            onDismissRequest = { vm.pending.value = null }, shape = SwShapes.Dialog, containerColor = SwColors.Surface, titleContentColor = SwColors.Ink,
            title = { Text("${preview.app.label} statement", style = MaterialTheme.typography.headlineSmall) },
            text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (preview.earlierImports.isNotEmpty()) WarningLine("This file was imported before. Importing again adds nothing new.")
                    Row2("Rows", preview.rows.toString())
                    Row2("New", preview.new.toString())
                    Row2("Already saved", preview.alreadySaved.toString())
                    Row2("Needs review", preview.needsReview.toString())
                }
            },
            confirmButton = { PrimaryPill("Import", { vm.commitImport() }) },
            dismissButton = { TextButton(onClick = { vm.pending.value = null }) { Text("Cancel", style = MaterialTheme.typography.labelLarge, color = SwColors.Ink) } },
        )
    }

    when (dialog) {
        "account" -> FormDialog("Add account", listOf("Bank (SBI, Canara or other)" to "SBI", "Type" to "savings", "Last 4 digits" to "", "Nickname" to ""), onDismiss = { dialog = null }) { (bank, type, last4, nick) ->
            vm.addAccount(Bank.entries.firstOrNull { bank.trim().uppercase().startsWith(it.name) } ?: Bank.OTHER, type, last4, nick); dialog = null
        }
        "bankApp" -> FormDialog("Add bank app", listOf("App package name" to ""), onDismiss = { dialog = null }) { (pkg) ->
            if (pkg.isNotBlank()) vm.setApp(pkg.trim(), true, null); dialog = null
        }
        "category" -> FormDialog("Add category", listOf("Name" to ""), onDismiss = { dialog = null }) { (name) -> vm.addCategory(name); dialog = null }
        "placeHere" -> FormDialog("Save current place", listOf("Name" to "", "Radius (m)" to "100"), onDismiss = { dialog = null }) { (name, r) ->
            vm.addPlaceHere(name, r.toDoubleOrNull() ?: 100.0); dialog = null
        }
        "place" -> FormDialog("Enter a place", listOf("Name" to "", "Latitude" to "", "Longitude" to "", "Radius (m)" to "100"), onDismiss = { dialog = null }) { (name, lat, lon, r) ->
            val la = lat.toDoubleOrNull(); val lo = lon.toDoubleOrNull()
            if (la != null && lo != null) vm.addPlace(name, la, lo, r.toDoubleOrNull() ?: 100.0); dialog = null
        }
        "backup" -> FormDialog("Backup password", listOf("Password" to "", "Repeat password" to ""), confirm = "Back up", password = setOf(0, 1), onDismiss = { dialog = null }) { (p1, p2) ->
            if (p1 == p2) picked?.let { vm.backup(it, p1) } else vm.message.value = "The passwords do not match."; dialog = null
        }
        "restore" -> FormDialog("Restore backup", listOf("Password" to ""), confirm = "Restore", password = setOf(0), onDismiss = { dialog = null }) { (p) ->
            picked?.let { vm.restore(it, p) }; dialog = null
        }
    }
}

fun accountName(a: AccountEntity) = a.nickname ?: "${a.bank} XX${a.last4}"

/** A label, an optional explanation, and a switch that a screen reader reads out with the label. */
@Composable
private fun SwitchRow(label: String, detail: String? = null, switch: @Composable (Modifier) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            if (detail != null) BodyText(detail)
        }
        switch(Modifier.semantics { contentDescription = label })
    }

@Composable
private fun CategoryTag(c: CategoryEntity) = Row(
    Modifier.clip(SwShapes.Pill).background(SwColors.Track).padding(horizontal = 14.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    Box(Modifier.size(8.dp).clip(SwShapes.Pill).background(categoryColor(c.id)))
    Text(c.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
