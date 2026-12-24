package club.touchtech.openmemeband.ui

import android.view.Choreographer
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.FeatureSettings
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.health.manual
import club.touchtech.openmemeband.health.putManual
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.ManualSample
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    /** Found only once the next app runs, they would be put back before its eyes: a change nobody made, in its history of changes. */
    @Test
    fun `what a test chose is gone before the next app starts`() {
        app.features.update { it.copy(phoneAlarm = true) }
        assertTrue(await { app.features.state.value.phoneAlarm })
        close()
        assertEquals(FeatureState(), runBlocking { FeatureSettings(app).current() })
    }

    /** Between two tests there is no Android for a moment. A reader caught there fails, and the next test hears that the app would have closed. */
    @Test
    fun `what is still being read is over before the next test`() {
        val begun = CountDownLatch(1)
        var over = false
        // As the readers of the screens, which nothing stops halfway.
        CoroutineScope(Dispatchers.Default).launch {
            begun.countDown()
            val until = System.nanoTime() + 300_000_000
            while (System.nanoTime() < until) Math.sqrt(until.toDouble())
            over = true
        }
        begun.await()
        close()
        assertTrue(over)
    }

    /** What the app does with no screen open belongs to no screen: closing one doesn't stop it, and a new test starts another. */
    @Test
    fun `what runs with no screen open ends with its test`() {
        val task = app.features.scope.launch { awaitCancellation() }
        close()
        assertTrue(task.isCompleted)
    }

    /**
     * An app left running hears the settings of every test after it in the process, and what goes wrong in it is laid on whichever
     * test runs then. [RealApp] ends the one it starts, so a test that needs the whole app is one of those; [ScreenTour] ends its own.
     */
    @Test
    fun `whoever starts the whole app ends it`() {
        val config = "application = " + "OpenMemeBandApp::class"
        val starters = File("src/test/kotlin").walk().filter { it.extension == "kt" && config in it.readText() }.map { it.name }
        assertEquals(setOf("RealApp.kt", "ScreenTour.kt"), starters.toSet())
    }
}
