package spendwise.app.data

import androidx.room.withTransaction
import java.time.Duration
import java.time.LocalDateTime
import java.time.YearMonth
import java.util.UUID
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import spendwise.app.location.Places
import spendwise.engine.Bank
import spendwise.engine.Channel
import spendwise.engine.Decision
import spendwise.engine.Direction
import spendwise.engine.Engine
import spendwise.engine.Expense
import spendwise.engine.Kind
import spendwise.engine.Payment
import spendwise.engine.RawAlert
import spendwise.engine.ReviewReason
import spendwise.engine.SavedAlert
import spendwise.engine.Settings
import spendwise.engine.Totals

/** What happened to one incoming alert. */
sealed interface SaveResult {
    val expenseId: Long? get() = null

    data class Created(override val expenseId: Long) : SaveResult
    data class Merged(override val expenseId: Long) : SaveResult
    data class OwnTransfer(override val expenseId: Long) : SaveResult
    /** Already known, or matches a rejected expense. Nothing was saved. */
    data class Repeat(override val expenseId: Long) : SaveResult
    /** An alert with the same fingerprint is already stored. Nothing was saved. */
    data object Duplicate : SaveResult
    data class Suspicious(val alertId: Long) : SaveResult
    /** Not a payment. [alertId] is null when nothing was kept, as for OTPs and personal messages. */
    data class Ignored(val alertId: Long?) : SaveResult
    data class Unreadable(val alertId: Long) : SaveResult
}

/** One statement row, already turned into the alert model every other source uses. */
data class StatementRowInput(val payment: Payment, val alert: SavedAlert, val fingerprint: String)

data class RowOutcome(val result: SaveResult, val needsReview: Boolean)

/** [importId] is null for a preview, which saves nothing. */
data class ImportOutcome(val importId: Long?, val rows: List<RowOutcome>) {
    val new: Int get() = rows.count { it.result is SaveResult.Created && !it.needsReview }
    val needsReview: Int get() = rows.count { it.needsReview }
    val alreadySaved: Int get() = rows.count { it.result is SaveResult.Merged || it.result is SaveResult.OwnTransfer || it.result is SaveResult.Repeat || it.result == SaveResult.Duplicate }
}

/**
 * The only way alerts and expenses are written. Each alert is decided and saved inside one
 * transaction, one alert at a time, so two sources arriving together cannot both create an expense.
 */
class ExpenseRepository(private val db: SpendWiseDatabase) {
    private val expenses = db.expenses()
    private val alerts = db.alerts()
    private val settings = db.settings()
    private val lock = Mutex()

    /** A live notification or SMS. */
    suspend fun ingest(raw: RawAlert): SaveResult {
        val topUp = UpiLite.isTopUp(raw.text)
        return save(
            Fingerprints.of(raw), raw.receivedAt, importId = null, ownTransfer = topUp,
            // Matching against nothing shows what this alert alone says.
            alone = { engine -> (decideLive(engine, raw, emptyList(), topUp) as? Decision.New)?.expense?.payment },
            decide = { engine, saved -> decideLive(engine, raw, saved, topUp) },
        )
    }

    /** The engine does not read UPI Lite top-ups yet, so a dropped top-up is placed as a payment here. */
    private fun decideLive(engine: Engine, raw: RawAlert, saved: List<Expense>, topUp: Boolean): Decision {
        val d = engine.process(raw, saved, NEW)
        if (!topUp) return d
        val masked = (d as? Decision.Dropped)?.alert ?: return d
        return engine.add(UpiLite.payment(raw) ?: return d, masked, saved, NEW)
    }

    /** A statement row or manual entry, which arrives already split into fields. */
    suspend fun ingestRow(payment: Payment, alert: SavedAlert, fingerprint: String, importId: Long? = null): SaveResult = save(
        fingerprint, payment.at, importId, ownTransfer = false,
        alone = { payment },
        decide = { engine, saved -> engine.add(payment, alert, saved, NEW) },
    )

    private suspend fun save(
        fingerprint: String,
        at: LocalDateTime,
        importId: Long?,
        ownTransfer: Boolean,
        alone: (Engine) -> Payment?,
        decide: (Engine, List<Expense>) -> Decision,
    ): SaveResult = lock.withLock {
        db.withTransaction { saveInTransaction(fingerprint, at, importId, ownTransfer, alone, decide) }
    }

