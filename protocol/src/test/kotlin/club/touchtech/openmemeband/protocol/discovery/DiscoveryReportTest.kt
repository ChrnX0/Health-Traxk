package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.data.Span
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiscoveryReportTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val offset = -10_800

    /** 23:00 to 07:00 local, woken up on [day]. */
    private fun sleep(day: Long, minutes: Int? = 430, spo2: Int? = 96, source: String = "band", shift: Long = 0) =
        NightHistory.RecordedSleep(day * 86_400 - offset - 3_600 + shift, day * 86_400 - offset + 7 * 3_600 + shift, offset, false, minutes, spo2, source)

    private fun NightHistory.RecordedSleep.measured(value: Double) = NightHistory.Measured(start + 600, end - 600, value, "band")

    private fun history(
        sleeps: List<NightHistory.RecordedSleep>,
        hrv: List<NightHistory.Measured> = emptyList(),
        breathing: List<NightHistory.Measured> = emptyList(),
        resting: List<Reading> = emptyList(),
        tags: Map<Long, Map<String, Boolean>> = emptyMap(),
        versions: List<Long> = emptyList(),
        unusual: Set<Long> = emptySet(),
    ) = NightHistory.of(sleeps, hrv, breathing, resting, tags, versions, zone).copy(unusual = unusual)

    @Test
    fun `values go to the day of waking and a nap gives none`() {
        val night = sleep(100)
        val nap = NightHistory.RecordedSleep(100 * 86_400L + 14 * 3_600 - offset, 100 * 86_400L + 15 * 3_600 - offset, offset, true, 55, 99, "band")
        val h = history(listOf(night, nap), hrv = listOf(night.measured(48.0), NightHistory.Measured(nap.start, nap.end, 90.0, "band")))
        assertEquals(listOf(Reading(100, 48.0, "band")), h.readings[NightMetric.HRV])
        assertEquals(listOf(Reading(100, 96.0, "band")), h.readings[NightMetric.SPO2])
        assertEquals(listOf(Reading(100, 430.0, "band")), h.readings[NightMetric.SLEEP_MINUTES])
        assertEquals(2, h.sleeps.size)
        assertEquals(100, h.lastNight)
    }

    @Test
    fun `a night without stage totals has no length instead of zero`() {
        val h = history(listOf(sleep(100, minutes = null, spo2 = 0)))
        assertEquals(emptyList(), h.readings[NightMetric.SLEEP_MINUTES])
        assertEquals(emptyList(), h.readings[NightMetric.SPO2])
        assertNull(h.lastNight)
    }

    @Test
    fun `every version but the newest marks a firmware change`() {
        assertEquals(emptyList(), history(emptyList(), versions = listOf(50)).markers)
        assertEquals(
            listOf(20L, 40L).map { ChangeDay.Marker(it, ChangeDay.Cause.FIRMWARE) },
            history(emptyList(), versions = listOf(90, 20, 40)).markers,
        )
    }

    @Test
    fun `since leaves earlier days out of everything`() {
        val h = history((1L..10L).map { sleep(it) }, tags = mapOf(2L to mapOf("a" to true), 9L to mapOf("a" to false)), versions = listOf(3, 30), unusual = setOf(2, 9)).since(8)
        assertEquals(listOf(8L, 9L, 10L), h.readings.getValue(NightMetric.SPO2).map { it.day })
        assertEquals(3, h.sleeps.size)
        assertEquals(setOf(9L), h.tags.keys)
        assertEquals(setOf(9L), h.unusual)
        assertEquals(emptyList(), h.markers)
    }

    @Test
    fun `how long the sleep is goes by the kind of day it ends on, in the report too`() {
        val calendar = WorkCalendar(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))
        val nights = (100L..142L).map { day -> sleep(day, minutes = if (calendar.works(LocalDate.ofEpochDay(day))) 400 else 480) }
        fun usual(last: Long, calendar: WorkCalendar?) = history(nights.filter { it.end < (last + 1) * 86_400 }).copy(calendar = calendar)
            .let { h -> DiscoveryReport.of(h).usual.single { it.metric == NightMetric.SLEEP_MINUTES } }
            .let { Triple(it.range?.typical?.value, it.range?.of, it.nightsBefore) }
        // The last two are a Friday and a Saturday.
        assertEquals(Triple(400.0, DayKind.WORK, 29), usual(141, calendar))
        assertEquals(Triple(480.0, DayKind.OFF, 12), usual(142, calendar))
        assertEquals(null to 42, usual(142, null).let { it.second to it.third })
        assertEquals(calendar, history(nights).copy(calendar = calendar).since(120).calendar)
    }

    @Test
    fun `an empty history gives an empty report`() {
        val r = DiscoveryReport.of(history(emptyList()))
        assertEquals(0, r.nights)
        assertEquals(emptyList(), r.usual)
        assertNull(r.lastNight)
        assertNull(r.constancy)
        assertNull(r.alike)
        assertFalse(r.constancyMoved)
    }

    @Test
    fun `usual compares the newest night with earlier ones from the same source`() {
        val sleeps = (1L..20L).map { sleep(it, source = "import") } + (21L..27L).map { sleep(it) }
        val few = DiscoveryReport.of(history(sleeps)).usual.first { it.metric == NightMetric.SPO2 }
        assertEquals(6, few.nightsBefore)
        assertNull(few.range)
        val enough = DiscoveryReport.of(history(sleeps + sleep(28))).usual.first { it.metric == NightMetric.SPO2 }
        assertEquals(7, enough.nightsBefore)
        assertEquals(7, enough.range?.typical?.nights)
    }

    @Test
    fun `nights the user marked are missing from what is usual and from what the sentinel compares with`() {
        val sleeps = (1L..30L).map { sleep(it, spo2 = if (it in 10..19) 90 else 97) }
        val h = history(sleeps, hrv = sleeps.map { it.measured(45.0 + it.start % 3) }, unusual = (10L..19L).toSet())
        val report = DiscoveryReport.of(h)
        val oxygen = report.usual.first { it.metric == NightMetric.SPO2 }
        assertEquals(19, oxygen.nightsBefore)
        assertEquals(97.0, assertNotNull(oxygen.range).typical.value, 1e-9)
        assertEquals(NightSentinel.replay(h.readings, unusual = h.unusual), report.sentinel)
        assertEquals(oxygen.range?.typical, h.usual(NightMetric.SPO2, 30)?.typical)
    }

    @Test
    fun `a morning has a usual with or without a reading, from the source that measured last`() {
        val sleeps = (1L..20L).map { sleep(it, spo2 = 90, source = "import") } + (21L..30L).map { sleep(it, spo2 = 97) }
        val h = history(sleeps)
        assertEquals(Reading(30, 97.0, "band"), h.reading(NightMetric.SPO2, 30))
        assertNull(h.reading(NightMetric.SPO2, 31))
        assertEquals(97.0, assertNotNull(h.usual(NightMetric.SPO2, 31)).typical.value, 1e-9)
        assertEquals(90.0, assertNotNull(h.usual(NightMetric.SPO2, 20)).typical.value, 1e-9)
        assertNull(h.usual(NightMetric.SPO2, 27))
        assertEquals(6, h.counted(NightMetric.SPO2, 27).size)
        assertNull(h.usual(NightMetric.HRV, 30))
    }

    @Test
    fun `constancy compares two months and says when they really differ`() {
        val random = Random(4)
        val messy = (1L..30L).map { sleep(it, shift = random.nextLong(-3 * 3_600, 3 * 3_600)) }
        val regular = (31L..60L).map { sleep(it) }
        val r = DiscoveryReport.of(history(messy + regular))
        assertEquals(100.0, assertNotNull(r.constancy).samePercent.value, 0.01)
        assertTrue(assertNotNull(r.constancyBefore).samePercent.value < 90)
        assertTrue(r.constancyMoved)
        assertFalse(DiscoveryReport.of(history((1L..60L).map { sleep(it) })).constancyMoved)
    }

    @Test
    fun `time awake in a night reaches constancy`() {
        val awake = sleep(5).let { it.copy(awake = listOf(Span(it.start + 3_600, it.start + 7_200))) }
        assertEquals(awake.awake, history(listOf(awake)).sleeps.single().awake)
    }

    @Test
    fun `last night is compared only through the source that measured it`() {
        val random = Random(9)
        val sleeps = (1L..60L).map { sleep(it, minutes = random.nextInt(380, 480), spo2 = random.nextInt(94, 98), source = if (it <= 30) "import" else "band") }
        val h = history(
            sleeps,
            hrv = sleeps.map { it.measured(random.nextDouble(35.0, 60.0)) },
            tags = (1L..60L).associateWith { mapOf("alcohol" to (it % 2 == 0L)) },
        )
        val r = DiscoveryReport.of(h)
        assertEquals(60, r.lastNight)
        assertEquals(3, r.lastSignals)
        assertEquals(29, r.comparable)
        assertTrue(assertNotNull(r.alike).similar.all { it.day > 30 })
    }

    @Test
    fun `resting heart rate alone is not a last night`() {
        val h = history(listOf(sleep(10)), resting = listOf(Reading(11, 55.0, "band")))
        assertEquals(10, h.lastNight)
        assertEquals(2, DiscoveryReport.of(h).nights)
    }

    @Test
    fun `a trial is over once its last night was read or is past`() {
        val plan = SelfTrial.plan(NightMetric.SLEEP_MINUTES, 100, 6, 1, 1)
        assertFalse(SelfTrial.isOver(plan, emptyList(), 111))
        assertTrue(SelfTrial.isOver(plan, listOf(Reading(111, 400.0)), 111))
        assertTrue(SelfTrial.isOver(plan, emptyList(), 112))
    }
}
