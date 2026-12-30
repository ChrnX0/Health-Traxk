package club.touchtech.openmemeband.health

import android.content.Context
import android.content.SharedPreferences
import club.touchtech.openmemeband.airsense.AirSenseMemory
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.Evenings
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.intake.IntakeKind
import club.touchtech.openmemeband.protocol.discovery.Habits.Measure
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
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

/** The nights with and without each habit, from what the band, the diary, the workouts and the CPAP tell of them. JUnit 4, for Robolectric. */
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
        myAir { clear() }
        AirSenseMemory.clear(context)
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

    private fun trained(at: Long, sport: Int = 1, minutes: Int = 30) =
        store.putWorkout(HealthStore.Workout(at, at + minutes * 60, offset(at), sport, 1, minutes * 60, null, null, null, null, null, null, null, null, null, null, null, null), "workout$at")

    /** The band on the wrist on the day that ended with the night of [back] days ago, for [hours] from [begin] o'clock on, with the [steps] of each quarter and the [stress] of each hour. */
    private fun worn(back: Long, hours: Int = 14, begin: Int = 8, steps: Int = 0, stress: (Int) -> Int? = { null }) {
        val from = today.minusDays(back + 1).atTime(begin, 0).atZone(zone).toEpochSecond()
        store.putMinutes(offset(from), List(hours * 4) { i -> MinuteSample(from + i * 900, heartRate = 70, steps = steps, stress = stress((begin + i / 4) % 24)) })
    }

    /** And asleep, in the night before that day. */
    private fun wornAsleep(back: Long, stress: Int? = null) = worn(back + 1, hours = 8, begin = 23) { stress }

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

    /** It is asked before all else, and answered with one tap. */
    @Test
    fun `how one woke up is compared, and says nothing of coffee or of a nap`() {
        for (back in 0L..29) {
            night(back)
            when (back % 3) {
                0L -> say(back, 4, 4, CAFFEINE, NAP)
                1L -> say(back, 4, 4)
                else -> SleepDiaryStore.update(context, day(back)) { it.copy(energy = if (back % 2 == 0L) 2 else 4) }
            }
            if (back % 6 == 2L) trained(at("18:00", back))
        }
        val found = habits()
        for (factor in listOf(CAFFEINE, NAP)) {
            assertEquals(factor.key, days((0L..29).filter { it % 3 == 0L }) to days((0L..29).filter { it % 3 == 1L }), found.getValue(factor.key).let { it.with to it.without })
        }
        val rested = found.getValue(NightHabits.TRAINED).differences.single { it.measure == Measure.ENERGY }
        assertEquals(2 to 4, rested.with.roundToInt() to rested.without.roundToInt())
    }

    /** Nobody asked for tea before it was first drunk, and the quick card doesn't ask for a noise that there never was. */
    @Test
    fun `a word of one's own is a habit too, and a night is without a habit only when somebody asked for it`() {
        for (back in 29L downTo 0) {
            val tea = back <= 20 && back % 2 == 0L
            night(back, light = if (tea) 230 else 290)
            SleepDiaryStore.answer(context, day(back)) { it.copy(quality = 4, factors = setOfNotNull(CAFFEINE.key.takeIf { back == 29L }, NOISE.key.takeIf { back < 6 })) }
            if (tea) SleepDiaryStore.tag(context, day(back), "chá")
        }
        val found = habits()
        fun sides(habit: String) = found.getValue(habit).let { it.with to it.without }
        assertEquals(days((0L..20).filter { it % 2 == 0L }) to days((0L..20).filter { it % 2 != 0L }), sides("own:chá"))
        assertEquals(410 to 470, found.getValue("own:chá").differences.single { it.measure == Measure.SLEEP_MINUTES }.let { it.with.roundToInt() to it.without.roundToInt() })
        assertEquals("the quick card always asks for coffee", days(listOf(29L)) to days(0L..28), sides(CAFFEINE.key))
        assertEquals("nobody asked for noise before there was any", days(0L..5) to emptyList<Long>(), sides(NOISE.key))
    }

    /** Late enough for it to be tomorrow in Greenwich. */
    @Test
    fun `nights that an alarm ended are held against those one woke from alone, and nights that nobody looked at are in neither`() {
        for (back in 0L..29) {
            // To bed at eleven, up at seven.
            night(back, awake = 10)
            val woke = at("07:00", back)
            if (back < 20) EveningsStore.look(context, Evenings.Alarm(at("22:00", back), if (back % 2 == 0L) woke + 60 else Evenings.NONE, Evenings.NONE))
        }
        val found = habits().getValue(NightHabits.ALARM)
        assertEquals(days((0L..19).filter { it % 2 == 0L }), found.with)
        assertEquals(days((0L..19).filter { it % 2 != 0L }), found.without)
    }

    @Test
    fun `every habit the app knows of by itself has a name in the answers`() {
        val diary = SleepDiaryStore.Factor.entries.map { it.key }
        assertEquals(emptyList<String>(), NightHabits.AUTOMATIC.filterNot { it in diary || it in club.touchtech.openmemeband.ui.ask.HABIT_NAMES })
    }

    @Test
    fun `what was seen of the evenings keeps how the reminder was, and goes with the sleep of its days`() {
        val day = 86_400L
        EveningsStore.reminder(context, on = false, at = 0)
        EveningsStore.reminder(context, on = true, at = 900 * day)
        assertEquals(listOf(false, true), EveningsStore.reminders(context).map { it.on })
        EveningsStore.look(context, Evenings.Alarm(901 * day, Evenings.NONE, Evenings.NONE))
        EveningsStore.deleteRange(context, 900 * day..902 * day)
        assertEquals(0 to listOf(false), EveningsStore.alarms(context).size to EveningsStore.reminders(context).map { it.on })
    }

    @Test
    fun `nights with the bedtime reminder on are held against those with it off`() {
        for (back in 29L downTo 0) night(back)
        // Noon or later is of the evening before: these are the noons ahead of the nights that ended 20 and 10 days ago.
        EveningsStore.reminder(context, on = false, at = at("12:00", 20))
        EveningsStore.reminder(context, on = true, at = at("12:00", 10))
        val found = habits().getValue(NightHabits.REMINDER)
        // Before the first look nobody knows.
        assertEquals(days(0L..10) to days(11L..20), found.with to found.without)
    }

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
        assertEquals("no diary, no habit of it", setOf(NightHabits.TRAINED, NightHabits.WALKED, LATE_WORKOUT.key), found.keys)
    }

    @Test
    fun `what was done after midnight and before going to bed is of the night that followed at once`() {
        for (back in 0L..29) if (back != 21L) night(back, "02:00")
        // The run at half past nine began before the band saw the end of that night, at ten.
        listOf("09:30" to 5L, "00:30" to 10L, "19:00" to 15L, "23:30" to 21L).forEach { (time, back) -> trained(at(time, back)) }
        assertEquals("nobody knows when the night of the last one began", days(listOf(4L, 10L, 15L)), habits().getValue(NightHabits.TRAINED).with)
    }

    /** To bed at ten, eleven and twelve by turns: eleven is the middle one, and four hours before it are seven o'clock. */
    @Test
    fun `a workout is a late one when it ends less than four hours before the usual bedtime`() {
        for (back in 0L..29) night(back, listOf("22:00", "23:00", "00:00")[(back % 3).toInt()])
        // It was another one half a year ago.
        for (back in 180L..220) night(back, "04:00")
        trained(at("18:29", 1))
        trained(at("18:31", 4))
        // Whenever that night itself began.
        trained(at("18:25", 0))
        trained(at("19:30", 2))
        // A walk isn't one, but doesn't hide the other.
        trained(at("21:00", 7), sport = INDOOR_WALKING)
        trained(at("20:00", 10))
        trained(at("21:00", 10), sport = INDOOR_WALKING)
        // The diary is enough, and one that forgot it changes nothing.
        say(13, 4, 4, LATE_WORKOUT)
        trained(at("20:00", 16))
        say(16, 4, 4)
        // One in the morning and another one in the evening.
        trained(at("08:00", 20))
        trained(at("20:00", 19))
        val found = habits().getValue(LATE_WORKOUT.key)
        val late = listOf(2L, 4, 10, 13, 16, 19)
        assertEquals(days(late) to days((0L..29) - late), found.with to found.without)
    }

    /** Six nights: each has five others, and one of them is not a usual one until the diary is corrected. */
    @Test
    fun `whether a workout was late is not told while the usual bedtime isn't known`() {
        for (back in 0L..5) night(back)
        listOf(0L, 1).forEach { trained(at("20:00", it)) }
        say(1, 4, 4)
        say(3, 4, 4, ILLNESS)
        say(5, 4, 4, LATE_WORKOUT)
        fun late() = habits().getValue(LATE_WORKOUT.key).let { it.with to it.without }
        assertEquals("the diary tells of itself", days(listOf(5L)) to days(listOf(1L, 2, 4)), late())
        say(3, 4, 4)
        assertEquals(days(listOf(0L, 1, 5)) to days(listOf(2L, 3, 4)), late())
    }

    /** Sundays are the only free days, and before them it goes to bed at two. */
    @Test
    fun `the usual bedtime is the one before days alike`() {
        WorkWeekStore.change(context) { setOf(DayOfWeek.SUNDAY) }
        val sundays = (0L..41).filter { today.minusDays(it).dayOfWeek == DayOfWeek.SUNDAY }
        for (back in 0L..41) {
            night(back, if (back in sundays) "02:00" else "23:00")
            trained(at(if (back == sundays.first()) "22:00" else "20:00", back))
        }
        val found = habits().getValue(LATE_WORKOUT.key)
        assertEquals("two is six hours after eight", days(sundays.drop(1)), found.without)
        assertEquals(42 - sundays.size + 1, found.with.size)
    }

    @Test
    fun `a nap that was seen or told counts, and nothing says there was none on a day the band was in a drawer`() {
        val inDrawer = listOf(20L, 21, 22, 24, 25, 29)
        for (back in 0L..29) {
            // One of the nights was slept in two stretches, and the day after it was one in a drawer.
            if (back == 23L) { night(back, "22:00", 50, 150, 40, 0); night(back, "03:30", 40, 130, 40, 0) } else night(back)
            wornAsleep(back)
            // Ten hours are enough, and they may last until going to bed.
            if (back in inDrawer) worn(back, hours = 5) else if (back == 27L) worn(back, hours = 9) else if (back == 28L) worn(back, hours = 10, begin = 13) else worn(back)
        }
        // The last one goes with the night after it, but isn't a part of it.
        listOf("14:00" to 3L, "16:00" to 29L, "21:10" to 9L).forEach { (time, back) -> night(back, time, 0, 40, 0, 0, nap = true) }
        // The quick card doesn't ask for a nap that nobody has told of in the weeks around.
        SleepDiaryStore.answer(context, day(20)) { it.copy(quality = 4) }
        say(24, 4, 4)
        // The band saw one.
        say(3, 4, 4)
        say(25, 4, 4, NAP)
        say(26, 4, 4, NAP)
        val found = habits().getValue(NAP.key)
        val with = listOf(3L, 9, 25, 26, 29)
        assertEquals(days(with), found.with)
        assertEquals(days((0L..29) - with - listOf(20L, 21, 22, 27)), found.without)
    }

    /** Fewer days are in between than have much or little of it, so that each third is of one kind. */
    private fun level(back: Long) = listOf(0, 0, 1, 2, 2)[(back % 5).toInt()]

    /** To bed half an hour after midnight: the day that ended with the night is that of the evening before. */
    @Test
    fun `a day has many steps or few beside those around it, if the band was worn for most of it`() {
        for (back in 0L..29) {
            night(back, "00:30")
            worn(back, hours = if (back in listOf(3L, 5)) 9 else 14, steps = 50 + 50 * level(back))
        }
        // The band counted more on this day than its minutes tell.
        today.minusDays(11).atStartOfDay(zone).toEpochSecond().let { store.putSummary(DailySummary(it, offset(it), steps = 20_000), it + 80_000) }
        val found = habits().getValue(NightHabits.STEPS)
        val many = (0L..29).filter { level(it) == 2 && it != 3L || it == 10L }
        assertEquals(days(many) to days((0L..29).filter { level(it) == 0 && it != 5L && it != 10L }), found.with to found.without)
        assertEquals("the steps of those days", (8_400 * (many.size - 1) + 20_000) / many.size to 2_800, found.amounts?.let { (more, less) -> more.toInt() to less.toInt() })
    }

    /** The band took its last half hour for a nap. */
    @Test
    fun `a night that was corrected to end later is asleep until then, also after a nap in it`() {
        for (back in 0L..29) {
            night(back)
            worn(back, hours = if (back == 5L) 11 else 14, steps = 50 + 50 * level(back))
        }
        night(6, "08:00", 0, 30, 0, 0, nap = true)
        fun few() = habits().getValue(NightHabits.STEPS).without
        assertTrue(day(5) in few())
        SleepAdjustmentsStore.save(context, at("23:00", 6), at("07:00", 6), at("23:00", 6), at("10:00", 6))
        assertTrue("nine hours awake don't tell how much was walked", day(5) !in few())
    }

    /** The stress goes up with the hours of the day, and with less of it by day there is more by night. */
    @Test
    fun `a day has a lot of stress or little by its hours awake, each beside the same hour of the others`() {
        for (back in 0L..29) {
            val more = if (back == 5L) -2 else 5 * level(back)
            night(back)
            wornAsleep(back, stress = 90 - 4 * more)
            when (back) {
                5L -> worn(back, hours = 6, begin = 16) { 4 * it + more }
                8L -> worn(back, hours = 5, begin = 17) { 4 * it + more }
                else -> worn(back) { 4 * it + more }
            }
        }
        night(30)
        val found = habits().getValue(NightHabits.STRESS)
        assertEquals("one was read in the evening only", days((0L..29).filter { level(it) == 0 }), found.without)
        assertEquals("one was read for five hours only", days((0L..29).filter { level(it) == 2 && it != 8L }), found.with)
    }

    @Test
    fun `a night begun late is one later than most of those around it, and the hour itself isn't told of it`() {
        for (back in 0L..29) {
            night(back, listOf("22:30", "23:30", "00:30")[(back % 3).toInt()], light = 290 - 30 * (back % 3).toInt())
            say(back, 4, 4, *listOfNotNull(CAFFEINE.takeIf { back % 2 == 0L }).toTypedArray())
        }
        val found = habits()
        val late = found.getValue(NightHabits.LATE_BED)
        assertEquals(days((0L..29).filter { it % 3 == 2L }) to days((0L..29).filter { it % 3 == 0L }), late.with to late.without)
        assertEquals("when they went to bed", 30 to 22 * 60 + 30, late.amounts?.let { (later, earlier) -> later.roundToInt().mod(24 * 60) to earlier.roundToInt() })
        fun measures(of: Habits.Found) = of.differences.map { it.measure }
        assertTrue("${measures(late)}", Measure.BEDTIME !in measures(late) && Measure.SLEEP_MINUTES in measures(late))
        assertTrue(Measure.BEDTIME in measures(found.getValue(CAFFEINE.key)))
    }

    /** Ten nights of a trip begin at four. */
    @Test
    fun `the days marked as unusual don't say what is late`() {
        for (back in 0L..29) {
            night(back, if (back in 10L..19) "04:00" else if (back % 2 == 0L) "23:00" else "23:30")
            say(back, 4, 4, *listOfNotNull(TRAVEL.takeIf { back in 10L..19 }).toTypedArray())
        }
        val found = habits().getValue(NightHabits.LATE_BED)
        val usual = (0L..9) + (20L..29)
        assertEquals(days(usual.filter { it % 2 == 1L }) to days(usual.filter { it % 2 == 0L }), found.with to found.without)
    }

    @Test
    fun `the CPAP counts from four hours on, and a night without it once all that myAir has is here`() {
        for (back in 0L..29) night(back, if (back == 8L) "00:30" else "23:00")
        myAir { putLong("read_day", today.toEpochDay()) }
        assertTrue("an account that has no night yet says nothing", NightHabits.CPAP !in habits())
        myAir { clear() }
        val told = (3L..25) - listOf(10L, 11)
        store.putCpap(told.map { CpapNight(today.minusDays(it + 1), usageMinutes = if (it % 5 == 0L) 239 else 240) })
        store.deleteCpapRange(at("21:00", 12), at("23:00", 12))
        fun cpap() = habits().getValue(NightHabits.CPAP).let { it.with to it.without }
        val with = told.filter { it % 5 != 0L && it != 12L }
        assertEquals("nothing says that all of it was read", days(with) to days(listOf(5L, 15, 20, 25)), cpap())
        myAir { putLong("read_day", today.toEpochDay()).putLong("older_to", today.minusDays(300).toEpochDay()) }
        assertEquals("the older nights are still to come", days(with) to days(listOf(5L, 15, 20, 25)), cpap())
        myAir { remove("older_to") }
        assertEquals("the deleted night isn't known", days(with) to days(listOf(5L, 10, 11, 15, 20, 25)), cpap())
    }

    private fun myAir(change: SharedPreferences.Editor.() -> Unit) = context.getSharedPreferences("myair", Context.MODE_PRIVATE).edit().apply(change).commit()

    /** The machine tells of each day that it still has, also of those without use. */
    @Test
    fun `a night without the CPAP counts from the oldest day that the machine told of, whatever myAir has`() {
        for (back in 0L..29) night(back)
        store.putCpap(((3L..25) - listOf(6L, 10, 20)).map { CpapNight(today.minusDays(it + 1), usageMinutes = 300) })
        fun without() = habits().getValue(NightHabits.CPAP).without
        machine(oldest = null)
        assertEquals("it wasn't asked yet", emptyList<Long>(), without())
        machine(oldest = 15)
        assertEquals(days(listOf(6L, 10)), without())
        machine(oldest = 300)
        assertEquals("before the first night with it nobody knows", days(listOf(6L, 10, 20)), without())
        machine(oldest = 15)
        myAir { putLong("read_day", today.toEpochDay()) }
        assertEquals("the account has all of it", days(listOf(6L, 10, 20)), without())
    }

    /** An AirSense 11 is paired, and the oldest day that it told of is the one before the night that ended [oldest] days ago. */
    private fun machine(oldest: Long?) = AirSenseMemory(first = oldest?.let { today.minusDays(it + 1).toEpochDay() }).keep(context)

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

    @Test
    fun `with no night there is nothing to tell of a nap`() {
        night(3, "13:00", deep = 0, light = 60, rem = 0, awake = 0, nap = true)
        assertEquals(emptyMap<String, Habits.Found>(), habits())
    }

    /** On the first day of the year the band was worn for five hours, and in the night before it. */
    @Test
    fun `the night before the first day of the year says when that day began, and nothing else`() {
        for (back in 357L..366) {
            night(back)
            wornAsleep(back)
            worn(back, hours = if (back == 364L) 5 else 14, steps = 50 + 50 * level(back))
        }
        night(360, "14:00", 0, 40, 0, 0, nap = true)
        val found = habits()
        assertEquals(days(listOf(360L)) to days((357L..363) - 360L), found.getValue(NAP.key).let { it.with to it.without })
        assertTrue("seven days don't tell which of them had many steps", NightHabits.STEPS !in found)
    }

    /** After a coffee there are many steps twice as often as neither many nor few. */
    @Test
    fun `a day with neither many steps nor few is one without many`() {
        for (back in 0L..29) {
            night(back)
            worn(back, steps = 50 + 50 * level(back))
            say(back, 4, 4, *listOfNotNull(CAFFEINE.takeIf { level(back) > 0 }).toTypedArray())
        }
        val steps = habits().getValue(CAFFEINE.key).others.single { it.habit == NightHabits.STEPS }
        assertEquals(12.0 / 18 to 0.0, steps.with to steps.without)
    }

    /** With more to judge at once each has to be surer: the half hour less after a coffee would be left out beside four habits that tell nothing. */
    @Test
    fun `what the app knows by itself doesn't hide what the diary tells`() {
        for (back in 0L..29) {
            val coffee = back % 3 == 0L
            night(back, light = (if (coffee) 235 else 260) + (back * 11 % 13 * 5).toInt())
            say(back, 4, 4, *listOfNotNull(CAFFEINE.takeIf { coffee }).toTypedArray())
        }
        fun told() = habits().filterValues { it.differences.isNotEmpty() }.mapValues { (_, found) -> found.told.map { it.measure } }
        assertEquals(mapOf(CAFFEINE.key to listOf(Measure.SLEEP_MINUTES)), told())
        for (back in 0L..29) {
            worn(back, steps = 50 + 50 * level(back)) { 4 * it + 5 * level((back + 2) % 30) }
            if (back % 4 == 1L) trained(at("20:00", back))
        }
        val none = listOf(NightHabits.STEPS, NightHabits.STRESS, NightHabits.TRAINED, LATE_WORKOUT.key).associateWith { emptyList<Measure>() }
        assertEquals(none + (CAFFEINE.key to listOf(Measure.SLEEP_MINUTES)), told())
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
        store.putCpap((0L..55).map { CpapNight(today.minusDays(it + 1), usageMinutes = if (it < 28) 300 else 100) })
        val treated = NightHabits.lately(context, store, today, zone, everyNight = false).others.single { it.habit == NightHabits.CPAP }
        assertEquals("the CPAP too", 1.0 to 0.0, treated.with to treated.without)
        assertEquals("as of three days ago", days(3L..30), NightHabits.lately(context, store, today.minusDays(3), zone, everyNight = false).with)
    }

    /** Over, whatever the date is: the month under way may have a single night. */
    private val lastMonth = YearMonth.from(today).minusMonths(1)

    private fun back(date: LocalDate) = ChronoUnit.DAYS.between(date, today)

    /** All the days of [month], newest first. */
    private fun days(month: YearMonth) = (month.atDay(1).toEpochDay()..month.atEndOfMonth().toEpochDay()).reversed().toList()

    private fun months(now: YearMonth, before: YearMonth) = NightHabits.months(context, store, now, before, zone).let { it.with to it.without }

    @Test
    fun `a month is held against an earlier one by the days their nights ended on, whatever lies between`() {
        val ago = lastMonth.minusMonths(2)
        for (back in 0L..back(ago.minusMonths(1).atDay(1))) night(back, light = when (YearMonth.from(today.minusDays(back))) { lastMonth -> 290; ago -> 230; else -> 130 })
        store.notifyChanged()
        assertEquals(days(lastMonth) to days(ago), months(lastMonth, ago))
        val slept = NightHabits.months(context, store, lastMonth, ago, zone).differences.single { it.measure == Measure.SLEEP_MINUTES }
        assertEquals(470 to 410, slept.with.roundToInt() to slept.without.roundToInt())
        val soFar = days(YearMonth.from(today)).filter { it <= today.toEpochDay() }
        assertEquals("the one under way as far as it went, and all of the other", soFar to days(ago), months(YearMonth.from(today), ago))
        val (ill, trip) = lastMonth.atDay(7) to ago.atDay(20)
        say(back(ill), 4, 4, ILLNESS)
        say(back(trip), 4, 4, TRAVEL)
        assertEquals("marked days are in neither", days(lastMonth) - ill.toEpochDay() to days(ago) - trip.toEpochDay(), months(lastMonth, ago))
    }

    /** Each month by itself would have as much of it as is common in it. */
    @Test
    fun `the stress of a month is held against that of both`() {
        val ago = lastMonth.minusMonths(1)
        for (back in back(lastMonth.atEndOfMonth())..back(ago.atDay(1))) {
            night(back)
            worn(back) { it + if (YearMonth.from(today.minusDays(back)) == lastMonth) 40 else 20 }
        }
        store.notifyChanged()
        val stress = NightHabits.months(context, store, lastMonth, ago, zone).others.single { it.habit == NightHabits.STRESS }
        assertEquals(1.0 to 0.0, stress.with to stress.without)
    }

    @Test
    fun `two months are read once, until something new is stored or said`() {
        val (ago, longAgo) = lastMonth.minusMonths(1) to lastMonth.minusMonths(2)
        for (back in back(lastMonth.atEndOfMonth())..back(longAgo.atDay(1))) night(back)
        store.notifyChanged()
        assertEquals(days(lastMonth) to days(ago), months(lastMonth, ago))
        assertEquals("another pair has its own", days(lastMonth) to days(longAgo), months(lastMonth, longAgo))
        assertEquals("another pair has its own", days(ago) to days(longAgo), months(ago, longAgo))
        val asked = store.operations()
        assertEquals(days(lastMonth) to days(ago), months(lastMonth, ago))
        assertEquals("the second time from what was read", asked, store.operations())
        val trip = lastMonth.atDay(3)
        say(back(trip), 4, 4, TRAVEL)
        assertEquals(days(lastMonth) - trip.toEpochDay(), months(lastMonth, ago).first)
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

    /** The last answer of myAir may bring no night, and then stores nothing. */
    @Test
    fun `what was read is read again once all that myAir has is here`() {
        for (back in 0L..55) night(back)
        store.putCpap(((28L..55) + 0L).map { CpapNight(today.minusDays(it + 1), usageMinutes = 300) })
        myAir { putLong("read_day", today.toEpochDay()).putLong("older_to", today.minusDays(300).toEpochDay()) }
        fun without() = NightHabits.upTo(context, store, today, zone).getValue(NightHabits.CPAP).without
        fun others() = NightHabits.lately(context, store, today, zone, everyNight = false).others.map { it.habit }
        assertEquals(emptyList<Long>() to emptyList<String>(), without() to others())
        myAir { remove("older_to") }
        assertEquals(days(1L..27) to listOf(NightHabits.CPAP), without() to others())
        myAir { clear() }
        assertEquals(emptyList<Long>() to emptyList<String>(), without() to others())
        machine(oldest = 90)
        assertEquals("or all that the machine has", days(1L..27) to listOf(NightHabits.CPAP), without() to others())
    }

    private companion object {
        val CAFFEINE = SleepDiaryStore.Factor.CAFFEINE
        val ATYPICAL = SleepDiaryStore.Factor.ATYPICAL
        val ILLNESS = SleepDiaryStore.Factor.ILLNESS
        val TRAVEL = SleepDiaryStore.Factor.TRAVEL
        val LATE_WORKOUT = SleepDiaryStore.Factor.LATE_WORKOUT
        val NAP = SleepDiaryStore.Factor.NAP
        val NOISE = SleepDiaryStore.Factor.NOISE
        const val INDOOR_WALKING = 333
    }

    @Test
    fun `the nights one woke up rested from are held against those one woke up tired from`() {
        for (back in 0L..29) {
            night(back, light = 290 - 30 * (back % 3).toInt())
            SleepDiaryStore.update(context, day(back)) { it.copy(quality = 4, energy = listOf(4, 3, 2, 5, 3, 1)[(back % 6).toInt()]) }
        }
        fun sides(vararg out: Long) = listOf(0L, 2L).map { third -> days((0L..29).filter { it % 3 == third && it !in out }) }.let { (rested, tired) -> rested to tired }
        val rested = habits().getValue(NightHabits.RESTED)
        assertEquals(sides(), rested.with to rested.without)
        assertEquals(470 to 410, rested.differences.single { it.measure == Measure.SLEEP_MINUTES }.let { it.with.roundToInt() to it.without.roundToInt() })
        assertTrue("that is what they were told apart by", rested.differences.none { it.measure == Measure.ENERGY || it.measure == Measure.RATING })
        // A morning with no answer is in neither, and nor is one marked as unusual.
        for (back in listOf(3L, 5L)) SleepDiaryStore.update(context, day(back)) { it.copy(energy = null) }
        for (back in listOf(6L, 8L)) SleepDiaryStore.update(context, day(back)) { it.copy(factors = setOf(ILLNESS.key)) }
        assertEquals(sides(3, 5, 6, 8), habits().getValue(NightHabits.RESTED).let { it.with to it.without })
        // Without a rested morning there is none to hold against the others.
        for (back in 0L..29) SleepDiaryStore.update(context, day(back)) { it.copy(energy = 2) }
        assertTrue(NightHabits.RESTED !in habits())
    }

    @Test
    fun `coffees, drinks and meals noted with their time count as the habits of the night that followed`() {
        fun note(back: Long, kind: IntakeKind, time: String) = IntakeStore.add(context, kind, at(time, back))
        for (back in 0L..11) {
            night(back)
            // The evening before each night: a late coffee and a late dinner on the even ones, early ones on the odd ones.
            val late = back % 2 == 0L
            note(back, IntakeKind.COFFEE, if (late) "18:00" else "12:00")
            note(back, IntakeKind.MEAL, if (late) "21:30" else "18:30")
            if (late) note(back, IntakeKind.DRINK, "20:00")
        }
        val found = habits()
        for (habit in listOf(SleepDiaryStore.Factor.CAFFEINE.key, NightHabits.LATE_MEAL)) {
            val one = found.getValue(habit)
            assertEquals("$habit with", 6, one.with.size)
            assertEquals("$habit without", 6, one.without.size)
        }
        // No drink noted is no "without".
        val drinks = found.getValue(SleepDiaryStore.Factor.ALCOHOL.key)
        assertEquals(6, drinks.with.size)
        assertEquals(0, drinks.without.size)
    }

}
