package club.touchtech.openmemeband.health

import android.content.Context
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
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

/** The weight and height typed in the profile, and the VO₂ max of no workout, kept here and in a made-up Health Connect. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class TypedBodyTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore
    private val connect = FakeHealthConnect()
    private lateinit var export: HealthConnectExport
    private val noon = LocalDate.now().minusDays(20).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    @Before
    fun open() {
        app.deleteDatabase("health.db")
        app.getSharedPreferences("health_connect", Context.MODE_PRIVATE).edit().clear().commit()
        File(app.filesDir, "typed_body.json").delete()
        store = HealthStore(app)
        export = HealthConnectExport(app, store, connect).apply { enabled = true }
    }

    @After
    fun close() = store.close()

    private fun day(days: Int) = noon + days * 86_400L

    private fun kept(kind: String) = TypedBodyStore.rows(app, kind).map { it.start to it.value }

    private suspend fun weights() = connect.there<WeightRecord>().map { it.time.epochSecond to it.weight.inKilograms }.sortedBy { it.first }

    private suspend fun heights() = connect.there<HeightRecord>().map { it.time.epochSecond to it.height.inMeters }.sortedBy { it.first }

    @Test
    fun `each one typed is kept, and one put right within the hour takes the place of the slip`() {
        TypedBodyStore.typed(app, 80.4f, 178, day(0))
        TypedBodyStore.typed(app, 8.1f, null, day(1))
        TypedBodyStore.typed(app, 81f, null, day(1) + 60)
        TypedBodyStore.typed(app, null, null, day(2))
        assertEquals(listOf(day(0) to 80.4, day(1) + 60 to 81.0), kept(TypedBodyStore.WEIGHT))
        assertEquals(listOf(day(0) to 178.0), kept(TypedBodyStore.HEIGHT))
    }

    @Test
    fun `what was typed before this version is taken in once`() {
        TypedBodyStore.begin(app, 80.4f to day(0), 178, day(3))
        assertEquals(listOf(day(0) to 80.4), kept(TypedBodyStore.WEIGHT))
        assertEquals(listOf(day(3) to 178.0), kept(TypedBodyStore.HEIGHT))
        TypedBodyStore.deleteRange(app, 0, day(9))
        TypedBodyStore.begin(app, 80.4f to day(0), 178, day(4))
        assertEquals("deleted, it doesn't come back", 0, TypedBodyStore.countRange(app, 0, day(9)))
    }

    @Test
    fun `they go as written by hand, are put right there, and leave when deleted here`() = runBlocking {
        TypedBodyStore.typed(app, 80.4f, 178, day(0))
        TypedBodyStore.typed(app, 8.1f, null, day(1))
        export.export()
        val sent = connect.there<WeightRecord>().first { it.time.epochSecond == day(0) }
        assertEquals(Metadata.RECORDING_METHOD_MANUAL_ENTRY, sent.metadata.recordingMethod)
        assertEquals(listOf(day(0) to 1.78), heights())
        TypedBodyStore.typed(app, 81f, null, day(1) + 60)
        export.export()
        assertEquals(listOf(day(0) to 80.4, day(1) + 60 to 81.0), weights())
        LocalRecords(app, store).delete(RecordKind.OMRON, RecordTime.ALL)
        export.export()
        assertEquals(0, weights().size + heights().size)
    }

    @Test
    fun `beside the scale both go, and neither takes the other back`() = runBlocking {
        val zone = ZoneId.systemDefault()
        val at = Instant.ofEpochSecond(day(1)).atZone(zone).toLocalDateTime()
        store.putOmron(listOf(OmronRecord(0, byteArrayOf(0), BodyReading(at, 79.6, null, null, null, null, null, number = 8))), OmronOwner("5f1c09aa", 0), zone)
        TypedBodyStore.typed(app, 80.4f, null, day(0))
        repeat(2) { export.export() }
        assertEquals(listOf(day(0) to 80.4, day(1) to 79.6), weights())
        val methods = connect.there<WeightRecord>().associate { it.time.epochSecond to it.metadata.recordingMethod }
        assertEquals(Metadata.RECORDING_METHOD_MANUAL_ENTRY to Metadata.RECORDING_METHOD_ACTIVELY_RECORDED, methods[day(0)] to methods[day(1)])
    }

    @Test
    fun `what another app has already isn't sent again`() = runBlocking {
        connect.from("com.other") {
            insertRecords(
                listOf(
                    HeightRecord(Instant.ofEpochSecond(day(0) - 7_200), ZoneOffset.UTC, Length.meters(1.78), Metadata.manualEntry()),
                    WeightRecord(Instant.ofEpochSecond(day(0)), ZoneOffset.UTC, Mass.kilograms(80.4), Metadata.manualEntry()),
                ),
            )
        }
        TypedBodyStore.typed(app, 80.4f, 178, day(0))
        TypedBodyStore.typed(app, 81f, 179, day(1))
        export.export()
        assertEquals(listOf(day(1) to 81.0), weights())
        assertEquals(listOf(day(1) to 1.79), heights())
    }

    @Test
    fun `a VO2 max of no workout goes by itself, once, and whole when asked for`() = runBlocking {
        fun put(time: Long, value: Int) = store.writableDatabase.execSQL("INSERT INTO vo2max (ts, value, level) VALUES (?, ?, NULL)", arrayOf<Any>(time, value))
        connect.from("com.other") {
            insertRecords(listOf(Vo2MaxRecord(Instant.ofEpochSecond(day(2) - 3_600), ZoneOffset.UTC, Metadata.manualEntry(), 46.0, Vo2MaxRecord.MEASUREMENT_METHOD_OTHER)))
        }
        put(day(-400), 43)
        put(day(1), 45)
        put(day(2), 46)
        store.putWorkout(
            HealthStore.Workout(
                start = day(3) - 1_800, end = day(3), tz = 0, sport = 1, fileSubtype = 22, durationS = 1_800, distanceM = 5_010, kcal = 301, avgHr = 141, maxHr = 172,
                minHr = 91, steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null, load = null, effect = null, vo2max = 47,
            ),
            "w",
        )
        put(day(3) + 600, 47)
        suspend fun there() = connect.there<Vo2MaxRecord>().map { it.time.epochSecond to it.vo2MillilitersPerMinuteKilogram.toInt() }.sortedBy { it.first }
        val all = listOf(day(-400) to 43, day(1) to 45, day(3) to 47)
        export.askForHistory()
        while (export.history.value != null) assertTrue(export.sendHistory())
        assertEquals(all, there())
        connect.takenBackBy<Vo2MaxRecord>(app.packageName)
        export.askForHistory("VO₂ max")
        while (export.history.value != null) assertTrue(export.sendHistory())
        assertEquals(all, there())
        store.writableDatabase.execSQL("DELETE FROM vo2max")
        export.export()
        assertEquals(all.takeLast(1), there())
    }
}
