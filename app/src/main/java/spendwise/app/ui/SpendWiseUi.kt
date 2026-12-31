package spendwise.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import spendwise.app.SpendWiseApp
import spendwise.app.ui.components.BottomBarItem
import spendwise.app.ui.components.FloatingBottomBar
import spendwise.app.ui.details.DetailsScreen
import spendwise.app.ui.expenses.ExpensesScreen
import spendwise.app.ui.home.HomeScreen
import spendwise.app.ui.review.ReviewScreen
import spendwise.app.ui.settings.SettingsScreen
import spendwise.app.ui.setup.SetupScreen
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwIcons
import spendwise.app.ui.theme.keyboardOpen

sealed interface Screen {
    data object Setup : Screen
    data object Home : Screen
    data object Expenses : Screen
    data class Details(val id: Long) : Screen
    data object Review : Screen
    data object Settings : Screen
}

private val tabs = listOf(Screen.Home, Screen.Expenses, Screen.Review, Screen.Settings)
private val tabItems = listOf(
    BottomBarItem("Home", SwIcons.Home), BottomBarItem("Expenses", SwIcons.Receipt),
    BottomBarItem("Review", SwIcons.Shield), BottomBarItem("Settings", SwIcons.Sliders),
)

/** Plain screen switching with a back stack. Tabs reset the stack. */
@Composable
fun SpendWiseUi(app: SpendWiseApp, startWithSetup: Boolean) {
    val stack = remember { mutableStateListOf(if (startWithSetup) Screen.Setup else Screen.Home) }
    BackHandler(enabled = stack.size > 1) { stack.removeAt(stack.lastIndex) }
    val top: Screen = stack.last()
    fun go(screen: Screen) { stack.add(screen) }
    fun tab(screen: Screen) { stack.clear(); stack.add(screen) }

    // Screens draw behind the system bars and the floating bar, and leave their own room for them.
    Box(Modifier.fillMaxSize().background(SwColors.Canvas)) {
        when (top) {
            Screen.Setup -> SetupScreen(app) { tab(Screen.Home) }
            Screen.Home -> HomeScreen(
                app, open = { go(Screen.Details(it)) }, openExpenses = { tab(Screen.Expenses) },
                openReview = { tab(Screen.Review) }, openSettings = { tab(Screen.Settings) },
            )
            Screen.Expenses -> ExpensesScreen(app, open = { go(Screen.Details(it)) }, openReview = { tab(Screen.Review) }, openSettings = { tab(Screen.Settings) })
            is Screen.Details -> DetailsScreen(app, top.id, open = { go(Screen.Details(it)) }, close = { stack.removeAt(stack.lastIndex) })
            Screen.Review -> ReviewScreen(app, open = { go(Screen.Details(it)) })
            Screen.Settings -> SettingsScreen(app, runSetup = { go(Screen.Setup) })
        }
        if (top != Screen.Setup && !keyboardOpen()) {
            FloatingBottomBar(tabItems, tabs.indexOf(top).takeIf { it >= 0 }, { tab(tabs[it]) }, Modifier.align(Alignment.BottomCenter))
        }
    }
}
