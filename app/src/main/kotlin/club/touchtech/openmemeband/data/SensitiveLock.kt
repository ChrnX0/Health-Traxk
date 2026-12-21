package club.touchtech.openmemeband.data

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import club.touchtech.openmemeband.protocol.activity.SensitiveLockPolicy
import club.touchtech.openmemeband.widget.HomeWidgets
import club.touchtech.openmemeband.widget.SleepWidget
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Optional lock of sensitive data (idea 085): when on, opening the app and exporting measurements
 * ask for biometrics or the Android screen lock (PIN, pattern or password).
 *
 * Uses the platform [BiometricPrompt] (API 29+), so no extra library or FragmentActivity is needed.
 * The setting lives in `shared_prefs/sensitive_lock.xml`, which is deliberately not in
 * `AppBackup.PATHS`: a restored backup must never lock someone out of a phone without a screen lock.
 * If the phone's screen lock is removed later, the lock stops asking (the settings row says so):
 * removing it already required the phone's credential.
 */
internal object SensitiveLock {
    private const val PREFS = "sensitive_lock"
    private const val KEY_ENABLED = "enabled"

    private val _locked = MutableStateFlow(false)

    /** True while the app content must stay hidden behind the lock screen. */
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    @Volatile private var started = false
    @Volatile private var authenticating = false
    @Volatile private var backgroundedAt: Long? = null
    @Volatile private var lastUnlockAt: Long? = null

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun now() = SystemClock.elapsedRealtime()

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    /** Whether the phone has a screen lock or biometrics the prompt can use. */
    fun isAvailable(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.getSystemService(BiometricManager::class.java)
                ?.canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
        } else {
            context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
        }

    /** The lock is on and can actually ask. */
    fun isActive(context: Context): Boolean = isEnabled(context) && isAvailable(context)

    /** Turns the lock on or off. Callers authenticate first, so the change itself is proven. */
    fun setEnabled(activity: Activity, enabled: Boolean) {
        prefs(activity).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (!enabled) _locked.value = false
        HomeWidgets.refresh(activity, SleepWidget::class.java)
        applyWindowPolicy(activity)
    }

    /** Process start: a cold start with the lock on begins locked. */
    fun onCreate(activity: Activity) {
        if (!started) {
            started = true
            _locked.value = isActive(activity)
        }
        applyWindowPolicy(activity)
    }

    fun onStop() {
        // The PIN screen of the prompt is another activity: it stops ours without leaving the app.
        if (!authenticating) backgroundedAt = now()
    }

    fun onStart(context: Context) {
        val away = backgroundedAt ?: return
        backgroundedAt = null
        if (SensitiveLockPolicy.lockOnReturn(isActive(context), away, lastUnlockAt, now())) _locked.value = true
    }

    /** Whether an export must ask now, or a very recent unlock can be reused. */
    fun exportNeedsAuth(context: Context): Boolean =
        SensitiveLockPolicy.exportNeedsAuth(isActive(context), lastUnlockAt, now())

    /** Hides the app's content from the recent-apps preview while the lock is on (Android 13+). */
    fun applyWindowPolicy(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.setRecentsScreenshotEnabled(!isEnabled(activity))
        }
    }

    /** Shows the system prompt; true once the user authenticates. Cancelling or an error returns false. */
    suspend fun authenticate(activity: Activity, title: String, subtitle: String): Boolean =
        suspendCancellableCoroutine { continuation ->
            val builder = BiometricPrompt.Builder(activity).setTitle(title).setSubtitle(subtitle)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setAllowedAuthenticators(AUTHENTICATORS)
            } else {
                @Suppress("DEPRECATION")
                builder.setDeviceCredentialAllowed(true)
            }
            val signal = CancellationSignal()
            continuation.invokeOnCancellation {
                authenticating = false
                signal.cancel()
            }
            authenticating = true
            builder.build().authenticate(signal, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    authenticating = false
                    lastUnlockAt = now()
                    _locked.value = false
                    if (continuation.isActive) continuation.resume(true)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    authenticating = false
                    if (continuation.isActive) continuation.resume(false)
                }
            })
        }

    // Weak biometrics (face unlock on many phones) or the screen lock: this gate protects the
    // interface, not a key, so it accepts what the phone itself accepts to unlock.
    private const val AUTHENTICATORS =
        BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
}
