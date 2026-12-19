package club.touchtech.openmemeband.health

import android.content.Context
import android.os.Build
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import club.touchtech.openmemeband.protocol.activity.HealthExportWindow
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
import java.time.Instant
import java.time.ZoneOffset
import kotlin.reflect.KClass
import org.json.JSONObject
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
        val sentByPermission: Map<String, Int> = emptyMap(),
    )
    data class ExternalWeight(val kilograms: Double, val time: Instant, val sourcePackage: String)
    data class ExternalPressure(val systolic: Double, val diastolic: Double, val time: Instant, val sourcePackage: String)
    data class ExternalVitals(val weight: ExternalWeight? = null, val pressure: ExternalPressure? = null)

    private val prefs = context.getSharedPreferences("health_connect", Context.MODE_PRIVATE)
    private val _status = MutableStateFlow(
        Status(prefs.getLong("last", 0L).takeIf { it > 0 }, prefs.getString("result", null), sentByPermission = lastCounts()),
    )
    val status: StateFlow<Status> = _status.asStateFlow()
    private val exportLock = Mutex()

    suspend fun latestVitals(): ExternalVitals {
        if (!enabled) return ExternalVitals()
        val permissions = granted()
        val now = Instant.now()
        return ExternalVitals(
            weight = latest(WeightRecord::class, permissions, now)?.let {
                ExternalWeight(it.weight.inKilograms, it.time, it.metadata.dataOrigin.packageName)
            },
            pressure = latest(BloodPressureRecord::class, permissions, now)?.let {
                ExternalPressure(it.systolic.inMillimetersOfMercury, it.diastolic.inMillimetersOfMercury, it.time,
                    it.metadata.dataOrigin.packageName)
            },
        )
    }

    private suspend fun <T : Record> latest(type: KClass<T>, permissions: Set<String>, now: Instant): T? {
        if (HealthPermission.getReadPermission(type) !in permissions) return null
        return try {
            client().readRecords(
                ReadRecordsRequest(
                    recordType = type,
                    timeRangeFilter = TimeRangeFilter.between(now.minusSeconds(30L * 86_400), now),
                    ascendingOrder = false,
                    pageSize = 1,
                ),
            ).records.firstOrNull()
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            null
        }
    }

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) = prefs.edit().putBoolean("enabled", value).apply()

    fun availability(): Availability = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> Availability.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Availability.NEEDS_UPDATE
        else -> Availability.UNAVAILABLE
    }

    private fun client() = HealthConnectClient.getOrCreate(context)

    suspend fun granted(): Set<String> = if (availability() == Availability.AVAILABLE) {
        try {
            client().permissionController.getGrantedPermissions()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptySet()
        }
    } else {
        emptySet()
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

    /** Replays a single writable category without advancing the automatic queue or its watermark. */
    internal suspend fun exportCategory(permission: String): String = exportLock.withLock {
        if (availability() != Availability.AVAILABLE) return@withLock "Health Connect isn't available"
        val granted = granted()
        if (permission !in granted || permission !in WRITE_PERMISSIONS || permission == HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE) {
            return@withLock "No Health Connect write permissions"
        }
        val writes = if (permission == HealthPermission.getWritePermission(ExerciseSessionRecord::class) &&
            HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE in granted
        ) setOf(permission, HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE) else setOf(permission)
        _status.value = _status.value.copy(running = true)
        try {
            val now = System.currentTimeMillis() / 1000
            val counts = writeRanges(writes, HealthExportWindow.ranges(store.earliest() ?: now, now, emptyList()), sequence = 0L)
            val receipts = lastCounts() + writes.associateWith { counts[it] ?: 0 }
            prefs.edit().putString("sent_counts", JSONObject(receipts).toString()).apply()
            _status.value = _status.value.copy(sentByPermission = receipts)
            if (counts.isEmpty()) "Nothing to export" else "Exported ${counts.values.sum()} entries"
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            LogBook.w("Health Connect category export failed", failure)
            "Failed: ${failure.javaClass.simpleName}"
        } finally {
            _status.value = _status.value.copy(running = false)
        }
    }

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

    private suspend fun writeRanges(writes: Set<String>, ranges: List<LongRange>, sequence: Long): Map<String, Int> {
        val total = linkedMapOf<String, Int>()
        for (range in ranges) {
            write(writes, range.first, range.last + 1).forEach { (kind, count) ->
                total[kind] = (total[kind] ?: 0) + count
            }
        }
        // A file parsed mid-export has a higher sequence, even if it replaces the same file ID.
        store.acknowledgeHealthExport(sequence)
        return total
    }

    private fun reportIssue(issue: Issue, message: String): String {
        _status.value = _status.value.copy(issue = issue, lastResult = message, running = false)
        return message
    }

    private suspend fun finishExport(watermark: Long, writes: Set<String>, write: suspend () -> Map<String, Int>): String {
        try {
            val counts = write()
            val result = if (counts.isEmpty()) "Nothing to export" else "Exported ${counts.values.sum()} entries"
            val byPermission = writes.associateWith { counts[it] ?: 0 }
            prefs.edit().putLong("last", watermark).putString("result", result).putStringSet("last_writes", writes)
                .putString("sent_counts", JSONObject(byPermission).toString()).apply()
            _status.value = Status(watermark, result, sentByPermission = byPermission)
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

    private fun lastCounts(): Map<String, Int> {
        val raw = prefs.getString("sent_counts", null) ?: return emptyMap()
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        return json.keys().asSequence().filter { it in WRITE_PERMISSIONS }.associateWith { json.optInt(it) }
    }

    private suspend fun write(granted: Set<String>, from: Long, to: Long): Map<String, Int> {
        val version = System.currentTimeMillis()
        fun meta(id: String) = Metadata.autoRecorded(DEVICE, "health-traxk-$id", version)
        fun can(kind: kotlin.reflect.KClass<out Record>) = HealthPermission.getWritePermission(kind) in granted
        val records = ArrayList<Record>()
        val counts = linkedMapOf<String, Int>()
        fun count(permission: String) {
            counts[permission] = (counts[permission] ?: 0) + 1
        }
        fun add(r: Record) {
            records += r
            count(HealthPermission.getWritePermission(r::class))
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
            if (steps > 0 && can(StepsRecord::class)) add(StepsRecord(s, zone, e, zone, steps.toLong(), meta("steps-$start")))
            if (dist > 0 && can(DistanceRecord::class)) add(DistanceRecord(s, zone, e, zone, Length.meters(dist.toDouble()), meta("dist-$start")))
            if (kcal > 0 && can(ActiveCaloriesBurnedRecord::class)) {
                add(ActiveCaloriesBurnedRecord(s, zone, e, zone, Energy.kilocalories(kcal.toDouble()), meta("kcal-$start")))
            }
            if (totalKcal > 0 && can(TotalCaloriesBurnedRecord::class)) {
                add(TotalCaloriesBurnedRecord(s, zone, e, zone, Energy.kilocalories(totalKcal.toDouble()), meta("total-kcal-$start")))
            }
        }
        if (can(HeartRateRecord::class)) {
            minutes.filter { it.hr != null }.groupBy { it.time / 3600 * 3600 }.forEach { (hour, mins) ->
                val zone = offset(mins.first().tz)
                val samples = mins.map { HeartRateRecord.Sample(Instant.ofEpochSecond(it.time), it.hr!!.toLong()) }
                add(HeartRateRecord(Instant.ofEpochSecond(hour), zone, Instant.ofEpochSecond(mins.last().time + 1), zone, samples, meta("hr-$hour")))
            }
        }
        if (can(OxygenSaturationRecord::class)) {
            minutes.filter { it.spo2 != null }.forEach {
                add(OxygenSaturationRecord(Instant.ofEpochSecond(it.time), offset(it.tz), Percentage(it.spo2!!.toDouble()), meta("spo2-${it.time}")))
            }
        }
        val manualZone = minutes.lastOrNull()?.tz
        store.manual(from, to).forEach { m ->
            val at = Instant.ofEpochSecond(m.time)
            val zone = offset(manualZone ?: currentOffset())
            when (m.kind) {
                ManualKind.HEART_RATE -> if (can(HeartRateRecord::class)) {
                    add(HeartRateRecord(at, zone, at.plusSeconds(1), zone, listOf(HeartRateRecord.Sample(at, m.value.toLong())), meta("hrm-${m.time}")))
                }
                ManualKind.SPO2 -> if (can(OxygenSaturationRecord::class)) {
                    add(OxygenSaturationRecord(at, zone, Percentage(m.value.toDouble()), meta("spo2m-${m.time}")))
                }
                else -> Unit
            }
        }
        if (can(RestingHeartRateRecord::class)) {
            var day = from / 86_400 * 86_400 - 86_400
            while (day < to) {
                store.summary(day, day + 86_400)?.let { s ->
                    s.restingHr?.let { add(RestingHeartRateRecord(Instant.ofEpochSecond(s.time), offset(s.tz), it.toLong(), meta("rhr-${s.time}"))) }
                }
                day += 86_400
            }
        }
        if (can(SleepSessionRecord::class)) {
            store.sleeps(from, to).forEach { sl ->
                val zone = offset(sl.tz)
                val stages = boundedSleepStages(sl.start, sl.end, store.stages(sl.start).map {
                    SleepSegment(it.start, it.end, it.stage)
                }).map {
                    SleepSessionRecord.Stage(Instant.ofEpochSecond(it.start), Instant.ofEpochSecond(it.end), it.stage.hc())
                }
                add(
                    SleepSessionRecord(
                        Instant.ofEpochSecond(sl.start), zone, Instant.ofEpochSecond(sl.end), zone,
                        meta("sleep-${sl.start}"), if (sl.nap) "Nap" else null, null, stages,
                    ),
                )
            }
        }
        val workouts = store.workouts().filter { it.end > from && it.start < to }
        if (can(ExerciseSessionRecord::class)) {
            val routeOk = HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE in granted
            workouts.forEach { w ->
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
                    add(it)
                    if (route != null) count(HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE)
                }.onFailure { LogBook.w("Health Connect: skipped a workout", it) }
            }
        }
        if (can(Vo2MaxRecord::class)) {
            workouts.forEach { w ->
                val vo2 = w.vo2max ?: return@forEach
                add(
                    Vo2MaxRecord(Instant.ofEpochSecond(w.end), offset(w.tz), meta("vo2-${w.start}"), vo2.toDouble(), Vo2MaxRecord.MEASUREMENT_METHOD_OTHER),
                )
            }
        }
        if (can(HeartRateVariabilityRmssdRecord::class)) {
            // One RMSSD per night, timed at the end of the sleep. Health Connect takes 1–200 ms.
            store.hrv(from, to).forEach { h ->
                if (h.rmssd !in 1.0..200.0) return@forEach
                add(HeartRateVariabilityRmssdRecord(Instant.ofEpochSecond(h.end), offset(h.tz), h.rmssd, meta("hrv-${h.start}")))
            }
        }
        val client = client()
        records.chunked(CHUNK).forEach { client.insertRecords(it) }
        return counts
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
        private val DEVICE = Device(Device.TYPE_FITNESS_BAND, "Xiaomi", "Smart Band 10")

        private fun write(type: KClass<out Record>, @StringRes title: Int) =
            Access(HealthPermission.getWritePermission(type), title, read = false)

        private fun read(type: KClass<out Record>, @StringRes title: Int) =
            Access(HealthPermission.getReadPermission(type), title, read = true)

        internal val ACCESS = listOf(
            write(StepsRecord::class, R.string.h_steps),
            write(DistanceRecord::class, R.string.h_distance),
            write(ActiveCaloriesBurnedRecord::class, R.string.traxk_hc_active_calories),
            write(TotalCaloriesBurnedRecord::class, R.string.traxk_hc_total_calories),
            write(HeartRateRecord::class, R.string.h_heart_rate),
            write(RestingHeartRateRecord::class, R.string.traxk_hc_resting_hr),
            write(OxygenSaturationRecord::class, R.string.traxk_hc_spo2),
            write(SleepSessionRecord::class, R.string.sleep_title),
            write(ExerciseSessionRecord::class, R.string.h_workouts),
            Access(HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE, R.string.traxk_hc_exercise_route, read = false, standaloneExport = false),
            write(Vo2MaxRecord::class, R.string.trends_vo2),
            write(HeartRateVariabilityRmssdRecord::class, R.string.sleep_hrv),
            read(WeightRecord::class, R.string.traxk_weight),
            read(BloodPressureRecord::class, R.string.traxk_pressure),
        )
        private val WRITE_PERMISSIONS = ACCESS.filterNot { it.read }.mapTo(mutableSetOf()) { it.permission }
        val PERMISSIONS: Set<String> = ACCESS.mapTo(mutableSetOf()) { it.permission }

        fun permissionContract() = PermissionController.createRequestPermissionResultContract()

        /** Health Connect is built into Android 14+; older phones need the app from the Play Store. */
        val builtIn: Boolean get() = Build.VERSION.SDK_INT >= 34
    }

    internal data class Access(val permission: String, @StringRes val title: Int, val read: Boolean, val standaloneExport: Boolean = !read)
}

internal fun localizedHealthExport(context: Context, result: String): String = when {
    result.startsWith("Failed:") -> context.getString(R.string.traxk_hc_failed)
    result.startsWith("Exported ") -> context.getString(R.string.traxk_hc_sent)
    result == "Nothing to export" -> context.getString(R.string.traxk_hc_no_records)
    result == "No Health Connect write permissions" -> context.getString(R.string.traxk_hc_permissions)
    result == "Health Connect isn't available" -> context.getString(R.string.h_hc_missing)
    else -> context.getString(R.string.traxk_hc_waiting)
}