    private suspend fun saveInTransaction(
        fingerprint: String,
        at: LocalDateTime,
        importId: Long?,
        ownTransfer: Boolean,
        alone: (Engine) -> Payment?,
        decide: (Engine, List<Expense>) -> Decision,
    ): SaveResult {
        if (alerts.exists(fingerprint)) return SaveResult.Duplicate
        val engine = Engine(engineSettings())
        val reading = alone(engine)
        val decision = decide(engine, savedNear(reading?.at ?: at, reading?.reference))
        return apply(decision, reading, fingerprint, importId, ownTransfer)
    }

    /**
     * Saves all rows of one statement in a single transaction: either every row is saved or none.
     * With [dryRun] the same work is done and then rolled back, which gives an exact preview.
     */
    suspend fun importRows(header: StatementImportEntity, rows: List<StatementRowInput>, dryRun: Boolean): ImportOutcome = lock.withLock {
        try {
            db.withTransaction {
                val importId = settings.insertImport(header)
                val outcomes = rows.map { row ->
                    val result = saveInTransaction(
                        row.fingerprint, row.payment.at, importId, ownTransfer = false,
                        alone = { row.payment },
                        decide = { engine, saved -> engine.add(row.payment, row.alert, saved, NEW) },
                    )
                    RowOutcome(result, needsReview = result is SaveResult.Created && expenses.get(result.expenseId)?.status == ExpenseStatus.NEEDS_REVIEW)
                }
                val outcome = ImportOutcome(importId, outcomes)
                if (dryRun) throw DryRun(outcome)
                outcome
            }
        } catch (preview: DryRun) {
            preview.outcome.copy(importId = null)
        }
    }

    private class DryRun(val outcome: ImportOutcome) : RuntimeException(null, null, false, false)

    /**
     * Takes back one import: its alerts go, expenses it created go, and expenses it changed return
     * to how they were before. Anything the user edited since the import is kept.
     */
    suspend fun undoImport(importId: Long) = lock.withLock {
        db.withTransaction {
            val added = alerts.ofImport(importId)
            val lastImportAlert = added.maxOfOrNull { it.id } ?: 0L
            val touched = added.mapNotNull { it.expenseId }.toSet()
            val snapshots = expenses.snapshotsOf(importId).associateBy { it.expenseId }
            alerts.deleteImport(importId)

            for (id in touched) {
                val now = expenses.get(id) ?: continue
                val remaining = alerts.linkedTo(listOf(id))
                if (remaining.none { it.amountPaise != null }) {
                    expenses.deleteImported(id)
                    continue
                }
                val before = snapshots[id]?.before
                val editedSince = now.edited - before?.edited.orEmpty()
                fun <T> userOr(field: String, mine: T, restored: T) = if (field in editedSince) mine else restored
                // Nothing arrived after the import, so the snapshot is exactly the earlier state.
                val base = if (before != null && remaining.all { it.id < lastImportAlert }) before else rebuilt(now, before, remaining)
                expenses.update(
                    base.copy(
                        id = id,
                        kind = userOr(EditableField.KIND, now.kind, base.kind),
                        amountPaise = userOr(EditableField.AMOUNT, now.amountPaise, base.amountPaise),
                        time = userOr(EditableField.TIME, now.time, base.time),
                        shop = userOr(EditableField.SHOP, now.shop, base.shop),
                        referenceNumber = userOr(EditableField.REFERENCE, now.referenceNumber, base.referenceNumber),
                        accountId = userOr(EditableField.ACCOUNT, now.accountId, base.accountId),
                        categoryId = userOr(EditableField.CATEGORY, now.categoryId, base.categoryId),
                        placeId = userOr(EditableField.PLACE, now.placeId, base.placeId),
                        latitude = now.latitude ?: base.latitude,
                        longitude = now.longitude ?: base.longitude,
                        areaName = now.areaName ?: base.areaName,
                        note = userOr(EditableField.NOTE, now.note, base.note),
                        status = userOr(EditableField.STATUS, now.status, base.status),
                        reviewReasons = userOr(EditableField.STATUS, now.reviewReasons, base.reviewReasons),
                        editedFields = now.editedFields,
                    ),
                )
            }
            expenses.deleteSnapshots(importId)
            settings.deleteImport(importId)
        }
    }

