package moneytrack.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import moneytrack.app.data.SettingEntity
import moneytrack.app.data.SettingKeys
import moneytrack.app.ui.MainActivity
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class Stage8NamePlaceUiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app get() = context.applicationContext as MoneyTrackApp

    @Before fun setUp() = runBlocking {
        app.database.clearAllTables()
        app.database.settings().putSetting(SettingEntity(MainActivity.SETUP_DONE, "true"))
        // The real lookup would need the internet.
        app.database.settings().putSetting(SettingEntity(SettingKeys.PLACE_LOOKUP, "false"))
    }

    @After fun tearDown() = app.database.clearAllTables()

    @Test fun theAreaNameIsShownAndCanBeReplacedWithTheUsersOwn() {
        val id = runBlocking {
            app.repository.ingest(app("You paid ₹450 to Fresh Mart")).expenseId!!.also {
                app.repository.attachLocation(it, 12.9716, 77.5946, null)
                app.repository.attachArea(it, "MG Road, Bengaluru")
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntilAtLeastOneExists(hasText("MG Road, Bengaluru", substring = true), 10_000)
            compose.onNodeWithText("12.97", substring = true).assertDoesNotExist()
            compose.onNodeWithTag("expense-$id").performClick()
            compose.waitUntilAtLeastOneExists(hasTestTag("name-place"), 5_000)
            compose.onNodeWithTag("name-place").performScrollTo().performClick()
            compose.onNode(hasSetTextAction() and hasText("Name")).performTextInput("City Cafe")
            compose.onNodeWithText("Save").performClick()
            compose.waitUntilAtLeastOneExists(hasText("Rename this place"), 5_000)
            compose.onNodeWithText("City Cafe").assertExists()
            assertEquals("City Cafe", runBlocking { app.database.settings().places().single().name })
        }
    }
}
