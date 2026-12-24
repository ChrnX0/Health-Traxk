package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.features.WristRing
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What became of the phone's last alarm on the wrist. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class WristRingStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    @Test
    fun `before the first alarm there is nothing to tell`() = assertNull(WristRingStore.last(context))

    @Test
    fun `the last alarm takes the place of the one before`() {
        WristRingStore.keep(context, 1_700_000_000, WristRing.SNOOZED)
        assertEquals(WristRingStore.Last(1_700_000_000, WristRing.SNOOZED), WristRingStore.last(context))
        WristRingStore.keep(context, 1_700_000_600, WristRing.OFF)
        assertEquals(WristRingStore.Last(1_700_000_600, WristRing.OFF), WristRingStore.last(context))
    }

    @Test
    fun `an end that this version doesn't know is not told`() {
        File(context.filesDir, "phone_alarm.json").writeText("""{"at":1700000000,"end":"SANG"}""")
        assertNull(WristRingStore.last(context))
    }
}
