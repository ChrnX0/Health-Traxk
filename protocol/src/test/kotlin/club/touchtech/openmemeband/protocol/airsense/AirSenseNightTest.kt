package club.touchtech.openmemeband.protocol.airsense

import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.protocol.cpap.MaskSpan
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class AirSenseNightTest {
    /** Noon where the machine is, three hours behind UTC. */
    private val noon = Instant.parse("2026-06-01T15:00:00Z").toEpochMilli()

    /** 23:00 of that day and 06:30 of the next. */
    private val on = noon + 11 * HOUR
    private val off = on + 7 * HOUR + 30 * MINUTE

    /** Seven and a half hours at 0.9 events an hour, which are seven of them. */
    private fun day(sessions: List<Pair<Long, Int>> = listOf(on to 450), ahi: Int = 90, more: ProtoWriter.() -> Unit = {}): AirSenseDay =
        AirSenseSummary.days(PretendPages.day(noon, sessions, ahi = ahi, more = more)).single()

    private fun event(type: Int, minute: Int, seconds: Int = 0) = StoredEvent(type, on + minute * MINUTE, seconds * 1000L)

    private val seven = listOf(event(4, 30, 12), event(4, 60, 14), event(3, 90, 11), event(3, 120, 20), event(5, 150, 10), event(2, 180), event(2, 210, 25))

    private val moments = listOf(
        MachineEvent("maskOn", on / 1000 + 7), MachineEvent("therapyStart", on / 1000 + 9), MachineEvent("therapyStop", off / 1000 - 4), MachineEvent("maskOff", off / 1000 - 3),
    )

    @Test
    fun `a night is what the machine added up, with each event and the mask to the second`() {
        val night = assertNotNull(day().night(seven, moments))
        assertEquals(LocalDate.of(2026, 6, 1), night.evening)
        assertEquals(450, night.usageMinutes)
        assertEquals(listOf(0.9, 0.7, 0.1), listOf(night.ahi, night.apneas, night.hypopneas))
        // The leak that myAir gives is the one that 95 % of the night was at or below, in litres a minute: here 0.44 a second.
        assertEquals(26.4, night.leak!!, 1e-9)
        assertEquals(7, night.breathing?.size)
        assertEquals(BreathingEvent("obstructiveApnea", on / 1000 + 1_800 - 12, on / 1000 + 1_800, 12), night.breathing?.first())
        assertEquals(12 + 14 + 11 + 20 + 10, night.apneaSeconds)
        assertEquals(listOf(MaskSpan(on / 1000 + 7, off / 1000 - 4)), night.mask)
        assertEquals(1, night.maskTimes)
        assertTrue(night.timed)
        assertNull(night.score)
    }

    @Test
    fun `without its own log the mask is known to the minute`() {
        val twice = day(listOf(on to 180, on + 200 * MINUTE to 270))
        val spans = listOf(MaskSpan(on / 1000, on / 1000 + 180 * 60), MaskSpan(on / 1000 + 200 * 60, on / 1000 + 470 * 60))
        assertEquals(spans, twice.night(seven, emptyList())?.mask)
        assertEquals(2, twice.night(seven, emptyList())?.maskTimes)
        // A log that begins in the middle of the night has only a part of it.
        assertEquals(spans, twice.night(seven, listOf(MachineEvent("maskOn", spans[1].start), MachineEvent("maskOff", spans[1].end!!)))?.mask)
        // One that never says that the mask came off.
        assertEquals(spans, twice.night(seven, listOf(MachineEvent("maskOn", spans[0].start)))?.mask)
    }

    @Test
    fun `fewer events than the machine counted are not the night's events`() {
        val night = assertNotNull(day().night(seven.take(5), moments))
        assertNull(night.breathing)
        assertNull(night.apneaSeconds)
        assertEquals(0.9, night.ahi)
        assertTrue(!night.timed)
        // It counts whole minutes, so one more or less is no difference.
        assertEquals(6, day().night(seven.take(6), moments)?.breathing?.size)
        assertEquals(7, day(ahi = 80).night(seven, moments)?.breathing?.size)
    }

    @Test
    fun `a night without events says so`() {
        val night = assertNotNull(day(ahi = 0).night(emptyList(), moments))
        assertEquals(emptyList(), night.breathing)
        assertTrue(night.timed)
        assertEquals(0, night.apneaSeconds)
    }

    @Test
    fun `only what is of the breathing, and of that night, is an event`() {
        val others = listOf(
            event(1, 5), event(8, 200), event(9, 230), event(6, 240), event(12, 250),
            StoredEvent(4, noon - MINUTE, 15_000), StoredEvent(4, noon + 24 * HOUR + MINUTE, 15_000),
        )
        val night = assertNotNull(day().night(others + seven, moments))
        assertEquals(listOf("obstructiveApnea", "obstructiveApnea", "centralApnea", "centralApnea", "apnea", "hypopnea", "hypopnea", "rera", "type12"), night.breathing?.map { it.name })
        // The efforts that ended in an awakening aren't in the number an hour, so they don't make up for what is missing.
        assertNull(day().night(seven.take(4) + List(6) { event(6, 240 + it) }, moments)?.breathing)
    }

    @Test
    fun `the time in apnea needs the length of each one`() {
        val unknown = seven.drop(1) + event(4, 31)
        assertEquals(7, day().night(unknown, moments)?.breathing?.size)
        assertNull(day().night(unknown, moments)?.apneaSeconds)
    }

    @Test
    fun `a day without the mask is no night`() {
        assertNull(day(emptyList()).night(seven, moments))
        assertNull(day(emptyList()).off)
    }

    @Test
    fun `the night is over when the mask last came off`() {
        assertEquals(off, day().off)
        assertEquals(on + 470 * MINUTE, day(listOf(on to 180, on + 200 * MINUTE to 270)).off)
        assertEquals(on, day().on)
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
    }
}
