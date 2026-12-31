package spendwise.app.ui

import android.os.Bundle
import android.graphics.Color as AndroidColor
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import spendwise.app.SpendWiseApp
import spendwise.app.security.SecureWindow
import spendwise.app.ui.components.BodyText
import spendwise.app.ui.components.Headline
import spendwise.app.ui.components.PrimaryPill
import spendwise.app.ui.theme.SpendWiseTheme
import spendwise.app.ui.theme.SwColors
import spendwise.app.ui.theme.SwIcons
import spendwise.app.ui.theme.SwShapes
import spendwise.app.ui.theme.meshBackground

class MainActivity : FragmentActivity() {
    private val app get() = application as SpendWiseApp

    override fun onCreate(savedInstanceState: Bundle?) {
        // The app has one light look, so the system bars always get dark icons.
        val bars = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        super.onCreate(savedInstanceState)
        SecureWindow.apply(this)
        setContent {
            SpendWiseTheme {
                Surface(Modifier.fillMaxSize(), color = SwColors.Canvas) {
                    val locked by app.appLock.locked.collectAsStateWithLifecycle()
                    val setupDone by produceState<Boolean?>(null) { value = app.database.settings().setting(SETUP_DONE) == "true" }
                    when {
                        setupDone == null -> Unit
                        locked -> LockScreen { app.appLock.prompt(this@MainActivity) }
                        else -> SpendWiseUi(app, startWithSetup = setupDone == false)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            app.appLock.onForeground()
            if (app.appLock.locked.value) app.appLock.prompt(this@MainActivity)
        }
        app.scanSmsOnOpen()
        app.namePlacesOnOpen()
    }

    override fun onStop() {
        super.onStop()
        app.scope.launch { app.appLock.onBackground() }
    }

    companion object {
        const val SETUP_DONE = "setup_done"
    }
}

@androidx.compose.runtime.Composable
private fun LockScreen(onUnlock: () -> Unit) {
    Column(
        Modifier.fillMaxSize().meshBackground().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
    ) {
        Box(Modifier.size(64.dp).background(SwColors.Ink, SwShapes.Pill), contentAlignment = Alignment.Center) { Icon(SwIcons.Lock, null, tint = Color.White) }
        Headline("SpendWise", "is locked.")
        BodyText("Payments are still being recorded in the background.")
        PrimaryPill("Unlock", onUnlock, Modifier.fillMaxWidth())
    }
}
