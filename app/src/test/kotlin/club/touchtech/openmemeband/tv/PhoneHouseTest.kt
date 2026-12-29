package club.touchtech.openmemeband.tv

import android.content.Context
import club.touchtech.openmemeband.backup.PhoneMove
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What of the phone keeps it from the TVs of the house. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class PhoneHouseTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    @Config(sdk = [37])
    fun `Android 17 wants a permission, and says no more once it has it`() {
        assertEquals(TvTrouble.PERMISSION, PhoneHouse(context).barred())
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(PhoneMove.LOCAL_NETWORK)
        assertNotEquals(TvTrouble.PERMISSION, PhoneHouse(context).barred())
    }

    @Test
    fun `an older phone is only asked for its network`() {
        assertEquals(if (PhoneMove.localAddress() == null) TvTrouble.NO_NETWORK else null, PhoneHouse(context).barred())
    }
}
