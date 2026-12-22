package club.touchtech.openmemeband.health

import android.content.Context
import android.os.Build
import club.touchtech.openmemeband.R
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseRoute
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
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.WeightRecord
import club.touchtech.openmemeband.protocol.activity.HealthExportWindow
import club.touchtech.openmemeband.protocol.data.SessionOverlap
import club.touchtech.openmemeband.protocol.data.Span
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Percentage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.boundedSleepStages
import kotlin.reflect.KClass
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Writes synced band data to Health Connect and optionally reads the latest weight. Every
 * record has a stable client ID, so exporting the same period again replaces rather than duplicates.
 * Steps, distance and active calories go in as 15-minute buckets from the per-minute data only, so
 * Health Connect never counts a day twice.
 */
class HealthConnectExport(private val context: Context, private val store: HealthStore) {
    enum class Availability { AVAILABLE, NEEDS_UPDATE, UNAVAILABLE }
    enum class Issue { PROVIDER_UNAVAILABLE, NO_WRITE_PERMISSION }
    internal enum class AutomaticResult { EXPORTED, SKIPPED, RETRY }

    data class Status(
        val lastExportMillis: Long? = null,
        val lastResult: String? = null,
        val running: Boolean = false,
        val issue: Issue? = null,
    )
    data class MetricStatus(
        val key: String,
        val permission: String,
        val readOnly: Boolean,
        val lastExportMillis: Long?,
        val lastCount: Int?,
    )
    data class ExternalWeight(val kilograms: Double, val time: Instant, val sourcePackage: String)

    data class ExternalPressure(val systolic: Double, val diastolic: Double, val time: Instant, val sourcePackage: String)
    data class ExternalVitals(val weight: ExternalWeight? = null, val pressure: ExternalPressure? = null)

    private val prefs = context.getSharedPreferences("health_connect", Context.MODE_PRIVATE)
    private val _status = MutableStateFlow(Status(prefs.getLong("last", 0L).takeIf { it > 0 }, prefs.getString("result", null)))
    val status: StateFlow<Status> = _status.asStateFlow()
    private val exportLock = Mutex()

    fun typeStatuses(): List<MetricStatus> = METRIC_SPECS.map { spec ->
        val at = prefs.getLong("type_at_${spec.key}", 0L).takeIf { it > 0L }
        val count = if (prefs.contains("type_count_${spec.key}")) prefs.getInt("type_count_${spec.key}", 0) else null
        MetricStatus(spec.key, spec.permission, spec.readOnly, at, count)
    }

    suspend fun latestVitals(): ExternalVitals {
        if (!enabled) return ExternalVitals()
        val permissions = granted()
        val now = Instant.now()
        return ExternalVitals(
            weight = newest(WeightRecord::class, permissions, now, 30, 1).firstOrNull()?.external(),
            pressure = newest(BloodPressureRecord::class, permissions, now, 30, 1).firstOrNull()?.external(),
        )
    }

    /** What other apps recorded lately, newest first: weights, then blood pressures. Only read, never stored. */
    suspend fun vitalsHistory(): Pair<List<ExternalWeight>, List<ExternalPressure>> {
        if (!enabled) return emptyList<ExternalWeight>() to emptyList()
        val permissions = granted()
        val now = Instant.now()
        return newest(WeightRecord::class, permissions, now, HISTORY_DAYS, HISTORY_ROWS).map { it.external() } to
            newest(BloodPressureRecord::class, permissions, now, HISTORY_DAYS, HISTORY_ROWS).map { it.external() }
    }

    private fun WeightRecord.external() = ExternalWeight(weight.inKilograms, time, metadata.dataOrigin.packageName)

    private fun BloodPressureRecord.external() =
        ExternalPressure(systolic.inMillimetersOfMercury, diastolic.inMillimetersOfMercury, time, metadata.dataOrigin.packageName)

