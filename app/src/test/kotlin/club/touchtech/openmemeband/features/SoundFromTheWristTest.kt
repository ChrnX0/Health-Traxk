package club.touchtech.openmemeband.features

import android.Manifest
import android.content.pm.PackageManager
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * What the band changes of the phone's sound: the music's volume, the ringer, a call's ringing, and the volume "find phone" rings
 * at. JUnit 4, for Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SoundFromTheWristTest {
    /**
     * Android 17 ignores all of that, without a word, from an app in the background whose service wasn't started by hand: after a
     * restart of the phone, until someone opens the app. It lets through who may set exact alarms (HardeningEnforcer.java of
     * android17-release), which Android gives at the installation, with no question.
     */
    @Test
    fun `the phone obeys the band after a restart too`() {
        val context = RuntimeEnvironment.getApplication()
        val asked = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertTrue(asked.sorted().toString(), Manifest.permission.USE_EXACT_ALARM in asked)
    }
}
