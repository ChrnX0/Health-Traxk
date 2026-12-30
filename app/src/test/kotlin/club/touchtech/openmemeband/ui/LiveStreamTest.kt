package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import android.os.SystemClock
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthHub
import club.touchtech.openmemeband.health.minutes
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSystemClock

/** What the band says once a second while a screen watches: when it stops, when it never starts, and at midnight. */
class LiveStreamTest : RealUse() {
    private val asked get() = band.commands.count { it == "8/45" }

    private fun live() = sees("Ao vivo 88 bpm")

    @Before
    fun counts() {
        band.counters = Counters(steps = 4_200, kcal = 180, heartRate = 88, standingHours = 5)
    }

    /** The open screen has asked for the number. */
    private fun loggedIn() {
        use()
        assertTrue("never asked", await { asked > 0 })
    }

    private fun assertFirstSync() =
        assertTrue("no first sync", await { app.features.health.syncer.status.value.let { !it.running && it.lastSyncMillis != null } })

    /** The sync that follows a login looks after the number too. */
    @Test
    fun `a page that finds the band asks for the number once`() {
        loggedIn()
        assertTrue("${texts()}", await { live() })
        assertFirstSync()
        assertEquals(1, asked)
    }

    @Test
    fun `a pulse that stopped coming isn't live, and is asked for again`() {
        loggedIn()
        assertTrue("${texts()}", await { live() })
        band.deafTo += "8/45"
        band.hush()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        assertTrue("still live: ${texts()}", await { !live() })
        assertTrue("the count holds: ${texts()}", sees("4.200"))
        band.deafTo -= "8/45"
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        assertTrue("$asked requests: ${texts()}", await { live() })
    }

    /** When the app last heard the band, by the phone's clock. */
    private val heardAt
        get() = HealthHub::class.java.getDeclaredField("liveHeardAt").apply { isAccessible = true }.getLong(app.features.health)

