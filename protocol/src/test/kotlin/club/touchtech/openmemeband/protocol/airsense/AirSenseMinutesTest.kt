package club.touchtech.openmemeband.protocol.airsense

import club.touchtech.openmemeband.protocol.cpap.CpapMinute
import club.touchtech.openmemeband.protocol.cpap.Spread
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class AirSenseMinutesTest {
    private val noon = Instant.parse("2026-06-01T15:00:00Z").toEpochMilli()

    /** 23:00:20 where the machine is: what it measures doesn't begin on a whole minute. */
    private val on = noon + 11 * 60 * MINUTE + 20_000
    private val first = (on - 20_000) / 1000

    /** The numbers of the day are those of [PretendPages.day]: half of the time at 10.2 cmH₂O and 12 L/min, 95 % at 11.4 and 26.4. */
    private val day = AirSenseSummary.days(PretendPages.day(noon, listOf(on to LENGTH))).single()

    /** Nine minutes of ten at [low] and the other at [high]. */
    private fun counts(low: Int, high: Int, size: Int = LENGTH) = List(size) { if (it % 10 == 9) high else low }

    private fun log(vararg signals: Triple<Int, Int, List<Int>>, start: Long = on, every: Int = 1) = AirSensePages.minutes(PretendPages.minutes(start, *signals, every = every)).runs

    private val pressure = Triple(2, 4, counts(51, 57))
    private val expiratory = Triple(3, 2, counts(36, 43))
    private val leak = Triple(1, 4, counts(10, 22))
    private val breaths = Triple(4, 4, counts(58, 77))
    private val ventilation = Triple(6, 8, counts(18, 28))

    @Test
    fun `each minute has all that was measured in it`() {
        val minutes = day.byMinute(log(leak, pressure, expiratory, breaths, ventilation))
        assertEquals(LENGTH, minutes.size)
        assertEquals(List(LENGTH) { first + it * 60L }, minutes.map { it.time })
        assertEquals(CpapMinute(first, pressure = 10.2, expiratory = 7.2, leak = 12.0, breaths = 14.5, ventilation = 7.2), minutes.first())
        assertEquals(11.4, minutes[9].pressure)
    }

    @Test
    fun `what isn't what the machine added up is left out, and the rest stays`() {
        // As if a step were worth half of what it is.
        val twice = Triple(1, 4, counts(20, 44))
        val minutes = day.byMinute(log(twice, pressure))
        assertTrue(minutes.all { it.leak == null && it.pressure != null })
        assertEquals(listOf(MinuteSignal.LEAK), day.doubtful(log(twice, pressure)))
        assertEquals(emptyList(), day.doubtful(log(leak, pressure)))
        // Half of the night agrees by chance with a leak near zero: what 95 % of it reached has to agree too.
        val dry = day.copy(detail = day.detail?.copy(leak = Spread(0.0, 12.0, 30.0)))
        assertEquals(listOf(MinuteSignal.LEAK), dry.doubtful(log(Triple(1, 4, counts(0, 22)))))
        assertEquals(emptyList(), dry.doubtful(log(Triple(1, 4, counts(0, 10)))))
        // There is nothing to hold it against.
        assertEquals(listOf(MinuteSignal.LEAK), day.copy(detail = null).doubtful(log(leak)))
    }

    @Test
    fun `a part of the night can't be held against the whole of it`() {
        val part = log(Triple(2, 4, counts(51, 57, LENGTH / 3)))
        assertEquals(listOf(MinuteSignal.INSPIRATORY_PRESSURE), day.doubtful(part))
        assertEquals(emptyList(), day.byMinute(part))
    }

    @Test
    fun `the finer logs stand in for what is missing or doubtful`() {
        fun fine(signal: AirSenseSignal, low: Int, high: Int) =
            AirSensePages.signals(PretendPages.stretch(signal, on, counts(low, high).flatMap { value -> List(30) { value } })).runs
        // In steps of 0.2: 0.2 L/s are 12 L/min, and 0.4 are 24.
        val finer = fine(AirSenseSignal.INSPIRATORY_PRESSURE, 51, 57) + fine(AirSenseSignal.LEAK, 1, 2)
        val twice = Triple(1, 4, counts(20, 44))
        val minutes = day.byMinute(log(twice, breaths), finer)
        assertEquals(LENGTH, minutes.size)
        assertEquals(CpapMinute(first + 540, pressure = 11.4, expiratory = null, leak = 24.0, breaths = 19.25, ventilation = null), minutes[9])
        assertEquals(List(LENGTH) { first + it * 60L }, minutes.map { it.time })
        // What the log of each minute has right isn't replaced.
        assertEquals(10.2, day.byMinute(log(pressure), fine(AirSenseSignal.INSPIRATORY_PRESSURE, 40, 40)).first().pressure)
    }

    @Test
    fun `the finer logs are wanted only for what isn't there or is doubtful`() {
        assertEquals(emptyList(), day.wants(log(leak, pressure)))
        assertEquals(listOf(AirSenseSignal.LEAK), day.wants(log(Triple(1, 4, counts(20, 44)), pressure)))
        assertEquals(listOf(AirSenseSignal.LEAK, AirSenseSignal.INSPIRATORY_PRESSURE), day.wants(emptyList()))
        // There is nothing to hold the log of each minute against, and the finer ones have been proven.
        assertEquals(listOf(AirSenseSignal.LEAK, AirSenseSignal.INSPIRATORY_PRESSURE), day.copy(detail = null).wants(log(leak, pressure)))
        // No finer log has the others.
        assertEquals(emptyList(), day.wants(log(leak, pressure, Triple(4, 4, counts(1, 2)))))
    }

    @Test
    fun `the minutes of other nights are left out`() {
        val before = log(pressure, start = on - 24 * 60 * MINUTE)
        assertEquals(LENGTH, day.byMinute(before + log(pressure)).size)
        assertEquals(emptyList(), day.byMinute(before))
    }

    @Test
    fun `the night comes in as many stretches as times the mask went on`() {
        val half = LENGTH / 2
        val later = on + (half + 15) * MINUTE + 25_000
        val minutes = day.byMinute(log(Triple(2, 4, counts(51, 57, half))) + log(Triple(2, 4, counts(51, 57, half)), start = later))
        assertEquals(LENGTH, minutes.size)
        assertEquals(first + (half + 15) * 60, minutes[half].time)
    }

    @Test
    fun `a log with a number for every so many minutes has only those`() {
        val minutes = day.byMinute(log(Triple(2, 4, counts(51, 57, LENGTH / 2)), every = 2))
        assertEquals(LENGTH / 2, minutes.size)
        assertEquals(listOf(first, first + 120), minutes.take(2).map { it.time })
    }

    private companion object {
        const val MINUTE = 60_000L
        const val LENGTH = 400
    }
}
