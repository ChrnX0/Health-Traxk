package club.touchtech.openmemeband.health

import android.content.Context
import android.content.ContextWrapper
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.testing.stubs.Stub
import androidx.health.connect.client.time.TimeRangeFilter
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.WorkoutField
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What another app is told of a workout by a made-up Health Connect, held against what the workout's page shows here. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthConnectWorkoutTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore
    private lateinit var connect: FakeHealthConnect
    private lateinit var export: HealthConnectExport

    private val midnight = LocalDate.now().minusDays(2).atStartOfDay(ZoneId.systemDefault())
    private val day = midnight.toEpochSecond()
    private val offset = midnight.offset.totalSeconds

    /** A run from 10:05:23 to 10:25:41: it begins and ends inside a quarter of an hour, and inside a minute. */
    private val start = day + 36_323
    private val end = day + 37_541

    @Before
    fun open() {
        app.deleteDatabase("health.db")
        prefs("health_connect").edit().clear().commit()
        StrengthLogStore.sessions(app).forEach { StrengthLogStore.delete(app, it.id) }
        TrainingPlanStore.sessions(app).forEach { TrainingPlanStore.delete(app, it.id) }
        store = HealthStore(app)
        connect = FakeHealthConnect()
        export = HealthConnectExport(app, store, connect) { 180 }.apply { enabled = true }
    }

    @After
    fun close() = store.close()

    private fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun minutes(from: Long, count: Int, steps: Int, metres: Int, kcal: Int, heart: Int = 70) =
        List(count) { MinuteSample(from + it * 60L, steps = steps, distanceM = metres, activeKcal = kcal, heartRate = heart) }

    /** The walk there, the run and the walk home, on [day] or another. The first and the last minute of the run are half walk. */
    private fun morning(day: Long = this.day) = minutes(day + 35_400, 15, steps = 60, metres = 40, kcal = 3) +
        minutes(day + 36_300, 1, steps = 110, metres = 90, kcal = 8, heart = 120) +
        minutes(day + 36_360, 19, steps = 160, metres = 150, kcal = 10, heart = 150) +
        minutes(day + 37_500, 1, steps = 115, metres = 100, kcal = 8, heart = 140) +
        minutes(day + 37_560, 14, steps = 30, metres = 20, kcal = 2, heart = 90)

    private fun workout(start: Long = this.start, end: Long = this.end, sport: Int = 1, distance: Int? = 3_012, steps: Int? = 3_187) = HealthStore.Workout(
        start = start, end = end, tz = offset, sport = sport, fileSubtype = 22, durationS = (end - start).toInt(), distanceM = distance, kcal = 214,
        avgHr = 151, maxHr = 181, minHr = 96, steps = steps, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null, load = null, effect = null,
    )

    private fun put(w: HealthStore.Workout, kcal: Int? = 187, readings: List<HealthStore.Sample> = emptyList()) {
        store.putWorkout(w, "band")
        if (kcal != null) store.putWorkoutFields(w.start, mapOf(WorkoutField.ACTIVE_KCAL.id to kcal))
        if (readings.isNotEmpty()) store.putSamples(w.start, readings)
    }

    /** The morning with its run, and the day as the band adds it up. */
    private fun ran(day: Long = this.day) {
        store.putMinutes(offset, morning(day))
        store.putSummary(DailySummary(day, offset, steps = 4_600, activeKcal = 262), day + 86_000)
        put(workout(day + 36_323, day + 37_541), readings = effort(day + 36_323, day + 37_541))
    }

    /** A pulse a second: up from 96 in three minutes, about 150 from there, and one peak of 181. */
    private fun effort(start: Long, end: Long) = (start until end).map { at ->
        val into = (at - start).toInt()
        val pulse = if (into < 180) 96 + into * 54 / 180 else 150 + maxOf(0, 31 - abs(into - 700) / 2)
        HealthStore.Sample(at, hr = pulse, speed = null, cadence = null)
    }

    private class Amount(val start: Long, val end: Long, val value: Double)

    private suspend fun metres() = connect.there<DistanceRecord>().map { Amount(it.startTime.epochSecond, it.endTime.epochSecond, it.distance.inMeters) }
    private suspend fun kcal() = connect.there<ActiveCaloriesBurnedRecord>().map { Amount(it.startTime.epochSecond, it.endTime.epochSecond, it.energy.inKilocalories) }
    private suspend fun steps() = connect.there<StepsRecord>().map { Amount(it.startTime.epochSecond, it.endTime.epochSecond, it.count.toDouble()) }

    /** What Android adds up for [from, to): of each record, the part of its amount that the part of its time inside is worth. */
    private fun List<Amount>.inside(from: Long, to: Long) =
        sumOf { a -> a.value * (minOf(a.end, to) - maxOf(a.start, from)).coerceAtLeast(0) / (a.end - a.start) }

    private suspend fun pulse(from: Long, to: Long) = connect.there<HeartRateRecord>().flatMap { it.samples }
        .filter { it.time.epochSecond in from until to }.map { it.beatsPerMinute.toInt() }

    /** Every amount and every pulse this app has there. */
    private suspend fun FakeHealthConnect.told(): List<String> = buildList {
        fun line(record: Record, from: ZonedTime, to: ZonedTime, what: Any) =
            add("${record.metadata.clientRecordId} ${from.first.epochSecond}${from.second} ${to.first.epochSecond}${to.second} $what")
        fun rounded(amount: Double) = "%.2f".format(Locale.ROOT, amount)
        there<StepsRecord>().forEach { line(it, it.startTime to it.startZoneOffset, it.endTime to it.endZoneOffset, it.count) }
        there<DistanceRecord>().forEach { line(it, it.startTime to it.startZoneOffset, it.endTime to it.endZoneOffset, rounded(it.distance.inMeters)) }
        there<ActiveCaloriesBurnedRecord>().forEach { line(it, it.startTime to it.startZoneOffset, it.endTime to it.endZoneOffset, rounded(it.energy.inKilocalories)) }
        there<HeartRateRecord>().forEach { r -> line(r, r.startTime to r.startZoneOffset, r.endTime to r.endZoneOffset, r.samples.map { "${it.time.epochSecond}:${it.beatsPerMinute}" }) }
    }.sorted()

    private suspend fun FakeHealthConnect.others() = there<ExerciseSessionRecord>("com.other").map { it.startTime.epochSecond to it.endTime.epochSecond }

    private suspend fun FakeHealthConnect.anotherAppHas(sessions: List<Pair<Long, Long>>) = from("com.other") {
        fun at(s: Long) = Instant.ofEpochSecond(s)
        if (sessions.isNotEmpty()) insertRecords(
            sessions.map { (from, to) ->
                ExerciseSessionRecord(at(from), ZoneOffset.UTC, at(to), ZoneOffset.UTC, Metadata.manualEntry("w$from", 1), ExerciseSessionRecord.EXERCISE_TYPE_RUNNING)
            },
        )
    }

    /** That what is there is what an empty Health Connect would be told now, all at once: nothing of before is left over or missing. */
    private suspend fun assertAsNew(why: String) {
        prefs("new_health_connect").edit().clear().commit()
        val elsewhere = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("new_$name", mode)
        }
        val empty = FakeHealthConnect(installation = "new")
        empty.anotherAppHas(connect.others())
        HealthConnectExport(elsewhere, store, empty) { 180 }.apply { skipShared = export.skipShared }.exportAll()
        assertEquals(why, empty.told().joinToString("\n"), connect.told().joinToString("\n"))
    }

    @Test
    fun `another app is told the distance of the workout's page`() = runBlocking {
        ran()
        export.export()
        assertEquals(3_012.0, metres().inside(start, end), 0.5)
    }

    @Test
    fun `another app is told the active calories of the workout's page, and the day still adds up`() = runBlocking {
        ran()
        export.export()
        assertEquals(187.0, kcal().inside(start, end), 0.5)
        assertEquals(262.0, kcal().inside(day, day + 86_400), 0.5)
    }

    @Test
    fun `another app is told the steps of the workout's page, and the day still adds up`() = runBlocking {
        ran()
        export.export()
        assertEquals(3_187.0, steps().inside(start, end), 0.5)
        assertEquals(morning().sumOf { it.steps!! }.toDouble(), steps().inside(day, day + 86_400), 0.01)
    }

    @Test
    fun `a ride has its distance, though its minutes count none`() = runBlocking {
        store.putMinutes(offset, minutes(day + 35_400, 60, steps = 0, metres = 0, kcal = 6))
        put(workout(sport = 6, distance = 9_340, steps = null))
        export.export()
        assertEquals(9_340.0, metres().inside(start, end), 0.5)
        store.deleteWorkoutsRange(start, start)
        export.export(full = true)
        assertEquals("gone with the ride", 0.0, metres().inside(day, day + 86_400), 0.0)
    }

    @Test
    fun `the workout's highest and lowest heart rate are there, and the average with them`() = runBlocking {
        ran()
        export.export()
        val told = pulse(start, end)
        assertEquals("highest", 181, told.max())
        assertEquals("lowest", 96, told.min())
        assertEquals("average", effort(start, end).map { it.hr!! }.average(), told.average(), 1.0)
        assertEquals("one a minute, as in the rest of the day, or the workout would weigh more in the day's average", 21, told.size)
        assertEquals("the walk there has its own", List(15) { 70 }, pulse(day + 35_400, day + 36_300))
        assertEquals("and the minute the run begins in, which came before it", listOf(120), pulse(day + 36_300, start))
        assertEquals("the walk home has its own", List(14) { 90 }, pulse(day + 37_560, day + 38_400))
    }

    @Test
    fun `where a workout has no reading the pulse of its minutes stays`() = runBlocking {
        store.putMinutes(offset, morning())
        val (from, to) = day + 36_780 to day + 36_960
        put(workout(), readings = effort(start, end).filter { it.time !in from until to }.map { it.copy(hr = 111) })
        export.export()
        assertEquals(listOf(150, 150, 150), pulse(from, to))
        assertEquals(setOf(111), (pulse(start, from) + pulse(to, end)).toSet())
    }

    /** Not every app asks Android for the sums. Some read the records that begin inside the workout and add them up by themselves. */
    @Test
    fun `an app that adds the records up by itself gets the same`() = runBlocking {
        val (from, to) = day + 38_723 to day + 40_361 // 10:45:23 to 11:12:41
        store.putMinutes(offset, minutes(day + 38_100, 60, steps = 100, metres = 80, kcal = 6))
        put(workout(from, to, distance = 2_390, steps = 2_731), kcal = 160, readings = effort(from, to))
        export.export()
        fun List<Amount>.begun() = filter { it.start in from until to }.sumOf { it.value }
        assertEquals(2_390.0, metres().begun(), 0.5)
        assertEquals(160.0, kcal().begun(), 0.5)
        assertEquals(2_731.0, steps().begun(), 0.0)
        val pulse = connect.there<HeartRateRecord>().filter { it.startTime.epochSecond in from until to }.flatMap { it.samples }
        assertEquals("nothing from after the workout", emptyList<Any>(), pulse.filter { it.time.epochSecond !in from until to })
        assertEquals(181, pulse.maxOf { it.beatsPerMinute }.toInt())
    }

    @Test
    fun `a workout that comes after its minutes were sent is told as if it had come first`() = runBlocking {
        store.putMinutes(offset, morning())
        export.export()
        assertEquals("the quarter of an hour it begins in was whole", 900, steps().single { it.start == day + 36_000 }.let { it.end - it.start })
        ran()
        export.export(full = true)
        assertEquals(3_012.0, metres().inside(start, end), 0.5)
        assertAsNew("after the workout")
    }

    @Test
    fun `a workout that comes before its minutes has its figures from the start, in its own time zone`() = runBlocking {
        put(workout().copy(tz = 7_200))
        export.export()
        suspend fun page() = listOf(metres(), kcal(), steps()).map { it.inside(start, end).roundToInt() }
        assertEquals(listOf(3_012, 187, 3_187), page())
        assertEquals(setOf(ZoneOffset.ofHours(2)), connect.there<StepsRecord>().map { it.startZoneOffset }.toSet())
        store.deleteWorkoutsRange(start, start)
        put(workout(start + 47, end + 12))
        export.export(full = true)
        assertAsNew("recorded again with another start")
        store.deleteWorkoutsRange(start + 47, start + 47)
        ran()
        export.export(full = true)
        assertEquals(listOf(3_012, 187, 3_187), page())
        assertAsNew("its minutes came")
    }

    @Test
    fun `a deleted workout gives its time back to the day, and one recorded again leaves nothing of the first`() = runBlocking {
        ran()
        export.export()
        store.deleteWorkoutsRange(start, start)
        export.export(full = true)
        assertEquals("the pulse of its minutes is back", List(19) { 150 }, pulse(day + 36_360, day + 37_500))
        assertAsNew("deleted")
        put(workout())
        export.export(full = true)
        store.deleteWorkoutsRange(start, start)
        put(workout(start + 47, end + 12), readings = effort(start + 47, end + 12))
        export.export(full = true)
        assertAsNew("recorded again")
    }

    @Test
    fun `a workout another app has isn't cut out of the day, until it goes from there`() = runBlocking {
        ran()
        connect.anotherAppHas(listOf(start + 10 to end - 20))
        export.export()
        assertTrue("whole quarters of an hour", steps().all { it.start % 900 == 0L && it.end - it.start == 900L })
        assertEquals("the pulse of its minutes", 150, pulse(start, end).max())
        assertAsNew("the other app has it")
        connect.from("com.other") { deleteRecords(ExerciseSessionRecord::class, TimeRangeFilter.after(Instant.EPOCH)) }
        export.export(full = true)
        assertEquals(3_012.0, metres().inside(start, end), 0.5)
        assertAsNew("this app has it alone")
    }

    @Test
    fun `a workout across midnight leaves each day its own steps and calories`() = runBlocking {
        val next = day + 86_400
        val (from, to) = next - 1_190 to next + 1_530 // 23:40:10 to 0:25:30
        val before = minutes(next - 3_600, 40, steps = 20, metres = 15, kcal = 2) + minutes(next - 1_200, 20, steps = 160, metres = 150, kcal = 10)
        val after = minutes(next, 26, steps = 150, metres = 140, kcal = 9) + minutes(next + 1_560, 34, steps = 10, metres = 8, kcal = 1)
        store.putMinutes(offset, before + after)
        store.putSummary(DailySummary(day, offset, steps = 4_000, activeKcal = 250), next - 60)
        store.putSummary(DailySummary(next, offset, steps = 4_240, activeKcal = 240), next + 86_000)
        put(workout(from, to, distance = 6_730, steps = 7_100), kcal = 400, readings = effort(from, to))
        export.export()
        assertEquals("the workout's distance", 6_730.0, metres().inside(from, to), 0.5)
        assertEquals("the workout's calories", 400.0, kcal().inside(from, to), 0.5)
        assertEquals("the first day's steps", before.sumOf { it.steps!! }.toDouble(), steps().inside(day, next), 0.01)
        assertEquals("the second day's steps", after.sumOf { it.steps!! }.toDouble(), steps().inside(next, next + 86_400), 0.01)
        assertEquals("the first day's calories", 250.0, kcal().inside(day, next), 0.5)
        assertEquals("the second day's calories", 240.0, kcal().inside(next, next + 86_400), 0.5)
    }

    @Test
    fun `a workout across two parts of a long export is told whole`() = runBlocking {
        val part = day + 36_000 + 3_600 // the export goes two weeks at a time from the first thing there is
        store.putMinutes(offset, minutes(part - 14 * 86_400, 1, steps = 10, metres = 8, kcal = 1))
        val (from, to) = part - 1_237 to part + 911
        store.putMinutes(offset, minutes(part - 3_600, 120, steps = 90, metres = 70, kcal = 5))
        store.putSummary(DailySummary(day, offset, steps = 10_800, activeKcal = 540), day + 86_000)
        put(workout(from, to, distance = 2_600, steps = 3_300), kcal = 230, readings = effort(from, to))
        export.exportAll()
        assertEquals(2_600.0, metres().inside(from, to), 0.5)
        assertEquals(230.0, kcal().inside(from, to), 0.5)
        assertEquals("the day", 540.0, kcal().inside(day, day + 86_400), 0.5)
        assertEquals("the day", 10_800.0, steps().inside(day, day + 86_400), 0.01)
        assertEquals(181, pulse(from, to).max())
    }

    @Test
    fun `a workout another app has doesn't count in the part of the export before its own`() = runBlocking {
        val part = day + 36_000 + 3_600
        store.putMinutes(offset, minutes(part - 14 * 86_400, 1, steps = 10, metres = 8, kcal = 1))
        store.putMinutes(offset, minutes(part - 3_600, 120, steps = 90, metres = 70, kcal = 5))
        store.putSummary(DailySummary(day, offset, steps = 10_800, activeKcal = 540), day + 86_000)
        put(workout(part + 600, part + 2_400), kcal = 400)
        connect.anotherAppHas(listOf(part + 600 to part + 2_400))
        export.exportAll()
        assertEquals("the day", 540.0, kcal().inside(day, day + 86_400), 0.5)
    }

    @Test
    fun `one kind sent alone is cut just the same`() = runBlocking {
        ran()
        export.exportCategory(HealthPermission.getWritePermission(DistanceRecord::class))
        assertEquals(3_012.0, metres().inside(start, end), 0.5)
        assertEquals(0, steps().size + kcal().size + connect.there<HeartRateRecord>().size)
    }

    /** As the versions before this one left [day]: whole quarters of an hour, the session, and an export that is up to date. */
    private suspend fun sentBefore(day: Long) {
        fun at(s: Long) = Instant.ofEpochSecond(s)
        val quarters: List<Record> = morning(day).groupBy { it.time / 900 * 900 }.map { (from, mins) ->
            StepsRecord(at(from), null, at(from + 900), null, mins.sumOf { it.steps!! }.toLong(), Metadata.manualEntry("health-traxk-steps-$from", 1))
        }
        val session = ExerciseSessionRecord(
            at(day + 36_323), null, at(day + 37_541), null, Metadata.manualEntry("health-traxk-workout-${day + 36_323}", 1), ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        )
        connect.fake.insertRecords(quarters + session)
        prefs("health_connect").edit().putLong("last", System.currentTimeMillis()).putString("last_install", connect.installation)
            .putStringSet("last_writes", HealthConnectExport.WRITE_PERMISSIONS).commit()
    }

    @Test
    fun `workouts sent by earlier versions are cut once, and a refusal is taken up where it stopped`() = runBlocking {
        val days = listOf(40, 60, 80).map { day - it * 86_400L }
        days.forEach { ran(it) }
        days.forEach { sentBefore(it) }
        suspend fun inside() = days.map { steps().inside(it + 36_323, it + 37_541).roundToInt() }
        val old = inside().toSet().single()
        assertTrue("$old", old < 3_000)
        var sent = 0
        connect.fake.overrides.insertRecords = Stub { records -> if (records.any { it is StepsRecord } && ++sent == 2) throw IllegalStateException("quota") else null }
        assertTrue(!export.export().startsWith("Failed"))
        assertEquals("the newest first", listOf(3_187, old, old), inside())
        connect.fake.overrides.insertRecords = null
        connect.fake.deleteRecords(StepsRecord::class, TimeRangeFilter.after(Instant.ofEpochSecond(days[0])))
        export.export()
        assertEquals("then the rest, without the first again", listOf(0, 3_187, 3_187), inside())
        connect.fake.deleteRecords(StepsRecord::class, TimeRangeFilter.after(Instant.EPOCH))
        var looked = 0
        connect.fake.overrides.readRecords = Stub { if (it.recordType == ExerciseSessionRecord::class && it.timeRangeFilter.startTime == Instant.EPOCH) looked++; null }
        export.export()
        assertEquals("and never again", listOf(0, 0, 0), inside())
        assertEquals("nor looks for them", 0, looked)
    }

    @Test
    fun `where this app can't read its own records nothing is counted twice`() = runBlocking {
        // Standing still until it begins: the quarter of an hour would have nothing left before the run to take the place of the whole.
        store.putMinutes(offset, minutes(day + 36_000, 6, steps = 0, metres = 0, kcal = 0) + minutes(day + 36_360, 20, steps = 160, metres = 150, kcal = 10))
        export.export()
        put(workout(day + 36_360, day + 37_560, distance = 3_000, steps = 3_200), kcal = 200)
        connect.fake.overrides.readRecords = Stub { throw SecurityException("not allowed") }
        assertTrue(export.export(full = true).startsWith("Exported"))
        connect.fake.overrides.readRecords = null
        assertEquals(listOf(3_200, 3_000, 200), listOf(steps(), metres(), kcal()).map { it.inside(day, day + 86_400).roundToInt() })
    }

    @Test
    fun `what couldn't be taken back is said, and goes with the next export`() = runBlocking {
        ran()
        export.export()
        store.deleteWorkoutsRange(start, start)
        connect.fake.overrides.deleteRecords = Stub { throw IllegalStateException("busy") }
        assertTrue(export.export(full = true).startsWith("Failed"))
        connect.fake.overrides.deleteRecords = null
        export.export(full = true)
        assertAsNew("tried again")
    }

    @Test
    fun `what only Health Connect still has stays`() = runBlocking {
        val before = day + 34_200 // half past nine, and nothing here from before ten to ten
        connect.fake.insertRecords(
            listOf(StepsRecord(Instant.ofEpochSecond(before), null, Instant.ofEpochSecond(before + 900), null, 731, Metadata.manualEntry("health-traxk-steps-$before", 1))),
        )
        ran()
        export.export(full = true)
        assertEquals(731.0, steps().inside(before, before + 900), 0.0)
    }

    /** Minutes, workouts, days added up, another app's copies, exports and failures, in any order. */
    @Test
    fun `whatever comes, goes and fails, nothing is left over or missing in the end`() = runBlocking {
        for (seed in 1..LIVES) {
            close()
            open()
            val told = StringBuilder("life $seed:")
            live(Random(seed), told)
            assertTrue("$told", !export.exportAll().startsWith("Failed"))
            assertAsNew("$told")
            val amounts = listOf(steps(), metres(), kcal()).map { some -> some.sortedBy { it.start } }
            amounts.forEach { some -> some.zipWithNext { a, b -> assertTrue("$told: ${b.start} begins before ${a.end}", b.start >= a.end) } }
            val here = store.workouts().filter { it.start !in export.leftOut }
            here.filter { w -> here.none { it != w && it.start < w.end && it.end > w.start } }.forEach { w ->
                w.shownDistance()?.let { assertEquals("$told: the distance of ${w.start}", it.toDouble(), amounts[1].inside(w.start, w.end), 0.01) }
                store.workoutFields(w.start)[WorkoutField.ACTIVE_KCAL]?.let { assertEquals("$told: the calories of ${w.start}", it, amounts[2].inside(w.start, w.end), 0.01) }
            }
        }
    }

    private suspend fun live(random: Random, told: StringBuilder) {
        val first = day - random.nextLong(20) * 86_400
        val stretches = ArrayList<LongRange>()
        val workouts = ArrayList<HealthStore.Workout>()
        fun chance(one: Int) = random.nextInt(one) == 0
        fun ranInOne(): HealthStore.Workout? {
            val stretch = stretches.randomOrNull(random) ?: return null
            val from = random.nextLong(stretch.first, stretch.last - 200)
            val to = random.nextLong(from + 130, minOf(stretch.last, from + 9_000) + 1)
            return workout(
                from, to, sport = listOf(1, 2, 6, 8).random(random),
                distance = if (chance(3)) null else random.nextInt(1, 12_000), steps = if (chance(3)) null else random.nextInt(12_000),
            )
        }
        fun add(w: HealthStore.Workout) {
            put(w, kcal = if (chance(3)) null else random.nextInt(1, 900), readings = if (chance(2)) emptyList() else effort(w.start, w.end))
            workouts += w
        }
        repeat(random.nextInt(8, 20)) { step ->
            when (if (step == 0) 0 else random.nextInt(12)) {
                0, 1 -> {
                    // Within the two days before today, for nothing is sent of the future, and often over the midnight between them.
                    val from = first + (if (chance(3)) 22 else random.nextLong(40)) * 3_600 + random.nextLong(60) * 60
                    val count = random.nextInt(10, 400)
                    store.putMinutes(
                        if (chance(6)) offset + 3_600 else offset,
                        List(count) {
                            MinuteSample(
                                from + it * 60L, steps = if (chance(9)) null else random.nextInt(180), distanceM = random.nextInt(170),
                                activeKcal = random.nextInt(14), heartRate = if (chance(5)) null else random.nextInt(48, 180),
                            )
                        },
                    )
                    stretches += from until from + count * 60L
                    told.append(" minutes")
                }
                2, 3, 4 -> ranInOne()?.let {
                    add(it)
                    told.append(" workout")
                }
                5 -> workouts.removeAt(if (workouts.isEmpty()) return@repeat else random.nextInt(workouts.size)).let {
                    store.deleteWorkoutsRange(it.start, it.start)
                    told.append(" deleted")
                    if (chance(2) && it.end - it.start > 200) {
                        add(it.copy(start = it.start + random.nextLong(1, 60)))
                        told.append(" again")
                    }
                }
                6 -> {
                    store.putSummary(DailySummary(first + random.nextLong(3) * 86_400, offset, steps = random.nextLong(20_000), activeKcal = random.nextInt(1, 1_500)), day + 86_000)
                    told.append(" day")
                }
                7, 8 -> if (chance(4)) {
                    connect.from("com.other") { deleteRecords(ExerciseSessionRecord::class, TimeRangeFilter.after(Instant.EPOCH)) }
                    told.append(" theirs-gone")
                } else workouts.randomOrNull(random)?.let {
                    connect.anotherAppHas(listOf(it.start - random.nextLong(30) to it.end + random.nextLong(30)))
                    told.append(" theirs")
                }
                else -> {
                    val fails = random.nextInt(4)
                    var calls = random.nextInt(3)
                    if (fails == 1) connect.fake.overrides.deleteRecords = Stub { throw IllegalStateException("busy") }
                    if (fails == 2) connect.fake.overrides.insertRecords = Stub { if (calls-- == 0) throw IllegalStateException("busy") else null }
                    when (random.nextInt(4)) {
                        0 -> export.export()
                        1 -> export.exportCategory(HealthPermission.getWritePermission(listOf(StepsRecord::class, DistanceRecord::class, HeartRateRecord::class).random(random)))
                        else -> export.export(full = true)
                    }
                    connect.fake.overrides.deleteRecords = null
                    connect.fake.overrides.insertRecords = null
                    told.append(listOf(" export", " export(can't take back)", " export(refused)", " export")[fails])
                }
            }
        }
    }

    private companion object {
        const val LIVES = 40
    }
}

private typealias ZonedTime = Pair<Instant, ZoneOffset?>