    /** The expense rebuilt from the alerts left after an undo, when other alerts joined since the import. */
    private suspend fun rebuilt(now: ExpenseEntity, before: ExpenseEntity?, remaining: List<AlertEntity>): ExpenseEntity {
        val m = MergePolicy.combine(remaining)
        return now.copy(
            amountPaise = m.amountPaise, time = m.time, shop = m.shop, referenceNumber = m.reference,
            accountId = accountIdFor(m.accountLast4) ?: before?.accountId, hasTime = m.hasTime, dateWritten = m.dateWritten,
            bank = m.bank, accountLast4 = m.accountLast4,
            kind = before?.kind ?: now.kind, status = before?.status ?: now.status, reviewReasons = before?.reviewReasons ?: now.reviewReasons,
        )
    }

    private suspend fun apply(d: Decision, alone: Payment?, fp: String, importId: Long?, ownTransfer: Boolean): SaveResult = when (d) {
        is Decision.New -> {
            val p = d.expense.payment
            val id = expenses.insert(
                ExpenseEntity(
                    kind = if (ownTransfer) ExpenseKind.OWN_TRANSFER else Codes.kind(p.kind), amountPaise = p.amountPaise, time = Times.millis(p.at), shop = p.shop,
                    referenceNumber = p.reference, accountId = accountIdFor(p.accountLast4), categoryId = categoryFor(p.shop),
                    placeId = null, latitude = null, longitude = null, status = Codes.status(d.expense.status), note = null,
                    direction = p.direction.name, hasTime = p.hasTime, dateWritten = p.dateWritten, bank = p.bank?.name,
                    accountLast4 = p.accountLast4, reviewReasons = joinSet(d.expense.reviewReasons.map { it.name }),
                    relatedIds = joinSet(d.expense.relatedIds),
                ),
            )
            link(d.expense.alerts.single(), fp, id, alone ?: p, importId, null)
            SaveResult.Created(id)
        }
        is Decision.Merge -> {
            snapshotFor(importId, d.expenseId)
            link(d.updated.alerts.last(), fp, d.expenseId, alone, importId, MATCH_SAME)
            refresh(d.expenseId, d.updated, ownTransfer)
            SaveResult.Merged(d.expenseId)
        }
        is Decision.OwnTransfer -> {
            snapshotFor(importId, d.expenseId)
            link(d.updated.alerts.last(), fp, d.expenseId, alone, importId, MATCH_OWN_TRANSFER)
            refresh(d.expenseId, d.updated, ownTransfer = true)
            SaveResult.OwnTransfer(d.expenseId)
        }
        is Decision.Repeat -> SaveResult.Repeat(d.expenseId)
        is Decision.Blocked -> SaveResult.Suspicious(alerts.insert(alertRow(d.alert, fp, AlertDisposition.SUSPICIOUS, null, importId = importId)))
        is Decision.Dropped -> SaveResult.Ignored(
            d.alert?.let { alerts.insert(alertRow(it, fp, AlertDisposition.IGNORED, null, importId = importId, dropReason = d.reason.name)) },
        )
        is Decision.Unreadable -> SaveResult.Unreadable(alerts.insert(alertRow(d.alert, fp, AlertDisposition.UNREADABLE, null, importId = importId)))
    }

    /** Keeps the expense as it was before this import first touched it. Later rows keep the first copy. */
    private suspend fun snapshotFor(importId: Long?, expenseId: Long) {
        if (importId == null) return
        // An expense this same import created has nothing earlier to return to.
        if (alerts.linkedTo(listOf(expenseId)).all { it.importId == importId }) return
        expenses.get(expenseId)?.let { expenses.snapshot(ImportSnapshotEntity(importId, expenseId, it)) }
    }

    private suspend fun link(alert: SavedAlert, fp: String, expenseId: Long, payment: Payment?, importId: Long?, reason: String?) {
        val id = alerts.insert(alertRow(alert, fp, AlertDisposition.LINKED, payment, expenseId, importId, reason))
        // The fingerprint was checked inside this transaction, so this only fails on a real bug.
        check(id != -1L) { "Alert $fp was saved twice" }
    }

