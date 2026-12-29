package moneytrack.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import moneytrack.app.MoneyTrackApp
import moneytrack.app.ui.details.DetailsScreen
import moneytrack.app.ui.expenses.ExpensesScreen
import moneytrack.app.ui.home.HomeScreen
import moneytrack.app.ui.review.ReviewScreen
import moneytrack.app.ui.settings.SettingsScreen
import moneytrack.app.ui.setup.SetupScreen

sealed interface Screen {
    data object Setup : Screen
    data object Home : Screen
    data object Expenses : Screen
    data class Details(val id: Long) : Screen
    data object Review : Screen
    data object Settings : Screen
}

private val tabs = listOf(Screen.Home to "Home", Screen.Expenses to "Expenses", Screen.Review to "Review", Screen.Settings to "Settings")

/** Plain screen switching with a back stack. Tabs reset the stack. */
@Composable
fun MoneyTrackUi(app: MoneyTrackApp, startWithSetup: Boolean) {
    val stack = remember { mutableStateListOf(if (startWithSetup) Screen.Setup else Screen.Home) }
    BackHandler(enabled = stack.size > 1) { stack.removeAt(stack.lastIndex) }
    val top = stack.last()
    fun go(screen: Screen) { stack.add(screen) }
    fun tab(screen: Screen) { stack.clear(); stack.add(screen) }

    Scaffold(
        bottomBar = {
            if (top != Screen.Setup) NavigationBar {
                tabs.forEach { (screen, label) ->
                    NavigationBarItem(
                        selected = top == screen, onClick = { tab(screen) }, icon = { Text("•") }, label = { Text(label) },
                        modifier = Modifier.testTag("tab-$label"),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            when (top) {
                Screen.Setup -> SetupScreen(app) { tab(Screen.Home) }
                Screen.Home -> HomeScreen(app, open = { go(Screen.Details(it)) })
                Screen.Expenses -> ExpensesScreen(app, open = { go(Screen.Details(it)) })
                is Screen.Details -> DetailsScreen(app, top.id, open = { go(Screen.Details(it)) }, close = { stack.removeAt(stack.lastIndex) })
                Screen.Review -> ReviewScreen(app, open = { go(Screen.Details(it)) })
                Screen.Settings -> SettingsScreen(app, runSetup = { go(Screen.Setup) })
            }
        }
    }
}
