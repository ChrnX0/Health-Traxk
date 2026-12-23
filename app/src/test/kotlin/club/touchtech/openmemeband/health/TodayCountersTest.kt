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

    private suspend fun said(steps: Int, bpm: Int?) = counts.emit(RealtimeStats(steps, 300, bpm, 5))

    private fun Counted.bpm() = pulses?.let { listOf(it.lowest.bpm, it.highest.bpm, it.last.bpm) }

    private fun at(minutes: Long) = now.plusMinutes(minutes).toEpochSecond()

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
        with(counters.state.value!!) {
            assertEquals(140, stats.steps)
            assertNull(stats.heartRate)
            assertEquals(Pulses(lowest = Heard(74, at(-2)), highest = Heard(131, at(-1)), last = Heard(90, at(0))), pulses)
        }
    }

    @Test
    fun `a workout's own pulse counts too, and leaves the steps alone`() = runTest {
        val counters = counters()
        pulses.emit(151)
        assertNull(counters.state.value!!.stats.steps, "no count was heard yet")
        said(100, 74)
        pulses.emit(160)
        with(counters.state.value!!) {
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
        with(counters.state.value!!) {
            assertEquals(now.toLocalDate(), date)
            assertEquals(listOf(74, 74, 74), bpm())
        }
    }
}