    /** Rebuilds an expense from all its alerts after one joined, keeping every field the user edited. */
    private suspend fun refresh(id: Long, updated: Expense, ownTransfer: Boolean) {
        val e = expenses.get(id) ?: return
        val m = MergePolicy.combine(alerts.linkedTo(listOf(id)))
        val edited = e.edited
        fun <T> keep(field: String, mine: T, theirs: T) = if (field in edited) mine else theirs
        expenses.update(
            withMachineFields(e, m).copy(
                kind = keep(EditableField.KIND, e.kind, if (ownTransfer) ExpenseKind.OWN_TRANSFER else e.kind),
                status = keep(EditableField.STATUS, e.status, Codes.status(updated.status)),
                reviewReasons = keep(EditableField.STATUS, e.reviewReasons, joinSet(updated.reviewReasons.map { it.name })),
            ),
        )
    }

    /** [e] with every field its alerts decide, except those the user edited. */
    private suspend fun withMachineFields(e: ExpenseEntity, m: MachineFields): ExpenseEntity {
        val edited = e.edited
        fun <T> keep(field: String, mine: T, theirs: T) = if (field in edited) mine else theirs
        return e.copy(
            amountPaise = keep(EditableField.AMOUNT, e.amountPaise, m.amountPaise),
            time = keep(EditableField.TIME, e.time, m.time),
            shop = keep(EditableField.SHOP, e.shop, m.shop),
            referenceNumber = keep(EditableField.REFERENCE, e.referenceNumber, m.reference),
            accountId = keep(EditableField.ACCOUNT, e.accountId, accountIdFor(m.accountLast4) ?: e.accountId),
            categoryId = keep(EditableField.CATEGORY, e.categoryId, e.categoryId ?: categoryFor(m.shop)),
            hasTime = m.hasTime, dateWritten = m.dateWritten, bank = m.bank, accountLast4 = m.accountLast4,
        )
    }

    /**
     * Undoes a wrong merge: [alertId] leaves its expense and becomes an expense of its own. Both are
     * rebuilt from the alerts they now hold. Returns the new expense's id.
     */
    suspend fun split(expenseId: Long, alertId: Long): Long = lock.withLock {
        db.withTransaction {
            val e = requireNotNull(expenses.get(expenseId))
            val a = requireNotNull(alerts.get(alertId))
            val rest = alerts.linkedTo(listOf(expenseId)).filter { it.id != alertId }
            require(a.expenseId == expenseId && a.amountPaise != null && rest.any { it.amountPaise != null }) { "Only one alert of a merged expense can be split off" }
            val m = MergePolicy.combine(listOf(a))
            val newId = expenses.insert(
                ExpenseEntity(
                    kind = a.paymentKind ?: ExpenseKind.EXPENSE, amountPaise = m.amountPaise, time = m.time, shop = m.shop,
                    referenceNumber = m.reference, accountId = accountIdFor(m.accountLast4), categoryId = categoryFor(m.shop),
                    placeId = null, latitude = null, longitude = null,
                    status = if (e.status == ExpenseStatus.REJECTED) ExpenseStatus.NEEDS_REVIEW else e.status, note = null,
                    direction = m.direction, hasTime = m.hasTime, dateWritten = m.dateWritten, bank = m.bank, accountLast4 = m.accountLast4,
                    relatedIds = expenseId.toString(),
                ),
            )
            alerts.update(a.copy(expenseId = newId, matchReason = MATCH_SPLIT))
            expenses.update(withMachineFields(e, MergePolicy.combine(rest)))
            newId
        }
    }

