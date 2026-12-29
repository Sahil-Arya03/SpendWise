package moneytrack.app.ui

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import moneytrack.app.MoneyTrackApp
import moneytrack.app.security.SecureWindow

class MainActivity : FragmentActivity() {
    private val app get() = application as MoneyTrackApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SecureWindow.apply(this)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    val locked by app.appLock.locked.collectAsStateWithLifecycle()
                    val setupDone by produceState<Boolean?>(null) { value = app.database.settings().setting(SETUP_DONE) == "true" }
                    when {
                        setupDone == null -> Unit
                        locked -> LockScreen { app.appLock.prompt(this@MainActivity) }
                        else -> MoneyTrackUi(app, startWithSetup = setupDone == false)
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
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Money Track is locked", style = MaterialTheme.typography.titleLarge)
        Text("Payments are still being recorded in the background.")
        Button(onClick = onUnlock, modifier = Modifier.padding(top = 16.dp)) { Text("Unlock") }
    }
}
