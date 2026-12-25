package club.touchtech.openmemeband.ui.ribbon

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.operations
import club.touchtech.openmemeband.health.dailySteps
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.health.putWorkout
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.DayPace
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections
import kotlin.concurrent.thread
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the ribbon is held against: six weeks of minutes, read with as little as it takes. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RibbonSourceTest {
    private lateinit var store: HealthStore
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val anchor = LocalDate.of(2026, 12, 10)
    private val calendar = WorkCalendar(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), BrazilHoliday.entries.filter { it.national }.toSet())

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    /** The six weeks before [anchor] and a day around them, a minute in every [every]: nights, naps, workouts, walks, and days the band only summed up. */
    private fun live(random: Random, every: Int) {
        for (back in 43L downTo 0L) {
            val date = anchor.minusDays(back)
            val (from, to) = LocalDayWindow.bounds(date, zone)
            fun at(hour: Int, minute: Int) = from + hour * 3_600L + minute * 60L
            if (random.nextInt(8) > 0) {
                val walk = at(random.nextInt(7, 21), 0).let { it..it + 2_400 }
                fun rate(asleep: Boolean) = if (random.nextInt(40) == 0) 0 else if (asleep) 50 + random.nextInt(9) else 68 + random.nextInt(40)
                fun steps(asleep: Boolean, walking: Boolean) = if (walking) 90 + random.nextInt(30) else if (asleep) 0 else random.nextInt(8) / 6 * 20
                store.putMinutes(-10_800, (from until to step every * 60L).map { time ->
                    val asleep = time < at(7, 0)
                    MinuteSample(
                        time, activeKcal = random.nextInt(3), stress = random.nextInt(60),
                        steps = if (random.nextInt(9) == 0) null else steps(asleep, time in walk), heartRate = if (random.nextInt(9) == 0) null else rate(asleep),
                    )
                })
            }
            if (random.nextInt(8) > 0) store.putSummary(DailySummary(from, -10_800, steps = random.nextLong(12_000)), to)
            fun sleep(start: Long, end: Long, nap: Boolean) = store.putSleep(
                HealthStore.Sleep(start, end, -10_800, 60, 200, 80, 10, null, null, null, nap), listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "night $start",
            )
            if (random.nextInt(8) > 0) sleep(at(0, 0) - random.nextInt(90) * 60, at(6, random.nextInt(60)), nap = false)
            if (random.nextInt(4) == 0) sleep(at(14, 0), at(14, 40), nap = true)
            if (random.nextInt(3) == 0) {
                val start = at(18, random.nextInt(60))
                store.putWorkout(workout(start), null)
            }
        }
    }

    private fun workout(start: Long) = HealthStore.Workout(
        start, start + 3_000, -10_800, sport = 1, fileSubtype = 0, durationS = 3_000, distanceM = null, kcal = null, avgHr = 150, maxHr = null, minHr = null,
        steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null, load = null, effect = null,
    )

    @Test
    fun `what is usual is the same as from every minute read whole`() {
        repeat(4) { seed ->
            live(Random(seed), every = 5)
            val (from, to) = LocalDayWindow.bounds(anchor.minusDays(42), zone).first to LocalDayWindow.bounds(anchor, zone).first
            val whole = RibbonSource.readings(store, from, to)
            val days = (1..42L).map(anchor::minusDays)
            val unusual = days.map { it.toEpochDay() }.filter { Random(seed + it).nextInt(4) < seed % 2 }.toSet()
            val normal = DayRibbon.normal(whole, RibbonSource.nights(store, from, to), RibbonSource.workouts(store, from, to), zone, unusual)
            val pace = DayPace.of(whole, zone, days.zip(store.dailySteps(days, zone)).mapNotNull { (day, steps) -> steps?.let { day to it } }.toMap(), unusual, calendar)
            val found = RibbonSource.history(store, anchor, zone, unusual, calendar)
            // A Thursday, and the Saturday after it.
            fun DayPace.told() = listOf(anchor, anchor.plusDays(2)).map { day -> (0..1_440).map { usual(it, day) } }
            assertEquals(pace.told(), found.pace.told())
            assertEquals(listOf(DayKind.WORK, DayKind.OFF), pace.told().map { it.last()?.of })
            fun DayRibbon.Normal.table() = listOf(false, true).flatMap { asleep -> (0..23).flatMap { hour -> (40..160).map { compare(it + 0.5, hour, asleep) } } }
            assertEquals("draw $seed", normal.table(), found.normal.table())
            assertEquals("draw $seed", normal.table(), RibbonSource.normal(store, anchor, zone, unusual).table())
            assertTrue("the draw says nothing", normal.compare(80.0, 12, false) != null && normal.compare(55.0, 3, true) != null)
            close()
            open()
        }
    }

    @Test
    fun `six weeks of a reading a minute take a few questions`() {
        live(Random(1), every = 1)
        val before = store.operations()
        RibbonSource.history(store, anchor, zone, emptySet(), calendar)
        val took = store.operations() - before
        assertTrue("it took $took operations", took <= 16)
    }

    @Test
    fun `the weeks that say what is usual are read once, until something new is stored`() {
        live(Random(2), every = 5)
        fun took(work: () -> Unit): Long {
            val before = store.operations()
            work()
            return store.operations() - before
        }
        val once = took { RibbonSource.normal(store, anchor, zone, emptySet()) }
        assertEquals(0, took { RibbonSource.normal(store, anchor, zone, emptySet()) })
        assertTrue("another week is not this one", took { RibbonSource.normal(store, anchor.minusDays(7), zone, emptySet()) } > 0)
        assertTrue("a day that was marked is still in it", took { RibbonSource.normal(store, anchor, zone, setOf(anchor.minusDays(3).toEpochDay())) } > 0)

        store.notifyChanged()
        // As Today and the story of a night do when they open together.
        val found = Collections.synchronizedList(ArrayList<DayRibbon.Normal>())
        assertEquals("each read them for itself", once, took { List(4) { thread { found += RibbonSource.normal(store, anchor, zone, emptySet()) } }.forEach(Thread::join) })
        assertEquals(4, found.size)
        found.forEach { assertSame(found.first(), it) }
    }
}