    /**
     * Joins [otherId] into [keepId] when the user says they are one payment. The other expense is
     * kept as rejected, with a note, so nothing scanned later can bring it back.
     */
    suspend fun mergeInto(keepId: Long, otherId: Long, ownTransfer: Boolean = false) = lock.withLock {
        db.withTransaction {
            val keep = requireNotNull(expenses.get(keepId))
            val other = requireNotNull(expenses.get(otherId))
            alerts.linkedTo(listOf(otherId)).forEach { alerts.update(it.copy(expenseId = keepId, matchReason = if (ownTransfer) MATCH_OWN_TRANSFER else MATCH_USER)) }
            val rebuilt = withMachineFields(keep, MergePolicy.combine(alerts.linkedTo(listOf(keepId))))
            val reasons = Codes.reasons(keep.reviewReasons) - ReviewReason.POSSIBLE_DUPLICATE - ReviewReason.POSSIBLE_OWN_TRANSFER - ReviewReason.MONEY_IN_UNPROVEN
            expenses.update(
                rebuilt.copy(
                    kind = if (ownTransfer) ExpenseKind.OWN_TRANSFER else rebuilt.kind,
                    status = if (reasons.isEmpty()) ExpenseStatus.CONFIRMED else rebuilt.status,
                    reviewReasons = joinSet(reasons.map { it.name }),
                    relatedIds = joinSet(splitSet(rebuilt.relatedIds) - otherId.toString()),
                ),
            )
            expenses.update(
                other.copy(
                    status = ExpenseStatus.REJECTED, note = "Joined into expense #$keepId",
                    editedFields = joinSet(other.edited + EditableField.STATUS + EditableField.NOTE),
                ),
            )
        }
    }

    /** The user confirms a transfer between their own accounts, joining the other side if there is one. */
    suspend fun confirmOwnTransfer(id: Long, otherSideId: Long?) {
        if (otherSideId != null) mergeInto(id, otherSideId, ownTransfer = true)
        edit(id) { it.copy(kind = ExpenseKind.OWN_TRANSFER, status = ExpenseStatus.CONFIRMED, reviewReasons = "") }
    }

    /** Adds an expense typed in by hand. Every field the user typed counts as edited. */
    suspend fun addManual(
        amountPaise: Long, at: LocalDateTime, shop: String?, direction: Direction = Direction.OUT,
        accountId: Long? = null, categoryId: Long? = null, note: String? = null,
    ): SaveResult {
        val account = accountId?.let { id -> settings.accounts().firstOrNull { it.id == id } }
        val payment = Payment(
            amountPaise, direction, if (direction == Direction.OUT) Kind.EXPENSE else Kind.INCOME, at,
            shop = shop?.ifBlank { null }, bank = Codes.bank(account?.bank), accountLast4 = account?.last4,
        )
        val text = "Added by hand: ${shop ?: "expense"} ₹${amountPaise.toBigDecimal().movePointLeft(2).toPlainString()}"
        val result = ingestRow(payment, SavedAlert(Channel.MANUAL, "manual", text, at), Fingerprints.sha256(listOf("manual", UUID.randomUUID().toString())))
        result.expenseId?.let { id -> edit(id) { it.copy(categoryId = categoryId ?: it.categoryId, note = note?.ifBlank { null } ?: it.note, accountId = accountId ?: it.accountId) } }
        return result
    }

    /** The user says a suspicious message was genuine: its sender is trusted from now on. */
    suspend fun markGenuine(alertId: Long) = lock.withLock {
        db.withTransaction {
            val a = alerts.get(alertId) ?: return@withTransaction
            alerts.update(a.copy(disposition = AlertDisposition.DISMISSED))
            val name = SenderNames.core(a.senderOrApp)
            settings.putSetting(SettingEntity(SettingKeys.TRUSTED_SENDERS, joinSet(splitSet(settings.setting(SettingKeys.TRUSTED_SENDERS).orEmpty()) + name)))
        }
    }

    /** Hides an alert from Review lists without deleting it, so its fingerprint still blocks repeats. */
    suspend fun dismiss(alertId: Long) = lock.withLock {
        alerts.get(alertId)?.let { alerts.update(it.copy(disposition = AlertDisposition.DISMISSED)) }
    }

    /**
     * Teaches the app a bank sender's format: each confirmation counts, and after a few the engine
     * stops asking to check that sender's alerts.
     */
    suspend fun confirmFormat(sender: String) = lock.withLock {
        val name = SenderNames.core(sender)
        val existing = settings.alertFormats().firstOrNull { it.sender == name }
        if (existing == null) settings.insertAlertFormat(AlertFormatEntity(sender = name, pattern = null, isBuiltIn = false, timesConfirmed = 1))
        else settings.updateAlertFormat(existing.copy(timesConfirmed = existing.timesConfirmed + 1))
    }

    fun observeActive(): Flow<List<ExpenseEntity>> = expenses.observeActive()
    fun observeNeedsReview(): Flow<List<ExpenseEntity>> = expenses.observeByStatus(ExpenseStatus.NEEDS_REVIEW)

