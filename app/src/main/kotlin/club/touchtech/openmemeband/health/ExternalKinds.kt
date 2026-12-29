package club.touchtech.openmemeband.health

import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ActivityIntensityRecord
import androidx.health.connect.client.records.BasalBodyTemperatureRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PlannedExerciseSessionRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.WheelchairPushesRecord
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.data.ExternalDays
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.roundToInt
import kotlin.reflect.KClass

/** One record another app wrote to Health Connect, as this one keeps it. What the values mean is up to [kind]. */
internal data class ExternalRow(
    /** Health Connect's own id, the only thing it says about a record that was deleted. */
    val uid: String,
    val kind: String,
    val start: Long,
    val end: Long,
    /** Seconds from UTC where it was recorded, when the app said so. */
    val tz: Int?,
    val value: Double,
    val value2: Double? = null,
    val value3: Double? = null,
    val detail: String? = null,
    /** Package of the app that wrote it. */
    val app: String,
    /** The device noticed that the body moved, or that its cuff or the wrist wasn't as it has to be: the number may be off. Only the own ones tell. */
    val badlyTaken: Boolean = false,
    /** It noticed beats out of rhythm, which says nothing against the number. */
    val irregular: Boolean = false,
) {
    /** The clock of the place where it was recorded, or that of the [phone] where its app didn't say. */
    fun clock(phone: ZoneId): ZoneId = tz?.let { ZoneOffset.ofTotalSeconds(it) } ?: phone
}

/** This row of blood pressure as the averages take it, by the clock of the place where it was measured. */
internal fun ExternalRow.pressure(phone: ZoneId): HomePressure.Reading =
    HomePressure.Reading(Instant.ofEpochSecond(start).atZone(clock(phone)).toLocalDateTime(), value, value2 ?: 0.0, value3?.roundToInt(), badlyTaken)

/**
 * A type of record read from other apps. [value] units: kg, %, cm, kcal, mmHg, mg/dL, °C, bpm, ms, breaths/min,
 * ml/kg/min, m, km/h, W, minutes or a count, as [ExternalKinds] says for each.
 */
internal class ExternalKind(
    val key: String,
    val group: Group,
    /** How several records of one day become the day's number. */
    val day: ExternalDays.Rule,
    val type: KClass<out Record>,
    /** What Health Connect has to support for the type to exist there; null when it always does. */
    val feature: Int?,
    /** Days kept here. Types with hundreds of records a day would fill the phone; the older ones stay in Health Connect. */
    val keepDays: Long?,
    private val convert: (Record) -> Reading?,
) {
    enum class Group { BODY, HEART, VITALS, ACTIVITY, WORKOUTS, REST, FOOD }
    class Reading(
        val start: Instant,
        val end: Instant,
        val zone: ZoneOffset?,
        val value: Double,
        val value2: Double? = null,
        val value3: Double? = null,
        val detail: String? = null,
    )

    val permission: String = HealthPermission.getReadPermission(type)

    /** Counted from midnight to midnight, so today's number is still half of it. A night or a workout is over once it is here. */
    val allDay: Boolean get() = day == ExternalDays.Rule.TOTAL && (group == Group.ACTIVITY || group == Group.FOOD)

    /** Null for a record with nothing to show, such as a meal without energy or nutrients. */
    fun row(record: Record): ExternalRow? {
        val r = convert(record)?.takeIf { it.value.isFinite() } ?: return null
        return ExternalRow(
            record.metadata.id, key, r.start.epochSecond, r.end.epochSecond, r.zone?.totalSeconds,
            r.value, r.value2, r.value3, r.detail?.takeIf(String::isNotBlank)?.take(MAX_DETAIL), record.metadata.dataOrigin.packageName,
        )
    }

    private companion object {
        const val MAX_DETAIL = 200
    }
}

/**
 * Everything read from other apps. Left out on purpose: the reproductive types (only the cycle import asks for
 * periods, once), other apps' routes, and medical records, which need their own consent.
 */
internal object ExternalKinds {
    private const val FREQUENT_DAYS = 90L

    private inline fun <reified T : Record> kind(
        key: String,
        group: ExternalKind.Group,
        day: ExternalDays.Rule,
        feature: Int? = null,
        frequent: Boolean = false,
        crossinline convert: (T) -> ExternalKind.Reading?,
    ) = ExternalKind(key, group, day, T::class, feature, if (frequent) FREQUENT_DAYS else null) { convert(it as T) }

    private fun at(time: Instant, zone: ZoneOffset?, value: Double, value2: Double? = null, detail: String? = null) =
        ExternalKind.Reading(time, time, zone, value, value2, detail = detail)

