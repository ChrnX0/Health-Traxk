package club.touchtech.openmemeband.health

import android.content.Context
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ActivityIntensityRecord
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
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.testing.stubs.Stub
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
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

/** What the app sends, held against what Android's Health Connect takes at once ([AndroidLimits]). */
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
        store = HealthStore(app)
        connect.fake.overrides.insertRecords = Stub { records -> AndroidLimits.check(records.filterIsInstance<Record>()); null }
        export = HealthConnectExport(app, store, connect) { 180 }.apply { enabled = true }
    }

    @After
    fun close() = store.close()

    /** [hours] outside from [start], 4 km in each, with the place and what the band read of each second. */
    private fun outside(start: Long, hours: Int, sport: Int, file: Int) {
        val seconds = start until start + hours * 3_600L
        store.putWorkout(
            HealthStore.Workout(
                start = start, end = seconds.last + 1, tz = -10_800, sport = sport, fileSubtype = file, durationS = hours * 3_600, distanceM = hours * 4_000, kcal = 301,
                avgHr = 101, maxHr = 132, minHr = 81, steps = null, avgPaceS = null, avgCadence = null, ascentM = 120, descentM = null, load = null, effect = null,
                vo2max = 47,
            ),
            "band",
        )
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
        store.putSummary(DailySummary(night, -10_800, restingHr = 55), night + 86_000)
        store.putSleep(
            HealthStore.Sleep(night, night + 28_800, -10_800, 100, 200, 100, 80, 80, 55, 96, false),
            List(480) { HealthStore.Stage(night + it * 60, night + it * 60 + 60, if (it % 2 == 0) SleepStage.LIGHT else SleepStage.DEEP) }, "night",
        )
        store.putHrv(HealthStore.Hrv(night, night + 28_800, -10_800, 42.0, 90, 80), "night")
        store.putBreaths(night, night + 28_800, -10_800, 14.0)
        walk(night + 36_000, hours = 1)
        outside(night + 50_400, hours = 1, sport = 6, file = 23)
        assertTrue(export.export().startsWith("Exported"))
        val kinds = listOf(
            StepsRecord::class, DistanceRecord::class, ActiveCaloriesBurnedRecord::class, HeartRateRecord::class, RestingHeartRateRecord::class,
            OxygenSaturationRecord::class, SleepSessionRecord::class, ExerciseSessionRecord::class, Vo2MaxRecord::class, SpeedRecord::class, StepsCadenceRecord::class,
            CyclingPedalingCadenceRecord::class, ElevationGainedRecord::class, RespiratoryRateRecord::class, HeartRateVariabilityRmssdRecord::class, ActivityIntensityRecord::class,
        )
        assertEquals(kinds.mapTo(HashSet()) { it.java.simpleName }, sent)
    }
}