    /** Records where a live payment happened. A place the user chose is never replaced. */
    suspend fun attachLocation(id: Long, latitude: Double, longitude: Double, placeId: Long?) = lock.withLock {
        db.withTransaction {
            val e = expenses.get(id) ?: return@withTransaction
            if (EditableField.PLACE in e.edited || e.latitude != null) return@withTransaction
            expenses.update(e.copy(latitude = latitude, longitude = longitude, placeId = placeId))
        }
    }

    suspend fun withoutPlaceName(): List<Long> = expenses.withoutPlaceName()
    suspend fun knownArea(latitude: Double, longitude: Double): String? = expenses.knownArea(latitude, longitude)
    suspend fun attachArea(id: Long, name: String) = lock.withLock { expenses.setArea(id, name) }

    /** Saves a place and gives it to earlier expenses inside its circle that have no place yet. */
    suspend fun savePlace(name: String, latitude: Double, longitude: Double, radius: Double): Long = lock.withLock {
        db.withTransaction {
            val place = SavedPlaceEntity(name = name.trim().ifEmpty { "Place" }, latitude = latitude, longitude = longitude, radius = radius)
            val id = settings.insertPlace(place)
            expenses.all().filter { e ->
                e.placeId == null && EditableField.PLACE !in e.edited && e.latitude != null && e.longitude != null &&
                    Places.metres(latitude, longitude, e.latitude, e.longitude) <= radius
            }.forEach { expenses.update(it.copy(placeId = id)) }
            id
        }
    }

    /** The user names the spot where an expense happened. */
    suspend fun namePlaceOf(expenseId: Long, name: String, radius: Double) {
        val e = expenses.get(expenseId) ?: return
        val placeId = savePlace(name, e.latitude ?: return, e.longitude ?: return, radius)
        edit(expenseId) { it.copy(placeId = placeId) }
    }

    /** Deleting only marks the expense rejected, so a later scan or import cannot bring it back. */
    suspend fun reject(id: Long) = edit(id) { it.copy(status = ExpenseStatus.REJECTED) }

    suspend fun confirm(id: Long) = edit(id) { it.copy(status = ExpenseStatus.CONFIRMED, reviewReasons = "") }

    /** Applies a user edit and records which fields changed, so no later alert overwrites them. */
    suspend fun edit(id: Long, change: (ExpenseEntity) -> ExpenseEntity) = lock.withLock {
        db.withTransaction {
            val before = expenses.get(id) ?: return@withTransaction
            val after = change(before)
            val changed = changedFields(before, after)
            expenses.update(after.copy(id = before.id, editedFields = joinSet(before.edited + changed)))
            if (EditableField.CATEGORY in changed && after.categoryId != null) {
                ShopNames.clean(after.shop)?.let { settings.upsertShopRule(ShopRuleEntity(it, after.categoryId)) }
            }
        }
    }

    private fun changedFields(a: ExpenseEntity, b: ExpenseEntity): Set<String> = buildSet {
        if (a.kind != b.kind) add(EditableField.KIND)
        if (a.amountPaise != b.amountPaise) add(EditableField.AMOUNT)
        if (a.time != b.time) add(EditableField.TIME)
        if (a.shop != b.shop) add(EditableField.SHOP)
        if (a.referenceNumber != b.referenceNumber) add(EditableField.REFERENCE)
        if (a.accountId != b.accountId) add(EditableField.ACCOUNT)
        if (a.categoryId != b.categoryId) add(EditableField.CATEGORY)
        if (a.placeId != b.placeId) add(EditableField.PLACE)
        if (a.note != b.note) add(EditableField.NOTE)
        if (a.status != b.status) add(EditableField.STATUS)
    }

    suspend fun expense(id: Long): ExpenseEntity? = expenses.get(id)
    fun observeExpense(id: Long): Flow<ExpenseEntity?> = expenses.observe(id)
    fun observeAlertsOf(expenseId: Long): Flow<List<AlertEntity>> = alerts.observeLinked(expenseId)
    fun observeAlerts(disposition: String): Flow<List<AlertEntity>> = alerts.observeByDisposition(disposition)