    /** A person at rest: neither the pulse nor the steps move, and a band that only tells changes has nothing to say. */
    @Test
    fun `a steady pulse stays live when the band tells only what changes`() {
        band.tellsOnlyChanges = true
        loggedIn()
        assertTrue("${texts()}", await { live() })
        repeat(3) {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(11))
            // Drawing moves the phone's clock three times as fast as the app's own looks at it go by, so nothing is drawn here.
            val limit = DelayClock.now() + Duration.ofSeconds(20).toNanos()
            var gone = false
            while (heardAt != SystemClock.elapsedRealtime() && DelayClock.now() < limit) {
                gone = gone || app.features.health.live.value == null
                DelayClock.giveTime(5)
            }
            assertEquals("not asked again, $asked requests", SystemClock.elapsedRealtime(), heardAt)
            assertFalse("it came and went", gone)
        }
        settle(300)
        assertTrue("${texts()}", live())
    }

    private val ended get() = band.commands.count { it == "8/46" }

    /** Someone sets an alarm with Hoje underneath: a pulse a second, which the band measures for it, would be for nobody. */
    @Test
    fun `a page over the live number lets the band rest`() {
        loggedIn()
        assertTrue("${texts()}", await { live() })
        val before = ended
        go(Route.Alarms)
        assertTrue("the band goes on counting aloud", await { ended > before })
        back()
        assertTrue("$asked requests: ${texts()}", await { live() })
    }

    /** Twenty minutes on another page: what is stored is as old as that, and the next sync of an open Hoje would be five minutes away. */
    @Test
    fun `the live number come back to brings what was measured meanwhile`() {
        loggedIn()
        assertFirstSync()
        val before = ended
        go(Route.Alarms)
        assertTrue("the band goes on counting aloud", await { ended > before })
        asleep(hours = 0, minutes = 20)
        val at = Instant.now().epochSecond / 60 * 60 - 600
        band.memory.add(at, BandMinute(steps = 30, heartRate = 151))
        back()
        val brought = await { app.features.health.store.minutes(at, at + 60).any { it.hr == 151 } }
        assertTrue("last sync: ${app.features.health.syncer.status.value}", brought)
    }

    /** Hoje is a long page and a pulse comes every second: what has no live number in it stays as it was drawn. */
    @OptIn(InternalComposeTracingApi::class)
    @Test
    fun `a new pulse does not do the whole page again`() {
        val made = CopyOnWriteArrayList<String>()
        val rest = listOf("NewTodayTab", "Drawn").map { "club.touchtech.openmemeband.ui.today.$it (" }
        fun madeAgain() = rest.filter { name -> made.any { it.startsWith(name) } }
        Composer.setTracer(object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) { made += info }
            override fun traceEventEnd() = Unit
        })
        // The page is done again at each new minute too, so the minute doesn't end here. Waiting goes by faster in a test than the clock on the
        // wall: in the last seconds of a minute the page looked at the clock over and over, and each look did it again.
        val now = System.currentTimeMillis()
        ScreenClock.millis = { now }
        try {
            loggedIn()
            assertTrue("${texts()}", await { live() })
            tap(app.getString(R.string.line_open_day))
            assertTrue("the page and its ribbon go by other names: ${madeAgain()}", await { madeAgain() == rest })
            assertFirstSync()
            waitForReaders()
            // What the band brought may still be read once more, and that may come with one of them.
            val times = (91..93).map { pulse ->
                made.clear()
                band.counters = band.counters.copy(steps = 4_100 + pulse, heartRate = pulse)
                assertTrue("${texts()}", await { sees("Ao vivo $pulse bpm") })
                madeAgain()
            }
            assertTrue("made again for each pulse: $times", times.any { it.isEmpty() })
        } finally {
            Composer.setTracer(null)
            ScreenClock.millis = System::currentTimeMillis
        }
    }

    /** The page of the number itself: the band isn't told to stop and to start again. */
    @Test
    fun `the number goes on living on its own page`() {
        loggedIn()
        assertTrue("${texts()}", await { live() })
        val before = ended
        go(Route.MetricDetail(Metric.HEART_RATE))
        pass(Duration.ofSeconds(8))
        assertEquals("$asked requests: ${texts()}", before, ended)
        band.counters = band.counters.copy(heartRate = 93)
        assertSees("93 bpm")
    }

    /** Up to ten minutes with the eyes on one number. */
    @Test
    fun `a breathing session shows no pulse from before the band was left behind`() {
        loggedIn()
        go(Route.Breathing)
        tap("10 min")
        // Otherwise each frame drawn moves the phone's clock by itself, and the session is over as soon as it begins.
        ShadowChoreographer.setPaused(true)
        tap("Começar")
        assertSees("88 bpm")
        band.carryAway()
        assertTrue("still there: ${texts()}", await { !sees("88 bpm") })
        assertSees("Parar")
    }

    /** Up to a minute with the eyes on one number. What was pressed stays under the finger, and only what was asked for is kept. */
    @Test
    fun `a minute at rest can be stopped, begun again, kept and deleted`() {
        loggedIn()
        tap("Medir em repouso")
        tap("Deitado(a)")
        val begin = find("Começar", ::inFront) { SemanticsActions.OnClick in it.config }.boundsInRoot
        tap("Começar")
        assertTrue("${texts()}", await { sees("Segundos com leitura: 3") })
        assertEquals("what was pressed went away", listOf(begin), inFront().filter { words(it) == "Começar" }.map { it.boundsInRoot })
        tap("Cancelar")
        assertSees("Segundos com leitura: 0")
        tap("Começar")
        pass(Duration.ofSeconds(62))
        assertSees("Em repouso: 88 bpm · de 88 a 88 bpm")
        tap("Recomeçar")
        assertSees("0 de 60 segundos")
        tap("Começar")
        pass(Duration.ofSeconds(62))
        tap("Salvar a medição")
        assertSees("Deitado(a) · 88 bpm, de 88 a 88")
        tap("Excluir a medição salva")
        assertGone("Última medição")
        tap("Cancelar")
        assertGone("Postura")
    }

    /** It is the pulse of now that is measured, whatever day the page behind the sheet shows. The person was sent back to today first. */
    @Test
    fun `a minute at rest can be measured with another day in view`() {
        loggedIn()
        tap("Dia anterior")
        assertTrue("the band goes on counting aloud", await { ended > 0 })
        tap("Medir em repouso")
        tap("Começar")
        val heard = await { sees("Segundos com leitura: 3") }
        assertTrue("$asked requests: ${texts()}", heard)
        val before = ended
        tap("Cancelar")
        tap("Cancelar")
        assertTrue("the band goes on counting aloud for nobody", await { ended > before })
    }

    @Test
    fun `a request that got lost is made again`() {
        band.deafTo += "8/45"
        loggedIn()
        band.deafTo -= "8/45"
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        assertTrue("$asked requests: ${texts()}", await { live() })
        assertSees("4.200")
    }

    /** The phone can be left open on the week, which holds today. */
    @Test
    fun `an open week goes on counting with the wrist`() {
        loggedIn()
        tap("Histórico")
        assertSees("4.200")
        band.counters = band.counters.copy(steps = 4_350, kcal = 188)
        assertSees("4.350")
        assertSees("188 kcal")
        val off = band.commands.count { it == "8/46" }
        tap("Período anterior")
        assertTrue("an earlier week needs no live count", await { band.commands.count { it == "8/46" } > off })
    }

    /** Late in the evening, with the band's clock a few seconds away from the phone's. */
    private fun beforeMidnight() {
        atHour(23, 57)
        band.memory.add(Instant.now().epochSecond - 600, BandMinute(steps = 3_900, heartRate = 74))
        use()
        assertSees("4.200")
    }

    private val shownToday get() = ViewModelProvider(activity)[HealthViewModel::class.java].today.value

    @Test
    fun `yesterday's count isn't today's`() {
        beforeMidnight()
        later(3)
        assertTrue(await { shownToday == LocalDate.now() })
        assertTrue("${texts()}", await { !sees("4.200") })
        band.counters = Counters(steps = 12, kcal = 1, heartRate = 88)
        later(3)
        assertSees("Passos até agora 12")
    }

    @Test
    fun `the day that ends keeps its count until the screen moves on`() {
        beforeMidnight()
        val ending = LocalDate.now()
        later(3)
        band.counters = Counters(steps = 12, kcal = 1, heartRate = 88)
        assertTrue(await { app.features.health.live.value?.steps == 12 })
        settle(300)
        assertEquals("too late to see it", ending, shownToday)
        assertTrue("${texts()}", sees("4.200"))
    }
}