    private suspend fun <T : Record> newest(type: KClass<T>, permissions: Set<String>, now: Instant, days: Long, rows: Int): List<T> {
        if (HealthPermission.getReadPermission(type) !in permissions) return emptyList()
        return try {
            client().readRecords(
                ReadRecordsRequest(
                    recordType = type,
                    timeRangeFilter = TimeRangeFilter.between(now.minusSeconds(days * 86_400), now),
                    ascendingOrder = false,
                    pageSize = rows,
                ),
            ).records
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            emptyList()
        }
    }

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) = prefs.edit().putBoolean("enabled", value).apply()

    /** Leave out a workout another app already wrote to Health Connect (item 067). */
    var skipShared: Boolean
        get() = prefs.getBoolean("skip_shared_workouts", false)
        set(value) = prefs.edit().putBoolean("skip_shared_workouts", value).apply()

    /** Starts of the workouts left out because another app has them. */
    val leftOut: Set<Long> get() = prefs.getStringSet("skipped_starts", emptySet()).orEmpty().mapNotNullTo(HashSet()) { it.toLongOrNull() }

    /**
     * Workouts other apps wrote around [from]..[to]. Null when that can't be read: then nothing is held back,
     * because a missing workout is worse than a repeated one.
     */
    private suspend fun othersWorkouts(from: Long, to: Long): List<Span>? {
        if (!skipShared || HealthPermission.getReadPermission(ExerciseSessionRecord::class) !in granted()) return null
        return try {
            HealthConnectSources.readAll(client(), ExerciseSessionRecord::class, from - 86_400, to + 86_400)
                .filter { it.metadata.dataOrigin.packageName != context.packageName }
                .map { Span(it.startTime.epochSecond, it.endTime.epochSecond) }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            LogBook.w("Health Connect: other apps' workouts couldn't be read (${failure.javaClass.simpleName})")
            null
        }
    }

    fun availability(): Availability = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> Availability.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Availability.NEEDS_UPDATE
        else -> Availability.UNAVAILABLE
    }

    private fun client() = HealthConnectClient.getOrCreate(context)

    suspend fun granted(): Set<String> = grantedOrNull().orEmpty()

    /** What the user allowed, or null when Health Connect can't say right now, which isn't the same as nothing. */
    suspend fun grantedOrNull(): Set<String>? {
        if (availability() != Availability.AVAILABLE) return null
        return try {
            client().permissionController.getGrantedPermissions()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    internal suspend fun exportAutomatically(hasPending: Boolean): AutomaticResult = exportLock.withLock {
        if (!enabled) return@withLock AutomaticResult.SKIPPED
        val previous = prefs.getStringSet("last_writes", emptySet()).orEmpty()
        val writes = granted().intersect(WRITE_PERMISSIONS)
        val pending = store.pendingHealthExport()
        if (!hasPending && pending.sequence == 0L && _status.value.issue == null &&
            writes.isNotEmpty() && previous.containsAll(writes)
        ) {
            return@withLock AutomaticResult.SKIPPED
        }
        val result = exportRecent(full = false, writes = writes, pending = pending)
        when {
            _status.value.issue != null -> AutomaticResult.SKIPPED
            result.startsWith("Failed:") -> AutomaticResult.RETRY
            else -> AutomaticResult.EXPORTED
        }
    }

    /** Exports everything since the last export (with a day of overlap), or the last 30 days the first time. */
    suspend fun export(full: Boolean = false): String = exportLock.withLock {
        exportRecent(full, granted().intersect(WRITE_PERMISSIONS), store.pendingHealthExport())
    }

    private suspend fun exportRecent(
        full: Boolean,
        writes: Set<String>,
        pending: HealthStore.PendingHealthExport,
    ): String {
        if (availability() != Availability.AVAILABLE) return reportIssue(Issue.PROVIDER_UNAVAILABLE, "Health Connect isn't available")
        if (writes.isEmpty()) return reportIssue(Issue.NO_WRITE_PERMISSION, "No Health Connect write permissions")
        _status.value = _status.value.copy(running = true, issue = null)
        val now = System.currentTimeMillis() / 1000
        val last = prefs.getLong("last", 0L) / 1000
        val previous = prefs.getStringSet("last_writes", emptySet()).orEmpty()
        val from = HealthExportWindow.from(now, last, writes, previous, includeRecentHistory = full)
        val ranges = HealthExportWindow.ranges(from, now, pending.fileTimes)
        return finishExport(now * 1000, writes) { writeRanges(writes, ranges, pending.sequence) }
    }

    /**
     * Sends everything the app holds, oldest first, two weeks at a time: for history imported from
     * Mi Fitness, which the normal export (last export onwards) never reaches. Records carry stable ids,
     * so anything already in Health Connect is updated, not doubled.
     */
    suspend fun exportAll(): String = exportLock.withLock { exportHistory() }

    private suspend fun exportHistory(): String {
        if (availability() != Availability.AVAILABLE) return reportIssue(Issue.PROVIDER_UNAVAILABLE, "Health Connect isn't available")
        val writes = granted().intersect(WRITE_PERMISSIONS)
        if (writes.isEmpty()) return reportIssue(Issue.NO_WRITE_PERMISSION, "No Health Connect write permissions")
        _status.value = _status.value.copy(running = true, issue = null)
        val now = System.currentTimeMillis() / 1000
        val pending = store.pendingHealthExport()
        return finishExport(now * 1000, writes) {
            writeRanges(writes, HealthExportWindow.ranges(store.earliest() ?: now, now, pending.fileTimes), pending.sequence)
        }
    }

    internal suspend fun exportCategory(permission: String): String = exportLock.withLock {
        if (!enabled || availability() != Availability.AVAILABLE) return@withLock "Health Connect isn't available"
        val allowed = granted()
        if (permission !in allowed || permission !in WRITE_PERMISSIONS || permission == HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE) {
            return@withLock "No Health Connect write permissions"
        }
        val writes = if (permission == HealthPermission.getWritePermission(ExerciseSessionRecord::class) &&
            HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE in allowed
        ) setOf(permission, HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE) else setOf(permission)
        _status.value = _status.value.copy(running = true)
        try {
            val now = System.currentTimeMillis() / 1000
            val (message, counts) = writeRanges(writes, HealthExportWindow.ranges(store.earliest() ?: now, now, emptyList()), sequence = 0L)
            val receipt = prefs.edit()
            for (metric in METRIC_SPECS.filter { it.permission in writes }) {
                val count = counts[metric.key] ?: 0
                receipt.putInt("type_count_${metric.key}", count)
                if (count > 0) receipt.putLong("type_at_${metric.key}", now * 1000)
            }
            receipt.apply()
            message
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            "Failed: ${failure.javaClass.simpleName}"
        } finally {
            _status.value = _status.value.copy(running = false)
        }
    }

    private suspend fun writeRanges(writes: Set<String>, ranges: List<LongRange>, sequence: Long): Pair<String, Map<String, Int>> {
        val total = linkedMapOf<String, Int>()
        for (range in ranges) {
            write(writes, range.first, range.last + 1).forEach { (kind, count) ->
                total[kind] = (total[kind] ?: 0) + count
            }
        }
        // A file parsed mid-export has a higher sequence, even if it replaces the same file ID.
        store.acknowledgeHealthExport(sequence)
        return describe(total) to total
    }

    private fun reportIssue(issue: Issue, message: String): String {
        _status.value = _status.value.copy(issue = issue, lastResult = message, running = false)
        return message
    }

    private suspend fun finishExport(watermark: Long, writes: Set<String>, write: suspend () -> Pair<String, Map<String, Int>>): String {
        try {
            val (result, counts) = write()
            val editor = prefs.edit().putLong("last", watermark).putString("result", result).putStringSet("last_writes", writes)
            METRIC_SPECS.filterNot { it.readOnly }.forEach { spec ->
                if (spec.permission in writes) {
                    val sent = counts[spec.key] ?: 0
                    editor.putInt("type_count_${spec.key}", sent)
                    if (sent > 0) editor.putLong("type_at_${spec.key}", watermark)
                }
            }
            editor.apply()
            _status.value = Status(watermark, result)
            return result
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            LogBook.w("Health Connect export failed", error)
            val result = "Failed: ${error.javaClass.simpleName}"
            prefs.edit().putString("result", result).apply()
            _status.value = _status.value.copy(lastResult = result)
            return result
        } finally {
            _status.value = _status.value.copy(running = false)
        }
    }

    private fun describe(counts: Map<String, Int>) =
        if (counts.isEmpty()) "Nothing to export" else "Exported " + counts.entries.joinToString { "${it.value} ${it.key}" }

    private suspend fun write(granted: Set<String>, from: Long, to: Long): Map<String, Int> {
        val version = System.currentTimeMillis()
        fun meta(id: String) = Metadata.autoRecorded(DEVICE, "health-traxk-$id", version)
        fun can(kind: kotlin.reflect.KClass<out Record>) = HealthPermission.getWritePermission(kind) in granted
        val records = ArrayList<Record>()
        val counts = linkedMapOf<String, Int>()
        fun add(label: String, r: Record) {
            records += r
            counts[label] = (counts[label] ?: 0) + 1
        }

        val alignedFrom = from - Math.floorMod(from, 3600L)
        val minutes = store.minutes(alignedFrom, to)
        // 15-minute buckets for the additive types.
        minutes.groupBy { it.time / BUCKET * BUCKET }.forEach { (start, mins) ->
            val zone = offset(mins.first().tz)
            val s = Instant.ofEpochSecond(start)
            val e = Instant.ofEpochSecond(start + BUCKET)
            val steps = mins.sumOf { it.steps ?: 0 }
            val dist = mins.sumOf { it.distance ?: 0 }
            val kcal = mins.sumOf { it.activeKcal ?: 0 }
            val totalKcal = mins.sumOf { it.totalKcal ?: 0 }
            if (steps > 0 && can(StepsRecord::class)) add("steps", StepsRecord(s, zone, e, zone, steps.toLong(), meta("steps-$start")))
            if (dist > 0 && can(DistanceRecord::class)) add("distance", DistanceRecord(s, zone, e, zone, Length.meters(dist.toDouble()), meta("dist-$start")))
            if (kcal > 0 && can(ActiveCaloriesBurnedRecord::class)) {
                add("active kcal", ActiveCaloriesBurnedRecord(s, zone, e, zone, Energy.kilocalories(kcal.toDouble()), meta("kcal-$start")))
            }
            if (totalKcal > 0 && can(TotalCaloriesBurnedRecord::class)) {
                add("total kcal", TotalCaloriesBurnedRecord(s, zone, e, zone, Energy.kilocalories(totalKcal.toDouble()), meta("total-kcal-$start")))
            }
        }
        if (can(HeartRateRecord::class)) {
            minutes.filter { it.hr != null }.groupBy { it.time / 3600 * 3600 }.forEach { (hour, mins) ->
                val zone = offset(mins.first().tz)
                val samples = mins.map { HeartRateRecord.Sample(Instant.ofEpochSecond(it.time), it.hr!!.toLong()) }
                add("heart rate", HeartRateRecord(Instant.ofEpochSecond(hour), zone, Instant.ofEpochSecond(mins.last().time + 1), zone, samples, meta("hr-$hour")))
            }
        }
        if (can(OxygenSaturationRecord::class)) {
            minutes.filter { it.spo2 != null }.forEach {
                add("SpO2", OxygenSaturationRecord(Instant.ofEpochSecond(it.time), offset(it.tz), Percentage(it.spo2!!.toDouble()), meta("spo2-${it.time}")))
            }
        }
        val manualZone = minutes.lastOrNull()?.tz
        store.manual(from, to).forEach { m ->
            val at = Instant.ofEpochSecond(m.time)
            val zone = offset(manualZone ?: currentOffset())
            when (m.kind) {
                ManualKind.HEART_RATE -> if (can(HeartRateRecord::class)) {
                    add("heart rate", HeartRateRecord(at, zone, at.plusSeconds(1), zone, listOf(HeartRateRecord.Sample(at, m.value.toLong())), meta("hrm-${m.time}")))
                }
                ManualKind.SPO2 -> if (can(OxygenSaturationRecord::class)) {
                    add("SpO2", OxygenSaturationRecord(at, zone, Percentage(m.value.toDouble()), meta("spo2m-${m.time}")))
                }
                else -> Unit
            }
        }
        if (can(RestingHeartRateRecord::class)) {
            var day = from / 86_400 * 86_400 - 86_400
            while (day < to) {
                store.summary(day, day + 86_400)?.let { s ->
                    s.restingHr?.let { add("resting HR", RestingHeartRateRecord(Instant.ofEpochSecond(s.time), offset(s.tz), it.toLong(), meta("rhr-${s.time}"))) }
                }
                day += 86_400
            }
        }
        if (can(SleepSessionRecord::class)) {
            store.sleeps(from, to).forEach { sl ->
                val zone = offset(sl.tz)
                // The user's corrected times, under the id of the recorded session, so they replace what was sent before.
                val adjusted = SleepAdjustmentsStore.get(context, sl.start)
                val start = adjusted?.start ?: sl.start
                val end = adjusted?.end ?: sl.end
                val stages = boundedSleepStages(start, end, store.stages(sl.start).map {
                    SleepSegment(it.start, it.end, it.stage)
                }).map {
                    SleepSessionRecord.Stage(Instant.ofEpochSecond(it.start), Instant.ofEpochSecond(it.end), it.stage.hc())
                }
                add(
                    "sleep",
                    SleepSessionRecord(
                        Instant.ofEpochSecond(start), zone, Instant.ofEpochSecond(end), zone,
                        meta("sleep-${sl.start}"), if (sl.nap) "Nap" else null, null, stages,
                    ),
                )
            }
        }
        // What came from another app's file isn't the band's to report.
        val workouts = store.workoutsIn(from, to).filter { !it.fromFile }
        var shared = emptyList<HealthStore.Workout>()
        if (can(ExerciseSessionRecord::class)) {
            val others = othersWorkouts(from, to)
            if (others != null) shared = workouts.filter { w -> others.any { SessionOverlap.same(Span(w.start, w.end), it) } }
            val before = leftOut
            val after = before - workouts.map { it.start }.toSet() + shared.map { it.start }
            if (after != before) prefs.edit().putStringSet("skipped_starts", after.mapTo(HashSet()) { it.toString() }).apply()
            val routeOk = HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE in granted
            (workouts - shared.toSet()).forEach { w ->
                val zone = offset(w.tz)
                val end = w.end.coerceAtLeast(w.start + 1)
                // Health Connect refuses a route with a point before the start or at/after the end.
                val points = if (routeOk && Sports.hasRoute(w)) store.route(w.start).filter { it.time >= w.start && it.time < end } else emptyList()
                val route = points.takeIf { it.size >= 2 }?.let { pts ->
                    ExerciseRoute(
                        pts.map {
                            ExerciseRoute.Location(
                                Instant.ofEpochSecond(it.time), it.lat, it.lon,
                                it.accuracy?.let(Length::meters), null, it.alt?.let(Length::meters),
                            )
                        },
                    )
                }
                val sport = Sports.of(w)
                // One bad record must not sink the whole export.
                runCatching {
                    ExerciseSessionRecord(
                        Instant.ofEpochSecond(w.start), zone, Instant.ofEpochSecond(end), zone,
                        meta("workout-${w.start}"), sport.healthConnect, sport.name, null, emptyList(), emptyList(), route,
                    )
                }.onSuccess {
                    add("workout", it)
                    if (route != null) counts["route"] = (counts["route"] ?: 0) + 1
                }.onFailure { LogBook.w("Health Connect: skipped a workout", it) }
            }
        }
        if (can(Vo2MaxRecord::class)) {
            workouts.forEach { w ->
                val vo2 = w.vo2max ?: return@forEach
                add(
                    "VO₂ max",
                    Vo2MaxRecord(Instant.ofEpochSecond(w.end), offset(w.tz), meta("vo2-${w.start}"), vo2.toDouble(), Vo2MaxRecord.MEASUREMENT_METHOD_OTHER),
                )
            }
        }
        val seriesTypes = listOf(SpeedRecord::class, StepsCadenceRecord::class, CyclingPedalingCadenceRecord::class, ElevationGainedRecord::class)
        if (seriesTypes.any(::can)) {
            (workouts - shared.toSet()).forEach { w ->
                val zone = offset(w.tz)
                // One bad record must not sink the whole export.
                runCatching {
                    val samples = store.samples(w.start)
                    listOf(
                        "speed" to HealthConnectSeries.speed(w, zone, samples, ::meta),
                        "cadence" to HealthConnectSeries.cadence(w, zone, samples, ::meta),
                        "climb" to HealthConnectSeries.climb(w, zone, ::meta),
                    )
                }.onSuccess { made ->
                    made.forEach { (label, record) -> if (record != null && can(record::class)) add(label, record) }
                }.onFailure { LogBook.w("Health Connect: skipped a workout's readings", it) }
            }
        }
        if (can(RespiratoryRateRecord::class)) {
            // The night's average, timed like its HRV.
            (store.breathing(from, to) - store.hiddenBreathing(from, to).toSet()).forEach { b ->
                if (b.average > 0) add("breathing", RespiratoryRateRecord(Instant.ofEpochSecond(b.end), offset(b.tz), b.average, meta("breathing-${b.start}")))
            }
        }
        if (can(HeartRateVariabilityRmssdRecord::class)) {
            // One RMSSD per night, timed at the end of the sleep. Health Connect takes 1–200 ms.
            store.hrv(from, to).forEach { h ->
                if (h.rmssd !in 1.0..200.0) return@forEach
                add("HRV", HeartRateVariabilityRmssdRecord(Instant.ofEpochSecond(h.end), offset(h.tz), h.rmssd, meta("hrv-${h.start}")))
            }
        }
        val client = client()
        records.chunked(CHUNK).forEach { client.insertRecords(it) }
        // Sent before the other app's copy showed up.
        if (shared.isNotEmpty()) {
            withdraw(client, ExerciseSessionRecord::class, shared.map { "health-traxk-workout-${it.start}" })
            if (can(SpeedRecord::class)) withdraw(client, SpeedRecord::class, shared.map { "health-traxk-speed-${it.start}" })
            if (can(StepsCadenceRecord::class)) withdraw(client, StepsCadenceRecord::class, shared.map { "health-traxk-cadence-${it.start}" })
            withdraw(client, CyclingPedalingCadenceRecord::class, shared.map { "health-traxk-pedals-${it.start}" })
            if (can(ElevationGainedRecord::class)) withdraw(client, ElevationGainedRecord::class, shared.map { "health-traxk-climb-${it.start}" })
        }
        // Sleep the user hid is taken back from Health Connect; only this app's own records have these ids.
        if (can(SleepSessionRecord::class)) {
            withdraw(client, SleepSessionRecord::class, store.hiddenSleeps(from, to).map { "health-traxk-sleep-${it.start}" })
        }
        if (can(HeartRateVariabilityRmssdRecord::class)) {
            withdraw(client, HeartRateVariabilityRmssdRecord::class, store.hiddenHrv(from, to).map { "health-traxk-hrv-${it.start}" })
        }
        if (can(RespiratoryRateRecord::class)) {
            withdraw(client, RespiratoryRateRecord::class, store.hiddenBreathing(from, to).map { "health-traxk-breathing-${it.start}" })
        }
        return counts
    }

    /** One by one: a record that was never sent must not keep the others. */
    private suspend fun withdraw(client: HealthConnectClient, type: KClass<out Record>, ids: List<String>) = ids.forEach { id ->
        try {
            client.deleteRecords(type, recordIdsList = emptyList(), clientRecordIdsList = listOf(id))
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            LogBook.w("Health Connect: a record wasn't withdrawn (${failure.javaClass.simpleName})")
        }
    }

    /**
     * Sends one corrected sleep again, or takes it back if it was hidden. The normal export only looks at
     * recent days, so a correction to an old night would never get there. Does nothing with the export off.
     */
    internal suspend fun correctSleep(start: Long, end: Long) = exportLock.withLock {
        if (!enabled || availability() != Availability.AVAILABLE) return@withLock
        val writes = granted().intersect(
            setOf(
                HealthPermission.getWritePermission(SleepSessionRecord::class),
                HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class),
                HealthPermission.getWritePermission(RespiratoryRateRecord::class),
            ),
        )
        if (writes.isEmpty()) return@withLock
        try {
            write(writes, start, end + 1)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            LogBook.w("Health Connect: a corrected sleep wasn't sent (${failure.javaClass.simpleName})")
        }
    }

    private fun SleepStage.hc() = when (this) {
        SleepStage.AWAKE -> SleepSessionRecord.STAGE_TYPE_AWAKE
        SleepStage.LIGHT -> SleepSessionRecord.STAGE_TYPE_LIGHT
        SleepStage.DEEP -> SleepSessionRecord.STAGE_TYPE_DEEP
        SleepStage.REM -> SleepSessionRecord.STAGE_TYPE_REM
        SleepStage.SLEEPING -> SleepSessionRecord.STAGE_TYPE_SLEEPING
        SleepStage.OUT_OF_BED -> SleepSessionRecord.STAGE_TYPE_OUT_OF_BED
    }

    private fun offset(seconds: Int) = ZoneOffset.ofTotalSeconds(seconds.coerceIn(-18 * 3600, 18 * 3600))

    private fun currentOffset() = java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000

    companion object {
        private const val BUCKET = 900L
        private const val CHUNK = 1000

        /** How far back and how many of other apps' readings the history sheet shows. */
        private const val HISTORY_DAYS = 90L
        private const val HISTORY_ROWS = 100
        private val DEVICE = Device(Device.TYPE_FITNESS_BAND, "Xiaomi", "Smart Band 10")

        internal data class MetricSpec(val key: String, val permission: String, val readOnly: Boolean = false)

        internal val METRIC_SPECS: List<MetricSpec> = listOf(
            MetricSpec("steps", HealthPermission.getWritePermission(StepsRecord::class)),
            MetricSpec("distance", HealthPermission.getWritePermission(DistanceRecord::class)),
            MetricSpec("active kcal", HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class)),
            MetricSpec("total kcal", HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class)),
            MetricSpec("heart rate", HealthPermission.getWritePermission(HeartRateRecord::class)),
            MetricSpec("resting HR", HealthPermission.getWritePermission(RestingHeartRateRecord::class)),
            MetricSpec("SpO2", HealthPermission.getWritePermission(OxygenSaturationRecord::class)),
            MetricSpec("sleep", HealthPermission.getWritePermission(SleepSessionRecord::class)),
            MetricSpec("workout", HealthPermission.getWritePermission(ExerciseSessionRecord::class)),
            MetricSpec("route", HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE),
            MetricSpec("VO₂ max", HealthPermission.getWritePermission(Vo2MaxRecord::class)),
            MetricSpec("HRV", HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class)),
            MetricSpec("speed", HealthPermission.getWritePermission(SpeedRecord::class)),
            MetricSpec("cadence", HealthPermission.getWritePermission(StepsCadenceRecord::class)),
            MetricSpec("climb", HealthPermission.getWritePermission(ElevationGainedRecord::class)),
            MetricSpec("breathing", HealthPermission.getWritePermission(RespiratoryRateRecord::class)),
            MetricSpec("weight", HealthPermission.getReadPermission(WeightRecord::class), readOnly = true),
            MetricSpec("pressure", HealthPermission.getReadPermission(BloodPressureRecord::class), readOnly = true),
        )

        private val WRITE_PERMISSIONS: Set<String> = METRIC_SPECS.filterNot { it.readOnly }.mapTo(linkedSetOf()) { it.permission }
        val PERMISSIONS: Set<String> = METRIC_SPECS.mapTo(linkedSetOf()) { it.permission }

        fun permissionContract() = PermissionController.createRequestPermissionResultContract()

        /** Health Connect is built into Android 14+; older phones need the app from the Play Store. */
        val builtIn: Boolean get() = Build.VERSION.SDK_INT >= 34
    }
}

internal fun localizedHealthExport(context: Context, result: String): String = when {
    result.startsWith("Failed:") -> context.getString(R.string.traxk_hc_failed)
    result.startsWith("Exported ") -> context.getString(R.string.traxk_hc_sent)
    result == "Nothing to export" -> context.getString(R.string.traxk_hc_no_records)
    result == "No Health Connect write permissions" -> context.getString(R.string.traxk_hc_permissions)
    result == "Health Connect isn't available" -> context.getString(R.string.h_hc_missing)
    else -> context.getString(R.string.traxk_hc_waiting)
}
