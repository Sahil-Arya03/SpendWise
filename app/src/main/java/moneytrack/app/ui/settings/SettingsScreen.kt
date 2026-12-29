package moneytrack.app.ui.settings

import android.net.Uri
import android.provider.Telephony
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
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
import moneytrack.app.MoneyTrackApp
import moneytrack.app.capture.Packages
import moneytrack.app.data.AccountEntity
import moneytrack.app.data.CategoryEntity
import moneytrack.app.data.PaymentAppEntity
import moneytrack.app.data.SettingEntity
import moneytrack.app.data.SettingKeys
import moneytrack.app.data.splitSet
import moneytrack.app.importer.ImportPreview
import moneytrack.app.importer.LoadedStatement
import moneytrack.app.location.PlatformLocationSource
import moneytrack.app.security.AppLock
import moneytrack.app.ui.FormDialog
import moneytrack.app.ui.Heading
import moneytrack.app.ui.Picker
import moneytrack.app.ui.Row2
import moneytrack.app.ui.dateTime
import moneytrack.engine.Bank

class SettingsViewModel(private val app: MoneyTrackApp) : ViewModel() {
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


@Composable
fun SettingsScreen(app: MoneyTrackApp, runSetup: () -> Unit) {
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

    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()).testTag("settings")) {
        message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

        Heading("Payment apps")
        listOf(Packages.GOOGLE_PAY to "Google Pay", Packages.PAYTM to "Paytm").plus(
            apps.map { it.appName }.filterNot { it in Packages.paymentApps }.map { it to it },
        ).forEach { (pkg, label) ->
            val row = apps.firstOrNull { it.appName == pkg }
            val enabled = row?.enabled ?: (pkg in Packages.paymentApps)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f))
                Switch(enabled, { vm.setApp(pkg, it, row?.defaultAccountId) })
            }
            Picker("Default account", accounts, accounts.firstOrNull { it.id == row?.defaultAccountId }, ::accountName) { a -> vm.setApp(pkg, enabled, a?.id) }
        }
        OutlinedButton(onClick = { dialog = "bankApp" }) { Text("Add a bank app") }

        Heading("SMS apps")
        Text(if (smsApps.isEmpty()) "None chosen" else smsApps.joinToString())
        OutlinedButton(onClick = { Telephony.Sms.getDefaultSmsPackage(context)?.let { vm.setSmsApps(smsApps + it) } }) { Text("Use the default SMS app") }

        Heading("Accounts")
        accounts.forEach { Text(accountName(it) + " · ${it.type}") }
        OutlinedButton(onClick = { dialog = "account" }) { Text("Add account") }

        Heading("Categories")
        Text(categories.joinToString { it.name }.ifEmpty { "None yet" })
        OutlinedButton(onClick = { dialog = "category" }) { Text("Add category") }

        Heading("Saved places")
        places.forEach { Text("${it.name} · within ${it.radius.toInt()} m") }
        Row {
            OutlinedButton(onClick = { dialog = "placeHere" }) { Text("Save current place") }
            OutlinedButton(onClick = { dialog = "place" }) { Text("Enter a place") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Find area names automatically. Sends a payment's coordinates, and nothing else about it, to the phone's address lookup (usually Google).", Modifier.weight(1f))
            Switch(placeLookup, { vm.setPlaceLookup(it) }, modifier = Modifier.testTag("place-lookup"))
        }

        Heading("Statement import")
        Text("Google Pay PDF, or Paytm Excel (best) or PDF. The file is read and not kept.")
        OutlinedButton(onClick = {
            pickStatement.launch(arrayOf("application/pdf", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/octet-stream"))
        }) { Text("Import statement") }
        imports.forEach { i ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${i.app} · ${i.dateRange} · ${dateTime(i.importTime)}", Modifier.weight(1f))
                TextButton(onClick = { vm.undoImport(i.id) }) { Text("Undo") }
            }
        }

        Heading("Backup")
        Text("Last backup: ${lastBackup?.let { dateTime(it) } ?: "never"}")
        Row {
            OutlinedButton(onClick = { createBackup.launch("moneytrack-backup.mtbk") }) { Text("Back up") }
            OutlinedButton(onClick = { openBackup.launch(arrayOf("*/*")) }) { Text("Restore") }
        }

        Heading("App lock")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ask for fingerprint, face or screen lock", Modifier.weight(1f))
            val activity = context as? android.app.Activity
            Switch(lockEnabled, { vm.setLock(it) }, enabled = lockEnabled || (activity != null && AppLock.canLock(activity)))
        }

        OutlinedButton(onClick = runSetup, modifier = Modifier.padding(top = 16.dp)) { Text("Run setup again") }
    }

    pending?.let { (_, preview) ->
        AlertDialog(
            onDismissRequest = { vm.pending.value = null },
            title = { Text("${preview.app.label} statement") },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    if (preview.earlierImports.isNotEmpty()) Text("This file was imported before. Importing again adds nothing new.", color = MaterialTheme.colorScheme.error)
                    Row2("Rows", preview.rows.toString())
                    Row2("New", preview.new.toString())
                    Row2("Already saved", preview.alreadySaved.toString())
                    Row2("Needs review", preview.needsReview.toString())
                }
            },
            confirmButton = { TextButton(onClick = vm::commitImport) { Text("Import") } },
            dismissButton = { TextButton(onClick = { vm.pending.value = null }) { Text("Cancel") } },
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
