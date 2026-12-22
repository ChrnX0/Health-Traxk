package club.touchtech.openmemeband.data

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager
import org.robolectric.shadows.ShadowSystemClock

/** Leaving the app with the lock on. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class SensitiveLockTest {
    @Test
    fun `leaving while the prompt is open still locks`() {
        val context: Context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("sensitive_lock", Context.MODE_PRIVATE).edit().putBoolean("enabled", true).commit()
        Shadow.extract<ShadowBiometricManager>(context.getSystemService(BiometricManager::class.java)).setCanAuthenticate(true)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        // An export asks; the user goes home instead of answering and comes back much later.
        scope.launch { SensitiveLock.authenticate(Robolectric.buildActivity(Activity::class.java).get(), "Export", "") }
        assertFalse(SensitiveLock.locked.value)
        SensitiveLock.onStop()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(30))
        SensitiveLock.onStart(context)
        assertTrue(SensitiveLock.locked.value)
        scope.cancel()
    }
}
