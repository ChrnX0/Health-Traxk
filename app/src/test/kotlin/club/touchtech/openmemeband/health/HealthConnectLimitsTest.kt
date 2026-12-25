package club.touchtech.openmemeband.health

import android.content.Context
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ActivityIntensityRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.testing.stubs.Stub
import androidx.health.connect.client.units.Energy
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** What the app sends and asks, held against what Android's Health Connect takes ([AndroidLimits]). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [37])
class HealthConnectLimitsTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore
    private val connect = FakeHealthConnect()
    private lateinit var export: HealthConnectExport

    /** On the hour, two days ago. */
    private val hour = (System.currentTimeMillis() / 1000 - 48 * 3600).let { it - it % 3600 }

    @Before
    fun open() {
        app.deleteDatabase("health.db")
        app.getSharedPreferences("health_connect", Context.MODE_PRIVATE).edit().clear().commit()
        StrengthLogStore.sessions(app).forEach { StrengthLogStore.delete(app, it.id) }
        store = HealthStore(app)
        connect.fake.overrides.insertRecords = Stub { records -> AndroidLimits.check(records.filterIsInstance<Record>()); null }
        export = HealthConnectExport(app, store, connect) { 180 }.apply { enabled = true }
    }

    @After
    fun close() = store.close()

    /** The sums of a workout, and nothing of its seconds. */
    private fun noted(start: Long, seconds: Int, sport: Int = 1, file: Int = 22) = store.putWorkout(
        HealthStore.Workout(
            start = start, end = start + seconds, tz = -10_800, sport = sport, fileSubtype = file, durationS = seconds, distanceM = seconds * 10 / 9, kcal = 301,
            avgHr = 101, maxHr = 132, minHr = 81, steps = null, avgPaceS = null, avgCadence = null, ascentM = 120, descentM = null, load = null, effect = null,
            vo2max = 47,
        ),
        "band",
    )

    /** [hours] outside from [start], 4 km in each, with the place and what the band read of each second. */
    private fun outside(start: Long, hours: Int, sport: Int, file: Int) {
        val seconds = start until start + hours * 3_600L
        noted(start, hours * 3_600, sport, file)
        store.putRoute(start, seconds.map { HealthStore.Point(it, -23.5 + (it - start) * 1e-5, -46.6, 760.0, 5.0) }, source = 1)
        store.putSamples(start, seconds.map { HealthStore.Sample(it, hr = 100, speed = 4_000 / 3_600.0, cadence = 90) })
    }

    private fun walk(start: Long, hours: Int) = outside(start, hours, sport = 1, file = 22)

    private suspend fun route(start: Long): List<ExerciseRoute.Location> {
        val session = connect.there<ExerciseSessionRecord>().single { it.startTime.epochSecond == start }
        return (session.exerciseRouteResult as ExerciseRouteResult.Data).exerciseRoute.route
    }

    @Test
    fun `a walk of a whole day goes, and what comes after it too`() = runBlocking {
        walk(hour, hours = 8)
        val first = export.export()
        assertTrue(first, first.startsWith("Exported"))
        val there = route(hour)
        assertEquals("where it began", hour, there.first().time.epochSecond)
        assertEquals("where it ended", hour + 8 * 3_600 - 1, there.last().time.epochSecond)
        assertTrue("no hole on the way", there.zipWithNext().all { (a, b) -> b.time.epochSecond - a.time.epochSecond in 1..2 })

        store.putMinutes(-10_800, List(10) { MinuteSample(hour + 40 * 3_600 + it * 60L, steps = 100) })
        val next = export.export()
        assertTrue(next, next.startsWith("Exported"))
        assertEquals(1_000L, connect.there<StepsRecord>().sumOf { it.count })
    }

    @Test
    fun `two weeks with a long walk each day go with every place`() = runBlocking {
        val days = (1..13).map { hour - it * 86_400L }
        days.forEach { walk(it, hours = 3) }
        val said = export.exportAll()
        assertTrue(said, said.startsWith("Exported"))
        days.forEach { assertEquals(3 * 3_600, route(it).size) }
    }

    @Test
    fun `its own workouts come back a few at a time`() = runBlocking {
        fun few(what: String) {
            assertTrue("$what: ${connect.mostPlaces} places in one answer", connect.mostPlaces in 1..20 * 3_600)
            connect.mostPlaces = 0
        }
        suspend fun sendAll() = export.exportAll().let { assertTrue(it, it.startsWith("Exported")) }
        repeat(30) { walk(hour - (it + 1) * 86_400L, hours = 1) }
        sendAll()
        few("what an app just installed looks at")
        val mirror = HealthConnectMirror(app, store, connect)
        othersWalk(1..25)
        mirror.pull()
        few("the first read of what others wrote")
        assertEquals(25, store.externalCounts()["exercise"])
        sendAll()
        othersWalk(26..50)
        connect.mostPlaces = 0
        mirror.pull()
        few("what changed since")
        assertEquals(50, store.externalCounts()["exercise"])
    }

    /** Another app has a walk on each of these [days] before this one. */
    private suspend fun othersWalk(days: IntRange) = connect.from("com.other") {
        insertRecords(
            days.map { day ->
                val start = Instant.ofEpochSecond(hour - day * 86_400L + 7_200)
                ExerciseSessionRecord(
                    start, ZoneOffset.UTC, start.plusSeconds(1_800), ZoneOffset.UTC, Metadata.manualEntry("walk-$day", 1), ExerciseSessionRecord.EXERCISE_TYPE_WALKING,
                )
            },
        )
    }

    /** Android counts the calls of the app from here on, by a clock that goes on with this test's. When [spent], each comes just after the last one it takes. */
    private fun TestScope.countCalls(spent: Boolean = false) {
        AndroidLimits.forget()
        var at = currentTime
        var again = true
        connect.onCall = { call ->
            ShadowSystemClock.advanceBy(Duration.ofMillis(currentTime - at))
            at = currentTime
            fun count() = AndroidLimits.count(call.writes, inFront = false)
            again = !again
            if (spent && !again) while (runCatching(::count).isSuccess) Unit
            count()
        }
    }

    @Test
    fun `the workouts of most of a year that another app has too are taken back within what Android takes`() = runTest {
        val days = 1..250
        days.forEach { noted(hour - it * 86_400L + 7_200, seconds = 1_800) }
        assertTrue(export.exportAll().startsWith("Exported"))
        assertEquals(250, connect.there<ExerciseSessionRecord>().size)
        othersWalk(days)
        countCalls()
        val said = export.exportAll()
        assertTrue(said, said.startsWith("Exported"))
        assertEquals("nothing had to wait", 0L, currentTime)
        assertEquals(emptyList<Record>(), connect.there<ExerciseSessionRecord>() + connect.there<ElevationGainedRecord>())
        assertEquals("only the band has it", 250, connect.there<Vo2MaxRecord>().size)
    }

    @Test
    fun `whatever is sent or taken back too soon for Android waits for its turn`() = runTest {
        noted(hour - 86_400 + 7_200, seconds = 1_800)
        export.exportAll()
        noted(hour, seconds = 1_800)
        othersWalk(1..1)
        // Earlier versions sent these. They go in a call of their own, by time.
        val total = TotalCaloriesBurnedRecord::class
        connect.permissions.replaceGrantedPermissions(HealthConnectExport.PERMISSIONS + HealthPermission.getWritePermission(total))
        val at = Instant.ofEpochSecond(hour)
        connect.fake.insertRecords(
            listOf(TotalCaloriesBurnedRecord(at, ZoneOffset.UTC, at.plusSeconds(900), ZoneOffset.UTC, Energy.kilocalories(31.0), Metadata.manualEntry("total", 1))),
        )
        countCalls(spent = true)
        val said = export.exportAll()
        assertTrue(said, said.startsWith("Exported"))
        assertEquals("one is new, and another app has the other", listOf(hour), connect.there<ExerciseSessionRecord>().map { it.startTime.epochSecond })
        assertEquals(emptyList<Record>(), connect.there<TotalCaloriesBurnedRecord>())
        assertTrue("$currentTime ms", currentTime > 60_000)
    }

    @Test
    fun `whatever is read too soon for Android waits for its turn`() = runTest {
        val mirror = HealthConnectMirror(app, store, connect)
        countCalls(spent = true)
        // All there is the first time, and then what changed.
        listOf(1..25, 26..50).forEach { days ->
            othersWalk(days)
            mirror.pull()
            assertEquals(emptySet<String>(), mirror.state.value.failed)
            assertEquals(days.last, store.externalCounts()["exercise"])
        }
        assertTrue("$currentTime ms", currentTime > 60_000)
    }

    @Test
    fun `only what comes too soon waits, and not for ever`() = runTest {
        noted(hour, seconds = 1_800)
        connect.onCall = { if (it.writes) AndroidLimits.checkRecord(1_000_001) }
        assertTrue(export.export().startsWith("Failed"))
        assertEquals("what is too large never gets smaller", 0L, currentTime)
        connect.onCall = { if (it.writes) throw IllegalStateException("busy") }
        assertTrue(export.export().startsWith("Failed"))
        assertEquals("it doesn't say when it will be free", 0L, currentTime)
        // Its clock stands still, so no turn ever comes.
        AndroidLimits.forget()
        repeat(1_000) { AndroidLimits.count(writes = true) }
        connect.onCall = { if (it.writes) AndroidLimits.count(writes = true) }
        assertTrue(export.export().startsWith("Failed"))
        assertTrue("$currentTime ms", currentTime in 60_000..300_000)
    }

    @Test
    fun `an old strength session doesn't bring every workout since then back at each export`() = runBlocking {
        fun lift(at: Long) = StrengthLogStore.change(app, at) {
            it.copy(exercises = listOf(StrengthLog.Exercise("Supino reto", listOf(StrengthLog.Entry(10, 60.0, at + 300), StrengthLog.Entry(8, 65.0, at + 600)))))
        }
        repeat(30) { walk(hour - (it + 1) * 86_400L, hours = 1) }
        lift(hour - 31 * 86_400L)
        lift(hour)
        export.exportAll()
        assertEquals(32, connect.there<ExerciseSessionRecord>().size)
        connect.places = 0
        assertEquals("Nothing to export", export.export())
        assertTrue("${connect.places / 3_600} walks came back", connect.places <= 6 * 3_600)
        assertEquals(32, connect.there<ExerciseSessionRecord>().size)
    }

    @Test
    fun `nothing weighs more for Android than the app reckons`() = runBlocking {
        val sent = HashSet<String>()
        connect.fake.overrides.insertRecords = Stub { records ->
            records.filterIsInstance<Record>().forEach {
                val kind = it.javaClass.simpleName
                sent += kind
                assertTrue("$kind: ${AndroidLimits.weigh(it)} bytes, and ${HealthConnectSize.bytes(it)} reckoned", AndroidLimits.weigh(it) <= HealthConnectSize.bytes(it))
            }
            null
        }
        val night = hour - 86_400
        store.putMinutes(-10_800, List(24 * 60) { MinuteSample(night + it * 60L, steps = 110, distanceM = 80, activeKcal = 5, heartRate = 60 + it % 60, spo2 = 97) })
        // A day's summary is of its midnight, whatever hour it is now.
        store.putSummary(DailySummary((night - 10_800) / 86_400 * 86_400 + 10_800, -10_800, restingHr = 55), night + 86_000)
        store.putSleep(
            HealthStore.Sleep(night, night + 28_800, -10_800, 100, 200, 100, 80, 80, 55, 96, false),
            List(480) { HealthStore.Stage(night + it * 60, night + it * 60 + 60, if (it % 2 == 0) SleepStage.LIGHT else SleepStage.DEEP) }, "night",
        )
        store.putHrv(HealthStore.Hrv(night, night + 28_800, -10_800, 42.0, 90, 80), "night")
        store.putBreaths(night, night + 28_800, -10_800, 14.0)
        walk(night + 36_000, hours = 1)
        outside(night + 50_400, hours = 1, sport = 6, file = 23)
        val morning = LocalDateTime.ofEpochSecond(night + 30_000, 0, ZoneOffset.ofHours(-3))
        val measured = listOf(
            BodyReading(morning, 80.05, fat = 28.1, muscle = 31.9, visceral = 11, bmr = 1717, bmi = 27.0, number = 7),
            PressureReading(morning, 121, 78, 61, moved = false, irregular = false, cuffWell = true, wristWell = true),
        )
        store.putOmron(measured.map { OmronRecord(0, ByteArray(0), it) }, OmronOwner("5f1c09aa", 0), ZoneOffset.ofHours(-3))
        assertTrue(export.export().startsWith("Exported"))
        val kinds = listOf(
            StepsRecord::class, DistanceRecord::class, ActiveCaloriesBurnedRecord::class, HeartRateRecord::class, RestingHeartRateRecord::class,
            OxygenSaturationRecord::class, SleepSessionRecord::class, ExerciseSessionRecord::class, Vo2MaxRecord::class, SpeedRecord::class, StepsCadenceRecord::class,
            CyclingPedalingCadenceRecord::class, ElevationGainedRecord::class, RespiratoryRateRecord::class, HeartRateVariabilityRmssdRecord::class, ActivityIntensityRecord::class,
            WeightRecord::class, BodyFatRecord::class, BasalMetabolicRateRecord::class, BloodPressureRecord::class,
        )
        assertEquals(kinds.mapTo(HashSet()) { it.java.simpleName }, sent)
    }
}
