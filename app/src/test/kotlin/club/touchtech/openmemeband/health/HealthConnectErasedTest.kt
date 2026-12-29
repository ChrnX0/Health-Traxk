package club.touchtech.openmemeband.health

import android.content.Context
import android.database.sqlite.SQLiteFullException
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.time.TimeRangeFilter
import club.touchtech.openmemeband.health.HealthConnectExport.AutomaticResult
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Sleep and workouts deleted in the app leave Health Connect too, when asked, and nothing else does. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthConnectErasedTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore
    private val connect = FakeHealthConnect()
    private lateinit var export: HealthConnectExport
    private val records get() = LocalRecords(app, store)
    private val hour = (System.currentTimeMillis() / 1000 - 6 * 3600).let { it - it % 3600 }

    @Before
    fun open() {
        app.deleteDatabase("health.db")
        app.getSharedPreferences("health_connect", Context.MODE_PRIVATE).edit().clear().commit()
        StrengthLogStore.sessions(app).forEach { StrengthLogStore.delete(app, it.id) }
        store = HealthStore(app)
        export = opened()
    }

    private fun opened() = HealthConnectExport(app, store, connect) { 180 }.apply { enabled = true }

    @After
    fun close() = store.close()

    private fun daysAgo(days: Int) = hour - days * 86_400L

    private fun night(start: Long) {
        val end = start + 4 * 3600
        store.putSleep(HealthStore.Sleep(start, end, -10_800, 61, 302, 93, 14, 77, 55, 96, false, 8), emptyList(), "n$start")
        // The band works its figures out for a session that begins a little off the one shown.
        store.putHrv(HealthStore.Hrv(start - 120, end, -10_800, 42.0, 90, 80), "n$start")
        store.putBreaths(start - 120, end, -10_800, 14.0, "n$start")
    }

    private fun workout(start: Long) = store.putWorkout(
        HealthStore.Workout(
            start = start, end = start + 1_800, tz = -10_800, sport = 1, fileSubtype = 22, durationS = 1_800, distanceM = 5_010, kcal = 301,
            avgHr = 141, maxHr = 172, minHr = 91, steps = null, avgPaceS = null, avgCadence = null, ascentM = 40, descentM = null, load = null, effect = null, vo2max = 44,
        ),
        "w$start",
    )

    private fun ids(records: List<Record>) = records.mapNotNull { it.metadata.clientRecordId?.removePrefix("health-traxk-") }.toSet()

    private suspend fun sleep() = ids(connect.there<SleepSessionRecord>() + connect.there<HeartRateVariabilityRmssdRecord>() + connect.there<RespiratoryRateRecord>())

    private suspend fun workouts() = ids(connect.there<ExerciseSessionRecord>() + connect.there<ElevationGainedRecord>() + connect.there<Vo2MaxRecord>())

    private fun ofNight(vararg starts: Long) = starts.flatMap { listOf("sleep-$it", "hrv-${it - 120}", "breathing-${it - 120}") }.toSet()

    private fun ofWorkout(vararg starts: Long) = starts.flatMap { listOf("workout-$it", "climb-$it", "vo2-$it") }.toSet()

    /** Everything there is, however old. */
    private suspend fun sendAll() {
        export.askForHistory()
        while (export.history.value != null) assertTrue(export.sendHistory())
        export.export()
    }

    @Test
    fun `nights deleted here leave Health Connect with their figures, and the others and other apps' stay`() = runBlocking {
        val (last, old) = listOf(daysAgo(2), daysAgo(60))
        listOf(last, old).forEach(::night)
        workout(daysAgo(3))
        sendAll()
        connect.from("com.other") {
            insertRecords(listOf(SleepSessionRecord(Instant.ofEpochSecond(last), ZoneOffset.UTC, Instant.ofEpochSecond(last + 3_600), ZoneOffset.UTC, Metadata.manualEntry("health-traxk-sleep-$last", 1))))
        }
        assertEquals(ofNight(last, old), sleep())
        assertEquals(1, records.delete(RecordKind.SLEEP, RecordTime.LAST_30D, export))
        assertEquals(AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = true))
        assertEquals(ofNight(old), sleep())
        assertEquals(ofWorkout(daysAgo(3)), workouts())
        assertEquals(1, connect.there<SleepSessionRecord>("com.other").size)
        assertEquals("nothing is left to do", AutomaticResult.SKIPPED, export.exportAutomatically(hasPending = false))
    }

    @Test
    fun `what was deleted only here stays there`() = runBlocking {
        night(daysAgo(2))
        workout(daysAgo(3))
        sendAll()
        records.delete(RecordKind.SLEEP, RecordTime.ALL)
        records.delete(RecordKind.WORKOUTS, RecordTime.ALL)
        export.exportAutomatically(hasPending = true)
        assertEquals(ofNight(daysAgo(2)), sleep())
        assertEquals(ofWorkout(daysAgo(3)), workouts())
    }

    @Test
    fun `what a full phone couldn't delete here stays there, also what is only there by now`() = runBlocking {
        val (kept, old) = daysAgo(3) to daysAgo(60)
        workout(kept)
        workout(old)
        sendAll()
        store.deleteWorkoutsRange(old, old)
        val history = FullHistory(store).apply { fill() }
        assertThrows(SQLiteFullException::class.java) { records.delete(RecordKind.WORKOUTS, RecordTime.ALL, export) }
        history.makeRoom()
        export.exportAutomatically(hasPending = true)
        assertEquals(ofWorkout(kept, old), workouts())
        // Asked again, now that there is room.
        records.delete(RecordKind.WORKOUTS, RecordTime.ALL, export)
        export.exportAutomatically(hasPending = true)
        assertEquals(emptySet<String>(), workouts())
    }

    @Test
    fun `the day of a workout that was deleted counts what the app shows without it`() = runBlocking {
        val start = daysAgo(50) + 600
        // The band counts the minutes of the workout too.
        store.putMinutes(-10_800, List(60) { MinuteSample(daysAgo(50) + it * 60L, steps = 100, distanceM = 70, heartRate = 120) })
        workout(start)
        workout(daysAgo(2))
        sendAll()
        records.delete(RecordKind.WORKOUTS, RecordTime.ALL, export)
        assertEquals(AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = true))
        assertEquals(emptySet<String>(), workouts())
        val (steps, metres) = connect.there<StepsRecord>().sumOf { it.count } to connect.there<DistanceRecord>().sumOf { it.distance.inMeters }
        val names = ids(connect.there<StepsRecord>() + connect.there<DistanceRecord>())
        connect.fake.deleteRecords(StepsRecord::class, TimeRangeFilter.after(Instant.EPOCH))
        connect.fake.deleteRecords(DistanceRecord::class, TimeRangeFilter.after(Instant.EPOCH))
        sendAll()
        assertEquals("as an empty Health Connect gets it", connect.there<StepsRecord>().sumOf { it.count }, steps)
        assertEquals(connect.there<DistanceRecord>().sumOf { it.distance.inMeters }, metres, 0.01)
        assertEquals(ids(connect.there<StepsRecord>() + connect.there<DistanceRecord>()), names)
    }

    @Test
    fun `what Health Connect won't take back now goes later, also after the app is opened again`() = runBlocking {
        night(daysAgo(40))
        workout(daysAgo(45))
        sendAll()
        records.delete(RecordKind.SLEEP, RecordTime.ALL, export)
        records.delete(RecordKind.WORKOUTS, RecordTime.ALL, export)
        connect.onCall = { check(!it.writes) { "busy" } }
        assertEquals(AutomaticResult.RETRY, export.exportAutomatically(hasPending = false))
        assertEquals(ofNight(daysAgo(40)), sleep())
        connect.onCall = {}
        export = opened()
        // Nothing new to send: only what was still to go.
        assertEquals(AutomaticResult.SKIPPED, export.exportAutomatically(hasPending = false))
        assertEquals(emptySet<String>(), sleep() + workouts())
        assertEquals(AutomaticResult.SKIPPED, export.exportAutomatically(hasPending = false))
    }

    @Test
    fun `it waits for Health Connect to be turned on and for the permission`() = runBlocking {
        night(daysAgo(2))
        workout(daysAgo(3))
        sendAll()
        records.delete(RecordKind.SLEEP, RecordTime.ALL, export)
        export.enabled = false
        assertEquals(AutomaticResult.SKIPPED, export.exportAutomatically(hasPending = true))
        assertEquals(ofNight(daysAgo(2)), sleep())
        export.enabled = true
        val all = connect.permissions.getGrantedPermissions()
        connect.permissions.replaceGrantedPermissions(all - HealthPermission.getWritePermission(SleepSessionRecord::class))
        export.exportAutomatically(hasPending = true)
        assertTrue("sleep-${daysAgo(2)}" in sleep())
        connect.permissions.replaceGrantedPermissions(all)
        export.exportAutomatically(hasPending = true)
        assertEquals(emptySet<String>(), sleep())
    }

    @Test
    fun `what waits for its own permission goes when that comes back`() = runBlocking {
        night(daysAgo(2))
        workout(daysAgo(3))
        sendAll()
        val all = connect.permissions.getGrantedPermissions()
        val taken = listOf(HeartRateVariabilityRmssdRecord::class, ElevationGainedRecord::class, DistanceRecord::class)
        connect.permissions.replaceGrantedPermissions(all - taken.map { HealthPermission.getWritePermission(it) }.toSet())
        records.delete(RecordKind.SLEEP, RecordTime.ALL, export)
        records.delete(RecordKind.WORKOUTS, RecordTime.ALL, export)
        assertEquals(AutomaticResult.EXPORTED, export.exportAutomatically(hasPending = true))
        assertEquals(setOf("hrv-${daysAgo(2) - 120}", "climb-${daysAgo(3)}"), sleep() + workouts())
        assertTrue(connect.there<DistanceRecord>().isNotEmpty())
        connect.permissions.replaceGrantedPermissions(all)
        export = opened()
        export.exportAutomatically(hasPending = true)
        assertEquals(emptySet<String>(), sleep() + workouts())
        assertEquals("the distance only the workout told of", 0, connect.there<DistanceRecord>().size)
        assertEquals(AutomaticResult.SKIPPED, export.exportAutomatically(hasPending = false))
    }

    @Test
    fun `a workout stays to be found while an amount only it told of can't go`() = runBlocking {
        workout(daysAgo(3))
        sendAll()
        assertTrue(connect.there<DistanceRecord>().isNotEmpty())
        records.delete(RecordKind.WORKOUTS, RecordTime.ALL, export)
        connect.onCall = { call -> check(call.takesBack.none { "-dist-" in it }) { "busy" } }
        assertEquals(AutomaticResult.RETRY, export.exportAutomatically(hasPending = false))
        assertEquals(ofWorkout(daysAgo(3)), workouts())
        connect.onCall = {}
        // Nothing new to send: only what was still to go.
        assertEquals(AutomaticResult.SKIPPED, export.exportAutomatically(hasPending = false))
        assertEquals(emptySet<String>(), workouts())
        assertEquals(0, connect.there<DistanceRecord>().size)
    }

    @Test
    fun `while the deletion here goes on nothing is taken for deleted`() = runBlocking {
        night(daysAgo(2))
        sendAll()
        export.eraseThere(RecordKind.SLEEP, 0..hour + 86_400) {
            runBlocking { assertEquals(AutomaticResult.RETRY, export.exportAutomatically(hasPending = false)) }
            store.deleteSleepRange(0, hour + 86_400)
        }
        export.exportAutomatically(hasPending = true)
        assertEquals(emptySet<String>(), sleep())
    }

    @Test
    fun `a workout that came back before the export stays`() = runBlocking {
        workout(daysAgo(3))
        workout(daysAgo(4))
        sendAll()
        records.delete(RecordKind.WORKOUTS, RecordTime.ALL, export)
        store.writableDatabase.delete("deleted_records", null, null)
        workout(daysAgo(3))
        export.exportAutomatically(hasPending = true)
        assertEquals(ofWorkout(daysAgo(3)), workouts())
    }

    @Test
    fun `the sets of a workout that was deleted don't bring it back as a session of their own`() = runBlocking {
        val start = daysAgo(3)
        workout(start)
        StrengthLogStore.change(app, start) { it.copy(exercises = listOf(StrengthLog.Exercise("Supino reto", listOf(StrengthLog.Entry(10, 60.0, start + 300), StrengthLog.Entry(8, 65.0, start + 600))))) }
        sendAll()
        records.delete(RecordKind.WORKOUTS, RecordTime.ALL, export)
        export.exportAutomatically(hasPending = true)
        assertEquals(emptySet<String>(), workouts())
    }

    @Test
    fun `another phone doesn't take back what was deleted on the old one`() = runBlocking {
        night(daysAgo(2))
        sendAll()
        export.eraseThere(RecordKind.SLEEP, 0..hour) { 0 }
        connect.installation = "new phone"
        store.deleteSleepRange(0, hour)
        export = opened()
        export.exportAutomatically(hasPending = true)
        assertTrue("sleep-${daysAgo(2)}" in sleep())
    }
}