    fun observeMonth(month: YearMonth): Flow<List<ExpenseEntity>> {
        val zone = ZoneId.systemDefault()
        return expenses.observeBetween(
            month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli(),
            month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli(),
        )
    }

    /** Only confirmed expenses count. Money waiting for review is reported beside the total. */
    fun observeTotals(month: YearMonth): Flow<Totals> = observeMonth(month).map { list -> Totals.of(list.map { it.forTotals() }) }

    /** Money in and out of each account in the month, own transfers included on both sides. */
    fun observeAccountFlows(month: YearMonth): Flow<List<AccountFlow>> = combine(observeMonth(month), settings.observeAccounts()) { list, accounts ->
        val transfers = list.filter { it.kind == ExpenseKind.OWN_TRANSFER }.map { it.id }
        accountFlows(list, if (transfers.isEmpty()) emptyMap() else alerts.linkedTo(transfers).groupBy { it.expenseId!! }, accounts)
    }

    private suspend fun savedNear(at: LocalDateTime, reference: String?): List<Expense> {
        val t = Times.millis(at)
        val found = expenses.near(t - WINDOW, t + WINDOW, reference)
        if (found.isEmpty()) return emptyList()
        val byExpense = alerts.linkedTo(found.map { it.id }).groupBy { it.expenseId }
        return found.mapNotNull { e -> byExpense[e.id]?.takeIf { a -> a.any { it.amountPaise != null } }?.let { e.toEngine(it) } }
    }

    private suspend fun engineSettings(): Settings {
        val accounts = settings.accounts()
        val formats = settings.alertFormats()
        suspend fun csv(key: String) = splitSet(settings.setting(key).orEmpty())
        return Settings(
            ownAccounts = accounts.associate { it.last4 to (Codes.bank(it.bank) ?: Bank.OTHER) },
            trustedSenders = formats.filter { it.isBuiltIn || it.timesConfirmed > 0 }.map { it.sender }.toSet() + csv(SettingKeys.TRUSTED_SENDERS),
            trustedNumbers = csv(SettingKeys.TRUSTED_NUMBERS),
            blockedSenders = csv(SettingKeys.BLOCKED_SENDERS),
            confirmedFormats = formats.filter { it.isBuiltIn || it.timesConfirmed >= FORMAT_CONFIRMATIONS }.map { it.sender }.toSet(),
            defaultAccounts = settings.paymentApps().mapNotNull { app ->
                accounts.firstOrNull { it.id == app.defaultAccountId }?.let { app.appName to it.last4 }
            }.toMap(),
        )
    }

    private suspend fun accountIdFor(last4: String?): Long? {
        if (last4 == null) return null
        val accounts = settings.accounts()
        return (accounts.firstOrNull { it.last4 == last4 } ?: accounts.singleOrNull { it.last4.takeLast(3) == last4.takeLast(3) })?.id
    }

    private suspend fun categoryFor(shop: String?): Long? = ShopNames.clean(shop)?.let { settings.shopRule(it)?.categoryId }

    private companion object {
        const val NEW = 0L
        const val FORMAT_CONFIRMATIONS = 3
        val WINDOW = Duration.ofDays(3).toMillis()
    }
}

object SettingKeys {
    const val TRUSTED_SENDERS = "trusted_senders"
    const val TRUSTED_NUMBERS = "trusted_numbers"
    const val BLOCKED_SENDERS = "blocked_senders"
    /** SMS apps whose notifications carry bank SMS, chosen by the user. */
    const val SMS_APPS = "sms_apps"
    /** Epoch ms; SMS older than this are not read. Chosen as the scan range during setup. */
    const val SMS_SCAN_SINCE = "sms_scan_since"
    /** "true" once the first full inbox scan has finished. */
    const val SMS_HISTORY_DONE = "sms_history_done"
    /** "false" when the user does not want coordinates sent to the phone's address lookup. */
    const val PLACE_LOOKUP = "place_lookup"
}

object ShopNames {
    private val noise = setOf("upi", "pos", "pvt", "ltd", "limited", "private", "india", "the")

    /** A shop name reduced to plain lowercase words, used to remember its category. */
    fun clean(shop: String?): String? =
        shop?.lowercase()?.split(Regex("[^a-z0-9]+"))?.filter { it.isNotEmpty() && it !in noise }?.joinToString(" ")?.takeIf { it.isNotEmpty() }
}
