package club.touchtech.openmemeband.health

import android.content.Context
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.testing.stubs.Stub
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Pressure
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronReading
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import kotlin.reflect.KClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the person's own scale and blood pressure monitor measured, on its way to a made-up Health Connect. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthConnectMeasuredTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private lateinit var store: HealthStore
    private val connect = FakeHealthConnect()
    private lateinit var export: HealthConnectExport

    private val home = ZoneId.of("America/Sao_Paulo")
    private val me = OmronOwner("5f1c09aa", 0)

    /** The app that comes with both devices. */
    private val official = "jp.co.omron.healthcare.omron_connect"

    @Before
    fun open() {
        app.deleteDatabase("health.db")
        app.getSharedPreferences("health_connect", Context.MODE_PRIVATE).edit().clear().commit()
        store = HealthStore(app)
        export = HealthConnectExport(app, store, connect).apply { enabled = true }
    }

    @After
    fun close() = store.close()

    /** On the device's clock, so many [days] ago. */
    private fun ago(days: Long, time: String = "07:05"): LocalDateTime = LocalDate.now(home).minusDays(days).atTime(LocalTime.parse(time))

    private val LocalDateTime.moment: Instant get() = atZone(home).toInstant()

    private fun weighing(at: LocalDateTime, number: Int = 7, kg: Double = 80.05) =
        BodyReading(at, kg, fat = 28.1, muscle = 31.9, visceral = 11, bmr = 1717, bmi = 27.0, number = number)

    private fun pressure(at: LocalDateTime, systolic: Int = 121, diastolic: Int = 78) =
        PressureReading(at, systolic, diastolic, 61, moved = false, irregular = false, cuffWell = true, wristWell = true)

    private fun put(vararg readings: OmronReading, of: OmronOwner = me) =
        store.putOmron(readings.mapIndexed { place, it -> OmronRecord(place, byteArrayOf(place.toByte()), it) }, of, home)

    /** When each record of a kind that this app has there was measured, oldest first. */
    private suspend inline fun <reified T : Record> times(): List<Instant> {
        val kind = ExternalKinds.ALL.first { it.type == T::class }
        return connect.there<T>().map { Instant.ofEpochSecond(kind.row(it)!!.start) }.sorted()
    }

    private fun writes(vararg types: KClass<out Record>) = types.map { HealthPermission.getWritePermission(it) }.toSet()

    // --- what goes ---

    @Test
    fun `a weighing goes with its weight, fat and basal burn, at its hour and from the scale`() = runBlocking {
        put(weighing(ago(1)))
        assertEquals("Exported 1 weight, 1 body_fat, 1 bmr", export.export())
        val weight = connect.there<WeightRecord>().single()
        val fat = connect.there<BodyFatRecord>().single()
        val burn = connect.there<BasalMetabolicRateRecord>().single()
        assertEquals(80.05, weight.weight.inKilograms, 1e-6)
        assertEquals(28.1, fat.percentage.value, 1e-6)
        assertEquals(1717.0, burn.basalMetabolicRate.inKilocaloriesPerDay, 1e-6)
        val hour = ago(1).moment to ZoneOffset.ofHours(-3)
        assertEquals(listOf(hour, hour, hour), listOf(weight.time to weight.zoneOffset, fat.time to fat.zoneOffset, burn.time to burn.zoneOffset))
        listOf(weight.metadata, fat.metadata, burn.metadata).forEach { from ->
            assertEquals(Device(Device.TYPE_SCALE, "Omron", "HBF-222T"), from.device)
            assertEquals(Metadata.RECORDING_METHOD_ACTIVELY_RECORDED, from.recordingMethod)
        }
    }

    @Test
    fun `a pressure goes with both numbers, at its hour and from a medical device`() = runBlocking {
        put(pressure(ago(2, "06:58:07")))
        // Google's made-up client forgets a type of device that it doesn't know, so the record is looked at on its way there.
        val handed = ArrayList<Record>()
        connect.fake.overrides.insertRecords = Stub { records ->
            records.mapTo(handed) { it as Record }
            null
        }
        assertEquals("Exported 1 pressure", export.export())
        val there = connect.there<BloodPressureRecord>().single()
        assertEquals(121.0 to 78.0, there.systolic.inMillimetersOfMercury to there.diastolic.inMillimetersOfMercury)
        assertEquals(ago(2, "06:58:07").moment to ZoneOffset.ofHours(-3), there.time to there.zoneOffset)
        assertEquals(Device(Device.TYPE_CONSUMER_MEDICAL_DEVICE, "Omron", "HEM-6232T"), handed.single().metadata.device)
        assertEquals("the monitor doesn't tell how the person sat, nor on which wrist it was", 0 to 0, there.bodyPosition to there.measurementLocation)
    }

    @Test
    fun `what the scale could not tell is not made up`() = runBlocking {
        put(BodyReading(ago(1), 79.6, null, null, null, null, null, number = 8))
        assertEquals("Exported 1 weight", export.export())
        assertEquals(listOf(0, 0), listOf(connect.there<BodyFatRecord>().size, connect.there<BasalMetabolicRateRecord>().size))
    }

    @Test
    fun `everything goes once, however long ago it was measured`() = runBlocking {
        put(weighing(ago(400), 1), weighing(ago(1), 2), pressure(ago(400)))
        export.export()
        assertEquals(listOf(ago(400).moment, ago(1).moment), times<WeightRecord>())
        assertEquals(listOf(ago(400).moment), times<BloodPressureRecord>())
        assertEquals("Nothing to export", export.export())
        put(weighing(ago(0, "00:00"), 3))
        assertEquals("Exported 1 weight, 1 body_fat, 1 bmr", export.export())
    }

    @Test
    fun `each kind goes only where it is allowed, and whole once it is`() = runBlocking {
        put(weighing(ago(90)), pressure(ago(90)))
        connect.permissions.replaceGrantedPermissions(writes(WeightRecord::class))
        assertEquals("Exported 1 weight", export.export())
        connect.permissions.replaceGrantedPermissions(writes(WeightRecord::class, BloodPressureRecord::class))
        assertEquals("Exported 1 pressure", export.export())
        assertEquals(listOf(0, 0), listOf(connect.there<BodyFatRecord>().size, connect.there<BasalMetabolicRateRecord>().size))
    }

    @Test
    fun `sending one kind again sends all of it and nothing else`() = runBlocking {
        put(weighing(ago(300), 1), weighing(ago(1), 2), pressure(ago(1)))
        export.export()
        connect.takenBackBy<WeightRecord>(app.packageName)
        connect.takenBackBy<BloodPressureRecord>(app.packageName)
        assertTrue(export.exportOnly("weight"))
        assertEquals(listOf(ago(300).moment, ago(1).moment), times<WeightRecord>())
        assertEquals(emptyList<Instant>(), times<BloodPressureRecord>())
        assertEquals(2, export.typeStatuses().first { it.key == "weight" }.lastCount)
    }

    @Test
    fun `sending one kind again doesn't read what the band recorded`() {
        store.putMinutes(-3 * 3600, List(60) { MinuteSample(ago(60).moment.epochSecond + it * 60, steps = 40, heartRate = 90) })
        put(weighing(ago(1)))
        runBlocking { export.export() }
        val asked = store.asked { runBlocking { assertTrue(export.exportOnly("weight")) } }
        assertEquals(emptyList<String>(), asked.filter { "FROM minutes" in it })
    }

    @Test
    fun `on a new phone everything goes again`() = runBlocking {
        put(weighing(ago(100)))
        export.export()
        connect.takenBackBy<WeightRecord>(app.packageName)
        connect.installation = "new phone"
        assertEquals("Exported 1 weight, 1 body_fat, 1 bmr", HealthConnectExport(app, store, connect).export())
        assertEquals(1, connect.there<WeightRecord>().size)
    }

    @Test
    fun `one that a later version reads better goes again, in the place of the first`() = runBlocking {
        put(weighing(ago(90)))
        export.export()
        // The bytes that came from the scale are kept for that.
        store.writableDatabase.execSQL("UPDATE body_readings SET kg = 80.55")
        assertEquals("Exported 1 weight", export.export())
        assertEquals(listOf(80.55), connect.there<WeightRecord>().map { it.weight.inKilograms })
    }

    // --- what is taken back, and what can't go ---

    @Test
    fun `what was deleted here, or is somebody else's, is taken back`() = runBlocking {
        put(weighing(ago(3), 1), weighing(ago(2), 2), pressure(ago(3)), pressure(ago(2)))
        put(weighing(ago(1), 3), of = me.copy(person = 1))
        export.export()
        assertEquals(3 to 2, times<WeightRecord>().size to times<BloodPressureRecord>().size)
        store.deleteOmron(OmronModel.SCALE, store.bodyReadings(0, Long.MAX_VALUE).last().id)
        store.deleteOmron(OmronModel.PRESSURE, store.pressureReadings(0, Long.MAX_VALUE).last().id)
        store.forgetOmronOfOthers(OmronModel.SCALE, me)
        assertEquals("Nothing to export", export.export())
        assertEquals(List(4) { listOf(ago(2).moment) }, listOf(times<WeightRecord>(), times<BodyFatRecord>(), times<BasalMetabolicRateRecord>(), times<BloodPressureRecord>()))
    }

    @Test
    fun `a pressure above what this Android takes stays out and stops nothing`() = runBlocking {
        put(pressure(ago(3), 214, 118), pressure(ago(2)), weighing(ago(2)))
        assertEquals("Exported 1 weight, 1 body_fat, 1 bmr, 1 pressure", export.export())
        assertEquals(listOf(ago(2).moment), times<BloodPressureRecord>())
        assertEquals("nor is it told as sent", 1, export.typeStatuses().first { it.key == "pressure" }.lastCount)
    }

    @Test
    @Config(sdk = [37])
    fun `Android 17 takes a pressure that the ones before it refuse`() = runBlocking {
        put(pressure(ago(3), 214, 118))
        assertEquals("Exported 1 pressure", export.export())
    }

    @Test
    fun `one that is ahead of the phone's clock waits, and is not taken back if it had gone`() = runBlocking {
        val ahead = LocalDateTime.now(home).plusHours(2).truncatedTo(ChronoUnit.MINUTES)
        put(weighing(ago(1), 1), weighing(ahead, 2), weighing(ahead, 3))
        // The last one went when the phone's clock was already there. It was set back since.
        val gone = "weight-${store.ownRows("weight", ahead.moment.epochSecond, Long.MAX_VALUE).first().uid}"
        connect.fake.insertRecords(listOf(theirWeight(ago(2), 80.05, Metadata.activelyRecorded(Device(Device.TYPE_SCALE), "health-traxk-$gone", 1))))
        store.putSent("weight", listOf(SentRecord(gone, ahead.moment.epochSecond, 0, null, connect.installation)))
        assertEquals("Exported 1 weight, 1 body_fat, 1 bmr", export.export())
        assertEquals(listOf(ago(2).moment, ago(1).moment), times<WeightRecord>())
        var asked = 0
        connect.fake.overrides.insertRecords = Stub {
            asked++
            null
        }
        assertEquals("Nothing to export", export.export())
        assertEquals("Health Connect counts each time it is asked", 0, asked)
    }

    /** Android closes the app as Health Connect is asked to take a weighing. It does so all the same, if it was [heard], and nobody here knows. */
    private suspend fun closedAsItGoes(heard: Boolean) = coroutineScope {
        val job = launch(start = CoroutineStart.LAZY) { export.export() }
        connect.onCall = { call ->
            if (call.sends.any { "weight" in it }) {
                job.cancel()
                if (!heard) throw CancellationException()
            }
        }
        job.join()
        connect.onCall = {}
        export = HealthConnectExport(app, store, connect).apply { enabled = true }
    }

    private fun deleteWeighing() = store.deleteOmron(OmronModel.SCALE, store.bodyReadings(0, Long.MAX_VALUE).single().id)

    @Test
    fun `one deleted after the app was closed as it went is taken back too`() = runBlocking {
        put(weighing(ago(1)))
        closedAsItGoes(heard = true)
        assertEquals(listOf(ago(1).moment), times<WeightRecord>())
        deleteWeighing()
        export.export()
        assertEquals(emptyList<Instant>(), times<WeightRecord>())
    }

    @Test
    fun `one that never got there for the app was closed goes the next time, unless another app has it by then`() = runBlocking {
        put(weighing(ago(1)))
        closedAsItGoes(heard = false)
        assertEquals(emptyList<Instant>(), times<WeightRecord>())
        othersHave(theirWeight(ago(1), 80.05))
        export.export()
        assertEquals(emptyList<Instant>(), times<WeightRecord>())
        put(weighing(ago(3), 8))
        closedAsItGoes(heard = false)
        export.export()
        assertEquals(listOf(ago(3).moment), times<WeightRecord>())
    }

    @Test
    fun `what Health Connect would not let go is taken back the next time, with nothing new to send`() = runBlocking {
        put(weighing(ago(90)))
        export.export()
        deleteWeighing()
        connect.onCall = { if (it.takesBack.isNotEmpty()) throw IOException() }
        export.exportAutomatically(hasPending = true)
        assertEquals(listOf(ago(90).moment), times<WeightRecord>())
        connect.onCall = {}
        export.exportAutomatically(hasPending = false)
        assertEquals(emptyList<Instant>(), times<WeightRecord>())
    }

    // --- what another app already has ---

    /** The made-up client keeps one record under each name of an app, whatever its kind. */
    private fun theirs(at: LocalDateTime, what: String) = Metadata.manualEntry("$what $at", 1)

    private fun theirWeight(at: LocalDateTime, kg: Double, metadata: Metadata = theirs(at, "weight")) =
        WeightRecord(at.moment, null, Mass.kilograms(kg), metadata)

    private fun theirFat(at: LocalDateTime, percent: Double) = BodyFatRecord(at.moment, null, Percentage(percent), theirs(at, "fat"))

    private fun theirBurn(at: LocalDateTime, kcal: Double) =
        BasalMetabolicRateRecord(at.moment, null, Power.kilocaloriesPerDay(kcal), theirs(at, "burn"))

    private fun theirPressure(at: LocalDateTime, systolic: Int, diastolic: Int) = BloodPressureRecord(
        at.moment, null, theirs(at, "pressure"), Pressure.millimetersOfMercury(systolic.toDouble()), Pressure.millimetersOfMercury(diastolic.toDouble()),
    )

    private suspend fun othersHave(vararg records: Record) = connect.from(official) { insertRecords(records.toList()) }

    @Test
    fun `what another app already has stays out, each number by itself`() = runBlocking {
        put(weighing(ago(5)), pressure(ago(5, "07:08:41")))
        // The scale tells twentieths of a kilo and shows tenths, and an app may leave out the seconds.
        othersHave(theirWeight(ago(5), 80.1), theirBurn(ago(5), 1717.0), theirPressure(ago(5, "07:08"), 121, 78))
        assertEquals("Exported 1 body_fat", export.export())
        assertEquals("Nothing to export", export.export())
        put(weighing(ago(4), 8))
        othersHave(theirFat(ago(4), 28.1))
        assertEquals("Exported 1 weight, 1 bmr", export.export())
    }

    @Test
    fun `one from another minute, or with another number, is another`() = runBlocking {
        put(weighing(ago(5)), pressure(ago(5, "07:08:00")), pressure(ago(5, "07:10:00"), 124), pressure(ago(5, "07:12:00"), 118, 74))
        othersHave(
            theirWeight(ago(5), 80.15), theirFat(ago(5, "07:06"), 28.1), theirBurn(ago(5), 1716.0),
            theirPressure(ago(5, "07:09:00"), 121, 78), theirPressure(ago(5, "07:10:00"), 125, 78), theirPressure(ago(5, "07:12:00"), 118, 75),
        )
        assertEquals("Exported 1 weight, 1 body_fat, 1 bmr, 3 pressure", export.export())
    }

    @Test
    fun `it goes all the same when repeats are wanted, or when others' may not be read`() = runBlocking {
        put(weighing(ago(5)))
        othersHave(theirWeight(ago(5), 80.05), theirFat(ago(5), 28.1), theirBurn(ago(5), 1717.0))
        assertEquals("Nothing to export", export.export())
        connect.permissions.replaceGrantedPermissions(HealthConnectExport.PERMISSIONS - HealthPermission.getReadPermission(BodyFatRecord::class))
        assertEquals("Exported 1 body_fat", export.export(full = true))
        export.skipShared = false
        assertEquals("Exported 1 weight, 1 bmr", export.export())
        export.skipShared = true
        connect.permissions.replaceGrantedPermissions(HealthConnectExport.PERMISSIONS)
        export.export()
        assertEquals("they are repeats again", listOf(0, 0, 0), listOf(connect.there<WeightRecord>().size, connect.there<BodyFatRecord>().size, connect.there<BasalMetabolicRateRecord>().size))
    }

    @Test
    fun `what another app has stays out when it can't be looked at any more, as with the app closed`() = runBlocking {
        put(weighing(ago(40), 1), weighing(ago(0, "00:00"), 2))
        othersHave(theirWeight(ago(40), 80.05), theirWeight(ago(0, "00:00"), 80.05), theirWeight(ago(0, "00:01"), 80.5))
        assertEquals("Exported 2 body_fat, 2 bmr", export.export())
        connect.closed = true
        put(weighing(ago(0, "00:01"), 3, 80.5))
        assertEquals("nobody could say whether another app has the new one", "Exported 1 weight, 1 body_fat, 1 bmr", export.export())
        assertEquals(listOf(ago(0, "00:01").moment), times<WeightRecord>())
        assertEquals("nor all of it sent again", "Exported 1 weight, 3 body_fat, 3 bmr", export.export(full = true))
        connect.closed = false
        export.export()
        assertEquals("the repeat leaves once it is known for one", emptyList<Instant>(), times<WeightRecord>())
    }

    @Test
    fun `the whole history waits for an answer rather than repeat what another app has`() = runBlocking {
        put(weighing(ago(40)), pressure(ago(41)))
        othersHave(theirWeight(ago(40), 80.05))
        connect.closed = true
        export.askForHistory()
        assertFalse(export.sendHistory())
        assertEquals(0 to 0, connect.there<WeightRecord>().size to connect.there<BloodPressureRecord>().size)
        connect.closed = false
        while (export.history.value != null) assertTrue(export.sendHistory())
        assertEquals(0 to 1, connect.there<WeightRecord>().size to connect.there<BloodPressureRecord>().size)
    }

    @Test
    fun `on a new phone what another app has there stays out, though it went from the old one`() = runBlocking {
        put(weighing(ago(100)))
        export.export()
        connect.takenBackBy<WeightRecord>(app.packageName)
        connect.installation = "new phone"
        othersHave(theirWeight(ago(100), 80.05))
        assertEquals("Exported 1 body_fat, 1 bmr", HealthConnectExport(app, store, connect).export())
    }

    @Test
    fun `once there it stays, though another app brings the same later`() = runBlocking {
        put(weighing(ago(1)), pressure(ago(1)))
        export.export()
        othersHave(theirWeight(ago(1), 80.05), theirPressure(ago(1), 121, 78))
        export.export()
        assertEquals(1 to 1, times<WeightRecord>().size to times<BloodPressureRecord>().size)
        export.export(full = true)
        assertEquals(1 to 1, times<WeightRecord>().size to times<BloodPressureRecord>().size)
    }

    @Test
    fun `once there it stays, though the app was closed as it was corrected and another app has the same by then`() = runBlocking {
        put(weighing(ago(1)))
        export.export()
        store.writableDatabase.execSQL("UPDATE body_readings SET kg = 80.55")
        closedAsItGoes(heard = false)
        othersHave(theirWeight(ago(1), 80.55))
        export.export()
        assertEquals(listOf(80.55), connect.there<WeightRecord>().map { it.weight.inKilograms })
    }

    @Test
    fun `about an old one the others are asked once, until everything is sent again`() = runBlocking {
        put(weighing(ago(40)))
        othersHave(theirWeight(ago(40), 80.05), theirFat(ago(40), 28.1), theirBurn(ago(40), 1717.0))
        assertEquals("Nothing to export", export.export())
        var asked = 0
        connect.fake.overrides.readRecords = Stub { request ->
            if (request?.recordType == WeightRecord::class) asked++
            null
        }
        connect.takenBackBy<WeightRecord>(official)
        asked = 0
        assertEquals("Nothing to export", export.export())
        assertEquals(0, asked)
        assertEquals("the other app's is gone", "Exported 1 weight", export.export(full = true))
        assertEquals(1, asked)
        assertEquals("nothing left to ask about", "Nothing to export", export.export())
        assertEquals(1, asked)
    }

    @Test
    fun `how many another app has is told apart from how many went`() = runBlocking {
        put(weighing(ago(40), 1), weighing(ago(1), 2), weighing(ago(0, "00:00"), 3))
        othersHave(theirWeight(ago(40), 80.05), theirWeight(ago(1), 80.05))
        fun told(of: HealthConnectExport = export) = of.typeStatuses().first { it.key == "weight" }.let { it.lastCount to it.held }
        assertEquals(null to 0, told())
        export.export()
        assertEquals(1 to 2, told())
        export.export()
        assertEquals("the same without anything new", 1 to 2, told())
        connect.takenBackBy<WeightRecord>(official)
        export.export()
        assertEquals("the one of these days went", 1 to 1, told())
        connect.installation = "new phone"
        assertEquals("another phone's Health Connect has nothing yet", null to 0, told(HealthConnectExport(app, store, connect)))
        connect.installation = "phone"
        export.skipShared = false
        export.export()
        assertEquals(1 to 0, told())
    }

    @Test
    fun `one of these days goes as soon as the other app takes it back`() = runBlocking {
        put(weighing(ago(1)))
        othersHave(theirWeight(ago(1), 80.05))
        assertEquals("Exported 1 body_fat, 1 bmr", export.export())
        connect.takenBackBy<WeightRecord>(official)
        assertEquals("Exported 1 weight", export.export())
    }
}
