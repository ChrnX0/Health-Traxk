package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.Habits.Measure
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The nights with and without each habit, from what the band, the diary and the workouts tell of them. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class NightHabitsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private lateinit var store: HealthStore

    @Before
    fun open() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        context.deleteDatabase("health.db")
        store = HealthStore(context)
        // Every day is a working one, so that all nights can be held against each other.
        WorkWeekStore.change(context) { emptySet() }
        BrazilHoliday.entries.forEach { DaysOffStore.setHoliday(context, it, false) }
    }

    @After
    fun close() = store.close()

    private fun day(back: Long) = today.minusDays(back).toEpochDay()

    /** [time] of the night that ended [back] days ago; from noon on it is the evening before. */
    private fun at(time: String, back: Long): Long = LocalTime.parse(time).let { today.minusDays(if (it.hour >= 12) back + 1 else back).atTime(it).atZone(zone).toEpochSecond() }

    private fun offset(at: Long) = zone.rules.getOffset(java.time.Instant.ofEpochSecond(at)).totalSeconds

    /** The night that ended [back] days ago, with the time awake at its end. */
    private fun night(back: Long, bed: String = "23:00", deep: Int = 80, light: Int = 290, rem: Int = 100, awake: Int = 10, spo2: Int? = 96, nap: Boolean = false) {
        val start = at(bed, back)
        var next = start
        val stages = listOf(SleepStage.DEEP to deep, SleepStage.LIGHT to light, SleepStage.REM to rem, SleepStage.AWAKE to awake)
            .map { (stage, minutes) -> HealthStore.Stage(next, next + minutes * 60, stage).also { next = it.end } }
        store.putSleep(HealthStore.Sleep(start, next, offset(start), deep, light, rem, awake, null, 55, spo2, nap), stages, "night$start")
    }

    private fun heart(back: Long, resting: Int) = at("00:00", back).let { store.putSummary(DailySummary(it, offset(it), restingHr = resting), it + 80_000) }

    private fun trained(at: Long, sport: Int = 1) =
        store.putWorkout(HealthStore.Workout(at, at + 1_800, offset(at), sport, 1, 1_800, null, null, null, null, null, null, null, null, null, null, null, null), "workout$at")

    private fun say(back: Long, quality: Int? = null, energy: Int? = null, vararg factors: SleepDiaryStore.Factor) =
        SleepDiaryStore.save(context, day(back), SleepDiaryStore.Entry(quality, energy, factors.map { it.key }.toSet()))

    private fun habits(back: Long = 0): Map<String, Habits.Found> {
        store.notifyChanged()
        return NightHabits.upTo(context, store, today.minusDays(back), zone)
    }

    private fun days(backs: Iterable<Long>) = backs.map(::day)

    @Test
    fun `each number told of the two sides is that of their nights`() {
        for (back in 0L..29) {
            val coffee = back % 3 == 0L
            if (coffee) night(back, "23:30", deep = 60, light = 270, rem = 90, awake = 30, spo2 = 95) else night(back, "23:00", deep = 80, light = 290, rem = 100, awake = 10, spo2 = 97)
            store.putHrv(HealthStore.Hrv(at("23:40", back), at("06:00", back), offset(at("23:40", back)), if (coffee) 40.0 else 50.0, 60, 60), "hrv$back")
            heart(back, if (coffee) 60 else 55)
            if (coffee) say(back, 3, 2, CAFFEINE) else say(back, 4, 4)
        }
        val found = habits().getValue(CAFFEINE.key)
        assertEquals(days((0L..29).filter { it % 3 == 0L }), found.with)
        assertEquals(days((0L..29).filter { it % 3 != 0L }), found.without)
        assertEquals(
            mapOf(
                Measure.SLEEP_MINUTES to (420 to 470), Measure.DEEP to (60 to 80), Measure.REM to (90 to 100), Measure.AWAKE to (30 to 10), Measure.BEDTIME to (23 * 60 + 30 to 23 * 60),
                Measure.RESTING_HR to (60 to 55), Measure.HRV to (40 to 50), Measure.SPO2 to (95 to 97), Measure.RATING to (3 to 4), Measure.ENERGY to (2 to 4),
            ),
            found.differences.associate { it.measure to (it.with.roundToInt() to it.without.roundToInt()) },
        )
    }

    /** An imported number is another device's: held against the band's it would tell of the devices. */
    @Test
    fun `a number that another device measured is not held against the band's`() {
        for (back in 0L..29) {
            night(back)
            heart(back, if (back % 3 == 0L) 65 else 55)
            say(back, 4, 4, *listOfNotNull(CAFFEINE.takeIf { back % 3 == 0L }).toTypedArray())
        }
        assertTrue(Measure.RESTING_HR in habits().getValue(CAFFEINE.key).differences.map { it.measure })
        for (back in 0L..29 step 3) store.writableDatabase.execSQL("UPDATE summaries SET updated_at = NULL WHERE ts = ?", arrayOf(at("00:00", back)))
        val told = habits().getValue(CAFFEINE.key).differences.map { it.measure }
        assertTrue("$told", Measure.RESTING_HR !in told && Measure.SLEEP_MINUTES in told)
    }

    @Test
    fun `a morning without a diary doesn't say that there was no coffee`() {
        for (back in 0L..29) night(back)
        for (back in 0L..19) say(back, 4, 4, *listOfNotNull(CAFFEINE.takeIf { back < 6 }).toTypedArray())
        val found = habits().getValue(CAFFEINE.key)
        assertEquals(days(0L..5) to days(6L..19), found.with to found.without)
    }

    /** Late enough for it to be tomorrow in Greenwich. */
    @Test
    fun `a workout counts for the night after it, and a walk is one that is told apart`() {
        for (back in 0L..29) night(back)
        val ran = (0L..29).filter { it % 6 == 1L }
        val walked = (0L..29).filter { it % 6 == 4L }
        ran.forEach { trained(at("22:00", it)) }
        walked.forEach { trained(at("22:00", it), sport = INDOOR_WALKING) }
        val found = habits()
        assertEquals(days((ran + walked).sorted()), found.getValue(NightHabits.TRAINED).with)
        assertEquals(days(walked), found.getValue(NightHabits.WALKED).with)
        assertEquals("no diary, no habit of it", NightHabits.AUTOMATIC.toSet(), found.keys)
    }

    @Test
    fun `a nap is no night, and only the nights of the year up to the day asked for count`() {
        for (back in 0L..29) if (back != 12L) night(back)
        // At one in the afternoon of the day that has no night.
        night(11, "13:00", deep = 0, light = 60, rem = 0, awake = 0, nap = true)
        for (back in 364L..370) night(back)
        ((0L..29) + (364L..370)).forEach { say(it, 4, 4, CAFFEINE) }
        assertEquals(days((0L..29) - 12L + 364L), habits().getValue(CAFFEINE.key).with)
        val before = habits(back = 3).getValue(CAFFEINE.key)
        assertEquals(days((3L..29) - 12L + (364L..367)), before.with)
        assertEquals("the night that began on the evening of that day is the next one's", emptyList<Long>(), before.without)
    }

    /** Sundays are the only free days. */
    @Test
    fun `a night is of the day that it ended on, free or not`() {
        WorkWeekStore.change(context) { setOf(DayOfWeek.SUNDAY) }
        val sundays = (0L..41).filter { today.minusDays(it).dayOfWeek == DayOfWeek.SUNDAY }
        for (back in 0L..41) {
            night(back)
            say(back, 4, 4, *listOfNotNull(CAFFEINE.takeIf { back == sundays.first() }).toTypedArray())
        }
        val found = habits().getValue(CAFFEINE.key)
        assertEquals(days(sundays.take(1)) to days(sundays.drop(1)), found.with to found.without)
    }

    @Test
    fun `a mode tells of its days where nobody wrote a diary`() {
        val ill = 10L..16
        for (back in 0L..29) {
            night(back)
            if (back !in ill) say(back, 4, 4)
        }
        LifeModeStore.save(context, LifeModes.Period("flu", LifeMode.SICK, day(16), day(10)))
        val found = habits().getValue(SleepDiaryStore.Factor.ILLNESS.key)
        assertEquals(days(ill) to days((0L..29) - ill), found.with to found.without)
    }

    /** The first of the eight weeks tells of the workout on the day before it too. */
    @Test
    fun `the last four weeks are told from the four before them, with all that was done in each`() {
        for (back in 0L..60) night(back)
        for (back in 28L..60) trained(at("22:00", back))
        store.notifyChanged()
        val found = NightHabits.lately(context, store, today, zone, everyNight = false)
        assertEquals(days(0L..27) to days(28L..55), found.with to found.without)
        assertEquals("every night before and none now", 0.0 to 1.0, found.others.single { it.habit == NightHabits.TRAINED }.let { it.with to it.without })
        assertEquals("as of three days ago", days(3L..30), NightHabits.lately(context, store, today.minusDays(3), zone, everyNight = false).with)
    }

    @Test
    fun `what was read is kept until something new is stored or said`() {
        for (back in 0L..29) {
            night(back)
            say(back, 4, 4, *listOfNotNull(CAFFEINE.takeIf { back % 3 == 0L }, ATYPICAL.takeIf { back == 5L }).toTypedArray())
        }
        val whole = habits()
        fun lately(everyNight: Boolean) = NightHabits.lately(context, store, today, zone, everyNight)
        assertEquals("one is not taken for the other", days((0L..27) - 5L) to days(0L..27), lately(everyNight = false).with to lately(everyNight = true).with)
        val asked = store.operations()
        assertEquals(whole, NightHabits.upTo(context, store, today, zone))
        assertEquals(days((0L..27) - 5L), lately(everyNight = false).with)
        assertEquals("the second time from what was read", asked, store.operations())
        val before = today.minusDays(3)
        assertEquals("another day has its own", days((3L..29).filter { it % 3 == 0L }), NightHabits.upTo(context, store, before, zone).getValue(CAFFEINE.key).with)
        assertEquals("another day has its own", days((3L..29) - 5L), NightHabits.lately(context, store, before, zone, everyNight = false).with)
        // The diary is on the same page, and stores nothing in the database.
        say(5, 4, 4)
        assertNotEquals(whole, NightHabits.upTo(context, store, today, zone))
        assertEquals(days(0L..27), lately(everyNight = false).with)
    }

    private companion object {
        val CAFFEINE = SleepDiaryStore.Factor.CAFFEINE
        val ATYPICAL = SleepDiaryStore.Factor.ATYPICAL
        const val INDOOR_WALKING = 333
    }
}
