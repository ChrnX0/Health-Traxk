package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.LightMovement
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.data.Span
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class LightCalcTest {
    private lateinit var store: HealthStore
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val day = LocalDate.of(2026, 11, 18)
    private val yesterday = day.minusDays(1)

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    private fun at(hour: Int, minute: Int = 0, date: LocalDate = day) = date.atTime(hour, minute).atZone(zone).toEpochSecond()

    /** The band on the wrist from [from] until [until], with a pulse in each minute. [movement] is given by the minutes since [from]. */
    private fun worn(from: Long, until: Long, light: Int = 0, movement: (Int) -> Int = { 2_000 }) = store.putMinutes(
        -10_800, (from until until step 60).mapIndexed { i, t -> MinuteSample(t, heartRate = 70, light = light, bodyMomentum = movement(i)) },
    )

    /** Asleep in the dark, turning over once [every] so many minutes. */
    private fun slept(from: Long, until: Long, nap: Boolean = false, every: Int = 60) {
        worn(from, until) { if (it % every == 30) 400 else 0 }
        store.putSleep(HealthStore.Sleep(from, until, -10_800, null, null, null, null, null, null, null, nap), emptyList(), "band")
    }

    private val later = at(12, date = day.plusDays(40))
    private fun light(date: LocalDate = day, now: Long = later) = LightCalc.day(store, date, zone, now)
    private fun List<Span>.told() = map { it.start to it.end }

    /** An evening at home, the night after it, and a day with three quarters of an hour of sun. */
    private fun aNightAndADay() {
        worn(at(19, date = yesterday), at(23, date = yesterday), light = 40)
        slept(at(23, date = yesterday), at(7))
        worn(at(7), at(12), light = 300)
        worn(at(12), at(12, 45), light = 22_000) { 5_000 }
        worn(at(12, 45), at(20), light = 300)
    }

    @Test
    fun `a day has its light, its movement by the hour, and the night it began with`() {
        aNightAndADay()
        val found = light()
        assertEquals(day, found.date)
        assertEquals(45, found.light!!.brightMinutes)
        assertEquals(at(12), found.light.firstBright)
        assertEquals(22_000, found.light.brightest.light)
        assertEquals("awake from seven to eight in the evening", listOf(0, 0, 735, 45), found.light.levels)
        assertEquals("735 minutes of 2,000 and 45 of 5,000", 2_173, found.light.movement)
        assertEquals(listOf(at(23, date = yesterday) to at(7)), found.slept.told())
        assertEquals(listOf(at(23, date = yesterday) to at(7)), found.asleep.told())
        assertEquals("180 40 180", found.night!!.evening!!.let { "${it.minutes} ${it.median} ${it.above}" })
        assertEquals("480 0 0", found.night.asleep!!.let { "${it.minutes} ${it.median} ${it.above}" })
        assertEquals(24, found.movement.size)
        assertEquals("400 once an hour", 7, found.movement[3])
        assertEquals(listOf(2_000, 4_250, 2_000), found.movement.subList(11, 14))
        assertNull(found.movement[20])
        assertEquals("each minute with its second of the day", 1_200, found.lux.size)
        assertEquals(listOf(7 * 3_600 - 60 to 0, 7 * 3_600 to 300), found.lux.subList(419, 421))
        val before = light(yesterday)
        assertTrue("that night belongs to the day after", before.slept.isEmpty())
        assertEquals("but its first hour was slept in this one", listOf(at(23, date = yesterday) to at(7)), before.asleep.told())
        assertTrue(light(day.plusDays(1)).asleep.isEmpty())
    }

    @Test
    fun `with the option off the band writes zeros, and the day has nothing`() {
        store.putSleep(HealthStore.Sleep(at(23, date = yesterday), at(7), -10_800, null, null, null, null, null, null, null, nap = false), emptyList(), "band")
        store.putMinutes(-10_800, (at(0) until at(20) step 60).map { MinuteSample(it, steps = 3, heartRate = 70, light = 0, bodyMomentum = 0) })
        val found = light()
        assertNull(found.light)
        assertTrue(found.lux.isEmpty())
        assertTrue(found.movement.all { it == null })
        assertNull(found.night)
    }

    @Test
    fun `the minutes aren't read one by one when none has light or movement`() {
        fun read() = store.asked { light() }.count { "ORDER BY ts" in it && "FROM minutes" in it }
        store.putMinutes(-10_800, (at(0) until at(20) step 60).map { MinuteSample(it, steps = 3, heartRate = 70, light = 0, bodyMomentum = 0) })
        assertEquals(0, read())
        store.putMinutes(-10_800, listOf(MinuteSample(at(20), heartRate = 70, light = 0, bodyMomentum = 4)))
        assertEquals("in the dark", 1, read())
        assertTrue(light().light != null)
    }

    @Test
    fun `a dark stretch across midnight is measured in both days`() {
        // Still in the dark, awake, from a minute before half past eleven to half past midnight.
        worn(at(21, date = yesterday), at(23, 30, yesterday), light = 40)
        worn(at(23, 30, yesterday), at(0, 30)) { 0 }
        worn(at(0, 30), at(2), light = 40)
        assertEquals(listOf(0 to 0, 60 to 0), light().lux.take(2))
        assertEquals(24 * 3_600 - 60 to 0, light(yesterday).lux.last())
    }

    @Test
    fun `a dark stretch that began before the evening goes on in it`() {
        worn(at(19, date = yesterday), at(19, 50, yesterday), light = 40)
        worn(at(19, 50, yesterday), at(20, 20, yesterday)) { 0 }
        worn(at(20, 20, yesterday), at(23, date = yesterday), light = 40)
        slept(at(23, date = yesterday), at(7))
        assertEquals("180 160", light().night!!.evening!!.let { "${it.minutes} ${it.above}" })
    }

    @Test
    fun `a night broken in two has the light of what was slept`() {
        worn(at(20, date = yesterday), at(23, date = yesterday), light = 40)
        slept(at(23, date = yesterday), at(3))
        worn(at(3), at(4), light = 200)
        slept(at(4), at(8))
        worn(at(8), at(9), light = 300)
        val found = light()
        assertEquals(listOf(at(23, date = yesterday) to at(3), at(4) to at(8)), found.slept.told())
        assertEquals("480 0", found.night!!.asleep!!.let { "${it.minutes} ${it.above}" })
        assertEquals("the hour up is time awake", listOf(0, 60, 60, 0), found.light!!.levels)
    }

    @Test
    fun `a night whose first part ended before midnight begins with it`() {
        worn(at(19, date = yesterday), at(22, date = yesterday), light = 40)
        slept(at(22, date = yesterday), at(23, 30, yesterday))
        worn(at(23, 30, yesterday), at(0, 30), light = 200)
        slept(at(0, 30), at(7))
        val found = light()
        assertEquals(listOf(at(22, date = yesterday) to at(23, 30, yesterday), at(0, 30) to at(7)), found.slept.told())
        assertEquals("the lamp was on after it", "180 40", found.night!!.evening!!.let { "${it.minutes} ${it.median}" })
    }

    @Test
    fun `a nap is no night, and its light isn't of the time awake`() {
        worn(at(8), at(14), light = 300)
        slept(at(14), at(15), nap = true)
        worn(at(15), at(20), light = 300)
        val found = light()
        assertNull(found.night)
        assertTrue(found.slept.isEmpty())
        assertEquals(listOf(at(14) to at(15)), found.asleep.told())
        assertEquals(listOf(0, 0, 660, 0), found.light!!.levels)
    }

    @Test
    fun `a day under way is held to its hours so far`() {
        worn(at(0), at(2), light = 40)
        assertEquals(100, light(now = at(2)).light!!.quality.coveragePercent)
        assertEquals("two hours of ten", 20, light().light!!.quality.coveragePercent)
        assertEquals("among the two weeks too", 100, rhythm(now = at(2)).days.last().light!!.quality.coveragePercent)
    }

    // --- two weeks ---

    private fun rhythm(now: Long = later) = LightCalc.rhythm(store, day, zone, now)

    /** Awake and moving from [from] to eleven at night, and asleep after it, turning over once [every] so many minutes. */
    private fun aDay(date: LocalDate, from: Int = 7, every: Int = 60) {
        slept(at(0, date = date), at(from, date = date), every = every)
        worn(at(from, date = date), at(23, date = date), light = 200)
        slept(at(23, date = date), at(0, date = date.plusDays(1)), every = every)
    }

    @Test
    fun `two weeks have every day by the hour and how much they are alike`() {
        for (i in -1L..14L) aDay(day.minusDays(i))
        val found = rhythm()
        assertEquals((13L downTo 0L).map { day.minusDays(it) }, found.days.map { it.date })
        assertTrue(found.days.all { it.movement == List(7) { 7 } + List(16) { 2_000 } + 7 })
        assertEquals(14, found.measures!!.days)
        assertEquals(1.0, found.measures.stability, 0.001)
        assertEquals(LocalTime.of(7, 0), found.measures.activeStart)
    }

    @Test
    fun `whoever sleeps still for hours has whole nights in them`() {
        for (i in -1L..14L) aDay(day.minusDays(i), every = 150)
        assertEquals(0, rhythm().days.sumOf { of -> of.movement.count { it == null } })
    }

    @Test
    fun `each day of the two weeks has the light that its own page tells`() {
        aNightAndADay()
        for (i in 2L..9L) aDay(day.minusDays(i))
        val found = rhythm(now = at(21))
        assertEquals(found.days.map { light(it.date, now = at(21)).light }, found.days.map { it.light })
        assertEquals(45, found.days.last().light!!.brightMinutes)
        assertNull(found.days.first().light)
    }

    @Test
    fun `few whole days have their hours and nothing to say of the rhythm`() {
        for (i in 0L..6L) aDay(day.minusDays(i))
        val found = rhythm()
        assertEquals(14, found.days.size)
        assertEquals("nothing before the first of the seven", listOf(24, 0), found.days.subList(6, 8).map { of -> of.movement.count { it == null } })
        assertNull(found.measures)
        assertEquals(7, found.wholeDays)
    }

    @Test
    fun `a day is whole with four hours missing, and not with five`() {
        fun day(missing: Int) = LightRhythm.Day(day, null, List(missing) { null } + List(24 - missing) { 0 })
        assertEquals(2, LightRhythm(listOf(day(0), day(4), day(5), day(24)), null).wholeDays)
    }

    @Test
    fun `the average day leaves out today, and those measured only in part`() {
        fun lit(minutes: Int, percent: Int = 100) =
            LightMovement.Day(minutes, null, LightMovement.Minute(0, 0, 0, pulse = true, steps = false), emptyList(), null, MetricQuality.of(percent, 600))
        val days = mapOf(day.minusDays(4) to null, day.minusDays(3) to lit(30), day.minusDays(2) to lit(61), yesterday to lit(500, 99), day to lit(900))
        assertEquals("30 and 61 minutes", 46, LightCalc.averageBright(days, today = day))
        assertNull("nothing but today", LightCalc.averageBright(days.filterKeys { it == day }, today = day))
        assertNull(LightCalc.averageBright(emptyMap(), today = day))
    }

    @Test
    fun `forty days are read in three goes, and none of them twice`() {
        worn(at(0), at(0, date = day.plusDays(40)), light = 300)
        val before = store.operations()
        assertEquals(40, LightCalc.byDay(store, day, day.plusDays(39), zone, later) { it.light }.size)
        // The sleeps, whether anything was measured, and the minutes: two operations each, and one more when they don't fit in one go.
        assertEquals(3 * 3 * 2L, store.operations() - before)
    }

    @Test
    fun `days in a row are the same as each alone`() {
        aNightAndADay()
        for (i in 1L..30L) aDay(day.plusDays(i), from = 6 + (i % 3).toInt())
        val dates = generateSequence(day.minusDays(2)) { it.plusDays(1) }.takeWhile { it <= day.plusDays(31) }.toList()
        val alone = dates.map { light(it) }.associate { it.date to it.copy(lux = emptyList()) }
        assertEquals(alone, LightCalc.byDay(store, dates.first(), dates.last(), zone, later) { it.copy(lux = emptyList()) })
        assertEquals("from the evening before the first to the last", 32, LightCalc.byDay(store, dates.first(), dates.last(), zone, later) { it.light }.size)
    }
}
