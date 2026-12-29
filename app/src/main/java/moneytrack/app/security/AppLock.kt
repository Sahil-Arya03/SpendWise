package moneytrack.app.security

import android.app.Activity
import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import moneytrack.app.data.SettingEntity
import moneytrack.app.data.SettingsDao

/**
 * Hides the app's screens behind the phone's fingerprint, face or screen lock. Only the screens
 * are locked: notification capture and the SMS scan keep running, and the data stays encrypted by
 * the Keystore key either way.
 */
class AppLock(private val settings: SettingsDao) {
    private val _locked = MutableStateFlow(true)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    suspend fun isEnabled(): Boolean = settings.setting(KEY) == "true"

    suspend fun setEnabled(enabled: Boolean) {
        settings.putSetting(SettingEntity(KEY, enabled.toString()))
        if (!enabled) _locked.value = false
    }

    /** Called when the app is opened. Without the lock turned on, nothing is asked. */
    suspend fun onForeground() {
        if (!isEnabled()) _locked.value = false
    }

    /** Called when the app leaves the screen, so the next opening asks again. */
    suspend fun onBackground() {
        if (isEnabled()) _locked.value = true
    }

    fun unlocked() {
        _locked.value = false
    }

    /** Shows the system prompt. Biometrics with the device PIN, pattern or password as a fallback. */
    fun prompt(activity: FragmentActivity, onError: (String) -> Unit = {}) {
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = unlocked()
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onError(errString.toString())
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Money Track")
            .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
            .build()
        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback).authenticate(info)
    }

    companion object {
        const val KEY = "app_lock_enabled"

        /** False when the phone has no screen lock at all, so the app lock cannot be turned on. */
        fun canLock(activity: Activity): Boolean =
            BiometricManager.from(activity).canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS
    }
}

/** Keeps the app's contents out of Recents and blocks screenshots and screen recording. */
object SecureWindow {
    fun apply(activity: Activity) = activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
}
