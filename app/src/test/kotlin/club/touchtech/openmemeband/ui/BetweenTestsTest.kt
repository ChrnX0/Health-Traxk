package club.touchtech.openmemeband.ui

import android.view.Choreographer
import club.touchtech.openmemeband.health.manual
import club.touchtech.openmemeband.health.putManual
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.ManualSample
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the app of one test can still do to the next: tests that fail now and then with nothing wrong in the app. */
class BetweenTestsTest : RealApp() {
    private val store get() = app.features.health.store

    /** Robolectric clears the Choreographer before the looper: a frame asked for in between is noted, and never comes. */
    @Test
    fun `a frame asked for between two tests does not stop the next screen`() {
        Choreographer::class.java.getDeclaredField("mFrameScheduled").apply { isAccessible = true }.setBoolean(Choreographer.getInstance(), true)
        startEmpty()
        open()
        assertSees("Hoje")
    }

    /** The app of a test starts before its [startEmpty], and reads what the last one stored. */
    @Test
    fun `what a test stored is gone before the next app starts`() {
        store.putManual(listOf(ManualSample(1_790_000_000, ManualKind.SPO2, 97)))
        assertEquals(1, store.manual(0, Long.MAX_VALUE).size)
        close()
        assertEquals(0, store.manual(0, Long.MAX_VALUE).size)
    }
}
