package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.discovery.DayLevel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The pulse of a day against what is usual, from what the band sent of the minutes, the nights and the workouts. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PulseLevelsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private lateinit var store: HealthStore

    @Before
    fun open() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        context.deleteDatabase("health.db")
        store = HealthStore(context)
    }

    @After
    fun close() = store.close()

    private fun at(time: String, back: Long = 0): Long = today.minusDays(back).atTime(LocalTime.parse(time)).atZone(zone).toEpochSecond()

    /** A reading every five minutes [from] one moment [to] another. */
    private fun pulse(from: Long, to: Long, bpm: Int) = store.putMinutes(0, (from until to step 300).map { MinuteSample(it, heartRate = bpm) })

    private fun slept(from: Long, to: Long, nap: Boolean = false) = store.putSleep(
        HealthStore.Sleep(from, to, 0, 0, ((to - from) / 60).toInt(), 0, 0, null, 52, 96, nap),
        listOf(HealthStore.Stage(from, to, SleepStage.LIGHT)), "sleep$from",
    )

    private fun trained(from: Long, to: Long) =
        store.putWorkout(HealthStore.Workout(from, to, 0, 1, 1, (to - from).toInt(), null, null, null, null, null, null, null, null, null, null, null, null), "workout$from")

    /** A common day, slept from eleven to seven at 50, at 70 until noon and at 80 from then on. */
    private fun commonDay(back: Long, move: Int = 0) {
        slept(at("23:00", back + 1), at("07:00", back))
        pulse(at("23:00", back + 1), at("07:00", back), 50 + move)
        pulse(at("07:00", back), at("12:00", back), 70 + move)
        pulse(at("12:00", back), at("23:00", back), 80 + move)
    }

    private fun level(day: LocalDate = today): PulseLevel? {
        store.notifyChanged()
        return PulseLevels.of(context, store, day, day, zone)[day]
    }

    @Test
    fun `a whole month has each of its days as the page of that day has it, and is read once`() {
        for (back in 1L..80) commonDay(back, move = (back * 7 % 5).toInt())
        store.notifyChanged()
        // The last day is asked for right before the month that ends on it: what is kept of the one is not taken for the other.
        val days = (30L downTo 1).map { today.minusDays(it) }
        val alone = days.associateWith { PulseLevels.of(context, store, it, it, zone).getValue(it) }
        // Nor what is kept of the stress of the same days.
        StressLevels.of(context, store, days.first(), days.last(), zone)
        assertEquals(alone, PulseLevels.of(context, store, days.first(), days.last(), zone))
        assertTrue("$alone", alone.values.all { it.still?.range != null && it.usual.size == 24 })
        val asked = store.operations()
        PulseLevels.of(context, store, days.first(), days.last(), zone)
        assertEquals("the second time from what was read", asked, store.operations())
        // Marking days moves what is usual without a new reading.
        for (back in 2L..12) SleepDiaryStore.save(context, today.minusDays(back).toEpochDay(), SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
        assertNotEquals(alone, PulseLevels.of(context, store, days.first(), days.last(), zone))
    }

    @Test
    fun `a day whose night isn't there says nothing of the time before noon`() {
        for (back in 1L..20) commonDay(back)
        // Slept too, going by the pulse, but no night says so.
        pulse(at("00:00"), at("07:00"), 50)
        pulse(at("07:00"), at("12:00"), 70)
        assertNull("nothing yet at noon", level()?.still)
        assertEquals("the line still has what is usual behind it", 24, level()?.usual?.size)
        pulse(at("12:00"), at("18:00"), 80)
        assertEquals(80.0, level()?.still?.value)
        assertNotNull(level()?.still?.range)
        slept(at("23:00", 1), at("07:00"))
        assertEquals("five hours at 70 and six at 80", (5 * 70 + 6 * 80) / 11.0, level()!!.still!!.value, 1e-9)
    }

    @Test
    fun `a nap isn't the night that was missing`() {
        for (back in 2L..20) commonDay(back)
        for (back in listOf(1L, 0L)) {
            val day = today.minusDays(back)
            pulse(at("00:00", back), at("12:00", back), 50)
            pulse(at("12:00", back), at("18:00", back), 80)
            slept(at("14:00", back), at("15:00", back), nap = true)
            assertEquals("$back days ago", 80.0, level(day)?.still?.value)
            // At the hour of the nap nothing is read of it either.
            store.putMinutes(0, listOf(MinuteSample(at("14:30", back), heartRate = 200)))
            assertEquals("$back days ago", 80.0, level(day)?.still?.value)
        }
    }

    /** The night that ended [back] days ago, as the band had it at [until] and the app got it at [received]. */
    private fun came(until: String, received: String, back: Long = 0) {
        val start = at("23:00", back + 1)
        val file = BandFiles.sleep(listOf(BandSleep(start, listOf(2 to ((at(until, back) - start) / 60).toInt()))))
        store.putRaw(file)
        store.writableDatabase.execSQL("UPDATE raw_files SET received_at = ? WHERE key = ?", arrayOf<Any>(at(received, back) * 1_000, file.id.key()))
        HealthIngest(store).ingest(file)
    }

    @Test
    fun `part of a night doesn't make the rest of it time awake`() {
        for (back in 1L..20) commonDay(back)
        // At three the band had sent the night until then, and at ten a sync that was cut short brought only the minutes.
        came(until = "03:00", received = "03:05")
        pulse(at("00:00"), at("07:00"), 50)
        pulse(at("07:00"), at("12:00"), 70)
        assertNull(level()?.still)
        pulse(at("12:00"), at("16:00"), 80)
        assertEquals("only from noon on", 80.0, level()?.still?.value)
        came(until = "07:00", received = "16:00")
        assertEquals("five hours at 70 and four at 80", (5 * 70 + 4 * 80) / 9.0, level()!!.still!!.value, 1e-9)
    }

    @Test
    fun `the night of a day gone by is whole, though it came as soon as it ended`() {
        for (back in 2L..20) commonDay(back)
        came(until = "07:00", received = "07:05", back = 1)
        pulse(at("00:00", 1), at("07:00", 1), 50)
        pulse(at("07:00", 1), at("12:00", 1), 70)
        pulse(at("12:00", 1), at("16:00", 1), 80)
        assertEquals("five hours at 70 and four at 80", (5 * 70 + 4 * 80) / 9.0, level(today.minusDays(1))!!.still!!.value, 1e-9)
    }

    @Test
    fun `the first days say how many are missing, and hours that few others have wait`() {
        for (back in 1L..3) commonDay(back)
        commonDay(0)
        assertEquals("three days known, of the seven it takes", 3 to null, level()?.still?.run { days to range })
        for (back in 4L..20) commonDay(back)
        assertNotNull(level()?.still?.range)
        // Yesterday there was a party: up from midnight to four, when all the others slept, and the band was taken off at ten.
        val party = today.minusDays(1)
        store.writableDatabase.execSQL("DELETE FROM minutes WHERE ts >= ?", arrayOf<Any>(at("00:00", 1)))
        store.writableDatabase.execSQL("DELETE FROM sleep WHERE end_ts > ?", arrayOf<Any>(at("00:00", 1)))
        slept(at("04:00", 1), at("10:00", 1))
        pulse(at("00:00", 1), at("04:00", 1), 90)
        pulse(at("04:00", 1), at("10:00", 1), 50)
        assertEquals("the line has what is usual behind it", 24, level(party)?.usual?.size)
        assertNull("weeks are known, but not of these hours: nothing is missing that more days would bring", level(party)?.still)
        pulse(at("10:00", 1), at("14:00", 1), 80)
        assertEquals("the hours of the party are left out", 80.0, level(party)?.still?.value)
        assertNotNull(level(party)?.still?.range)
    }

    @Test
    fun `on weeks made up by chance it is what the minutes, nights and workouts say one by one`() {
        for (seed in 1..3) {
            close()
            open()
            val chance = Random(seed)
            val days = 60L
            val rates = mutableListOf<Pair<Long, Int>>()
            val steps = mutableListOf<Long>()
            val out = mutableListOf<Pair<Long, Long>>()
            val workouts = mutableListOf<Pair<Long, Long>>()
            val nights = mutableSetOf<LocalDate>()
            for (back in days downTo 0) {
                val midnight = at("00:00", back)
                if (chance.nextInt(8) > 0) {
                    val from = midnight + chance.nextInt(-60, 150) * 60
                    val to = from + chance.nextInt(300, 500) * 60
                    slept(from, to)
                    out += from to to
                    nights += today.minusDays(back)
                }
                if (chance.nextInt(3) == 0) (midnight + chance.nextInt(23 * 60 + 40, 24 * 60 + 20) * 60 - chance.nextInt(2) * 6 * 3_600).let { from ->
                    trained(from, from + 1_800)
                    workouts += from to from + 1_800
                }
                for (minute in 0 until 1440 step 5) if (chance.nextInt(12) > 0) rates += midnight + minute * 60 to chance.nextInt(50, 110)
                repeat(40) { steps += midnight + chance.nextInt(1440) * 60 }
                if (chance.nextInt(9) == 0) SleepDiaryStore.save(context, today.minusDays(back).toEpochDay(), SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
            }
            // One row has all there is of its minute.
            val bpm = rates.toMap()
            val walked = steps.toSortedSet()
            store.putMinutes(0, (bpm.keys + walked).sorted().map { MinuteSample(it, heartRate = bpm[it], steps = if (it in walked) 30 else null) })
            store.notifyChanged()

            fun quarters(counts: (Long) -> Boolean): Map<LocalDate, Map<Int, List<Double>>> = rates.filter { counts(it.first) }.groupBy { it.first / 900 }.entries
                .map { (quarter, of) -> Instant.ofEpochSecond(quarter * 900).atZone(zone) to of.map { it.second }.average() }
                .groupBy { it.first.toLocalDate() }.mapValues { (_, of) -> of.groupBy({ it.first.hour }, { it.second }) }
            val all = quarters { time -> workouts.none { time in it.first until it.second } }
            val still = quarters { time ->
                val clock = Instant.ofEpochSecond(time).atZone(zone)
                workouts.none { time in it.first until it.second + 3_600 } && out.none { time in it.first until it.second } &&
                    walked.subSet(time - 13 * 60 + 1, time + 1).isEmpty() && (clock.hour >= 12 || clock.toLocalDate() in nights)
            }
            val unusual = unusualDays(context)
            val calendar = DaysOffStore.calendar(context)
            fun of(read: Map<LocalDate, Map<Int, List<Double>>>, day: LocalDate) = DayLevel.of(read, day, unusual, calendar, 30.0..220.0)
            val week = (6L downTo 0).map { today.minusDays(it) }
            val expected = week.associateWith { day -> PulseLevel(of(still, day)?.takeIf { it.range != null }, of(all, day)!!.hours) }
            assertTrue("a week that says something: $expected", expected.values.count { it.still != null } > 3)
            assertEquals("$seed", expected, PulseLevels.of(context, store, week.first(), week.last(), zone))
        }
    }
}
