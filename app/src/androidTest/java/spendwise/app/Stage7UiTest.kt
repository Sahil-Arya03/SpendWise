package spendwise.app

import android.Manifest
import android.content.pm.PackageManager
import android.view.WindowManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import spendwise.app.capture.CaptureSources
import spendwise.app.capture.NotificationCapture
import spendwise.app.capture.Packages
import spendwise.app.capture.Sms
import spendwise.app.capture.SmsScanner
import spendwise.app.data.AccountEntity
import spendwise.app.data.ExpenseStatus
import spendwise.app.data.PaymentAppEntity
import spendwise.app.data.SaveResult
import spendwise.app.data.SavedPlaceEntity
import spendwise.app.data.ScanPositionEntity
import spendwise.app.data.SettingEntity
import spendwise.app.data.SettingKeys
import spendwise.app.data.Times
import spendwise.app.location.Fix
import spendwise.app.location.PlaceTagger
import spendwise.app.ui.MainActivity
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class Stage7UiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = context.applicationContext as SpendWiseApp
    private val now: LocalDateTime = LocalDateTime.now().withSecond(0).withNano(0)
    private val today = now.format(DateTimeFormatter.ofPattern("ddMMMyy", Locale.ENGLISH))
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before fun setUp() = runBlocking {
        // The real app database, emptied, with setup finished and no lock.
        app.database.clearAllTables()
        val s = app.database.settings()
        s.putSetting(SettingEntity(MainActivity.SETUP_DONE, "true"))
        val sbi = s.insertAccount(AccountEntity(bank = "SBI", type = "savings", last4 = "1234", nickname = "SBI"))
        s.upsertPaymentApp(PaymentAppEntity(GPAY, enabled = true, defaultAccountId = sbi))
        s.putSetting(SettingEntity(SettingKeys.SMS_APPS, MESSAGES))
    }

    @After fun tearDown() {
        scenario?.close()
        app.database.clearAllTables()
    }

    private fun launch() = ActivityScenario.launch(MainActivity::class.java).also { scenario = it }

    // 1. Offline permission audit, on the APK that is actually installed.
    @Test fun installedApkDoesNotAskForTheInternet() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val requested = info.requestedPermissions.orEmpty().toList()
        assertFalse(Manifest.permission.INTERNET in requested, requested.toString())
        assertTrue(Manifest.permission.READ_SMS in requested)
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.INTERNET))
    }

    @Test fun windowIsSecureSoRecentsAndScreenshotsShowNothing() {
        launch().onActivity { assertTrue(it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) }
    }

    // 2. UI state sync
    @Test fun homeShowsALivePaymentAtOnceAndItsPlaceWhenTheLocationArrives() {
        val market = runBlocking { app.database.settings().insertPlace(SavedPlaceEntity(name = "Market", latitude = 12.9718, longitude = 77.5944, radius = 100.0)) }
        launch()
        compose.waitUntilAtLeastOneExists(hasTestTag("home"), 10_000)
        compose.onNodeWithText("No expenses yet.").assertIsDisplayed()

        // The location takes 3 seconds, so the expense must appear before the place does.
        val slowLocation = FakeLocation(fresh = { delay(3_000); Fix(12.9716, 77.5946, 0) })
        val capture = NotificationCapture(app.repository, CaptureSources(app.database.settings()), PlaceTagger(app.repository, app.database.settings(), slowLocation)::onSaved)
        var result: SaveResult? = null
        val posting = Thread {
            result = runBlocking { capture.handle(Packages.GOOGLE_PAY, "live-1", Times.millis(now), notification("Payment successful", "You paid ₹450.00 to Fresh Mart")) }
        }.also { it.start() }

        // Step 5: saved, shown with no place yet, total updated.
        compose.waitUntilAtLeastOneExists(hasText("Fresh Mart"), 5_000)
        compose.onNodeWithText("No place", substring = true).assertIsDisplayed()
        // The list and the total are separate queries, so the total can land a moment after the row.
        compose.waitUntilAtLeastOneExists(hasTestTag("month-total") and hasText("₹450.00"), 2_000)

        // Step 8: the place fills in without any refresh.
        compose.waitUntilAtLeastOneExists(hasText("Market", substring = true), 10_000)
        posting.join(10_000)
        val id = result!!.expenseId!!
        assertEquals(market, runBlocking { app.repository.expense(id)!!.placeId })
        compose.onNodeWithTag("expense-$id").assert(hasText("Fresh Mart"))
    }

    /** The real NotificationListenerService, bound by Android, records a really posted notification. */
    @Test fun theListenerServiceRecordsARealNotification() {
        val shell = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
        fun sh(cmd: String) = String(shell.executeShellCommand(cmd).use { java.io.FileInputStream(it.fileDescriptor).readBytes() })
        val listener = "${context.packageName}/spendwise.app.capture.PaymentNotificationListener"
        // The shell posts the notification, standing in for the user's SMS app.
        runBlocking { app.database.settings().putSetting(SettingEntity(SettingKeys.SMS_APPS, "com.android.shell")) }
        sh("cmd notification allow_listener $listener")
        // Android 15 hides some bank SMS from listeners ("Sensitive notification content hidden"), as it
        // does SBI's UPI format on this image; that path is covered in Stage 3. Plain wording is shown.
        // The shell splits on spaces, so no-break spaces are used instead.
        val text = "Rs.612 debited from your account to CITY CAFE".replace(' ', ' ')
        var n = 0
        try {
            val deadline = System.currentTimeMillis() + 20_000
            var saved = 0
            // A newly allowed listener can take a moment to bind, so post until it is seen.
            while (saved == 0 && System.currentTimeMillis() < deadline) {
                sh("cmd notification post -t AX-SBIINB-S mt${n++} $text")
                Thread.sleep(2_000)
                saved = runBlocking { app.database.expenses().all().count { it.amountPaise == 61200L } }
            }
            assertEquals(1, saved, "one expense, however many times the SMS notification was shown")
            val alerts = runBlocking { app.database.alerts().all() }
            assertTrue(alerts.isNotEmpty() && alerts.all { it.senderOrApp == "AX-SBIINB-S" && it.source == spendwise.app.data.AlertSource.SMS_NOTIFICATION })
        } finally {
            (0..n).forEach { sh("cmd notification cancel mt$it") }
            sh("cmd notification disallow_listener $listener")
        }
    }

    // 3. Split and delete
    @Test fun splitAWrongMergeThenDeleteOneAndItStaysDeletedAfterARescan() {
        val smsText = sbiDebit("450.0", "BOOK HOUSE", "418200000077", date = today)
        val inbox = FakeInbox(listOf(Sms(1, SBI, smsText, Times.millis(now.plusMinutes(1)))))
        val (merged, smsAlert) = runBlocking {
            val id = app.repository.ingest(app("You paid ₹450 to Fresh Mart", at = now)).expenseId!!
            // Same amount a minute later from the bank, so the engine joins them, though the shop differs.
            SmsScanner(app.repository, app.database.settings(), inbox).scan()
            val alerts = app.database.alerts().all().filter { it.expenseId == id }
            id to alerts.firstOrNull { it.senderOrApp == SBI }
        }
        // If the engine kept them apart, join them as the user would have done by mistake.
        val smsAlertId = smsAlert?.id ?: runBlocking {
            val other = app.database.expenses().all().single { it.id != merged }.id
            app.repository.mergeInto(merged, other)
            app.database.alerts().all().single { it.senderOrApp == SBI }.id
        }
        assertEquals(2, runBlocking { app.database.alerts().all().count { it.expenseId == merged } })

        launch()
        compose.waitUntilAtLeastOneExists(hasTestTag("expense-$merged"), 10_000)
        compose.onNodeWithTag("expense-$merged").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("split-$smsAlertId"), 5_000)
        compose.onNodeWithTag("split-$smsAlertId").performScrollTo().performClick()

        // Both now stand alone with one alert each.
        compose.waitUntil(5_000) { runBlocking { app.database.alerts().all().first { it.id == smsAlertId }.expenseId != merged } }
        val split = runBlocking { app.database.alerts().all().first { it.id == smsAlertId }.expenseId!! }
        runBlocking {
            assertEquals(1, app.database.alerts().all().count { it.expenseId == merged })
            assertEquals(1, app.database.alerts().all().count { it.expenseId == split })
            assertEquals("Fresh Mart", app.repository.expense(merged)!!.shop)
            assertEquals("BOOK HOUSE", app.repository.expense(split)!!.shop)
            assertNull(app.repository.expense(merged)!!.referenceNumber)
        }

        // The split-off expense opened; delete it.
        compose.waitUntilAtLeastOneExists(hasText("BOOK HOUSE"), 5_000)
        compose.onNodeWithTag("delete").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { app.repository.expense(split)!!.status == ExpenseStatus.REJECTED } }

        // A full rescan of the inbox, and the same SMS seen as a notification, change nothing.
        val rowsBefore = runBlocking { app.database.expenses().count() }
        runBlocking {
            app.database.settings().setScanPosition(ScanPositionEntity(lastSmsRead = 0))
            SmsScanner(app.repository, app.database.settings(), FakeInbox(listOf(Sms(1, SBI, smsText, Times.millis(now.plusMinutes(1)))))).scan()
            app.capture.handle(MESSAGES, "sms-n-1", Times.millis(now.plusMinutes(1)), notification(SBI, smsText))
            assertEquals(ExpenseStatus.REJECTED, app.repository.expense(split)!!.status)
            assertEquals(rowsBefore, app.database.expenses().count(), "the rescan created nothing")
            assertEquals(1, app.database.expenses().all().count { it.status != ExpenseStatus.REJECTED })
            assertEquals(ExpenseStatus.CONFIRMED, app.repository.expense(merged)!!.status)
        }
        compose.onNodeWithTag("tab-Home").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("expense-$merged"), 5_000)
        compose.onNodeWithText("BOOK HOUSE").assertDoesNotExist()
    }
}
