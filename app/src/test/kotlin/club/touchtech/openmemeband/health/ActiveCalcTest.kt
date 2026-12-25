package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.ActiveMinutes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ActiveCalcTest {
    private lateinit var store: HealthStore
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val monday = LocalDate.of(2026, 11, 16)

    @Before
    fun open() {
        RuntimeEnvironment.getApplication().deleteDatabase("health.db")
        store = HealthStore(RuntimeEnvironment.getApplication())
    }

    @After
    fun close() = store.close()

    private fun at(day: Int, hour: Int, minute: Int = 0) = monday.plusDays(day.toLong()).atTime(hour, minute).atZone(zone).toEpochSecond()

    private fun minutes(from: Long, vararg codes: Int?) =
        store.putMinutes(-10_800, codes.mapIndexed { i, code -> MinuteSample(from + i * 60L, steps = 20, heartRate = 90, intensity = code) })

    private fun workout(start: Long, end: Long, sport: Int) = store.putWorkout(
        HealthStore.Workout(
            start = start, end = end, tz = -10_800, sport = sport, fileSubtype = 0, durationS = (end - start).toInt(), distanceM = null, kcal = null,
            avgHr = null, maxHr = null, minHr = null, steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null, load = null, effect = null,
        ),
        "band",
    )

    private fun weeks(count: Int = 1, first: LocalDate = monday, sessions: List<StrengthLog.Session> = emptyList(), now: Long = at(30, 0)) =
        ActiveCalc.weeks(store, first, count, zone, 180, sessions, now)

    @Test
    fun `a week has each day's minutes and the workouts they came from`() {
        minutes(at(0, 0), 3, 7) // Monday's first minute, and Sunday's last one belongs to the week before.
        minutes(at(0, 0) - 60, 4)
        minutes(at(1, 18), 7, 3, 4, 4, 7)
        workout(at(1, 18), at(1, 18, 3), sport = 1)
        val week = weeks().single()
        assertEquals(List(7) { monday.plusDays(it.toLong()) }, week.days.map { it.date })
        assertEquals(ActiveMinutes(1, 0), week.days[0].minutes)
        assertEquals(ActiveMinutes(1, 2), week.days[1].minutes)
        assertEquals("a code tells of the minute before while a workout runs", mapOf(at(1, 18) to ActiveMinutes(1, 2)), week.days[1].workouts)
        assertNull(week.days[2].minutes)
        assertEquals(6, week.points)
    }

    @Test
    fun `a workout across midnight gives each day its own minutes`() {
        minutes(at(6, 23, 58), 7, 3, 4, 3, 7)
        workout(at(6, 23, 58), at(7, 0, 2), sport = 1)
        val (first, second) = weeks(2)
        assertEquals("the record at midnight tells of the last minute of Sunday", ActiveMinutes(1, 1), first.days.last().minutes)
        assertEquals(ActiveMinutes(1, 0), second.days.first().minutes)
        assertEquals("the week alone says the same", listOf(first), weeks(1))
        assertEquals(listOf(second), weeks(1, monday.plusWeeks(1)))
    }

    @Test
    fun `a workout that ends at midnight leaves its last minute to the day before`() {
        minutes(at(6, 23, 58), 7, 3, 4, 7)
        workout(at(6, 23, 58), at(7, 0), sport = 1)
        assertEquals(ActiveMinutes(0, 0), weeks(first = monday.plusWeeks(1)).single().days.first().minutes)
        assertEquals(ActiveMinutes(1, 1), weeks().single().days.last().minutes)
    }

    @Test
    fun `a day has strength when it was recorded or written down`() {
        workout(at(0, 7), at(0, 8), sport = 308)
        workout(at(1, 7), at(1, 8), sport = 1)
        fun session(start: Long, vararg sets: StrengthLog.Entry) = StrengthLog.Session("$start", start, listOf(StrengthLog.Exercise("Agachamento", sets.toList())))
        val warmedUp = session(at(5, 9), StrengthLog.Entry(10, 20.0, at(5, 9, 5), warmUp = true))
        val week = weeks(sessions = listOf(session(at(2, 23, 30), StrengthLog.Entry(10, 40.0, at(2, 23, 31))), session(at(4, 9)), warmedUp)).single()
        assertEquals("an empty log is no training, nor is a warm-up alone", listOf(true, false, true, false, false, false, false), week.days.map { it.strength })
        assertEquals(2, week.strengthDays)
    }

    @Test
    fun `the day under way is held to its hours so far, and the ones to come are left out`() {
        for (hour in 6..9) minutes(at(2, hour), 7)
        val week = weeks(now = at(2, 9, 30)).single()
        assertEquals(monday.plusDays(2), week.today)
        assertEquals(3, week.past.size)
        assertEquals("four of the ten hours that have begun", 40, week.days[2].coveragePercent)
        assertEquals(2, week.unread)
    }

    @Test
    fun `days without the band's measure are worked out from steps and, in a workout, from the heart`() {
        store.putMinutes(-10_800, listOf(MinuteSample(at(0, 10), steps = 110), MinuteSample(at(0, 11), steps = 5, heartRate = 150), MinuteSample(at(0, 18), steps = 5, heartRate = 150)))
        workout(at(0, 18), at(0, 18, 1), sport = 1)
        val day = weeks().single().days.first()
        assertEquals(ActiveMinutes(1, 1), day.minutes)
        assertEquals(2, day.estimated)
    }
}
