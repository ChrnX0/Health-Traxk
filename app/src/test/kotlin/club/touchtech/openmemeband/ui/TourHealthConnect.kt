package club.touchtech.openmemeband.ui

import android.content.Context
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.testing.FakePermissionController
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Pressure
import androidx.health.connect.client.units.Volume
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.health.HealthConnectExport
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.sin
import kotlinx.coroutines.runBlocking

/** A made-up Health Connect for [ScreenTour]: four months of a scale, a cuff and a second watch. */
internal class TourHealthConnect(context: Context) : HealthConnectAccess(context) {
    private val own = context.packageName
    // A few left off, so the screens that ask for them show too.
    private val permissions = FakePermissionController(grantAll = false).apply {
        replaceGrantedPermissions(HealthConnectExport.PERMISSIONS.filterTo(HashSet()) { "NUTRITION" !in it && "GLUCOSE" !in it && "WRITE_BASAL" !in it })
    }
    // TOUR_ALONE is for the pages of somebody who has no other app.
    private val fake by lazy { FakeHealthConnectClient(own, permissionController = permissions).also { if (System.getenv("TOUR_ALONE") == null) runBlocking { it.fill() } } }

    override fun client() = if (refuses) error("made up") else fake
    override fun availability() = HealthConnectExport.Availability.AVAILABLE
    override fun has(feature: Int?) = true

    private suspend fun FakeHealthConnectClient.fill() {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        fun at(day: Int, hour: Int, minute: Int = 0) = today.minusDays(day.toLong()).atTime(LocalTime.of(hour, minute)).atZone(zone)
        var id = 0
        fun meta() = Metadata.manualEntry("t${id++}", 1)
        suspend fun from(app: String, records: List<Record>) {
            setPackageName(app)
            insertRecords(records)
        }
        from("com.omron.example", (1..120 step 3).flatMap { d ->
            val t = at(d, 7, 12)
            listOf(
                WeightRecord(t.toInstant(), t.offset, Mass.kilograms(78.4 + d * 0.03 + 0.6 * sin(d / 3.0)), meta()),
                BodyFatRecord(t.toInstant(), t.offset, Percentage(21.0 + d * 0.02), meta()),
            )
        } + (1..60 step 2).map { d ->
            val t = at(d, 21, 5)
            BloodPressureRecord(t.toInstant(), t.offset, meta(), Pressure.millimetersOfMercury(121.0 + 6 * sin(d.toDouble())), Pressure.millimetersOfMercury(78.0 + 4 * sin(d / 2.0)))
        })
        from("com.watch.example", (1..60).flatMap { d ->
            val walk = at(d, 12)
            val night = at(d, 6, 40)
            listOf(
                StepsRecord(walk.toInstant(), walk.offset, walk.plusHours(1).toInstant(), walk.offset, 5_200L + (2_600 * sin(d / 2.0)).toLong(), meta()),
                HeartRateRecord(
                    walk.toInstant(), walk.offset, walk.plusMinutes(10).toInstant(), walk.offset,
                    List(10) { HeartRateRecord.Sample(walk.plusMinutes(it.toLong()).toInstant(), 78L + it + d % 7) }, meta(),
                ),
                SleepSessionRecord(night.minusHours(7).toInstant(), night.offset, night.plusMinutes(d * 7L % 50).toInstant(), night.offset, meta()),
            )
        } + (2..58 step 4).map { d ->
            val run = at(d, 18)
            ExerciseSessionRecord(run.toInstant(), run.offset, run.plus(Duration.ofMinutes(30L + d % 9)).toInstant(), run.offset, meta(), ExerciseSessionRecord.EXERCISE_TYPE_RUNNING)
        })
        // The only ones of today, and Health Connect takes nothing that is still to come: they begin with the day, for whoever runs this just after midnight.
        from("com.water.example", (0..20).map { d ->
            val t = at(d, 0)
            HydrationRecord(t.toInstant(), t.offset, t.plusMinutes(1).toInstant(), t.offset, Volume.milliliters(1_400.0 + 50 * (d % 6)), meta())
        } + (1..20).map { d ->
            val t = at(d, 13)
            StepsRecord(t.toInstant(), t.offset, t.plusHours(1).toInstant(), t.offset, 3_100L, meta())
        })
        setPackageName(own)
    }

    companion object {
        /** Whether it answers nothing. */
        var refuses = false

        fun turnOn(context: Context) = context.getSharedPreferences("health_connect", Context.MODE_PRIVATE).edit().putBoolean("enabled", true).commit()
    }
}
