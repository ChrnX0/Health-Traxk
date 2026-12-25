package club.touchtech.openmemeband.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.MenstruationPeriodRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import club.touchtech.openmemeband.protocol.cycle.Period
import club.touchtech.openmemeband.protocol.data.SourceComparison
import club.touchtech.openmemeband.protocol.data.SourceComparison.Counted
import club.touchtech.openmemeband.protocol.data.SourceComparison.Reading
import club.touchtech.openmemeband.protocol.data.Span
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.reflect.KClass

/**
 * Reads what other apps wrote to Health Connect, for the screens that ask for it: comparing sources (017)
 * and importing a cycle history (102). Nothing read here is stored, except the periods the user imports.
 */
class HealthConnectSources(private val context: Context, private val store: HealthStore) {
    enum class Measure(internal val type: KClass<out Record>) {
        STEPS(StepsRecord::class),
        HEART_RATE(HeartRateRecord::class),
        SLEEP(SleepSessionRecord::class),
        ;

        val permission: String get() = HealthPermission.getReadPermission(type)
    }

    /** One day of [measure] by source. The app's own database is under [OWN]; the rest are package names. */
    class Day(
        val measure: Measure,
        val from: Long,
        val until: Long,
        private val counted: Map<String, List<Counted>>,
        private val read: Map<String, List<Reading>>,
    ) {
        val sources: List<String> get() = listOf(OWN) + (counted.keys + read.keys - OWN).sorted()

        fun compare(first: String, second: String): SourceComparison.Result = if (measure == Measure.HEART_RATE) {
            SourceComparison.measured(read[first].orEmpty(), read[second].orEmpty(), from, until)
        } else {
            SourceComparison.counted(counted[first].orEmpty(), counted[second].orEmpty(), from, until)
        }
    }

    private fun client() = HealthConnectClient.getOrCreate(context)

    suspend fun day(measure: Measure, date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Day {
        val from = date.atStartOfDay(zone).toEpochSecond()
        val until = date.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val counted = HashMap<String, List<Counted>>()
        val read = HashMap<String, List<Reading>>()
        fun <T : Record> List<T>.others() = groupBy { it.metadata.dataOrigin.packageName }.filterKeys { it != context.packageName }
        when (measure) {
            Measure.STEPS -> {
                counted[OWN] = store.minutes(from, until).filter { it.steps != null }
                    .map { Counted(Span(it.time, it.time + 60), (it.steps ?: 0).toDouble()) }
                readAll(client(), StepsRecord::class, from, until) { it }.others().forEach { (app, records) ->
                    counted[app] = records.map { Counted(Span(it.startTime.epochSecond, it.endTime.epochSecond), it.count.toDouble()) }
                }
            }
            Measure.SLEEP -> {
                counted[OWN] = store.sleeps(from, until).map { minutesOf(it.start, it.end) }
                readAll(client(), SleepSessionRecord::class, from, until) { it }.others().forEach { (app, records) ->
                    counted[app] = records.map { minutesOf(it.startTime.epochSecond, it.endTime.epochSecond) }
                }
            }
            Measure.HEART_RATE -> {
                read[OWN] = store.minutes(from, until).mapNotNull { m -> m.hr?.let { Reading(m.time, it.toDouble()) } }
                readAll(client(), HeartRateRecord::class, from, until) { it }.others().forEach { (app, records) ->
                    read[app] = records.flatMap { r -> r.samples.map { Reading(it.time.epochSecond, it.beatsPerMinute.toDouble()) } }
                }
            }
        }
        return Day(measure, from, until, counted, read)
    }

    private fun minutesOf(start: Long, end: Long) = Counted(Span(start, end), (end - start) / 60.0)

    /** Finished periods other apps logged: two years back when Android allows older data, else the last month. */
    suspend fun periods(zone: ZoneId = ZoneId.systemDefault()): List<Period> {
        val older = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY in client().permissionController.getGrantedPermissions()
        val now = Instant.now().epochSecond
        return readAll(client(), MenstruationPeriodRecord::class, now - (if (older) 730L else 29L) * 86_400, now) { it }
            .filter { it.metadata.dataOrigin.packageName != context.packageName }
            .map { r ->
                fun day(at: Instant, offset: java.time.ZoneOffset?) = at.atZone(offset ?: zone).toLocalDate()
                // The record's end is exclusive, so a midnight belongs to the day before.
                Period(day(r.startTime, r.startZoneOffset), day(r.endTime.minusSeconds(1), r.endZoneOffset))
            }
    }

    companion object {
        /** The app's own readings, taken from its database. */
        const val OWN = ""

        val CYCLE_PERMISSIONS: Set<String> = setOf(
            HealthPermission.getReadPermission(MenstruationPeriodRecord::class),
            HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY,
        )
        val CYCLE_PERMISSION: String = HealthPermission.getReadPermission(MenstruationPeriodRecord::class)

        /** To know what other apps already have. Background too, because the export runs after a sync with the app closed. */
        val SHARED_PERMISSIONS: Set<String> = listOf(
            ExerciseSessionRecord::class, SleepSessionRecord::class, WeightRecord::class, BodyFatRecord::class, BasalMetabolicRateRecord::class, BloodPressureRecord::class,
        ).mapTo(hashSetOf(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)) { HealthPermission.getReadPermission(it) }
        val WORKOUT_PERMISSION: String = HealthPermission.getReadPermission(ExerciseSessionRecord::class)

        /** Hands [take] every record of [type] that touches [from]..[until], a page at a time. */
        internal suspend fun <T : Record> pages(
            client: HealthConnectClient,
            type: KClass<T>,
            from: Long,
            until: Long,
            app: String? = null,
            take: (List<T>) -> Unit,
        ) {
            var page: String? = null
            do {
                val answer = client.readRecords(
                    ReadRecordsRequest(
                        recordType = type,
                        timeRangeFilter = TimeRangeFilter.between(Instant.ofEpochSecond(from), Instant.ofEpochSecond(until)),
                        dataOriginFilter = setOfNotNull(app?.let(::DataOrigin)),
                        pageSize = HealthConnectSize.page(type),
                        pageToken = page,
                    ),
                )
                take(answer.records)
                // Some versions end with an empty text instead of null.
                page = answer.pageToken?.takeIf { it.isNotEmpty() }
            } while (page != null)
        }

        /** What [keep] takes from every record of [type] that touches [from]..[until]. Of workouts never the record itself: all their routes would stay in memory. */
        internal suspend fun <T : Record, K : Any> readAll(
            client: HealthConnectClient,
            type: KClass<T>,
            from: Long,
            until: Long,
            app: String? = null,
            keep: (T) -> K?,
        ): List<K> {
            val kept = ArrayList<K>()
            pages(client, type, from, until, app) { records -> records.mapNotNullTo(kept, keep) }
            return kept
        }
    }
}