    /** The average, lowest and highest of a series; null when it is empty. */
    private fun series(start: Instant, end: Instant, zone: ZoneOffset?, values: List<Double>) =
        if (values.isEmpty()) null else ExternalKind.Reading(start, end, zone, values.average(), values.min(), values.max())

    private fun minutes(from: Instant, to: Instant) = (to.epochSecond - from.epochSecond) / 60.0

    val ALL: List<ExternalKind> = buildList {
        val body = ExternalKind.Group.BODY
        val heart = ExternalKind.Group.HEART
        val vitals = ExternalKind.Group.VITALS
        val activity = ExternalKind.Group.ACTIVITY
        val workouts = ExternalKind.Group.WORKOUTS
        val rest = ExternalKind.Group.REST
        val food = ExternalKind.Group.FOOD
        val latest = ExternalDays.Rule.LATEST
        val average = ExternalDays.Rule.AVERAGE
        val total = ExternalDays.Rule.TOTAL

        add(kind<WeightRecord>("weight", body, latest) { at(it.time, it.zoneOffset, it.weight.inKilograms) })
        add(kind<BodyFatRecord>("body_fat", body, latest) { at(it.time, it.zoneOffset, it.percentage.value) })
        add(kind<LeanBodyMassRecord>("lean_mass", body, latest) { at(it.time, it.zoneOffset, it.mass.inKilograms) })
        add(kind<BodyWaterMassRecord>("body_water", body, latest) { at(it.time, it.zoneOffset, it.mass.inKilograms) })
        add(kind<BoneMassRecord>("bone_mass", body, latest) { at(it.time, it.zoneOffset, it.mass.inKilograms) })
        add(kind<BasalMetabolicRateRecord>("bmr", body, latest) { at(it.time, it.zoneOffset, it.basalMetabolicRate.inKilocaloriesPerDay) })
        add(kind<HeightRecord>("height", body, latest) { at(it.time, it.zoneOffset, it.height.inMeters * 100) })

        add(kind<BloodPressureRecord>("pressure", heart, latest) {
            at(it.time, it.zoneOffset, it.systolic.inMillimetersOfMercury, it.diastolic.inMillimetersOfMercury)
        })
        add(kind<HeartRateRecord>("heart_rate", heart, average, frequent = true) { r ->
            series(r.startTime, r.endTime, r.startZoneOffset, r.samples.map { it.beatsPerMinute.toDouble() })
        })
        add(kind<RestingHeartRateRecord>("resting_hr", heart, latest) { at(it.time, it.zoneOffset, it.beatsPerMinute.toDouble()) })
        add(kind<HeartRateVariabilityRmssdRecord>("hrv", heart, average, frequent = true) { at(it.time, it.zoneOffset, it.heartRateVariabilityMillis) })
        add(kind<Vo2MaxRecord>("vo2", heart, latest) { at(it.time, it.zoneOffset, it.vo2MillilitersPerMinuteKilogram) })

        add(kind<OxygenSaturationRecord>("spo2", vitals, average, frequent = true) { at(it.time, it.zoneOffset, it.percentage.value) })
        add(kind<RespiratoryRateRecord>("breathing", vitals, average, frequent = true) { at(it.time, it.zoneOffset, it.rate) })
        add(kind<BloodGlucoseRecord>("glucose", vitals, average) { at(it.time, it.zoneOffset, it.level.inMilligramsPerDeciliter) })
        add(kind<BodyTemperatureRecord>("body_temp", vitals, latest) { at(it.time, it.zoneOffset, it.temperature.inCelsius) })
        add(kind<BasalBodyTemperatureRecord>("basal_temp", vitals, latest) { at(it.time, it.zoneOffset, it.temperature.inCelsius) })
        // How far the skin was from the person's usual; the usual itself is optional.
        add(kind<SkinTemperatureRecord>("skin_temp", vitals, average, HealthConnectFeatures.FEATURE_SKIN_TEMPERATURE) { r ->
            series(r.startTime, r.endTime, r.startZoneOffset, r.deltas.map { it.delta.inCelsius })
        })

        add(kind<StepsRecord>("steps", activity, total, frequent = true) {
            ExternalKind.Reading(it.startTime, it.endTime, it.startZoneOffset, it.count.toDouble())
        })
        add(kind<DistanceRecord>("distance", activity, total, frequent = true) {
            ExternalKind.Reading(it.startTime, it.endTime, it.startZoneOffset, it.distance.inMeters)
        })
        add(kind<ActiveCaloriesBurnedRecord>("active_kcal", activity, total, frequent = true) {
            ExternalKind.Reading(it.startTime, it.endTime, it.startZoneOffset, it.energy.inKilocalories)
        })
        add(kind<TotalCaloriesBurnedRecord>("total_kcal", activity, total, frequent = true) {
            ExternalKind.Reading(it.startTime, it.endTime, it.startZoneOffset, it.energy.inKilocalories)
        })
        add(kind<FloorsClimbedRecord>("floors", activity, total, frequent = true) {
            ExternalKind.Reading(it.startTime, it.endTime, it.startZoneOffset, it.floors)
        })
        add(kind<ElevationGainedRecord>("climb", activity, total, frequent = true) {
            ExternalKind.Reading(it.startTime, it.endTime, it.startZoneOffset, it.elevation.inMeters)
        })
        // Minutes, with the vigorous ones apart.
        add(kind<ActivityIntensityRecord>("intensity", activity, total, HealthConnectFeatures.FEATURE_ACTIVITY_INTENSITY, frequent = true) {
            val length = minutes(it.startTime, it.endTime)
            val vigorous = it.activityIntensityType == ActivityIntensityRecord.ACTIVITY_INTENSITY_TYPE_VIGOROUS
            ExternalKind.Reading(it.startTime, it.endTime, it.startZoneOffset, length, if (vigorous) length else 0.0)
        })
        add(kind<WheelchairPushesRecord>("wheelchair", activity, total, frequent = true) {
            ExternalKind.Reading(it.startTime, it.endTime, it.startZoneOffset, it.count.toDouble())
        })

        // Minutes; the sport is Health Connect's own code.
        add(kind<ExerciseSessionRecord>("exercise", workouts, total) {
            ExternalKind.Reading(it.startTime, it.endTime, it.startZoneOffset, minutes(it.startTime, it.endTime), it.exerciseType.toDouble(), detail = it.title)
        })
        add(kind<PlannedExerciseSessionRecord>("planned", workouts, total, HealthConnectFeatures.FEATURE_PLANNED_EXERCISE) {
            ExternalKind.Reading(it.startTime, it.endTime, it.startZoneOffset, minutes(it.startTime, it.endTime), it.exerciseType.toDouble(), detail = it.title)
        })
        add(kind<SpeedRecord>("speed", workouts, average, frequent = true) { r ->
            series(r.startTime, r.endTime, r.startZoneOffset, r.samples.map { it.speed.inKilometersPerHour })
        })
        add(kind<StepsCadenceRecord>("cadence", workouts, average, frequent = true) { r ->
            series(r.startTime, r.endTime, r.startZoneOffset, r.samples.map { it.rate })
        })
        add(kind<CyclingPedalingCadenceRecord>("pedaling", workouts, average, frequent = true) { r ->
            series(r.startTime, r.endTime, r.startZoneOffset, r.samples.map { it.revolutionsPerMinute })
        })
        add(kind<PowerRecord>("power", workouts, average, frequent = true) { r ->
            series(r.startTime, r.endTime, r.startZoneOffset, r.samples.map { it.power.inWatts })
        })

        // Minutes asleep (in bed when the app sends no stages), then deep and REM.
        add(kind<SleepSessionRecord>("sleep", rest, total) { r ->
            fun of(vararg stages: Int) = r.stages.filter { it.stage in stages }.sumOf { minutes(it.startTime, it.endTime) }
            val awake = of(SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED)
            ExternalKind.Reading(
                r.startTime, r.endTime, r.startZoneOffset, minutes(r.startTime, r.endTime) - awake,
                of(SleepSessionRecord.STAGE_TYPE_DEEP).takeIf { it > 0 }, of(SleepSessionRecord.STAGE_TYPE_REM).takeIf { it > 0 }, r.title,
            )
        })
        add(kind<MindfulnessSessionRecord>("mindfulness", rest, total, HealthConnectFeatures.FEATURE_MINDFULNESS_SESSION) {
            ExternalKind.Reading(it.startTime, it.endTime, it.startZoneOffset, minutes(it.startTime, it.endTime), detail = it.title)
        })

        add(kind<HydrationRecord>("water", food, total) {
            ExternalKind.Reading(it.startTime, it.endTime, it.startZoneOffset, it.volume.inMilliliters)
        })
        // Energy, then protein and carbohydrate in grams.
        add(kind<NutritionRecord>("food", food, total) { r ->
            val parts = listOf(r.energy?.inKilocalories, r.protein?.inGrams, r.totalCarbohydrate?.inGrams)
            if (parts.all { it == null }) return@kind null
            ExternalKind.Reading(r.startTime, r.endTime, r.startZoneOffset, parts[0] ?: 0.0, parts[1], parts[2], r.name)
        })
    }

    private val BY_KEY = ALL.associateBy { it.key }

    fun byKey(key: String): ExternalKind? = BY_KEY[key]

    val PERMISSIONS: Set<String> = ALL.mapTo(linkedSetOf()) { it.permission }
}
