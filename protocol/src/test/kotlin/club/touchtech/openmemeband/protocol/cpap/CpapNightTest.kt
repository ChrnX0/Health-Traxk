package club.touchtech.openmemeband.protocol.cpap

import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepStage
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CpapNightTest {
    private val evening = LocalDate.of(2026, 1, 8)

    /** A moment of the night from the 8th to the 9th, in São Paulo: before noon it is the 9th. */
    private fun at(clock: String): Long = OffsetDateTime.parse("2026-01-${if (clock < "12") "09" else "08"}T$clock:00-03:00").toEpochSecond()

    private fun event(name: String, clock: String, seconds: Int = 12) = BreathingEvent(name, at(clock), at(clock) + seconds, seconds)

    private fun mask(vararg moments: Pair<String, String>) = moments.map { (name, clock) -> MachineEvent(name, at(clock)) }

    @Test
    fun `each word of myAir has its kind, and one it never used before keeps its word`() {
        val kinds = listOf("obstructiveApnea", "centralApnea", "apnea", "hypopnea", "rera", "flowLimitation").associateWith { event(it, "01:00").kind }
        assertEquals(
            mapOf(
                "obstructiveApnea" to BreathingEvent.Kind.OBSTRUCTIVE,
                "centralApnea" to BreathingEvent.Kind.CENTRAL,
                "apnea" to BreathingEvent.Kind.APNEA,
                "hypopnea" to BreathingEvent.Kind.HYPOPNEA,
                "rera" to BreathingEvent.Kind.RERA,
                "flowLimitation" to BreathingEvent.Kind.OTHER,
            ),
            kinds,
        )
        assertEquals("flowLimitation", event("flowLimitation", "01:00").name)
    }

    @Test
    fun `an arousal and an unknown event are not among the ones the CPAP counts an hour`() {
        val night = CpapNight(evening, breathing = listOf("obstructiveApnea", "rera", "hypopnea", "flowLimitation", "apnea").mapIndexed { i, name -> event(name, "0${i + 1}:00") })
        assertEquals(listOf("obstructiveApnea", "hypopnea", "apnea"), night.counted.map { it.name })
    }

    @Test
    fun `a pause that comes twice, once with its kind and once without, counts once`() {
        val night = CpapNight(evening, breathing = listOf(event("apnea", "01:00", 15), event("obstructiveApnea", "01:00", 12), event("apnea", "03:00", 11)))
        assertEquals(listOf("obstructiveApnea" to at("01:00"), "apnea" to at("03:00")), night.counted.map { it.name to it.start })
    }

    @Test
    fun `a night whose events never came has none to count, not zero of them`() {
        assertEquals(false, CpapNight(evening, ahi = 1.2).timed)
        assertEquals(true, CpapNight(evening, ahi = 0.0, breathing = emptyList()).timed)
        assertEquals(true, CpapNight(evening, breathing = emptyList()).timed)
        assertEquals(false, CpapNight(evening, ahi = 2.5, breathing = emptyList()).timed, "an empty list beside 2.5 events an hour isn't the whole list")
    }

    @Test
    fun `an event lasted what the CPAP says or, without that, from its start to its end`() {
        fun length(start: Long?, end: Long?, seconds: Int?) = BreathingEvent("hypopnea", start, end, seconds).length
        assertEquals(14, length(100, 120, 14))
        assertEquals(20, length(100, 120, null))
        assertNull(length(null, 120, null))
        assertNull(length(100, 100, 0), "a moment has no length")
    }

    @Test
    fun `the mask was on from each time it went on to the next time it came off`() {
        val night = CpapNight(evening, machine = mask("maskOn" to "23:00", "therapyStart" to "23:01", "maskOff" to "03:10", "therapyStop" to "03:10", "maskOn" to "03:20", "maskOff" to "06:50", "powerOff" to "06:55"))
        assertEquals(listOf(MaskSpan(at("23:00"), at("03:10")), MaskSpan(at("03:20"), at("06:50"))), night.mask)
    }

    @Test
    fun `without a word on the mask coming off, the end of the therapy or of the power ends it`() {
        assertEquals(listOf(MaskSpan(at("23:00"), at("06:50"))), CpapNight(evening, machine = mask("maskOn" to "23:00", "therapyStop" to "06:50", "powerOff" to "06:55")).mask)
        assertEquals(listOf(MaskSpan(at("23:00"), at("06:55"))), CpapNight(evening, machine = mask("maskOn" to "23:00", "powerOff" to "06:55")).mask)
    }

    @Test
    fun `a mask that never came off has no end, and one that only came off has no start to show`() {
        assertEquals(listOf(MaskSpan(at("23:00"), null)), CpapNight(evening, machine = mask("maskOn" to "23:00")).mask)
        assertEquals(emptyList(), CpapNight(evening, machine = mask("maskOff" to "06:50")).mask)
    }

    @Test
    fun `a CPAP that says nothing of the mask says when the therapy ran`() {
        val night = CpapNight(evening, machine = mask("therapyStart" to "23:01", "therapyStop" to "06:50"))
        assertEquals(listOf(MaskSpan(at("23:01"), at("06:50"))), night.mask)
    }

    @Test
    fun `the events come in any order and the mask still pairs up`() {
        val night = CpapNight(evening, machine = mask("maskOff" to "06:50", "maskOn" to "03:20", "maskOff" to "03:10", "maskOn" to "23:00"))
        assertEquals(listOf(MaskSpan(at("23:00"), at("03:10")), MaskSpan(at("03:20"), at("06:50"))), night.mask)
    }

    // --- which night goes with a sleep of the band ---

    private val slept = at("23:10") to at("06:40")

    @Test
    fun `the night that began the evening before goes with the day of waking up`() {
        val nights = listOf(CpapNight(evening.minusDays(1), ahi = 9.0), CpapNight(evening, ahi = 1.0), CpapNight(evening.plusDays(1), ahi = 5.0))
        assertEquals(1.0, nights.of(evening.plusDays(1), slept.first, slept.second)?.ahi)
    }

    @Test
    fun `a sleep in the afternoon goes with the night that has its hours`() {
        // For myAir a day goes from noon to noon: what began at 13:00 on the 8th is of the 8th, and so is the night after it.
        val nights = listOf(
            CpapNight(evening.minusDays(1), ahi = 9.0, machine = listOf(MachineEvent("maskOn", at("23:00") - 86_400), MachineEvent("maskOff", at("06:50") - 86_400))),
            CpapNight(evening, ahi = 1.0, machine = mask("maskOn" to "13:00", "maskOff" to "19:00")),
        )
        assertEquals(1.0, nights.of(evening, at("13:05"), at("18:50"))?.ahi)
        assertEquals(9.0, nights.of(evening, at("23:00") - 86_400, at("06:50") - 86_400)?.ahi)
    }

    @Test
    fun `no night of the CPAP goes with a sleep it has nothing of`() {
        assertNull(listOf(CpapNight(evening.minusDays(3), ahi = 1.0)).of(evening.plusDays(1), slept.first, slept.second))
    }

    // --- a stretch of time ---

    @Test
    fun `between two moments there are the events that touch them and the mask as it was`() {
        val nights = listOf(
            CpapNight(
                evening,
                breathing = listOf(event("hypopnea", "01:00", 20), event("obstructiveApnea", "02:00"), event("centralApnea", "05:00"), BreathingEvent("hypopnea", null, at("02:30"), null), BreathingEvent("rera", null, null, null)),
                machine = mask("maskOn" to "23:00", "maskOff" to "03:10", "maskOn" to "03:20"),
            ),
        )
        val stretch = nights.between(at("01:00") + 10, at("03:15"))
        assertEquals(listOf("hypopnea" to at("01:00"), "obstructiveApnea" to at("02:00"), "hypopnea" to at("02:30")), stretch.events.map { it.name to it.time })
        assertEquals(listOf(MaskSpan(at("23:00"), at("03:10"))), stretch.mask)
    }

    // --- in which stage of the band's sleep ---

    @Test
    fun `each event falls in the stage the band saw when it began`() {
        val stages = listOf(
            SleepSegment(at("23:10"), at("01:00"), SleepStage.LIGHT),
            SleepSegment(at("01:00"), at("02:00"), SleepStage.REM),
            SleepSegment(at("02:30"), at("06:40"), SleepStage.DEEP),
        )
        val events = listOf(event("hypopnea", "00:30"), event("hypopnea", "01:00"), event("obstructiveApnea", "01:59", 90), event("centralApnea", "02:10"), BreathingEvent("hypopnea", null, null, null))
        assertEquals(mapOf(SleepStage.LIGHT to 1, SleepStage.REM to 2, null to 1), events.byStage(stages))
        assertEquals(listOf(SleepStage.LIGHT, SleepStage.REM, null, SleepStage.DEEP, null), listOf("00:59", "01:00", "02:00", "02:30", "06:40").map { stages.at(at(it)) })
    }

    @Test
    fun `the time with the mask on goes to the stages it was worn in`() {
        val stages = listOf(
            SleepSegment(at("23:00"), at("01:00"), SleepStage.LIGHT), SleepSegment(at("01:00"), at("02:00"), SleepStage.DEEP),
            SleepSegment(at("02:00"), at("03:00"), SleepStage.REM), SleepSegment(at("03:00"), at("03:20"), SleepStage.AWAKE),
        )
        // Light sleep: 23:00 to 0:30 and 0:50 to 1:00. Deep: all of it. REM: ten minutes, and what follows has no end to count to.
        val mask = listOf(MaskSpan(at("22:30"), at("00:30")), MaskSpan(at("00:50"), at("02:10")), MaskSpan(at("02:40"), null))
        assertEquals(mapOf(SleepStage.LIGHT to 6_000L, SleepStage.DEEP to 3_600L, SleepStage.REM to 600L), mask.worn(stages))
        assertEquals(emptyMap(), mask.worn(emptyList()))
    }

    @Test
    fun `the events an hour of several nights are all of theirs over all of their hours`() {
        fun night(minutes: Int?, ahi: Double?) = CpapSummary(evening, minutes, ahi)
        // Ten hours with 0.5 an hour and two with 2.0 are nine events in twelve hours. A plain mean of the two would be 1.25.
        assertEquals(0.75, listOf(night(600, 0.5), night(120, 2.0)).eventsAnHour()!!, 1e-9)
        assertEquals(0.5, listOf(night(600, 0.5), night(120, null), night(null, 9.0)).eventsAnHour()!!, 1e-9)
        assertNull(listOf(night(600, null)).eventsAnHour())
        assertNull(emptyList<CpapSummary>().eventsAnHour())
    }

    @Test
    fun `what one answer lacks the other fills in, and neither erases the other`() {
        val record = CpapNight(evening, usageMinutes = 412, ahi = 1.3, leak = 4.8, score = 96)
        val timeline = CpapNight(evening, usageMinutes = 411, ahi = 1.4, apneaSeconds = 48, breathing = listOf(event("hypopnea", "01:00")), machine = emptyList())
        assertEquals(
            CpapNight(evening, usageMinutes = 412, ahi = 1.3, leak = 4.8, score = 96, apneaSeconds = 48, breathing = listOf(event("hypopnea", "01:00")), machine = emptyList()),
            record.orElse(timeline),
        )
    }

    @Test
    fun `a night without a minute of use is not a night with the CPAP`() {
        assertEquals(false, CpapNight(evening).used)
        assertEquals(false, CpapNight(evening, usageMinutes = 0, ahi = 0.0, breathing = emptyList(), machine = emptyList()).used)
        assertEquals(true, CpapNight(evening, usageMinutes = 5).used)
        assertEquals(true, CpapNight(evening, machine = mask("maskOn" to "23:00")).used)
    }

    @Test
    fun `the summary and the timeline of an evening make one night, and an evening without use makes none`() {
        val summaries = listOf(
            CpapNight(evening, usageMinutes = 412, ahi = 1.3, score = 96),
            CpapNight(evening.plusDays(1), usageMinutes = 0),
            CpapNight(evening.minusDays(3), usageMinutes = 300),
        )
        val pause = listOf(event("hypopnea", "02:00"))
        val timelines = listOf(
            CpapNight(evening.minusDays(1), usageMinutes = 240, breathing = emptyList(), machine = emptyList()),
            CpapNight(evening, usageMinutes = 411, ahi = 1.3, apneaSeconds = 48, breathing = pause, machine = emptyList()),
            CpapNight(evening.plusDays(1)),
        )
        assertEquals(
            listOf(
                CpapNight(evening.minusDays(3), usageMinutes = 300),
                CpapNight(evening.minusDays(1), usageMinutes = 240, breathing = emptyList(), machine = emptyList()),
                CpapNight(evening, usageMinutes = 412, ahi = 1.3, score = 96, apneaSeconds = 48, breathing = pause, machine = emptyList()),
            ),
            summaries.joined(timelines),
        )
    }

    @Test
    fun `a night began with the first thing the CPAP noted, and without any nobody knows when`() {
        assertEquals(at("23:00"), CpapNight(evening, breathing = listOf(event("hypopnea", "00:10")), machine = mask("maskOff" to "06:50", "maskOn" to "23:00")).began)
        assertEquals(at("00:10"), CpapNight(evening, breathing = listOf(BreathingEvent("rera", null, null, null), event("hypopnea", "00:10"))).began)
        assertNull(CpapNight(evening, usageMinutes = 412).began)
    }

    @Test
    fun `a night was over with the end of the last thing the CPAP noted`() {
        assertEquals(at("06:50"), CpapNight(evening, breathing = listOf(event("hypopnea", "00:10")), machine = mask("maskOff" to "06:50", "maskOn" to "23:00")).ended)
        val last = listOf(event("hypopnea", "05:00", 20), BreathingEvent("apnea", null, null, null), event("rera", "00:10"))
        assertEquals(at("05:00") + 20, CpapNight(evening, breathing = last).ended)
        assertEquals(at("05:00"), CpapNight(evening, breathing = listOf(BreathingEvent("apnea", at("05:00"), null, null))).ended)
        assertNull(CpapNight(evening, usageMinutes = 412).ended)
    }

    @Test
    fun `its hours fit a sleep when the mask was on for nearly all of it and for little else`() {
        fun worn(on: String, off: String) = CpapNight(evening, machine = mask("maskOn" to on, "maskOff" to off))
        assertTrue(worn("23:00", "06:00").fits(at("23:20"), at("06:10")))
        assertTrue(CpapNight(evening, machine = mask("maskOn" to "23:00", "maskOff" to "03:00", "maskOn" to "03:10", "maskOff" to "06:00")).fits(at("23:20"), at("06:10")))
        assertFalse(worn("23:00", "06:00").fits(at("02:20"), at("09:10")), "as if read three hours off")
        assertFalse(worn("00:30", "03:30").fits(at("23:20"), at("06:10")), "worn for less than half of it: it would fit three hours off as well")
        assertFalse(worn("23:00", "00:40").fits(at("23:05"), at("00:40")), "too short to tell")
        assertFalse(CpapNight(evening, machine = mask("maskOn" to "23:00")).fits(at("23:20"), at("06:10")), "it never came off")
        assertFalse(CpapNight(evening, usageMinutes = 400).fits(at("23:20"), at("06:10")))
    }

    @Test
    fun `what is more than an hour away from a sleep is no part of its night`() {
        val night = 100_000L to 125_000L
        val nap = MaskSpan(60_000, 65_000)
        val before = MaskSpan(93_000, 95_000)
        val joined = MaskSpan(96_500, 97_000)
        val slept = MaskSpan(101_000, 124_000)
        val open = MaskSpan(200_000, null)
        assertEquals(listOf(nap), listOf(nap, before, joined, slept, open).awayFrom(night.first, night.second), "one leads to the next")
        assertEquals(listOf(nap, before), listOf(nap, before, slept).awayFrom(night.first, night.second))
        assertEquals(emptyList(), listOf(nap).awayFrom(night.first, night.second), "with none near, it isn't known which is the night's")
    }
}
