package club.touchtech.openmemeband.ui

import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.operations
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.NewTodayViewModel
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tab under a page stays where it was, to be there on Back. Nobody sees it meanwhile, so it has nothing to do. */
class CoveredTabTest : RealApp() {
    private val store get() = app.features.health.store

    /** Waits until the database is left alone. */
    private fun quiet() {
        var last = store.operations()
        var since = System.nanoTime()
        assertTrue("always at it", await {
            if (store.operations() != last) {
                last = store.operations()
                since = System.nanoTime()
            }
            System.nanoTime() - since > Duration.ofSeconds(1).toNanos()
        })
    }

    /** The steps of a minute that has just gone by, as a sync brings them. */
    private fun sync(steps: Int) {
        val now = Instant.now()
        store.putMinutes(ZoneId.systemDefault().rules.getOffset(now).totalSeconds, listOf(MinuteSample(now.epochSecond / 60 * 60, steps = steps)))
        store.notifyChanged()
    }

    @Test
    fun `what a sync brings is read when the tab is seen again`() {
        open()
        sync(steps = 41)
        assertSees("41 passos")
        go(Route.WorldClocks)
        val covered = System.nanoTime() + Duration.ofSeconds(8).toNanos()
        assertTrue(await { System.nanoTime() > covered })
        quiet()
        val before = store.operations()
        sync(steps = 57)
        quiet()
        val asked = store.operations() - before
        assertTrue("the tab underneath asked $asked times", asked < 40)
        back()
        assertSees("57 passos")
        assertTrue("it asks more than that when it is seen", store.operations() - before - asked > 40)
    }

    @Test
    fun `a page opened first lets the tab read once`() {
        open()
        go(Route.WorldClocks)
        val today = ViewModelProvider(activity)[NewTodayViewModel::class.java]
        assertTrue("Back would find nothing there", await { today.cached(LocalDate.now()) != null })
    }
}
