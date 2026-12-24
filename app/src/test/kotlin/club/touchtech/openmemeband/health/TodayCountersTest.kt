package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.plus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** What the app remembers of the band's live messages of today. */
@OptIn(ExperimentalCoroutinesApi::class)
class TodayCountersTest {
    private var now = ZonedDateTime.of(2026, 12, 23, 18, 30, 0, 0, ZoneId.of("America/Sao_Paulo"))
    private val counts = MutableSharedFlow<RealtimeStats>()
    private val pulses = MutableSharedFlow<Int>()

    private fun TestScope.counters() = TodayCounters(counts, pulses, backgroundScope + UnconfinedTestDispatcher(testScheduler)) { now }

    private suspend fun said(steps: Int, bpm: Int?, band: Int = 1) = counts.emit(RealtimeStats(steps, 300, bpm, 5, band))

    private fun Counted.bpm() = pulses?.let { listOf(it.lowest.bpm, it.highest.bpm, it.last.bpm) }

    private fun at(minutes: Long) = now.plusMinutes(minutes).toEpochSecond()

    private fun clockReads(hour: Int, minute: Int, second: Int = 0) {
        now = now.withHour(hour).withMinute(minute).withSecond(second)
    }

    private val TodayCounters.today get() = state.value[now.toLocalDate()]

    @Test
    fun `the lowest and the highest pulse are kept, each with its time`() = runTest {
        val counters = counters()
        said(100, 74)
        now = now.plusMinutes(1)
        said(120, 131)
        now = now.plusMinutes(1)
        said(130, null)
        // The last one's time is its minute's, so that the same pulse again doesn't redraw the screens.
        now = now.plusSeconds(20)
        said(140, 90)
        now = now.minusSeconds(20)
        with(counters.today!!) {
            assertEquals(140, stats.steps)
            assertNull(stats.heartRate)
            assertEquals(Pulses(lowest = Heard(74, at(-2)), highest = Heard(131, at(-1)), last = Heard(90, at(0))), pulses)
        }
    }

    @Test
    fun `a workout's own pulse counts too, and leaves the steps alone`() = runTest {
        val counters = counters()
        pulses.emit(151)
        assertNull(counters.today!!.stats.steps, "no count was heard yet")
        said(100, 74)
        pulses.emit(160)
        with(counters.today!!) {
            assertEquals(100, stats.steps)
            assertEquals(listOf(74, 160, 160), bpm())
        }
    }

    @Test
    fun `a new day starts from nothing`() = runTest {
        val counters = counters()
        said(100, 131)
        now = now.plusDays(1)
        said(7, 74)
        with(counters.today!!) {
            assertEquals(now.toLocalDate(), date)
            assertEquals(listOf(74, 74, 74), bpm())
        }
    }

    @Test
    fun `a count that goes on after midnight is still yesterday's`() = runTest {
        val counters = counters()
        clockReads(23, 59, 30)
        said(4_200, 88)
        now = now.plusMinutes(1)
        said(4_210, 91)
        with(counters.today!!) {
            assertNull(stats.steps)
            assertEquals(listOf(91, 91, 91), bpm(), "a pulse is of its own moment")
        }
        assertEquals(4_200, counters.state.value[now.toLocalDate().minusDays(1)]!!.stats.steps, "a screen may still be on it")
        said(3, 91)
        assertEquals(3, counters.today!!.stats.steps, "the band's day began too")
        said(5, 91)
        assertEquals(5, counters.today!!.stats.steps)
    }

    @Test
    fun `a band that is ahead begins its day before the phone does`() = runTest {
        val counters = counters()
        clockReads(23, 59, 30)
        said(4_200, 88)
        said(2, 88)
        said(3, 88)
        assertEquals(4_200, counters.today!!.stats.steps)
        now = now.plusMinutes(1)
        said(4, 88)
        assertEquals(4, counters.today!!.stats.steps)
    }

    @Test
    fun `another band's smaller count begins no new day`() = runTest {
        val counters = counters()
        clockReads(23, 50)
        said(8_000, 88)
        clockReads(23, 59)
        said(12, null, band = 2)
        assertEquals(12, counters.today!!.stats.steps)
        now = now.plusMinutes(2)
        said(8_010, 88)
        assertNull(counters.today!!.stats.steps, "the first band's clock is behind, and this is yesterday's")
    }

    @Test
    fun `with nothing to compare with, the first minutes of a day wait`() = runTest {
        val counters = counters()
        clockReads(0, 1)
        said(4_200, null)
        assertNull(counters.today)
        clockReads(0, 2)
        said(14, null)
        assertEquals(14, counters.today!!.stats.steps)
    }
}
