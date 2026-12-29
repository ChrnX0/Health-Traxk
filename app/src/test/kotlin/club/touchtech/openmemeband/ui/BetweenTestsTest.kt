package club.touchtech.openmemeband.ui

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.view.Choreographer
import android.widget.RemoteViews
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandSettings
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.FeatureSettings
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.health.HistoryCheck
import club.touchtech.openmemeband.health.manual
import club.touchtech.openmemeband.health.putManual
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.ManualSample
import club.touchtech.openmemeband.ui.today.NewTodayViewModel
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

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

    /** What was shared with the app of a later test went to a screen that this one had left open, and the test waited for it in vain. */
    @Test
    fun `a screen doesn't outlive the next one`() {
        open()
        val first = activity
        open()
        assertTrue(first.isDestroyed)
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

    /** The setup page began at its second step, with the band of a test that was over. */
    @Test
    fun `the band of a test is gone before the next app starts`() {
        fun kept() = runBlocking { app.bandManager.settings.settings.first() }
        SimulatedBand(app).connect()
        assertEquals(SimulatedBand.ADDRESS, kept().band?.address)
        close()
        assertEquals(BandSettings(band = null, authKey = null), kept())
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

    /** A reader may be waiting for its turn at the database: its thread does nothing then, and yet it isn't over. */
    @Test
    fun `what a page still waits to read is over before the next test`() {
        open()
        fun reading() = Thread.getAllStackTraces().values.any { at -> at.any { it.className == NewTodayViewModel::class.java.name && it.methodName == "load" } }
        val free = holdDatabase()
        ViewModelProvider(activity)[NewTodayViewModel::class.java].refresh()
        assertTrue("Hoje reads nothing", await { reading() })
        free(500)
        close()
        assertFalse(reading())
    }

    /** As above, for what no page shows yet. */
    @Test
    fun `what a view model still waits for is over before the next test`() {
        open()
        val begun = CountDownLatch(1)
        var over = false
        ViewModelProvider(activity)[NewTodayViewModel::class.java].viewModelScope.launch(Dispatchers.IO) {
            begun.countDown()
            Thread.sleep(500)
            over = true
        }
        begun.await()
        close()
        assertTrue(over)
    }

    /** As above, for what the app reads or stores with no screen, such as a widget. */
    @Test
    fun `what waits for the database with no screen open is over before the next test`() {
        val free = holdDatabase()
        val begun = CountDownLatch(1)
        var over = false
        CoroutineScope(Dispatchers.Default).launch {
            begun.countDown()
            store.manual(0, Long.MAX_VALUE)
            val until = System.nanoTime() + 300_000_000
            while (System.nanoTime() < until) Math.sqrt(until.toDouble())
            over = true
        }
        begun.await()
        free(500)
        close()
        assertTrue(over)
    }

    /**
     * On a phone the home screen draws the widgets, in its own time. Drawn where the app changes them, in the background, they and the screen that
     * opens meanwhile wrote together in a list of Android's that is made for one thread. It was spoiled, and no test after that could end.
     */
    @Test
    fun `a widget is not drawn in the background, next to the screen that opens`() {
        val widgets = AppWidgetManager.getInstance(app)
        // Of nobody's, so that the app leaves it alone.
        val id = shadowOf(widgets).createWidget(AppWidgetProvider::class.java, R.layout.home_widget)
        fun value() = shadowOf(widgets).getViewFor(id).findViewById<TextView>(R.id.widget_value).text.toString()
        thread { widgets.updateAppWidget(id, RemoteViews(app.packageName, R.layout.home_widget).apply { setTextViewText(R.id.widget_value, "100%") }) }.join()
        assertEquals(app.getString(R.string.traxk_widget_none), value())
        assertTrue(await { value() == "100%" })
    }

    /** Keeps the only connection to the database until some milliseconds after what it gives back is called. */
    private fun holdDatabase(): (Long) -> Unit {
        val held = CountDownLatch(1)
        val asked = LinkedBlockingQueue<Long>()
        thread {
            val db = store.writableDatabase
            db.beginTransaction()
            held.countDown()
            Thread.sleep(asked.take())
            db.endTransaction()
        }
        held.await()
        return { asked += it }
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
        val sources = File("src/test/kotlin").walk().filter { it.extension == "kt" }.associate { it.name to it.readText() }
        fun with(app: String) = sources.filterValues { "application = $app::class" in it }.keys
        assertEquals(setOf("RealApp.kt", "ScreenTour.kt"), with("WholeApp"))
        // What that one puts off for later would run.
        assertEquals(emptySet<String>(), with("OpenMemeBandApp"))
    }

    /** Whoever asks for WorkManager first begins it, and that may be the app: what a test put off would run in a later one. */
    @Test
    fun `what is put off for later is only listed`() {
        open()
        val manager = WorkManager.getInstance(app)
        val work = OneTimeWorkRequestBuilder<HistoryCheck>().build()
        manager.enqueue(work).result.get()
        settle(1_000)
        assertEquals(WorkInfo.State.ENQUEUED, manager.getWorkInfoById(work.id).get()!!.state)
        manager.cancelWorkById(work.id).result.get()
    }
}
