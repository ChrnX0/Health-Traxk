package club.touchtech.openmemeband.health

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import java.io.File
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthConnectSeriesTest {
    private val start = 1_795_161_600L
    private val zone = ZoneOffset.ofHours(-3)
    private fun meta(id: String) = Metadata.autoRecorded(Device(Device.TYPE_FITNESS_BAND), id, 1)

    private fun workout(sport: Int, subtype: Int, distance: Int?, ascent: Int? = null) = HealthStore.Workout(
        start = start, end = start + 60, tz = -10_800, sport = sport, fileSubtype = subtype, durationS = 60, distanceM = distance, kcal = 10,
        avgHr = 140, maxHr = 150, minHr = 120, steps = null, avgPaceS = null, avgCadence = null, ascentM = ascent, descentM = null, load = null, effect = null,
    )

    private fun samples(speed: Double?, cadence: Int?, count: Int = 60) = List(count) { HealthStore.Sample(start + it, 140, speed, cadence) }

    @Test
    fun `a run sends its speed and steps a minute`() {
        val run = workout(22, 22, 180)
        val speed = HealthConnectSeries.speed(run, zone, samples(3.0, 170), ::meta)!!
        assertEquals(12, speed.samples.size)
        speed.samples.forEach { assertEquals(3.0, it.speed.inMetersPerSecond, 1e-9) }
        assertEquals("speed-$start", speed.metadata.clientRecordId)
        val cadence = HealthConnectSeries.cadence(run, zone, samples(3.0, 170), ::meta) as StepsCadenceRecord
        assertEquals(170.0, cadence.samples.first().rate, 1e-9)
    }

    @Test
    fun `readings after the end don't break the record`() {
        val speed = HealthConnectSeries.speed(workout(22, 22, null), zone, samples(3.0, null, 300), ::meta)!!
        assertTrue(speed.samples.all { it.time.epochSecond < start + 60 })
    }

    @Test
    fun `a speed that doesn't match the distance isn't sent`() {
        assertNull(HealthConnectSeries.speed(workout(22, 22, 180), zone, samples(30.0, null), ::meta))
        assertNull(HealthConnectSeries.speed(workout(22, 22, 180), zone, samples(null, null), ::meta))
    }

    @Test
    fun `a ride counts pedal turns and another sport without steps sends no cadence`() {
        val ride = (1..3000).mapNotNull(SportCodes::byCode).first { it.healthConnect == ExerciseSessionRecord.EXERCISE_TYPE_BIKING }
        assertTrue(HealthConnectSeries.cadence(workout(ride.code, 23, null), zone, samples(5.0, 80), ::meta) is CyclingPedalingCadenceRecord)
        val other = (1..3000).mapNotNull(SportCodes::byCode).first { it.healthConnect == ExerciseSessionRecord.EXERCISE_TYPE_SKATING }
        assertNull(HealthConnectSeries.cadence(workout(other.code, 23, null), zone, samples(5.0, 80), ::meta))
    }

    @Test
    fun `only a climb is sent as one`() {
        assertEquals(35.0, HealthConnectSeries.climb(workout(22, 22, 180, 35), zone, ::meta)!!.elevation.inMeters, 1e-9)
        assertNull(HealthConnectSeries.climb(workout(22, 22, 180, 0), zone, ::meta))
        assertNotNull(HealthConnectSeries.climb(workout(22, 22, 180, 1), zone, ::meta))
    }

    @Test
    fun `every permission the app asks for is declared`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        HealthConnectExport.PERMISSIONS.forEach { assertTrue(it, "\"$it\"" in manifest) }
        // Pedal turns have no permission of their own in the list: this one covers them.
        assertTrue(HealthPermission.getWritePermission(CyclingPedalingCadenceRecord::class) in HealthConnectExport.PERMISSIONS)
    }
}
