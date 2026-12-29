package club.touchtech.openmemeband.ui.overview

import android.content.Context
import club.touchtech.openmemeband.health.DayShown
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.daysShown
import club.touchtech.openmemeband.health.ExternalKinds
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.measuredUntil
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.once
import club.touchtech.openmemeband.health.pressure
import club.touchtech.openmemeband.health.putAlerts
import club.touchtech.openmemeband.health.putBreaths
import club.touchtech.openmemeband.health.putCpap
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.putHrv
import club.touchtech.openmemeband.health.putManual
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.health.putWorkout
import club.touchtech.openmemeband.health.ReadinessCalc
import club.touchtech.openmemeband.health.recorded
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.protocol.activity.AlertReading
import club.touchtech.openmemeband.protocol.activity.BandAlert
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.ManualSample
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.Weighing
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronReading
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.protocol.overview.AreaView.State
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.Known
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Place
import club.touchtech.openmemeband.protocol.overview.Reason
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.protocol.overview.Urgent
import club.touchtech.openmemeband.ui.discoveries.Measure
import club.touchtech.openmemeband.ui.discoveries.MeasureReader
import club.touchtech.openmemeband.ui.pressure.PRESSURE
import club.touchtech.openmemeband.ui.settings.Reach
import club.touchtech.openmemeband.ui.weight.ScaleReadings
import club.touchtech.openmemeband.ui.weight.WEIGHT
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** All that the store and the files have of somebody's health, on one page: each number is the one that its own page tells. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthFactsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val home = TimeZone.getDefault()
    private val zone get() = ZoneId.systemDefault()
    private val today get() = LocalDate.now(zone)
    private val watch = "com.watch"
    private lateinit var store: HealthStore

    @Before
    fun open() {
        atHour(14)
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
        empty()
        // Every day is a working one, so that all nights can be held against each other.
        WorkWeekStore.change(context) { emptySet() }
        BrazilHoliday.entries.forEach { DaysOffStore.setHoliday(context, it, false) }
    }

    /** A new phone. */
    private fun empty() {
        if (::store.isInitialized) store.close()
        context.deleteDatabase("health.db")
        store = HealthStore(context)
    }

    @After
    fun close() {
        store.close()
        TimeZone.setDefault(home)
    }

    /** Puts the phone where it is [hour] o'clock and something: what the day under way has, and lacks, doesn't depend on when the tests run. */
    private fun atHour(hour: Int) {
        val ahead = Math.floorMod(hour - Instant.now().atOffset(ZoneOffset.UTC).hour + 11, 24) - 11
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofHours(ahead)))
    }

    private fun day(back: Long) = today.minusDays(back).toEpochDay()
    private fun time(back: Long, time: String): LocalDateTime = today.minusDays(back).atTime(LocalTime.parse(time))
    private fun at(back: Long, time: String) = time(back, time).atZone(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds

    private fun facts(weight: Weighing? = null): HealthFacts {
        store.notifyChanged()
        return HealthFacts.read(context, store, weight, 190, today, zone)
    }

    private fun HealthFacts.of(key: String, source: String? = null): Known? = known.singleOrNull { it.kind.key == key && it.source == source }
    private fun HealthFacts.now(): Overview = overview(System.currentTimeMillis() / 1000)
    private fun Overview.area(area: HealthArea) = areas.single { it.area == area }
    private fun Known?.byDay() = this!!.days.associate { today.toEpochDay() - it.day to it.value }

    private fun other(kind: String, back: Long, value: Double, second: Double? = null, third: Double? = null, app: String = watch, time: String = "12:00") = at(back, time).let {
        ExternalRow("$app$kind$it", kind, it, if (kind == "sleep") it + 25_200 else it, null, value, second, third, app = app)
    }

    private fun others(rows: List<ExternalRow>) = store.putExternal(rows, 1)

    private fun kept(vararg readings: OmronReading) =
        store.putOmron(readings.mapIndexed { i, it -> OmronRecord(i, byteArrayOf(i.toByte()), it) }, OmronOwner("5f1c09aa", 0), zone)

    private fun weighed(back: Long, kg: Double, fat: Double? = null) =
        BodyReading(time(back, "07:10"), kg, fat, muscle = null, visceral = null, bmr = 1_700 + back.toInt(), bmi = null, number = 1_000 - back.toInt())

    private fun taken(back: Long, time: String, systolic: Int, diastolic: Int) =
        PressureReading(time(back, time), systolic, diastolic, 62, moved = false, irregular = false, cuffWell = true, wristWell = true)

    /** The night that ended [back] days ago at seven, and all that the band tells of it. */
    private fun night(back: Long, asleep: Int = 440, resting: Int = 55, hrv: Double = 45.0, breaths: Double = 14.5, spo2: Int = 96) {
        val end = at(back, "07:00")
        val awake = 12
        val start = end - (asleep + awake) * 60
        var next = start
        val stages = listOf(SleepStage.DEEP to 80, SleepStage.LIGHT to asleep - 180, SleepStage.AWAKE to awake, SleepStage.REM to 100)
            .map { (stage, minutes) -> HealthStore.Stage(next, next + minutes * 60, stage).also { next = it.end } }
        store.putSleep(HealthStore.Sleep(start, end, offset(end), 80, asleep - 180, 100, awake, null, 56, spo2, false, inBed = start - 60 * (5 + back % 9)), stages, "night$back")
        store.putHrv(HealthStore.Hrv(start, end, offset(end), hrv, 60, 50), "night$back")
        store.putBreaths(start, end, offset(end), breaths, "night$back")
        store.putMinutes(offset(end), (start until end step 600).map { MinuteSample(it, heartRate = if (it in start + 7_200 until start + 10_800) 48 + (back % 5).toInt() else 60) })
        at(back, "00:00").let { store.putSummary(DailySummary(it, offset(it), restingHr = resting), it + 80_000) }
    }

    /** The band on from eight to ten in the evening, with some of everything it counts in a day. */
    private fun worn(back: Long) {
        val from = at(back, "08:00")
        store.putMinutes(offset(from), List(14 * 6) { i ->
            val busy = i in 12 until 14 + (back % 4).toInt()
            MinuteSample(from + i * 600, steps = if (busy) 900 else 20 + (back % 7).toInt(), distanceM = 60, activeKcal = 4, heartRate = if (busy) 118 else 70, stress = 20 + (back % 6).toInt(), intensity = if (busy) 3 else 7)
        })
        val midnight = at(back, "00:00")
        store.putSummary(
            DailySummary(midnight, offset(midnight), restingHr = 55, avgHr = if (back % 2 == 0L) 72 + (back % 3).toInt() else null, avgStress = if (back % 3 == 0L) 28 else null, standingMask = (1 shl (6 + back % 5).toInt()) - 1),
            midnight + 80_000,
        )
    }

    @Test
    fun `with nothing stored every area is missing`() {
        val nothing = facts()
        assertTrue(nothing.known.toString(), nothing.known.isEmpty())
        assertEquals(Overview.Headline.NOTHING, nothing.now().headline)
    }

    @Test
    fun `every kind that another app can bring has its place, and a name of its own`() {
        val here = HealthNumbers.ALL.map { it.key }.toSet()
        others(ExternalKinds.ALL.map { if (it.key == "pressure") other(it.key, 1, 121.0, 79.0) else other(it.key, 1, 70.0, 20.0, 10.0) })
        val found = facts().now().areas.flatMap { it.numbers }.map { it.kind.key }
        ExternalKinds.ALL.forEach { kind ->
            val keys = kind.numbers.map { (number, _) -> number.key }
            assertTrue("$keys of ${kind.key} in $here", here.containsAll(keys))
            assertTrue("$keys of ${kind.key} in $found", found.containsAll(keys))
        }
    }

    @Test
    fun `the numbers of the band are those that the explorer has`() {
        for (back in 0L..70) night(back, asleep = 400 + (back * 7 % 60).toInt(), resting = 53 + (back % 4).toInt(), hrv = 40.0 + back % 9, breaths = 14.0 + back % 3 * 0.5, spo2 = 95 + (back % 3).toInt())
        for (back in 1L..70) worn(back)
        val facts = facts()
        val year = MeasureReader(context, store, 190, today, zone)
        PAGES.forEach { (key, measure) ->
            // Those of a night have today's too, and those of a day end yesterday.
            val back = if (measure.ofNight) 0L..55 else 1L..56
            val expected = year[measure].mapKeys { (day, _) -> today.toEpochDay() - day }.filterKeys { it in back }
            assertEquals("all days have $key", 56, expected.size)
            assertEquals(key, expected, facts.of(key).byDay().filterKeys { it in back })
        }
        val scores = ReadinessCalc.days(store, List(56) { today.minusDays(55L - it) }, zone).associate { today.toEpochDay() - it.date.toEpochDay() to it.score?.value?.toDouble() }
        assertEquals("without a look at anything before the first night the recovery is another", scores.filterValues { it != null }, facts.of("readiness").byDay().filterKeys { it < 56 })
    }

    @Test
    fun `a day spent on the sofa with the band on has no distance and no calories, and isn't one of zero`() {
        val from = at(2, "09:00")
        store.putMinutes(offset(from), List(300) { MinuteSample(from + it * 60L, steps = 0, distanceM = 0, activeKcal = 0, heartRate = 61) })
        val facts = facts()
        assertEquals(listOf("heart_rate"), facts.known.map { it.kind.key })
    }

    @Test
    fun `the time of going to sleep is told by the clock, and how far it was from the usual one`() {
        for (back in 0L..40) night(back, asleep = if (back == 5L) 320 else 440)
        val facts = facts()
        assertEquals("07:00 less what the night took", 23 * 60.0 + 28 to 60.0 + 28, facts.of("bedtime").byDay()[4] to facts.of("bedtime").byDay()[5])
        val off = facts.of("bedtime_off").byDay()
        assertEquals(0.0, off[4]!!, 0.0)
        assertEquals("two hours, seen from the middle of 28 nights that it is one of", 120 * sqrt(28 / 27.0), off[5]!!, 0.001)
        assertEquals("nobody goes to sleep at noon on average", 23 * 60.0 + 28, facts.now().area(HealthArea.SLEEP).numbers.single { it.kind.key == "bedtime" }.value!!, 6.0)
    }

    @Test
    fun `the weeks that are over say how the activity stands, and the strength of whoever trains it`() {
        for (back in 1L..56) worn(back)
        fun standings() = facts().now().area(HealthArea.MOVEMENT).reasons.filterIsInstance<Reason.Limit>().map { it.standing }
        val active = standings().single() as Standing.Activity
        assertEquals("from 14 to 35 minutes a week", Place.MISSED to 4, active.place to active.weeks)
        assertTrue("${active.points}", active.points in 14..35)
        for (back in 1L..56 step 3) StrengthLogStore.change(context, at(back, "19:00")) {
            it.copy(exercises = listOf(StrengthLog.Exercise("Supino", listOf(StrengthLog.Entry(8, 40.0, at(back, "19:05"))))))
        }
        val strength = standings().filterIsInstance<Standing.Strength>().single()
        assertEquals("every third day", Place.MET to 4, strength.place to strength.weeks)
    }

    @Test
    fun `the VO2 max of a day is the later one, and an old one is still the last`() {
        fun ran(back: Long, time: String, vo2: Int) = at(back, time).let {
            store.putWorkout(HealthStore.Workout(it, it + 1_800, offset(it), 1, 1, 1_800, null, null, null, null, null, null, null, null, null, null, null, null).copy(vo2max = vo2), "w$it")
        }
        ran(100, "10:00", 41)
        val old = facts().now().area(HealthArea.FITNESS)
        assertEquals(listOf(41.0 to day(100)), old.old.map { it.newest!!.value to it.newest!!.day })
        ran(9, "07:00", 44)
        ran(9, "18:00", 46)
        ran(3, "18:00", 45)
        val vo2 = facts().of("vo2")!!
        assertEquals(mapOf(9L to 46.0, 3L to 45.0), vo2.byDay())
        assertEquals("when the workout was over", at(3, "18:30") to 45.0, vo2.newest!!.at to vo2.newest!!.value)
        assertEquals(45.0, facts().now().area(HealthArea.FITNESS).lead!!.value!!, 0.0)
    }

    @Test
    fun `without an own monitor each app's pressure stays by itself`() {
        others((1L..9).flatMap { listOf(other("pressure", it, 122.0, 76.0, time = "07:00"), other("pressure", it, 124.0, 78.0, time = "19:00")) })
        others((1L..3).map { other("pressure", it, 150.0, 95.0, app = "com.clinic", time = "10:00") })
        val facts = facts()
        assertEquals(setOf(123.0) to setOf(150.0), facts.of("systolic", watch).byDay().values.toSet() to facts.of("systolic", "com.clinic").byDay().values.toSet())
        val pressure = facts.now().area(HealthArea.PRESSURE)
        assertEquals(watch to listOf<String?>("com.clinic"), pressure.numbers[0].source to pressure.numbers[0].others.map { it.source })
        assertEquals("of the one gone by", listOf(watch), pressure.reasons.map { ((it as Reason.Limit).standing as Standing.Pressure).source })
    }

    /** Somebody's days as they come: some without the band, nights that lack, broken ones, naps, days that the band never summed up. */
    private class Drawn(val nights: Int, val broken: Int, val naps: Int, val summed: Int, val worn: Int)

    private fun drawn(random: Random): Drawn {
        fun chance(percent: Int) = random.nextInt(100) < percent
        var nights = 0
        var broken = 0
        var naps = 0
        var summed = 0
        var worn = 0
        for (back in 70L downTo 0) {
            fun slept(start: Long, end: Long, nap: Boolean) {
                val minutes = ((end - start) / 60).toInt()
                val awake = random.nextInt(0, 30)
                val deep = (minutes - awake) / 5
                val rem = (minutes - awake) / 4
                var next = start
                val stages = listOf(SleepStage.LIGHT to minutes - awake - deep - rem, SleepStage.DEEP to deep, SleepStage.AWAKE to awake, SleepStage.REM to rem)
                    .filter { it.second > 0 }.map { (stage, its) -> HealthStore.Stage(next, next + its * 60, stage).also { next = it.end } }
                val sleep = HealthStore.Sleep(
                    start, end, offset(end), deep, minutes - awake - deep - rem, rem, awake, null, random.nextInt(48, 66), random.nextInt(93, 99).takeIf { chance(80) }, nap,
                    inBed = (start - random.nextInt(0, 3_000)).takeIf { chance(70) },
                )
                store.putSleep(sleep, stages, "sleep$start")
                store.putMinutes(offset(end), (start until end step 300).map { MinuteSample(it, heartRate = random.nextInt(46, 70)) })
                if (chance(85)) store.putHrv(HealthStore.Hrv(start, end, offset(end), random.nextDouble(20.0, 70.0), 60, 50), "sleep$start")
                if (chance(85)) store.putBreaths(start, end, offset(end), random.nextDouble(12.0, 18.0), "sleep$start")
            }
            if (chance(85)) {
                nights++
                val end = at(back, "07:00") + random.nextInt(-90, 90) * 60
                val start = end - random.nextInt(300, 520) * 60
                if (chance(20)) {
                    broken++
                    val middle = start + (end - start) / 2
                    slept(start, middle - 1_200, nap = false)
                    slept(middle + random.nextInt(0, 20) * 60, end, nap = false)
                } else slept(start, end, nap = false)
            }
            if (back > 0 && chance(20)) at(back, "15:00").let { naps++; slept(it, it + random.nextInt(20, 90) * 60, nap = true) }
            if (back > 0 && chance(85)) {
                worn++
                val from = at(back, "09:00")
                store.putMinutes(offset(from), List(random.nextInt(40, 160)) { i ->
                    val busy = chance(25)
                    MinuteSample(
                        from + i * 300, steps = random.nextInt(0, 120).takeIf { chance(80) }, distanceM = random.nextInt(0, 90).takeIf { chance(80) }, activeKcal = random.nextInt(0, 9).takeIf { chance(80) },
                        heartRate = if (busy) random.nextInt(95, 150) else random.nextInt(58, 90), stress = random.nextInt(1, 90).takeIf { chance(40) }, intensity = if (busy) 3 else 7,
                    )
                })
            }
            if (chance(15)) store.putManual(listOf(ManualSample(at(back, "08:30"), ManualKind.HEART_RATE, random.nextInt(50, 100)), ManualSample(at(back, "08:40"), ManualKind.STRESS, random.nextInt(5, 60))))
            if (chance(75)) {
                summed++
                val midnight = at(back, "00:00")
                store.putSummary(
                    DailySummary(
                        midnight, offset(midnight), steps = random.nextLong(0, 15_000).takeIf { chance(70) }, activeKcal = random.nextInt(0, 900).takeIf { chance(70) },
                        restingHr = random.nextInt(48, 64).takeIf { chance(80) }, avgHr = random.nextInt(60, 85).takeIf { chance(70) }, avgStress = random.nextInt(0, 60).takeIf { chance(70) },
                        standingMask = (1 shl random.nextInt(1, 16)) - 1,
                    ),
                    midnight + 80_000,
                )
            }
        }
        return Drawn(nights, broken, naps, summed, worn)
    }

    @Test
    fun `whatever the days were like, each number is that of the report for the doctor`() {
        for (seed in 1..SEEDS) {
            val said = "seed $seed"
            empty()
            val drawn = drawn(Random(seed))
            assertTrue("$said has some of all", drawn.nights > 40 && drawn.broken > 3 && drawn.naps > 4 && drawn.summed > 35 && drawn.worn > 40)
            val facts = facts()
            val report = store.daysShown(zone, today = today, from = today.minusDays(56)).associateBy { today.toEpochDay() - it.date.toEpochDay() }
            fun same(key: String, back: LongRange, page: (DayShown) -> Number?) {
                val expected = report.filterKeys { it in back }.mapNotNull { (day, shown) -> page(shown)?.let { day to it.toDouble() } }.toMap()
                assertTrue("$said has days of $key", expected.size > 20)
                assertEquals("$said, $key", expected, facts.of(key).byDay())
                assertEquals("$said, the last $key", expected.minBy { it.key }.toPair(), facts.of(key)!!.newest!!.let { today.toEpochDay() - it.day to it.value })
            }
            val days = 1L..56
            same("steps", days) { shown -> shown.steps?.takeIf { it > 0 } }
            same("distance", days) { shown -> shown.distanceM?.takeIf { it > 0 } }
            same("active_kcal", days) { shown -> shown.activeKcal?.takeIf { it > 0 } }
            same("heart_rate", days) { it.avgHr }
            same("stress", days) { shown -> shown.avgStress?.takeIf { it > 0 } }
            val nights = 0L..56
            same("sleep_score", nights) { it.sleepScore }
            same("hrv", nights) { it.hrvMs }
            same("resting_hr", nights) { it.restingHr }
            // The page of the sleep compares eight weeks to the day.
            val compared = 0L..55
            same("sleep", compared) { shown -> shown.asleepMin.takeIf { shown.night != null } }
            same("deep", compared) { it.night?.deepMin }
            same("rem", compared) { it.night?.remMin }
            same("awake", compared) { it.night?.awakeMin }
            val year = MeasureReader(context, store, 190, today, zone)
            PAGES.filterKeys { it != "sleep" }.forEach { (key, measure) ->
                val expected = year[measure].mapKeys { (day, _) -> today.toEpochDay() - day }.filterKeys { it <= 56 }
                assertTrue("$said has days of $key: ${expected.size}", expected.size > 10)
                assertEquals("$said, $key of the explorer", expected, facts.of(key).byDay())
            }
        }
    }

    @Test
    fun `workouts are minutes a day, with none on a day that had none, and unknown to somebody who records none`() {
        for (back in 0L..20) night(back)
        assertNull(facts().of("exercise"))
        val start = at(3, "18:00")
        store.putWorkout(HealthStore.Workout(start, start + 2_400, offset(start), 1, 1, 2_400, null, null, null, null, null, null, null, null, null, null, null, null), "w")
        val exercise = facts().of("exercise").byDay()
        assertEquals(40.0 to 0.0, exercise[3] to exercise[4])
        assertEquals("without a sign of the band nobody knows", null, exercise[25])
    }

    @Test
    fun `what two apps counted of the same day is never added up`() {
        others((1L..30).flatMap { listOf(other("steps", it, 4_000.0), other("steps", it, 1_000.0, time = "18:00"), other("steps", it, 5_200.0, app = "com.ring")) })
        for (back in 1L..12) worn(back)
        val facts = facts()
        assertEquals(setOf(5_000.0), facts.of("steps", watch).byDay().values.toSet())
        assertEquals(setOf(5_200.0), facts.of("steps", "com.ring").byDay().values.toSet())
        assertEquals("the last one is of yesterday", at(1, "18:00") to 5_000.0, facts.of("steps", watch)!!.newest!!.let { it.at to it.value })
        val steps = facts.now().area(HealthArea.MOVEMENT).numbers.first { it.kind.key == "steps" }
        assertNull("the band has its ten days", steps.source)
        assertEquals(setOf(watch, "com.ring"), steps.others.map { it.source }.toSet())
    }

    @Test
    fun `sleep and meals tell more than one number, and what is not there is no zero`() {
        others(listOf(other("sleep", 3, 430.0, 80.0, null, time = "23:30"), other("food", 2, 0.0, 30.0), other("food", 1, 1_800.0, 90.0, 210.0), other("intensity", 1, 40.0, 10.0)))
        val facts = facts()
        assertEquals("on the day that it ended", mapOf(2L to 430.0), facts.of("sleep", watch).byDay())
        assertEquals(mapOf(2L to 80.0), facts.of("deep", watch).byDay())
        assertNull(facts.of("rem", watch))
        assertEquals("a meal without its energy", mapOf(1L to 1_800.0), facts.of("food", watch).byDay())
        assertEquals(mapOf(2L to 30.0, 1L to 90.0), facts.of("protein", watch).byDay())
        assertEquals("a vigorous minute counts as two", mapOf(1L to 50.0), facts.of("active", watch).byDay())
    }

    @Test
    fun `the weight is the one that counts everywhere, and its change that of its page`() {
        // It went down fast until the eight weeks began, so whoever looks at them alone takes the trend for another.
        kept(*(0L..85).map { weighed(it, 80 + it / 10.0 + maxOf(0L, it - 57) * 0.4, fat = 24.0) }.toTypedArray())
        others(listOf(other("weight", 2, 65.0, app = "com.gym")))
        val scale = facts(Weighing(80f, at(0, "07:10"), "omron:scale"))
        val weight = scale.of("weight")!!
        val rows = store.recorded(WEIGHT, 0, measuredUntil())
        val page = ScaleReadings(WEIGHT, rows, emptyList(), today, zone)
        assertEquals(page.days.associate { today.toEpochDay() - it.day.toEpochDay() to it.value }.filterKeys { it <= 56 }, weight.byDay().filterKeys { it <= 56 })
        assertTrue("somebody else's is left out", 65.0 !in weight.days.map { it.value })
        val body = scale.now().area(HealthArea.BODY)
        assertEquals(State.CHANGED, body.state)
        val change = (body.reasons.first() as Reason.Changed).change
        assertEquals(Answer.LOWER to page.seen(Reach.MONTH).change!!.by, change.answer to change.by.value)
        assertEquals("omron:scale" to 80.0, body.lead!!.newest!!.app to body.lead!!.value)
        assertEquals(1_700.0, scale.of("bmr")!!.newest!!.value, 0.0)

        val typed = facts(Weighing(79.2f, at(0, "09:00"))).now().area(HealthArea.BODY).lead!!
        assertEquals("typed since then", null to 79.2, typed.newest!!.app to Math.round(typed.value!! * 10) / 10.0)
        assertEquals("and the days are still the scale's", 28, typed.known)
    }

    @Test
    fun `a weight that was only typed counts too, and an old one tells of when it is`() {
        assertEquals(71.0, facts(Weighing(71f, at(3, "09:00"))).now().area(HealthArea.BODY).lead!!.value!!, 0.0)
        val old = facts(Weighing(71f, at(90, "09:00"))).now().area(HealthArea.BODY)
        assertEquals(State.MISSING to listOf(day(90)), old.state to old.old.map { it.newest!!.day })
    }

    @Test
    fun `the pressure is that of its own page`() {
        kept(*(1L..9).flatMap { listOf(taken(it, "07:10", 134, 84), taken(it, "07:12", 136, 86), taken(it, "19:10", 130, 80), taken(it, "19:12", 132, 82)) }.toTypedArray())
        kept(taken(3, "10:00", 170, 100).copy(moved = true))
        others(listOf(other("pressure", 3, 136.0, 86.0, app = "com.omron.connect", time = "07:12"), other("pressure", 4, 128.0, 78.0, app = "com.clinic", time = "10:00")))
        val facts = facts()
        val pressure = facts.now().area(HealthArea.PRESSURE)
        val standing = (pressure.reasons.single() as Reason.Limit).standing as Standing.Pressure
        val page = HomePressure.period(store.recorded(PRESSURE, 0, measuredUntil()).once(PRESSURE).map { it.pressure(zone) }, today.minusDays(1))
        assertEquals(Place.MISSED to State.ATTENTION, standing.place to pressure.state)
        assertEquals(page, standing.period)
        assertEquals("told as there, and not as the average of 28 days", page.all!!.systolic.toDouble() to page.all!!.diastolic.toDouble(), pressure.numbers[0].value to pressure.numbers[1].value)
        assertEquals("neither the one taken badly nor the same one twice", 133.0 to 83.0, facts.of("systolic").byDay()[3] to facts.of("diastolic").byDay()[3])
        assertEquals("with the one of the clinic", 132.0 to 82.0, facts.of("systolic").byDay()[4] to facts.of("diastolic").byDay()[4])
        assertEquals("omron:monitor", pressure.numbers[0].newest?.app)
    }

    @Test
    fun `a pressure far too high is told, whoever's monitor it was, until somebody measured again and found less`() {
        fun alarm() = facts().now().area(HealthArea.PRESSURE).reasons.filterIsInstance<Reason.Now>().map { (it.urgent as Urgent.Pressure).let { of -> of.systolic to of.source } }
        others(listOf(other("pressure", 1, 184.0, 96.0, app = "com.clinic", time = "10:00")))
        assertEquals(listOf(184.0 to "com.clinic"), alarm())
        kept(taken(1, "10:20", 142, 88))
        assertEquals("the own one is of after it", emptyList<Any>(), alarm())
        kept(taken(0, "08:00", 178, 112))
        assertEquals("the lower number alone is enough", listOf(178.0 to null), alarm())
        others(listOf(other("pressure", 0, 138.0, 86.0, app = "com.clinic", time = "08:30")))
        assertEquals(emptyList<Any>(), alarm())
    }

    @Test
    fun `readings that no average counts are there all the same`() {
        kept(taken(1, "10:00", 240, 90))
        val pressure = facts().now().area(HealthArea.PRESSURE)
        assertEquals(State.ATTENTION, pressure.state)
        assertEquals(listOf(240.0, 90.0), pressure.old.map { it.newest!!.value })
        kept(taken(1, "10:10", 200, 60).copy(moved = true), taken(1, "10:20", 120, 80).copy(moved = true))
        assertEquals(State.LEARNING, facts().now().area(HealthArea.PRESSURE).state)
    }

    @Test
    fun `a fever and a glucose far too low are told while they are of now`() {
        val now = System.currentTimeMillis() / 1000
        fun row(kind: String, ago: Long, value: Double) = ExternalRow("$kind$ago", kind, now - ago, now - ago, null, value, app = watch)
        others(listOf(row("body_temp", 3_600, 38.6), row("glucose", 7_200, 51.0)))
        val metabolism = facts().now().area(HealthArea.METABOLISM)
        assertEquals(State.ATTENTION, metabolism.state)
        assertEquals(setOf(Urgent.Fever(now - 3_600, 38.6, watch), Urgent.Glucose(now - 7_200, 51.0, true, watch)), metabolism.reasons.map { (it as Reason.Now).urgent }.toSet())
        others(listOf(row("body_temp", 600, 36.8), row("glucose", 600, 88.0)))
        assertTrue(facts().now().area(HealthArea.METABOLISM).reasons.none { it is Reason.Now })
        assertTrue("two days later", facts().overview(now + 2 * 86_400).area(HealthArea.METABOLISM).reasons.none { it is Reason.Now })
    }

    @Test
    fun `a night on the CPAP belongs to the day it ended on, and what myAir keeps to itself stays unknown`() {
        store.putCpap((0L..19).map { CpapNight(today.minusDays(it + 1), if (it == 4L) null else if (it % 2 == 0L) 420 else 240, if (it == 5L) null else if (it % 2 == 0L) 2.0 else 6.0, maskTimes = 1, machine = listOf(MASK)) })
        val facts = facts()
        assertEquals(420.0 to null, facts.of("cpap_use").byDay()[0] to facts.of("cpap_use").byDay()[4])
        assertEquals(6.0 to null, facts.of("cpap_events").byDay()[1] to facts.of("cpap_events").byDay()[5])
        val breathing = facts.now().area(HealthArea.BREATHING)
        // Nine nights of 7 h with 2 an hour, and nine of 4 h with 6; that without its use weighs nothing.
        assertEquals((9 * 7 * 2 + 9 * 4 * 6) / (9 * 7 + 9 * 4.0), breathing.numbers.single { it.kind.key == "cpap_events" }.value!!, 0.01)
        assertEquals(Place.MET, (breathing.reasons.first() as Reason.Limit).standing.place)
        assertEquals("cpap_use", breathing.lead?.kind?.key)
    }

    @Test
    fun `what the band warned of and what the person says is counted by day`() {
        fun alert(kind: BandAlertKind, back: Long, time: String) = at(back, time).let { BandAlert(kind, it, it + 60, 100, listOf(AlertReading(it, 120))) }
        store.putAlerts(
            listOf(alert(BandAlertKind.HIGH_HEART_RATE, 2, "10:00"), alert(BandAlertKind.HIGH_HEART_RATE, 2, "20:00"), alert(BandAlertKind.LOW_HEART_RATE, 5, "20:00"), alert(BandAlertKind.IRREGULAR_RHYTHM, 9, "20:00"), alert(BandAlertKind.LOW_SPO2, 1, "03:00"), alert(BandAlertKind.HIGH_STRESS, 6, "15:00")),
            offset(at(0, "00:00")), 1,
        )
        WellbeingStore.save(context, Wellbeing.Mood("a", at(1, "09:00"), 2))
        WellbeingStore.save(context, Wellbeing.Mood("b", at(1, "21:00"), 5))
        WellbeingStore.save(context, Wellbeing.Breathing(at(1, "22:00"), 90, "4-7-8", null, null, null, null))
        WellbeingStore.save(context, Wellbeing.Breathing(at(1, "23:00"), 60, "4-7-8", null, null, null, null))
        WellbeingStore.save(context, Wellbeing.Symptom("s", "Azia", at(40, "13:00"), 2, null, ""))
        SleepDiaryStore.save(context, day(1), SleepDiaryStore.Entry(quality = 4, energy = 3))
        SleepDiaryStore.save(context, day(2), SleepDiaryStore.Entry(quality = 2))
        val facts = facts()
        assertEquals(mapOf(9L to 1.0, 5L to 1.0, 2L to 2.0), facts.of("alerts").byDay())
        assertEquals(mapOf(1L to 1.0), facts.of("spo2_alerts").byDay())
        assertEquals(mapOf(6L to 1.0), facts.of("stress_alerts").byDay())
        assertEquals(mapOf(1L to 3.5), facts.of("mood").byDay())
        assertEquals(mapOf(1L to 2.5), facts.of("mindfulness").byDay())
        assertEquals(mapOf(40L to 1.0), facts.of("symptoms").byDay())
        assertEquals(mapOf(2L to 2.0, 1L to 4.0), facts.of("rating").byDay())
        assertEquals(mapOf(1L to 3.0), facts.of("energy").byDay())
        assertEquals("on three days of the four weeks", 3.0, facts.now().area(HealthArea.HEART).numbers.single { it.kind.key == "alerts" }.value!!, 0.0)
    }

    @Test
    fun `what is older than eight weeks only tells of when it was`() {
        night(70, asleep = 433)
        worn(71)
        kept(weighed(80, 81.0, 25.0), taken(82, "07:10", 121, 79))
        others(listOf(other("water", 75, 700.0), other("sleep", 90, 400.0, 70.0, 90.0, time = "23:30"), other("weight", 85, 82.0)))
        val now = facts(Weighing(81f, at(80, "07:10"), "omron:scale")).now()
        assertEquals(Overview.Headline.NOTHING, now.headline)
        val old = now.areas.flatMap { it.old }.associate { it.kind.key to (today.toEpochDay() - it.newest!!.day to it.newest!!.value) }
        assertEquals(70L to 433.0, old["sleep"])
        assertEquals("of the last day with a pulse", 70L, old["heart_rate"]?.first)
        assertEquals(80L to 81.0, old["weight"])
        assertEquals(80L to 25.0, old["body_fat"])
        assertEquals("what the scale works out besides", 80L to 1_780.0, old["bmr"])
        assertEquals(listOf(82L to 121.0, 82L to 79.0), listOf(old["systolic"], old["diastolic"]))
        assertEquals(75L to 700.0, old["water"])
        assertEquals("what only the other app told", 89L to 70.0, old["deep"])
        assertEquals("nobody has the scale's settings yet", 81.0, facts().now().area(HealthArea.BODY).old.first().newest!!.value, 0.0)
    }

    @Test
    fun `at two in the morning the evening goes on`() {
        atHour(2)
        night(1, asleep = 420)
        worn(1)
        kept(weighed(2, 80.0), weighed(0, 80.4).copy(at = time(0, "01:10")), taken(1, "22:00", 131, 82), taken(0, "01:15", 127, 78))
        others(listOf(other("steps", 1, 6_000.0), other("steps", 0, 90.0, time = "00:30")))
        val facts = facts(Weighing(80.4f, at(0, "01:10"), "omron:scale"))
        assertEquals("the last one is yesterday's", mapOf(2L to 80.0, 1L to 80.4), facts.of("weight").byDay())
        assertEquals("both are", mapOf(1L to 129.0), facts.of("systolic").byDay())
        val now = facts.now()
        assertEquals("tonight has no sleep yet", listOf(day(1)), now.area(HealthArea.SLEEP).numbers.first().days.map { it.day })
        val steps = now.area(HealthArea.MOVEMENT).numbers.first { it.kind.key == "steps" }
        assertEquals("today has only begun", 1 to 6_000.0, steps.others.single().known to steps.others.single().value)
    }

    @Test
    fun `whoever put the band on this morning has begun`() {
        val since = at(0, "09:00")
        store.putMinutes(offset(since), List(30) { MinuteSample(since + it * 60L, steps = 50, heartRate = 80) })
        val now = facts().now()
        assertEquals(Overview.Headline.LEARNING, now.headline)
        assertEquals(setOf(HealthArea.MOVEMENT, HealthArea.HEART), now.known.map { it.area }.toSet())
        assertEquals(1_500.0 to day(0), now.area(HealthArea.MOVEMENT).old.single().newest!!.let { it.value to it.day })
    }

    @Test
    fun `a night far from usual is told until it is over or explained`() {
        for (back in 40L downTo 2) night(back, resting = 54 + (back % 3).toInt(), hrv = 48.0 + back % 4, breaths = 14.4 + back % 2 * 0.2)
        fun told() = facts().now().area(HealthArea.RECOVERY).reasons.filterIsInstance<Reason.Now>().map { it.urgent }
        night(1, resting = 68, hrv = 21.0, breaths = 18.5)
        night(0, resting = 70, hrv = 19.0, breaths = 19.0)
        assertEquals("it may still be going on", emptyList<Urgent>(), told())
        store.putMinutes(offset(at(0, "07:00")), List(90) { MinuteSample(at(0, "07:00") + 60L * (it + 1), heartRate = 72, steps = 3) })
        val alert = (told().single() as Urgent.Night).alert
        assertEquals(day(0), alert.to)
        SleepDiaryStore.save(context, day(1), SleepDiaryStore.Entry(factors = setOf(SleepDiaryStore.Factor.ILLNESS.key)))
        assertEquals("who said to be ill knows it", emptyList<Urgent>(), told())
        SleepDiaryStore.save(context, day(1), SleepDiaryStore.Entry())
        assertEquals(1, told().size)
        night(0, resting = 55, hrv = 49.0, breaths = 14.5)
        assertEquals("last night was as always", emptyList<Urgent>(), told())
    }

    @Test
    fun `what was worked out is kept until something changes it`() {
        for (back in 0L..10) night(back)
        val first = facts()
        assertSame(first, HealthFacts.read(context, store, null, 190, today, zone))
        WellbeingStore.save(context, Wellbeing.Mood("a", at(1, "09:00"), 2))
        val second = HealthFacts.read(context, store, null, 190, today, zone)
        assertNotNull("the file alone changed", second.of("mood"))
        SleepDiaryStore.save(context, day(1), SleepDiaryStore.Entry(quality = 4))
        assertEquals(4.0, HealthFacts.read(context, store, null, 190, today, zone).of("rating").byDay()[1])
        LifeModeStore.save(context, LifeModes.Period("trip", LifeMode.TRAVEL, day(9), day(3)))
        assertEquals("days out of the usual", (day(9)..day(3)).toSet(), HealthFacts.read(context, store, null, 190, today, zone).history.unusual)
        assertNotNull(HealthFacts.read(context, store, Weighing(80f, at(0, "07:10")), 190, today, zone).of("weight"))
        others(listOf(other("water", 1, 1_500.0)))
        store.notifyCopied()
        assertNotNull("another app's record came", HealthFacts.read(context, store, null, 190, today, zone).of("water", watch))
    }

    private companion object {
        const val SEEDS = 6

        /** What has a chart of its own among the measures of the explorer. */
        val PAGES = mapOf(
            "steps" to Measure.STEPS, "active" to Measure.ACTIVE, "standing" to Measure.STANDING, "effort" to Measure.EFFORT, "stress" to Measure.STRESS,
            "sleep" to Measure.SLEEP, "until_asleep" to Measure.UNTIL_ASLEEP, "moves" to Measure.MOVES, "resting_hr" to Measure.RESTING_HR, "night_low" to Measure.NIGHT_LOW,
            "hrv" to Measure.HRV, "breathing" to Measure.BREATHING, "spo2" to Measure.SPO2,
        )
        val MASK = club.touchtech.openmemeband.protocol.cpap.MachineEvent("maskOn", 1)
    }
}
