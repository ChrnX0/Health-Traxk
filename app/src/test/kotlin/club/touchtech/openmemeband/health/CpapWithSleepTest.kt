package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapDetail
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.protocol.cpap.Spread
import club.touchtech.openmemeband.protocol.data.Span
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Which night of the CPAP and which sleep of the band are the same night, from either of the two. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class CpapWithSleepTest {
    private lateinit var store: HealthStore
    private val zone = ZoneId.of("America/Sao_Paulo")

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    private val evening = LocalDate.of(2026, 1, 8)

    private fun at(time: String): Long = OffsetDateTime.parse("2026-01-$time:00-03:00").toEpochSecond()

    /** The mask on from the first moment to the second, and again for as many more. */
    private fun worn(of: LocalDate, vararg moments: String, events: List<BreathingEvent> = emptyList()) = CpapNight(
        of, usageMinutes = 400, breathing = events, machine = moments.mapIndexed { i, time -> MachineEvent(if (i % 2 == 0) "maskOn" else "maskOff", at(time)) },
    )

    private fun event(time: String, name: String = "hypopnea") = BreathingEvent(name, at(time), at(time) + 12, 12)

    /** The band's sleep, all of it light unless [stages] says how it went on from each moment. */
    private fun slept(from: String, to: String, vararg stages: Pair<SleepStage, String>, nap: Boolean = false) {
        val steps = stages.toList().ifEmpty { listOf(SleepStage.LIGHT to from) }
        val times = steps.map { at(it.second) } + at(to)
        store.putSleep(
            HealthStore.Sleep(at(from), at(to), -10_800, 0, ((at(to) - at(from)) / 60).toInt(), 0, 0, null, 55, 96, nap),
            steps.indices.map { HealthStore.Stage(times[it], times[it + 1], steps[it].first) }, "sleep$from",
        )
    }

    private fun night(of: LocalDate = evening) = store.cpapNight(of, zone)

    /** What the Sleep page finds for the day the person woke on. */
    private fun from(day: LocalDate): CpapWithSleep? {
        val slept = store.sleeps(0, at("20T00:00")).byDay(zone).single { it.date == day }
        return store.cpapOf(day, store.whole(listOf(slept)).getValue(day))
    }

    @Test
    fun `a night of the CPAP goes with the sleep the band recorded in its hours, from either of them`() {
        store.putCpap(listOf(worn(evening.minusDays(1), "07T23:00", "08T06:00"), worn(evening, "08T23:00", "09T05:52", events = listOf(event("09T01:30")))))
        slept("07T23:10", "08T06:10")
        slept("08T23:10", "09T06:00", SleepStage.LIGHT to "08T23:10", SleepStage.DEEP to "09T01:00")
        val found = night()!!
        assertEquals(evening, found.night.evening)
        assertEquals(evening.plusDays(1), found.day)
        assertEquals(at("08T23:10") to at("09T06:00"), found.sleep!!.session.start to found.sleep.session.end)
        assertEquals(
            listOf(SleepSegment(at("08T23:10"), at("09T01:00"), SleepStage.LIGHT), SleepSegment(at("09T01:00"), at("09T06:00"), SleepStage.DEEP)),
            found.stages,
        )
        assertEquals("from the mask, which went on first, to waking up", Span(at("08T23:00"), at("09T06:00")), found.hours)
        val same = from(evening.plusDays(1))!!
        assertEquals(listOf(found.night, found.day, found.stages, found.hours), listOf(same.night, same.day, same.stages, same.hours))
        assertEquals(evening.minusDays(1), from(evening)!!.night.evening)
    }

    @Test
    fun `each event and the time with the mask on go to the stages of that sleep`() {
        store.putCpap(listOf(worn(evening, "08T23:00", "09T05:30", events = listOf(event("08T23:05"), event("09T00:30"), event("09T01:30"), event("09T02:30"), event("09T02:40", "rera")))))
        slept("08T23:10", "09T06:00", SleepStage.LIGHT to "08T23:10", SleepStage.DEEP to "09T01:00")
        val found = night()!!
        assertEquals(mapOf(null to 1, SleepStage.LIGHT to 1, SleepStage.DEEP to 2), found.counted)
        // Light sleep from 23:10 to 1:00, and deep from there to 5:30, when the mask came off.
        assertEquals(mapOf(SleepStage.LIGHT to 6_600L, SleepStage.DEEP to 16_200L), found.worn)
    }

    @Test
    fun `events that came out of order are told in order`() {
        store.putCpap(listOf(worn(evening, "08T23:00", "09T05:52", events = listOf(event("09T04:05"), event("08T23:50"), event("09T01:30")))))
        assertEquals(listOf(at("08T23:50"), at("09T01:30"), at("09T04:05")), night()!!.events.map { it.time })
    }

    /** From the page of the night and from that of the sleep: what the CPAP alone tells is there only when it told the night, and so is its proof. */
    @Test
    fun `a night knows who told it`() {
        val detail = CpapDetail(leak = Spread(1.2, 8.4, 30.0))
        val before = evening.minusDays(1)
        store.putCpap(listOf(worn(before, "07T23:00", "08T06:00")))
        store.putCpapRead(listOf(CpapRead(worn(evening, "08T23:00", "09T05:52"), detail, readTo = at("09T05:52"), minutes = null, ahead = null)))
        slept("07T23:10", "08T06:10")
        slept("08T23:10", "09T06:00")
        for (found in listOf(night(), from(evening.plusDays(1)))) {
            assertEquals(detail, found!!.detail)
            assertEquals(AirSenseReader.PROOF, found.proof)
        }
        for (found in listOf(night(before), from(evening))) {
            assertNull(found!!.detail)
            assertEquals(MyAirSyncer.PROOF, found.proof)
        }
        // Without a sleep of the band as well.
        val alone = evening.plusDays(5)
        store.putCpapRead(listOf(CpapRead(CpapNight(alone, usageMinutes = 300), detail, readTo = null, minutes = null, ahead = null)))
        assertEquals(detail, night(alone)!!.detail)
    }

    /** Something has to be left to draw it on. */
    @Test
    fun `a mask that came off at the moment it went on has a minute around it`() {
        store.putCpap(listOf(worn(evening, "08T23:00", "08T23:00")))
        assertEquals(Span(at("08T23:00"), at("08T23:01")), night()!!.hours)
    }

    @Test
    fun `without a sleep of the band the night stands alone`() {
        store.putCpap(listOf(worn(evening, "08T23:00", "09T05:52", events = listOf(event("09T01:30")))))
        val found = night()!!
        assertNull(found.day)
        assertNull(found.sleep)
        assertEquals(emptyList<SleepSegment>(), found.stages)
        assertEquals(Span(at("08T23:00"), at("09T05:52")), found.hours)
        assertEquals(mapOf(null to 1), found.counted)
        assertNull(night(evening.minusDays(1)))
    }

    @Test
    fun `a night slept in two stretches is one, awake in between`() {
        store.putCpap(listOf(worn(evening, "08T23:00", "09T05:52", events = listOf(event("09T02:15")))))
        slept("08T23:10", "09T02:00")
        slept("09T02:40", "09T06:10")
        val found = night()!!
        assertEquals(mapOf(SleepStage.AWAKE to 1), found.counted)
        assertEquals(Span(at("08T23:00"), at("09T06:10")), found.hours)
    }

    /** The band was off at night and back on the wrist for a nap: its day still has that night of the CPAP. */
    @Test
    fun `a sleep of other hours goes with the night of its day and lends it nothing`() {
        store.putCpap(listOf(worn(evening, "08T23:00", "09T05:52", events = listOf(event("09T01:30")))))
        slept("09T14:00", "09T14:40", nap = true)
        for (found in listOf(night()!!, from(evening.plusDays(1))!!)) {
            assertEquals(evening.plusDays(1), found.day)
            assertEquals(emptyList<SleepSegment>(), found.stages)
            assertEquals(Span(at("08T23:00"), at("09T05:52")), found.hours)
        }
    }

    /** Asleep in the armchair with the mask on, and up again before midnight: the band counts it for that same day. */
    @Test
    fun `a sleep that began and ended on one evening goes with the night of that evening`() {
        store.putCpap(listOf(worn(evening.minusDays(1), "07T23:00", "08T06:00"), worn(evening, "08T19:00", "08T22:30")))
        slept("08T19:05", "08T22:25")
        val found = night()!!
        assertEquals(evening, found.day)
        assertEquals(at("08T19:05"), found.stages.single().start)
        assertEquals(evening, from(evening)!!.night.evening)
    }

    @Test
    fun `the sleep of the night before isn't taken for this one`() {
        store.putCpap(listOf(worn(evening.minusDays(1), "07T23:00", "08T06:00"), worn(evening, "08T23:00", "09T05:52")))
        slept("07T23:10", "08T06:10")
        assertNull(night()!!.day)
        assertEquals(evening, night(evening.minusDays(1))!!.day)
    }

    @Test
    fun `a night of which only the summary came goes by its date, and has no hours`() {
        store.putCpap(listOf(CpapNight(evening, usageMinutes = 412, ahi = 1.3)))
        slept("08T23:10", "09T06:00")
        val found = night()!!
        assertEquals(evening.plusDays(1), found.day)
        assertNull(found.hours)
        assertEquals(emptyList<SleepSegment>(), found.stages)
        assertEquals(evening, from(evening.plusDays(1))!!.night.evening)
    }
}
