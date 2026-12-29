package club.touchtech.openmemeband.health

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteException
import android.os.Build
import club.touchtech.openmemeband.R
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ActivityIntensityRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PlannedExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import club.touchtech.openmemeband.protocol.activity.FeltEffort
import club.touchtech.openmemeband.protocol.activity.HealthExportWindow
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.data.SessionOverlap
import club.touchtech.openmemeband.protocol.data.Span
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Percentage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.TrainingPlan
import club.touchtech.openmemeband.protocol.omron.OmronModel
import kotlin.math.abs
import kotlin.reflect.KClass
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TreeSet
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Writes synced band data, what the person's own scale and monitor measured and what the user noted to Health
 * Connect ([HealthConnectMirror] reads). Every record has a stable client ID, so exporting the same period again
 * replaces rather than duplicates.
 * Steps, distance and active calories go in as quarters of an hour cut where a workout begins and ends
 * ([HealthConnectHours]), none over another, so Health Connect never counts anything twice.
 */
class HealthConnectExport internal constructor(
    private val context: Context,
    private val store: HealthStore,
    private val access: HealthConnectAccess = HealthConnectAccess(context),
    /** The profile's highest heart rate, for the activity intensity. */
    private val maxHeartRate: () -> Int? = { null },
) {
    enum class Availability { AVAILABLE, NEEDS_UPDATE, UNAVAILABLE }
    enum class Issue { PROVIDER_UNAVAILABLE, NO_WRITE_PERMISSION }
    internal enum class AutomaticResult { EXPORTED, SKIPPED, RETRY }

    data class Status(
        val lastExportMillis: Long? = null,
        val lastResult: String? = null,
        val running: Boolean = false,
        val issue: Issue? = null,
    ) {
        /** Whether the last try ended in an error: some of what it should have sent may be missing there. */
        val failed: Boolean get() = lastResult?.startsWith("Failed:") == true
    }

    /**
     * The history on its way, all of it or [only] one kind: what the user noted, which is little and goes at once, and then the time from [from] to [to],
     * two weeks after two weeks. What is before [next] is there; null is before the notes went. [sent] is how many of each kind went so far, and [failed]
     * whether the last try did.
     */
    data class History(
        val from: Long,
        val to: Long,
        val next: Long? = null,
        val sent: Map<String, Int> = emptyMap(),
        val failed: Boolean = false,
        val only: String? = null,
    ) {
        /** How much of the time is there, from 0 to 1. */
        val done: Float get() = if (next == null || to <= from) 0f else ((next - from).toFloat() / (to - from)).coerceIn(0f, 1f)

        /** The time still to go, piece by piece. */
        internal val left: List<LongRange> get() = next?.takeIf { it < to }?.let { HealthExportWindow.ranges(it, to, emptyList()) }.orEmpty()

        fun covers(kind: String) = only == null || only == kind

        /** Whether everything counts as sent after the next piece. */
        internal val ends: Boolean get() = only == null && next != null && left.size <= 1

        internal fun after(next: Long, counts: Map<String, Int>) =
            copy(next = next, sent = (sent.keys + counts.keys).associateWith { (sent[it] ?: 0) + (counts[it] ?: 0) }, failed = false)

        internal fun toJson(): String =
            JSONObject().put("from", from).put("to", to).put("next", next).put("sent", JSONObject(sent)).put("failed", failed).put("only", only).toString()

        internal companion object {
            fun of(json: String): History? = try {
                val o = JSONObject(json)
                val sent = o.getJSONObject("sent")
                History(
                    o.getLong("from"), o.getLong("to"), if (o.has("next")) o.getLong("next") else null,
                    sent.keys().asSequence().associateWith(sent::getInt), o.getBoolean("failed"), if (o.has("only")) o.getString("only") else null,
                ).takeIf { it.only == null || METRIC_SPECS.any { spec -> spec.key == it.only } }
            } catch (_: JSONException) {
                null
            }
        }
    }

    data class MetricStatus(
        val key: String,
        val permission: String,
        val lastExportMillis: Long?,
        val lastCount: Int?,
        /** How many of them stayed here because another app has them. */
        val held: Int = 0,
    )

    private val prefs = context.getSharedPreferences("health_connect", Context.MODE_PRIVATE)
    private val _status = MutableStateFlow(lastStatus())
    val status: StateFlow<Status> = _status.asStateFlow()
    private val _history = MutableStateFlow(prefs.getString("history", null)?.let(History::of))

    /** Null unless a history was asked for and isn't all there yet. Apart from [status], which would change with each piece of it. */
    val history: StateFlow<History?> = _history.asStateFlow()
    private val _historySent = MutableSharedFlow<History>(extraBufferCapacity = 1)

    /** Each history once all of it is there. */
    val historySent: SharedFlow<History> = _historySent.asSharedFlow()
    private val exportLock = Mutex()

    /** What the last export left. A backup carries it to another phone, whose Health Connect has nothing yet: there it goes. */
    private fun lastStatus(): Status {
        val left = prefs.all.keys.filter { it in LAST_EXPORT || it.startsWith("type_at_") || it.startsWith("type_count_") || it.startsWith("type_held_") }
        if (left.isNotEmpty() && prefs.getString("last_install", null) != access.installation) {
            prefs.edit().apply { left.forEach(::remove) }.apply()
            return Status()
        }
        return Status(prefs.getLong("last", 0L).takeIf { it > 0 }, prefs.getString("result", null))
    }

    /** How many of each kind went, and when: both of the last export that had any, since none this time doesn't mean none there. */
    private fun SharedPreferences.Editor.putReceipts(writes: Set<String>, counts: Map<String, Int>, at: Long) = apply {
        METRIC_SPECS.filter { it.permission in writes }.forEach { spec ->
            val sent = counts[spec.key]?.takeIf { it > 0 } ?: return@forEach
            putInt("type_count_${spec.key}", sent)
            putLong("type_at_${spec.key}", at)
        }
        putString("last_install", access.installation)
    }

    fun typeStatuses(): List<MetricStatus> = METRIC_SPECS.filter { access.has(it.feature) }.map { spec ->
        val at = prefs.getLong("type_at_${spec.key}", 0L).takeIf { it > 0L }
        val count = if (prefs.contains("type_count_${spec.key}")) prefs.getInt("type_count_${spec.key}", 0) else null
        MetricStatus(spec.key, spec.permission, at, count, prefs.getInt("type_held_${spec.key}", 0))
    }

    /** The newest blood pressure of these days: by the own monitor or, while this is on, by another app, from the copy [HealthConnectMirror] keeps. */
    internal fun latestPressure(): ExternalRow? {
        val now = Instant.now().epochSecond
        return store.measured("pressure", now - RECENT_DAYS * 86_400, measuredUntil(now), limit = 1, others = enabled).firstOrNull()
    }

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) = prefs.edit().putBoolean("enabled", value).apply()

    /**
     * Leave out a workout, a night or a measurement of an own device that another app already wrote to Health Connect
     * (item 067). On unless the user turned it off, though it takes the permission to read those to have any effect.
     */
    var skipShared: Boolean
        get() = prefs.getBoolean("skip_shared_workouts", true)
        set(value) = prefs.edit().putBoolean("skip_shared_workouts", value).apply()

    /** Starts of the workouts left out because another app has them. */
    val leftOut: Set<Long> get() = prefs.getStringSet("skipped_starts", emptySet()).orEmpty().mapNotNullTo(HashSet()) { it.toLongOrNull() }

    /** Whether what other apps have of [type] is to be left out, and may be read. */
    private suspend fun looksAtOthers(type: KClass<out Record>) = skipShared && HealthPermission.getReadPermission(type) in granted()

    /**
     * What [keep] takes from each record of [type] that other apps wrote around [from]..[to]. Null when that can't be read, as with the app closed, the
     * band's service off and no permission for it. What nobody could ask about goes, because a missing record is worse than a repeated one, unless it can
     * wait: then [sure] has this fail.
     */
    private suspend fun <T : Record, K : Any> others(type: KClass<T>, from: Long, to: Long, sure: Boolean, keep: (T) -> K?): List<K>? {
        if (!looksAtOthers(type)) return null
        return try {
            HealthConnectSources.readAll(client(), type, from - 86_400, to + 86_400) { if (it.metadata.dataOrigin.packageName == context.packageName) null else keep(it) }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            LogBook.w("Health Connect: what other apps have of ${type.simpleName} couldn't be read (${failure.javaClass.simpleName})")
            if (sure) throw failure
            null
        }
    }

    private suspend fun othersWorkouts(from: Long, to: Long, sure: Boolean): List<Span>? =
        others(ExerciseSessionRecord::class, from, to, sure) { Span(it.startTime.epochSecond, it.endTime.epochSecond) }

    /**
     * Nights another app has and this one never sent. Whoever was there first stays: two apps holding back for
     * each other would leave none. Our own records come in the same answer, so it tells which ones are there.
     * Without an answer the last one holds, or with [sure] this fails.
     */
    private suspend fun othersNights(nights: List<HealthStore.Sleep>, sure: Boolean): Set<Long> {
        if (nights.isEmpty() || !looksAtOthers(SleepSessionRecord::class)) return emptySet()
        val before = prefs.getStringSet("skipped_nights", emptySet()).orEmpty()
        return try {
            val there = HealthConnectSources.readAll(client(), SleepSessionRecord::class, nights.minOf { it.recordedStart } - 86_400, nights.maxOf { it.recordedEnd } + 86_400) { it }
            val (ours, others) = there.partition { it.metadata.dataOrigin.packageName == context.packageName }
            // The band can send a night again with another start: it is still the night this app sent first.
            val sent = ours.mapNotNull { r -> HealthConnectReplaced.start(r, "sleep")?.let { Span(it, r.endTime.epochSecond) } }
            val spans = others.map { Span(it.startTime.epochSecond, it.endTime.epochSecond) }
            fun isSent(n: Span) = sent.any { it.start == n.start || HealthConnectReplaced.sameSleep(it, n) }
            val theirs = nights.map { Span(it.recordedStart, it.recordedEnd) }.filter { n -> !isSent(n) && spans.any { SessionOverlap.same(n, it) } }
                .mapTo(HashSet()) { it.start }
            // However old: an export comes back to a night that is corrected, or whose file is late.
            val after = before - nights.map { "${it.recordedStart}" }.toSet() + theirs.map { "$it" }
            if (after != before) prefs.edit().putStringSet("skipped_nights", after).apply()
            theirs
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            LogBook.w("Health Connect: other apps' nights couldn't be read (${failure.javaClass.simpleName})")
            if (sure) throw failure
            nights.map { it.recordedStart }.filterTo(HashSet()) { "$it" in before }
        }
    }

    /** The starts of this app's workouts that Health Connect has from [from] to [to]. For one of them ask a day to each side: it may leave out what ends later. */
    private suspend fun workoutsThere(from: Long, to: Long): Set<Long> =
        HealthConnectSources.readAll(client(), ExerciseSessionRecord::class, from, to, context.packageName) { HealthConnectReplaced.start(it, "workout") }.toHashSet()

    /** Whether Health Connect has [w]: it is asked, because one can be left out, refused or deleted there. What it doesn't answer isn't said to be there. */
    suspend fun holds(w: HealthStore.Workout): Boolean {
        if (w.fromFile || !enabled || availability() != Availability.AVAILABLE) return false
        return try {
            w.start in workoutsThere(w.start - 86_400, w.end + 86_400)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            LogBook.w("Health Connect: couldn't be asked about a workout (${failure.javaClass.simpleName})")
            false
        }
    }

    fun availability(): Availability = access.availability()

    private fun client() = access.clientInTurn()

    suspend fun granted(): Set<String> = grantedOrNull().orEmpty()

    /** What the user allowed, or null when Health Connect can't say right now, which isn't the same as nothing. */
    suspend fun grantedOrNull(): Set<String>? = access.grantedOrNull()

    /**
     * What may be written now. Android can grant a type its Health Connect doesn't take yet, and one record of it
     * would fail the whole export.
     */
    private suspend fun writable(granted: Set<String>? = null): Set<String> {
        val allowed = granted ?: granted()
        return METRIC_SPECS.filter { it.permission in allowed && access.has(it.feature) }.mapTo(linkedSetOf()) { it.permission }
    }

    /** What to ask for on this phone: older versions of Health Connect don't know every type. */
    fun wanted(): Set<String> = buildSet {
        METRIC_SPECS.filter { access.has(it.feature) }.mapTo(this) { it.permission }
        ExternalKinds.ALL.filter { access.has(it.feature) }.mapTo(this) { it.permission }
        if (access.has(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
        if (access.has(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY)) add(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY)
    }

    /**
     * What waits to be sent. In earlier versions a workout confirmed or recorded on the phone, and a night that was corrected or hidden, didn't wait
     * like the band's files, and one of days ago stayed behind: once, all of those do.
     */
    private fun pending(): HealthStore.PendingHealthExport {
        if (!prefs.getBoolean("own_workouts_queued", false)) {
            store.queueWorkoutsExport(HealthStore.CONFIRMED_FILE, HealthStore.PHONE_FILE)
            prefs.edit().putBoolean("own_workouts_queued", true).apply()
        }
        if (!prefs.getBoolean("corrected_nights_queued", false)) {
            (SleepAdjustmentsStore.all(context).keys + SleepMarksStore.all(context).map { it.start }).forEach(store::queueDayExport)
            prefs.edit().putBoolean("corrected_nights_queued", true).apply()
        }
        return store.pendingHealthExport()
    }

    /** What the last export could write. Nothing, when it still held back what others have and this one must not, or the other way round. */
    private fun lastWrites(skipping: Boolean): Set<String> =
        if (prefs.getBoolean("last_skip_shared", true) != skipping) emptySet() else prefs.getStringSet("last_writes", emptySet()).orEmpty()

    /** What was deleted here and is to go there too: of the sleep or the workouts, by [kind], that began from [from] to [to], the records of these [writes]. */
    private data class Erased(val kind: RecordKind, val from: Long, val to: Long, val writes: Set<String>) {
        fun toJson(): JSONObject = JSONObject().put("kind", kind.name).put("from", from).put("to", to).put("writes", JSONArray(writes))
    }

    /** While a deletion goes on here, nobody can tell what is gone. */
    @Volatile
    private var erasing = false

    private fun erased(): List<Erased> = try {
        JSONArray(prefs.getString("erased", null) ?: "[]").let { all ->
            List(all.length()) { index ->
                val one = all.getJSONObject(index)
                val writes = one.getJSONArray("writes")
                Erased(RecordKind.valueOf(one.getString("kind")), one.getLong("from"), one.getLong("to"), List(writes.length(), writes::getString).toSet())
            }
        }
    } catch (_: JSONException) {
        emptyList()
    }

    /** Asked to be on the disk before anything is deleted here: closed in between, the app would never know what else has to go. */
    @SuppressLint("ApplySharedPref")
    @Synchronized
    private fun noteErased(change: (List<Erased>) -> List<Erased>) {
        val left = change(erased())
        prefs.edit().apply { if (left.isEmpty()) remove("erased") else putString("erased", JSONArray(left.map { it.toJson() }).toString()) }
            .putString("last_install", access.installation).commit()
    }

    /** Runs [delete], which deletes here the [kind] of records that began in [time], and has the next export take back what was sent of them, however long that takes. */
    internal fun <T> eraseThere(kind: RecordKind, time: LongRange, delete: () -> T): T {
        erasing = true
        val asked = Erased(kind, time.first, time.last, if (kind == RecordKind.SLEEP) SLEEP_WRITES else ERASED_WORKOUT_WRITES)
        return try {
            noteErased { it + asked }
            delete()
        } catch (e: SQLiteException) {
            // Nothing went here, as on a full phone, so nothing goes there.
            noteErased { it - asked }
            throw e
        } finally {
            erasing = false
        }
    }

    /**
     * Takes back what was deleted here. What is there is found by its name, which carries its start, so also what left this phone long ago goes; what
     * is stored here stays, as when it was imported again. False when some of it is still to go.
     */
    private suspend fun withdrawErased(writes: Set<String>): Boolean {
        val asked = erased()
        if (asked.isEmpty()) return true
        if (erasing) return false
        return try {
            // One after the other, also when one of them couldn't go.
            asked.map { allowed(it, writes) }.map { if (it == null) true else if (it.kind == RecordKind.SLEEP) withdrawErasedSleep(it) else withdrawErasedWorkouts(it) }.all { it }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            LogBook.w("Health Connect: what was deleted here is still there (${failure.javaClass.simpleName})")
            false
        }
    }

    /**
     * What of [asked] can go now. Without the permission for a kind nothing of it can be deleted there: that is noted by itself, and waits for the
     * permission. The workouts wait whole for their own, for it is by them that the rest is found.
     */
    private fun allowed(asked: Erased, writes: Set<String>): Erased? {
        val workout = HealthPermission.getWritePermission(ExerciseSessionRecord::class)
        val now = asked.writes.intersect(writes)
        if (now.isEmpty() || (workout in asked.writes && workout !in now)) return null
        if (now == asked.writes) return asked
        val going = asked.copy(writes = now)
        noteErased { all -> all.flatMap { if (it == asked) listOf(going, it.copy(writes = it.writes - now)) else listOf(it) } }
        return going
    }

    private suspend fun withdrawErasedSleep(asked: Erased): Boolean {
        val deleted = deletedSleeps(store.readableDatabase)
        val from = (asked.from - 2 * 86_400).coerceAtLeast(0)
        val to = asked.to + 2 * 86_400
        suspend fun <T : Record> erase(type: KClass<T>, part: String, stored: Collection<Long>, end: (T) -> Long): Boolean {
            if (!can(asked.writes, type)) return true
            val gone = HealthConnectSources.readAll(client(), type, from, to, context.packageName) { record ->
                HealthConnectReplaced.start(record, part)?.takeIf { start ->
                    // The night's figures are named after the session they were worked out for, which can begin a little off the one shown.
                    start !in stored && (start in asked.from..asked.to || deleted.any { it.overlaps(start, end(record)) })
                }
            }
            return withdraw(client(), type, gone.map { "health-traxk-$part-$it" }).size == gone.size
        }
        val done = listOf(
            erase(SleepSessionRecord::class, "sleep", store.sleeps(from, to).mapTo(HashSet()) { it.recordedStart }) { it.endTime.epochSecond },
            erase(HeartRateVariabilityRmssdRecord::class, "hrv", store.hrv(from, to).mapTo(HashSet()) { it.start }) { it.time.epochSecond },
            erase(RespiratoryRateRecord::class, "breathing", store.breathing(from, to).mapTo(HashSet()) { it.start }) { it.time.epochSecond },
        ).all { it }
        if (done) noteErased { it - asked }
        return done
    }

    /** The day's own steps, distance, calories and pulse were cut around each workout, so they are sent again without it. The newest first, some weeks at a time. */
    private suspend fun withdrawErasedWorkouts(asked: Erased): Boolean {
        val writes = asked.writes
        val stored = store.workoutsIn(asked.from, asked.to + 1).mapTo(HashSet()) { it.start }
        suspend fun <T : Record> there(type: KClass<T>, part: String) = HealthConnectSources.readAll(client(), type, asked.from, asked.to + 2 * 86_400, context.packageName) { record ->
            HealthConnectReplaced.start(record, part)?.takeIf { it in asked.from..asked.to && it !in stored }
        }
        val deleted = deletedWorkouts(store.readableDatabase).associateBy { it.start }
        // The VO₂ max is there by itself when another app has the workout. With the workouts already gone, what waited for its permission is found by its own name.
        val named = if (can(writes, ExerciseSessionRecord::class)) WORKOUT_PARTS.filterKeys { it == ExerciseSessionRecord::class || it == Vo2MaxRecord::class } else WORKOUT_PARTS
        val gone = named.filterKeys { can(writes, it) }.flatMapTo(TreeSet()) { (type, part) -> there(type, part) }
        if (!can(writes, ExerciseSessionRecord::class)) gone += deleted.keys.filter { it in asked.from..asked.to && it !in stored }
        // Up to the last of them, for a band whose clock ran ahead.
        val now = maxOf(System.currentTimeMillis() / 1000, gone.maxOrNull() ?: 0L)
        val amounts = writes.intersect(AMOUNT_WRITES)
        var left = asked
        for (range in HealthExportWindow.ranges(now, now, gone.toList()).asReversed()) {
            val some = gone.filter { it in range }
            if (some.isEmpty()) continue
            if (amounts.isNotEmpty()) {
                // What only the workout told of, for which the band has no minutes, has nothing to take its place. Nothing else would find it once the workout is gone.
                val own = amountsThere(HealthConnectHours.Amount.NAMES.keys.filter { can(amounts, it) }, range.first, range.last + 1) ?: return false
                val went = own.filter { there -> some.any { start -> deleted[start]?.let { it.start <= there.span.start && there.span.end <= it.end } == true } }
                    .groupBy({ it.type }, { it.id }).map { (type, ids) -> withdraw(client(), type, ids).size == ids.size }
                if (false in went) return false
                write(amounts, range.first, range.last + 1)
            }
            // Last, for it is by them that this is found again if it stops halfway. What stays there waits by itself.
            withdrawWorkouts(writes, some)
            val next = left.copy(to = range.first - 1)
            noteErased { all -> all.map { if (it == left) next else it } }
            left = next
        }
        noteErased { it - left }
        return true
    }

    internal suspend fun exportAutomatically(hasPending: Boolean): AutomaticResult = exportLock.withLock {
        if (!enabled) return@withLock AutomaticResult.SKIPPED
        val writes = writable()
        val clean = withdrawErased(writes)
        val pending = pending()
        if (!hasPending && pending.sequence == 0L && _status.value.issue == null &&
            writes.isNotEmpty() && lastWrites(skipShared).containsAll(writes)
        ) {
            return@withLock if (clean) AutomaticResult.SKIPPED else AutomaticResult.RETRY
        }
        val result = exportRecent(full = false, writes = writes, pending = pending)
        when {
            _status.value.issue != null -> AutomaticResult.SKIPPED
            result.startsWith("Failed:") || !clean -> AutomaticResult.RETRY
            else -> AutomaticResult.EXPORTED
        }
    }

    /** Exports everything since the last export (with a day of overlap), or the last 30 days the first time and when [full]. */
    suspend fun export(full: Boolean = false): String = exportLock.withLock {
        // Should this one fail, the next goes back as far.
        if (full) prefs.edit().remove("last_writes").apply()
        val writes = writable()
        withdrawErased(writes)
        exportRecent(full, writes, pending())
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
        val skipping = skipShared
        val from = HealthExportWindow.from(now, prefs.getLong("last", 0L) / 1000, writes, lastWrites(skipping), includeRecentHistory = full)
        // What was held back goes too, however long ago it was, once others having it is no reason.
        val released = if (!skipping && can(writes, ExerciseSessionRecord::class)) leftOut else emptySet()
        val ranges = HealthExportWindow.ranges(from, now, pending.fileTimes + released)
        return finishExport(now * 1000, writes, skipping) { writeRanges(writes, ranges, pending.sequence, force = full, since = if (full) 0L else from) }
    }

    /**
     * Everything the app holds is to go, or [only] one kind of it, also what the usual export doesn't go back to. Records carry stable ids, so what is
     * there already is updated, not doubled. It is written down, and [sendHistory] goes on from there after the app was closed. Asked again, it begins again.
     */
    internal fun askForHistory(only: String? = null) {
        val now = System.currentTimeMillis() / 1000
        // Of a kind that goes whole there is no time to go through after it, and before that of the others only the workouts and the VO₂ max have something to go whole.
        val whole = METRIC_SPECS.any { it.key == only && it.whole }
        val from = if (whole) now else store.earliest() ?: now
        noteHistory(History(from, now, next = from.takeUnless { whole || only == null || only == "workout" || only == VO2 }, only = only))
    }

    /** What went stays there. */
    internal fun dropHistory() = noteHistory(null)

    /** What is left of it waits for what is new, which couldn't go. */
    internal fun holdHistory() {
        _history.value?.let { moveHistory(it, it.copy(failed = true)) }
    }

    /** [more] is written down together with it. */
    @Synchronized
    private fun noteHistory(now: History?, more: SharedPreferences.Editor.() -> Unit = {}) {
        prefs.edit().putString("history", now?.toJson()).putString("last_install", access.installation).also(more).apply()
        _history.value = now
    }

    /** Notes how far it got since [before], unless it was stopped or asked for again meanwhile. */
    @Synchronized
    private fun moveHistory(before: History, now: History?, more: SharedPreferences.Editor.() -> Unit = {}): Boolean =
        (_history.value == before).also { if (it) noteHistory(now, more) }

    /** The permissions that a history of [only] one kind goes by, or one of everything, of those there [are]. */
    private fun writesOf(only: String?, are: Set<String>): Set<String> {
        if (only == null) return are
        val own = METRIC_SPECS.first { it.key == only }.permission
        // A workout takes its route along, and is taken back with all that was sent of it.
        val records = if (only == "workout") WORKOUT_PARTS.keys else MADE_OF[only].orEmpty()
        val with = records.map { HealthPermission.getWritePermission(it) } + listOfNotNull(HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE.takeIf { only == "workout" })
        return if (own in are) are.intersect(with.toSet() + own) else emptySet()
    }

    /** Sends the next piece of the [history]. False when it couldn't, and that piece is still to go. */
    internal suspend fun sendHistory(): Boolean = exportLock.withLock {
        val before = _history.value ?: return@withLock true
        try {
            val granted = grantedOrNull()
            val writes = writesOf(before.only, writable(granted.orEmpty()))
            if (writes.isEmpty()) {
                // One kind that may no longer go isn't waited for. Not hearing what may is another matter.
                val off = before.only != null && granted != null
                moveHistory(before, if (off) null else before.copy(failed = true))
                return@withLock off
            }
            correctBreathingOnce(writes)
            correctVariabilityOnce(writes)
            if (before.next == null) {
                // The plans are among them, and a workout can only point at one that is there.
                moveHistory(before, before.after(before.from, writeUserNotes(writes, force = true, since = 0L, sure = true, only = before.only)))
                return@withLock true
            }
            val now = System.currentTimeMillis()
            val left = before.left
            val notes = if (before.covers("workout") && can(writes, ExerciseSessionRecord::class)) workoutNotes() else WorkoutNotes()
            // Years of what another app has too wouldn't be taken back: no export goes back to it.
            val counts = left.firstOrNull()?.let {
                write(writes, it.first, it.last + 1, notes, force = true, sure = true, only = MADE_OF[before.only], follows = before.next > before.from)
            }.orEmpty()
            if (left.size > 1) {
                moveHistory(before, before.after(left[1].first, counts))
                return@withLock true
            }
            val all = before.after(before.to, counts)
            val result = describe(all.sent)
            val ended = moveHistory(before, null) {
                putReceipts(writes, all.sent, now)
                if (all.only == null) putLong("last", now).putString("result", result)
            }
            if (ended) {
                if (all.only == null) _status.value = Status(now, result)
                _historySent.tryEmit(all)
            }
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Only the kind of error: the message can carry the record.
            LogBook.w("Health Connect: the history stopped on its way (${error.javaClass.simpleName})")
            moveHistory(before, before.copy(failed = true))
            false
        }
    }

    private suspend fun writeRanges(writes: Set<String>, ranges: List<LongRange>, sequence: Long, force: Boolean, since: Long = 0L): Pair<String, Map<String, Int>> {
        val total = linkedMapOf<String, Int>()
        fun count(more: Map<String, Int>) = more.forEach { (kind, count) -> total[kind] = (total[kind] ?: 0) + count }
        correctBreathingOnce(writes)
        correctVariabilityOnce(writes)
        // Plans first: a workout can only point at one that is there.
        count(writeUserNotes(writes, force, since))
        val notes = if (can(writes, ExerciseSessionRecord::class)) workoutNotes() else WorkoutNotes()
        ranges.forEachIndexed { i, range ->
            count(write(writes, range.first, range.last + 1, notes, force, follows = ranges.getOrNull(i - 1)?.last == range.first - 1))
        }
        withdrawReplacedOnce(writes)
        withdrawTotalsOnce()
        cutAtWorkoutsOnce(writes, ranges)
        ranges.lastOrNull()?.let { recheckIntensityOnce(writes, it.last) }
        // A set, a plan or a number added later to a workout the export no longer goes back to.
        changedNotes(notes).filter { start -> ranges.none { start in it } }.forEach { start ->
            count(write(writes.intersect(EXERCISE_WRITES), start, start + 1, notes, force = false))
        }
        if (can(writes, ExerciseSessionRecord::class)) {
            rememberNotes(notes)
            // A suggestion undone, or one that gave way to what the phone recorded.
            withdrawWorkouts(writes, store.workoutsTakenBack(sequence))
        }
        // A file parsed mid-export has a higher sequence, even if it replaces the same file ID.
        store.acknowledgeHealthExport(sequence)
        return describe(total) to total
    }

    private fun reportIssue(issue: Issue, message: String): String {
        _status.value = _status.value.copy(issue = issue, lastResult = message, running = false)
        return message
    }

    /** [skipping] is what [skipShared] said before anything was sent: changed meanwhile, the next export looks again. */
    private suspend fun finishExport(watermark: Long, writes: Set<String>, skipping: Boolean, write: suspend () -> Pair<String, Map<String, Int>>): String {
        try {
            val (result, counts) = write()
            prefs.edit().putLong("last", watermark).putString("result", result).putStringSet("last_writes", writes)
                .putBoolean("last_skip_shared", skipping).putReceipts(writes, counts, watermark).apply()
            _status.value = Status(watermark, result)
            return result
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Only the kind of error: the message can carry the record.
            LogBook.w("Health Connect export failed (${error.javaClass.simpleName})")
            val result = "Failed: ${error.javaClass.simpleName}"
            prefs.edit().putString("result", result).putString("last_install", access.installation).apply()
            _status.value = _status.value.copy(lastResult = result)
            return result
        } finally {
            _status.value = _status.value.copy(running = false)
        }
    }

    private fun describe(counts: Map<String, Int>) =
        if (counts.isEmpty()) "Nothing to export" else "Exported " + counts.entries.joinToString { "${it.value} ${it.key}" }

    private fun can(writes: Set<String>, type: KClass<out Record>) = HealthPermission.getWritePermission(type) in writes

    /** What the user noted that belongs to a recorded workout, by its start: sets, the plan it fulfils, and how hard it was. */
    private class WorkoutNotes(
        val sets: Map<Long, List<HealthConnectExtras.NotedSet>> = emptyMap(),
        /** Health Connect's id of the planned session. */
        val plans: Map<Long, String> = emptyMap(),
        /** From 0 to 10, as Health Connect counts too. */
        val ratings: Map<Long, Int> = emptyMap(),
    ) {
        val hashes: Map<Long, Int> = (sets.keys + plans.keys + ratings.keys).associateWith { HealthConnectExtras.noted(sets[it].orEmpty(), plans[it], ratings[it]) }
    }

    /**
     * Whether this phone's Health Connect takes the load of a set and how hard a workout was. An older one lets both go without a word, so they
     * aren't handed over: the workout counts as changed, and goes again, once there is one that takes them.
     */
    private fun takesEffort() = access.has(HealthConnectFeatures.FEATURE_EXERCISE_SESSION_IMPROVEMENTS)

    private fun lifts(): List<StrengthLog.Session> = StrengthLogStore.sessions(context).let { if (takesEffort()) it else it.map(HealthConnectExtras::withoutLoads) }

    private fun workoutNotes(): WorkoutNotes {
        val workouts = store.workouts().filter { !it.fromFile }
        val noted = HealthConnectExtras.NotedSets(lifts())
        val sets = workouts.associate { w -> w.start to noted.during(w) }.filterValues { it.isNotEmpty() }
        val sent = store.sent(PLANNED, 0, Long.MAX_VALUE).filter { it.install == access.installation && it.uid != null }.associateBy { it.id }
        val plans = if (sent.isEmpty()) emptyMap() else {
            val zone = ZoneId.systemDefault()
            val recorded = workouts.map { w ->
                val at = Instant.ofEpochSecond(w.start).atZone(zone)
                TrainingPlan.Recorded(w.start, at.toLocalDate().toEpochDay(), at.hour * 60 + at.minute, Sports.of(w).code, (w.end - w.start).toInt(), w.distanceM)
            }
            TrainingPlan.match(TrainingPlanStore.sessions(context), recorded).entries
                .mapNotNull { (id, w) -> sent["plan-$id"]?.uid?.let { w.start to it } }.toMap()
        }
        val ratings = if (takesEffort()) FeltEffort.of(workouts.map { it.span }, FeltEffortStore.given(context)) else emptyMap()
        return WorkoutNotes(sets, plans, ratings)
    }

    /** Workouts whose notes aren't what Health Connect got. */
    private fun changedNotes(notes: WorkoutNotes): Set<Long> {
        val sent = store.sent(WORKOUT_NOTES, 0, Long.MAX_VALUE).filter { it.install == access.installation }.associate { it.start to it.hash }
        return (notes.hashes.keys + sent.keys).filterTo(HashSet()) { notes.hashes[it] != sent[it] }
    }

    private fun rememberNotes(notes: WorkoutNotes) {
        val gone = store.sent(WORKOUT_NOTES, 0, Long.MAX_VALUE).filter { it.start !in notes.hashes }.map { it.id }
        store.putSent(WORKOUT_NOTES, notes.hashes.map { (start, hash) -> SentRecord("workout-$start", start, hash, null, access.installation) }, gone)
    }

    /**
     * Guided breathing, planned workouts, strength sessions the band didn't record, and what the person's own scale and monitor measured: short lists,
     * always looked at whole. With [sure], what another app may have too only goes once Health Connect says what they have.
     */
    private suspend fun writeUserNotes(writes: Set<String>, force: Boolean, since: Long, sure: Boolean = false, only: String? = null): Map<String, Int> {
        val version = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        fun live(id: String) = Metadata.activelyRecorded(PHONE, "health-traxk-$id", version)
        val counts = linkedMapOf<String, Int>()
        if (can(writes, MindfulnessSessionRecord::class)) {
            val made = HealthConnectExtras.breathing(WellbeingStore.breathing(context), zone, ::live)
            counts[MINDFULNESS] = reconcile(MINDFULNESS, MindfulnessSessionRecord::class, 0, made, force)
        }
        if (can(writes, PlannedExerciseSessionRecord::class)) {
            val from = LocalDate.now(zone).toEpochDay() - PLAN_DAYS
            val made = HealthConnectExtras.plans(TrainingPlanStore.sessions(context), from, zone) { Metadata.manualEntry("health-traxk-$it", version, PHONE) }
            counts[PLANNED] = reconcile(PLANNED, PlannedExerciseSessionRecord::class, from * 86_400, made, force)
        }
        if (can(writes, ExerciseSessionRecord::class)) {
            val workouts = store.workouts().filter { !it.fromFile }
            // Its sets are still in the strength log, but who deleted the workout doesn't want it there again.
            val deleted = deletedWorkouts(store.readableDatabase)
            val alone = lifts().filter { s -> workouts.none { it.start <= s.end && it.end >= s.start } && deleted.none { it.start <= s.end && it.end >= s.start } }
                .mapNotNull { HealthConnectExtras.strength(it, zone, ::live) }
            val held = held(STRENGTH, ExerciseSessionRecord::class, alone, since) { from, to ->
                othersWorkouts(from, to, sure)?.let { others -> { made -> others.any { SessionOverlap.same(Span(made.start, made.end), it) } } }
            }
            counts["workout"] = reconcile(STRENGTH, ExerciseSessionRecord::class, 0, alone.filter { it.id !in held }, force)
        }
        OmronModel.entries.forEach { model ->
            model.kinds.mapNotNull(ExternalKinds::byKey).filter { can(writes, it.type) }.forEach { kind ->
                counts[kind.key] = writeMeasured(kind, store.ownRows(kind.key, 0, Long.MAX_VALUE), device(model), version, force, since, sure)
            }
        }
        ExternalKinds.byKey(TypedBodyStore.HEIGHT)?.takeIf { can(writes, it.type) }?.let { kind ->
            // Who is as tall in another app needn't be told of again, whatever the minute.
            counts[kind.key] = writeMeasured(kind, emptyList(), PHONE, version, force, since, sure) { row, theirs -> theirs.any { abs(it.value - row.value) < 0.5 } }
        }
        // The workouts alone have the permission for theirs, and take only those along.
        if (can(writes, Vo2MaxRecord::class) && (only == null || only == VO2)) counts[VO2] = writeLoneVo2(force, since, sure)
        return counts.filterValues { it > 0 }
    }

    /** The VO₂ max that Mi Fitness told by itself, of no workout here. The others go with their workouts. */
    private suspend fun writeLoneVo2(force: Boolean, since: Long, sure: Boolean): Int {
        val version = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val values = store.vo2s().filter { it.workout == null }.associateBy { "vo2-alone-${it.time}" }
        val made = values.map { (id, vo2) ->
            HealthConnectExtras.Made(id, vo2.time, vo2.value) {
                val at = Instant.ofEpochSecond(vo2.time)
                Vo2MaxRecord(at, zone.rules.getOffset(at), Metadata.autoRecorded(DEVICE, "health-traxk-$id", version), vo2.value.toDouble(), Vo2MaxRecord.MEASUREMENT_METHOD_OTHER)
            }
        }
        val held = held(VO2_ALONE, Vo2MaxRecord::class, made, since) { from, to ->
            // Mi Fitness may write there too. It tells one a day at most, by whatever hour.
            others(Vo2MaxRecord::class, from, to, sure) { it.time.epochSecond to it.vo2MillilitersPerMinuteKilogram }?.let { theirs ->
                { made -> theirs.any { (at, value) -> abs(at - made.start) < 43_200 && abs(value - values.getValue(made.id).value) < 0.5 } }
            }
        }
        return reconcile(VO2_ALONE, Vo2MaxRecord::class, 0, made.filter { it.id !in held }, force)
    }

    /**
     * What a [device] of the person [measured] of [kind] and what they typed themselves, but for what another app had there first, as the one that comes with
     * the device, by [known]. What went when nobody else had it stays, though others bring the same later: two apps holding back for each other would leave none.
     */
    private suspend fun writeMeasured(
        kind: ExternalKind, measured: List<ExternalRow>, device: Device, version: Long, force: Boolean, since: Long, sure: Boolean,
        known: ((ExternalRow, List<ExternalRow>) -> Boolean)? = null,
    ): Int {
        val typed = TypedBodyStore.rows(context, kind.key).associateBy(HealthConnectExtras::id)
        val rows = measured.associateBy(HealthConnectExtras::id) + typed
        val made = HealthConnectExtras.measured(rows.values.toList(), version / 1000) {
            if (it in typed) Metadata.manualEntry("health-traxk-$it", version, PHONE) else Metadata.activelyRecorded(device, "health-traxk-$it", version)
        }
        fun noted(list: String, which: (SentRecord) -> Boolean) =
            store.sent(list, 0, Long.MAX_VALUE).filter { it.install == access.installation && which(it) }.mapTo(HashSet()) { it.id }
        val sent = noted(kind.key) { it.uid != null }
        val onlyHere = noted(kind.key + ASKED) { it.uid != THEIRS }
        val held = held(kind.key, kind.type, made.filterNot { it.id in sent && it.id in onlyHere }, since) { from, to ->
            others(kind.type, from, to, sure, kind::row)?.let { theirs ->
                val same = Measurements(kind.key, theirs)
                fun(made: HealthConnectExtras.Made) = rows.getValue(made.id).let { known?.invoke(it, theirs) ?: (it in same) }
            }
        }
        prefs.edit().putInt("type_held_${kind.key}", held.size).apply()
        return reconcile(kind.key, kind.type, 0, made.filter { it.id !in held }, force)
    }

    /** One of the person's own devices. An Android that doesn't know of medical ones yet is told of one that it doesn't know: the library sees to that. */
    private fun device(model: OmronModel) =
        Device(if (model == OmronModel.SCALE) Device.TYPE_SCALE else Device.TYPE_CONSUMER_MEDICAL_DEVICE, "Omron", model.code)

    /**
     * Which of [made], all of one [kind], another app has. [ask] looks at what others wrote from the first to the last of them and tells how to know one of
     * theirs; null, and there was no answer. The question brings back every record of that time, this app's own too. So it is asked of what is new, corrected
     * or as recent as the export goes back, [since]; for the others, as for the band's workouts, the last answer stands until everything is sent again.
     */
    private suspend fun held(
        kind: String,
        type: KClass<out Record>,
        made: List<HealthConnectExtras.Made>,
        since: Long,
        ask: suspend (from: Long, to: Long) -> ((HealthConnectExtras.Made) -> Boolean)?,
    ): Set<String> {
        if (!skipShared) return emptySet()
        val answers = store.sent(kind + ASKED, 0, Long.MAX_VALUE).filter { it.install == access.installation }.associateBy { it.id }
        fun wereTheirs(some: List<HealthConnectExtras.Made>) = some.map { it.id }.filterTo(HashSet()) { answers[it]?.uid == THEIRS }
        val (known, open) = made.partition { it.end < since - 86_400 && answers[it.id]?.hash == it.hash }
        if (open.isEmpty() || !looksAtOthers(type)) return wereTheirs(known)
        // Not getting an answer isn't the same as nobody having them: then the last one holds.
        val isTheirs = ask(open.minOf { it.start }, open.maxOf { it.end }) ?: return wereTheirs(made)
        val now = open.map { SentRecord(it.id, it.start, it.hash, if (isTheirs(it)) THEIRS else null, access.installation) }
        store.putSent(kind + ASKED, now, emptyList())
        return now.filter { it.uid == THEIRS }.mapTo(wereTheirs(known)) { it.id }
    }

    /**
     * Makes what Health Connect has of [kind] from [from] to [to] equal to [made]: takes back what is gone and sends what is new
     * or says something else. With [force] everything is sent, in case it was cleared there. Returns how many went.
     */
    private suspend fun reconcile(
        kind: String,
        type: KClass<out Record>,
        from: Long,
        made: List<HealthConnectExtras.Made>,
        force: Boolean,
        to: Long = Long.MAX_VALUE,
    ): Int {
        val client = client()
        val sent = store.sent(kind, from, to).associateBy { it.id }
        val wanted = made.associateBy { it.id }
        val gone = (sent.keys - wanted.keys).toList()
        if (gone.isNotEmpty()) {
            val taken = withdraw(client, type, gone.map { "health-traxk-$it" }).mapTo(HashSet()) { it.removePrefix("health-traxk-") }
            store.putSent(kind, emptyList(), gone.filter { it in taken })
            // Without a word of it, nothing would be sent until something else changes.
            (gone - taken).forEach { store.queueDayExport(sent.getValue(it).start) }
        }
        val due = wanted.values.filter { m -> force || sent[m.id]?.let { it.hash == m.hash && it.install == access.installation } != true }
        var went = 0
        var refused = 0
        for (some in due.chunked(CHUNK)) {
            // Health Connect's records refuse impossible values as they are made. One of them must not keep the others from going.
            val going = some.mapNotNull { m ->
                try {
                    m.record()?.let { m to it }
                } catch (_: IllegalArgumentException) {
                    refused++
                    null
                }
            }
            if (going.isEmpty()) continue
            // Written down before they go, as what still has to: the app closed right after, nobody would know of them once they are deleted here.
            store.putSent(kind, going.map { (m, _) -> SentRecord(m.id, m.start, m.hash.inv(), sent[m.id]?.uid, access.installation) })
            val uids = client.insertRecords(going.map { it.second }).recordIdsList
            store.putSent(kind, going.mapIndexed { i, (m, _) -> SentRecord(m.id, m.start, m.hash, uids.getOrNull(i), access.installation) })
            went += going.size
        }
        if (refused > 0) LogBook.w("Health Connect: left out $refused of $kind, which this phone doesn't take")
        return went
    }

    /** The profile's, or the last one known: it isn't loaded yet when the export wakes the app. */
    private fun highestHeartRate(): Int? {
        val known = prefs.getInt("max_heart_rate", 0).takeIf { it > 0 }
        val now = maxHeartRate()?.takeIf { it > 0 } ?: return known
        if (now != known) prefs.edit().putInt("max_heart_rate", now).apply()
        return now
    }

    /** Sends [records]; when Health Connect refuses the lot for what one says, finds that one and sends the others. */
    private suspend fun insert(client: HealthConnectClient, records: List<Record>) {
        try {
            client.insertRecords(records)
        } catch (e: IllegalArgumentException) {
            if (records.size == 1) {
                LogBook.w("Health Connect: refused a ${records.single()::class.simpleName}")
            } else {
                records.chunked((records.size + 1) / 2).forEach { insert(client, it) }
            }
        }
    }

    /**
     * With [sure], nothing goes unless Health Connect says what other apps have. [only] these records go, if any are named: what is [granted] can be
     * enough for others. When this stretch [follows] another that went, what began in that one and runs over into this one went with it.
     */
    private suspend fun write(
        granted: Set<String>,
        from: Long,
        to: Long,
        notes: WorkoutNotes = WorkoutNotes(),
        force: Boolean = false,
        sure: Boolean = false,
        only: Set<KClass<out Record>>? = null,
        follows: Boolean = false,
    ): Map<String, Int> {
        val version = System.currentTimeMillis()
        fun meta(id: String) = Metadata.autoRecorded(DEVICE, "health-traxk-$id", version)
        fun goes(start: Long) = !follows || start >= from
        fun can(kind: KClass<out Record>) = can(granted, kind) && (only == null || kind in only)
        val records = ArrayList<Record>()
        val counts = linkedMapOf<String, Int>()
        // Health Connect's records refuse impossible values as they are made. One bad reading must not sink the whole export.
        fun add(label: String, make: () -> Record) {
            val made = try {
                make()
            } catch (e: IllegalArgumentException) {
                LogBook.w("Health Connect: left out an impossible $label")
                return
            }
            records += made
            counts[label] = (counts[label] ?: 0) + 1
        }

        val alignedFrom = from - Math.floorMod(from, 3600L)
        // What came from another app's file isn't the band's to report.
        val workouts = store.workoutsIn(from, to).filter { !it.fromFile && goes(it.start) }
        val held = when {
            can(ExerciseSessionRecord::class) -> heldBack(from, to, sure)
            sure && BY_WORKOUT.any(::can) -> heldBack(from, to, sure, note = false)
            else -> leftOut
        }
        val shared = workouts.filter { it.start in held }
        val there = amountsThere(HealthConnectHours.Amount.NAMES.keys.filter(::can), alignedFrom, to)
        // What was sent whole can't be taken back unseen, and what is cut would count twice beside it.
        val hours = HealthConnectHours(store, alignedFrom, to, held.takeIf { there != null })
        if (AMOUNTS.any(::can)) hours.stretches.forEach { part ->
            val zone = offset(hours.zone(part))
            val s = Instant.ofEpochSecond(part.start)
            val e = Instant.ofEpochSecond(part.end)
            if (part.steps > 0 && can(StepsRecord::class)) add("steps") { StepsRecord(s, zone, e, zone, part.steps.toLong(), meta("steps-${part.start}")) }
            if (part.metres > 0 && can(DistanceRecord::class)) add("distance") { DistanceRecord(s, zone, e, zone, Length.meters(part.metres), meta("dist-${part.start}")) }
            if (part.kcal > 0 && can(ActiveCaloriesBurnedRecord::class)) {
                add("active kcal") { ActiveCaloriesBurnedRecord(s, zone, e, zone, Energy.kilocalories(part.kcal), meta("kcal-${part.start}")) }
            }
        }
        if (can(HeartRateRecord::class)) {
            hours.minutePulse.groupBy { it.time / 3600 * 3600 }.forEach { (hour, mins) ->
                val zone = offset(mins.first().tz)
                val samples = mins.map { HeartRateRecord.Sample(Instant.ofEpochSecond(it.time), it.hr!!.toLong()) }
                // From its first reading, not from the hour: who reads the records that begin inside a workout must not get what came after it.
                add("heart rate") { HeartRateRecord(samples.first().time, zone, Instant.ofEpochSecond(mins.last().time + 1), zone, samples, meta("hr-$hour")) }
            }
            hours.workoutPulse.forEach { (w, readings) ->
                HealthConnectSeries.pulse(w, offset(w.tz), readings, ::meta).forEach { add("heart rate") { it } }
            }
        }
        val amounts = records.mapNotNull { HealthConnectHours.Amount.of(it) }
        val minutes = hours.minutes
        if (can(OxygenSaturationRecord::class)) {
            minutes.filter { it.spo2 != null }.forEach {
                add("SpO2") { OxygenSaturationRecord(Instant.ofEpochSecond(it.time), offset(it.tz), Percentage(it.spo2!!.toDouble()), meta("spo2-${it.time}")) }
            }
        }
        val manualZone = minutes.lastOrNull()?.tz
        store.manual(from, to).forEach { m ->
            val at = Instant.ofEpochSecond(m.time)
            val zone = offset(manualZone ?: currentOffset())
            when (m.kind) {
                ManualKind.HEART_RATE -> if (can(HeartRateRecord::class)) {
                    add("heart rate") { HeartRateRecord(at, zone, at.plusSeconds(1), zone, listOf(HeartRateRecord.Sample(at, m.value.toLong())), meta("hrm-${m.time}")) }
                }
                ManualKind.SPO2 -> if (can(OxygenSaturationRecord::class)) {
                    add("SpO2") { OxygenSaturationRecord(at, zone, Percentage(m.value.toDouble()), meta("spo2m-${m.time}")) }
                }
                else -> Unit
            }
        }
        if (can(RestingHeartRateRecord::class)) {
            store.summaries(from / 86_400 * 86_400 - 86_400, to).filter { goes(it.time) }.forEach { s ->
                s.restingHr?.let { add("resting HR") { RestingHeartRateRecord(Instant.ofEpochSecond(s.time), offset(s.tz), it.toLong(), meta("rhr-${s.time}")) } }
            }
        }
        if (can(SleepSessionRecord::class)) {
            val nights = store.sleeps(from, to).filter { goes(it.start) }
            val theirs = othersNights(nights, sure)
            nights.filter { it.recordedStart !in theirs }.forEach { sl ->
                val zone = offset(sl.tz)
                val stages = store.stages(sl).within(sl.start, sl.end).map {
                    SleepSessionRecord.Stage(Instant.ofEpochSecond(it.start), Instant.ofEpochSecond(it.end), it.stage.hc())
                }
                add("sleep") {
                    SleepSessionRecord(
                        Instant.ofEpochSecond(sl.start), zone, Instant.ofEpochSecond(sl.end), zone,
                        // Under the id of the record, so the times the user corrects replace what was sent before.
                        meta("sleep-${sl.recordedStart}"), if (sl.nap) "Nap" else null, null, stages,
                    )
                }
            }
        }
        val planned = ArrayList<Pair<ExerciseSessionRecord, ExerciseSessionRecord>>()
        if (can(ExerciseSessionRecord::class)) {
            val routeOk = HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE in granted
            (workouts - shared.toSet()).forEach { w ->
                val zone = offset(w.tz)
                val end = w.end.coerceAtLeast(w.start + 1)
                // Health Connect refuses a route with a point before the start or at/after the end.
                val points = if (Sports.hasRoute(w)) store.route(w.start).filter { it.time >= w.start && it.time < end } else emptyList()
                val route = points.takeIf { routeOk }?.takeIf { it.size >= 2 }?.let { pts ->
                    ExerciseRoute(
                        HealthConnectSize.places(pts).map {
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
                    fun session(plan: String?) = ExerciseSessionRecord(
                        Instant.ofEpochSecond(w.start), zone, Instant.ofEpochSecond(end), zone,
                        meta("workout-${w.start}"), sport.healthConnect, sport.name, null,
                        HealthConnectExtras.segments(w.start, end, sport.healthConnect, notes.sets[w.start].orEmpty()),
                        if (sport.distance) HealthConnectExtras.laps(w, end, points) else emptyList(),
                        route, plan, notes.ratings[w.start]?.toFloat(),
                    )
                    val plan = notes.plans[w.start]
                    if (plan == null) add("workout") { session(null) } else {
                        planned += session(plan) to session(null)
                        counts["workout"] = (counts["workout"] ?: 0) + 1
                    }
                }.onSuccess {
                    if (route != null) counts["route"] = (counts["route"] ?: 0) + 1
                }.onFailure { LogBook.w("Health Connect: skipped a workout (${it.javaClass.simpleName})") }
            }
        }
        if (can(Vo2MaxRecord::class)) {
            workouts.forEach { w ->
                val vo2 = w.vo2max ?: return@forEach
                add(VO2) {
                    Vo2MaxRecord(Instant.ofEpochSecond(w.end), offset(w.tz), meta("vo2-${w.start}"), vo2.toDouble(), Vo2MaxRecord.MEASUREMENT_METHOD_OTHER)
                }
            }
        }
        if (SERIES.any(::can)) {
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
                    made.forEach { (label, record) -> if (record != null && can(record::class)) add(label) { record } }
                }.onFailure { LogBook.w("Health Connect: skipped a workout's readings (${it.javaClass.simpleName})") }
            }
        }
        if (can(RespiratoryRateRecord::class)) {
            shownBreathing(from, to).filter { goes(it.start) }.forEach { add("breathing") { it.record(::meta) } }
        }
        if (can(HeartRateVariabilityRmssdRecord::class)) {
            shownVariability(from, to).forEach { add("HRV") { it.record(::meta) } }
        }
        val client = client()
        HealthConnectSize.calls(records).forEach { insert(client, it) }
        planned.forEach { (linked, plain) ->
            try {
                client.insertRecords(listOf(linked))
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                // The plan was deleted in Health Connect itself. The workout matters more than the link.
                LogBook.w("Health Connect: a workout was sent without its plan")
                insert(client, listOf(plain))
            }
        }
        // Left there, it would count twice. A failure is the whole export's, which is then tried again.
        hours.misplaced(there.orEmpty(), amounts).groupBy({ it.type }, { it.id }).forEach { (type, ids) ->
            ids.chunked(CHUNK).forEach { client.deleteRecords(type, recordIdsList = emptyList(), clientRecordIdsList = it) }
        }
        if (can(ActivityIntensityRecord::class)) {
            val sent = writeIntensity(alignedFrom, to, force, ::meta)
            if (sent > 0) counts[INTENSITY] = sent
        }
        // Sent before the other app's copy showed up. The workout takes all of it along but the VO₂ max, which is still sent.
        val parts = if (can(ExerciseSessionRecord::class)) WORKOUT_PARTS else WORKOUT_PARTS.filterKeys(::can)
        withdrawWorkouts(granted, shared.map { it.start }, parts - Vo2MaxRecord::class)
        // Sleep the user hid is taken back from Health Connect; only this app's own records have these ids.
        if (can(SleepSessionRecord::class)) withdrawNights(SleepSessionRecord::class, "sleep", store.hiddenSleeps(from, to).map { it.start })
        if (can(HeartRateVariabilityRmssdRecord::class)) {
            withdrawNights(HeartRateVariabilityRmssdRecord::class, "hrv", store.hiddenHrv(from, to).map { it.start })
        }
        if (can(RespiratoryRateRecord::class)) withdrawNights(RespiratoryRateRecord::class, "breathing", store.hiddenBreathing(from, to).map { it.start })
        withdrawReplaced(granted, from, to, ::can)
        return counts
    }

    /** The active stretches from [from] to [to], both on the hour. The band may tell of a minute, or of a workout's last one, in the record after it. */
    private suspend fun writeIntensity(from: Long, to: Long, force: Boolean, meta: (String) -> Metadata): Int {
        val highest = highestHeartRate()
        val made = HealthConnectExtras.intensity(store.maybeActive(from, to + 60, highest), store.workoutsIn(from - 60, to), highest, meta)
        return reconcile(INTENSITY, ActivityIntensityRecord::class, from, made.filter { it.start in from until to }, force, to)
    }

    /** Versions before this one worked active minutes out from steps and heart rate alone; once, what they sent is held against the band's own measure. */
    private suspend fun recheckIntensityOnce(writes: Set<String>, until: Long) {
        if (!can(writes, ActivityIntensityRecord::class) || prefs.getString("intensity_checked", null) == access.installation) return
        val version = System.currentTimeMillis()
        val first = store.sent(INTENSITY, 0, until).filter { it.install == access.installation }.minOfOrNull { it.start }
        if (first != null) HealthExportWindow.ranges(first, until, emptyList()).forEach { range ->
            writeIntensity(range.first, range.last + 1, force = false) { Metadata.autoRecorded(DEVICE, "health-traxk-$it", version) }
        }
        prefs.edit().putString("intensity_checked", access.installation).apply()
    }

    /**
     * The starts of the workouts another app has, asked again for those from a day before [from] to a day after [to]: the calories of a whole day depend on
     * them. Who doesn't send the workouts themselves doesn't [note] the answer: those noted are the ones to send once the user no longer wants them left out.
     */
    private suspend fun heldBack(from: Long, to: Long, sure: Boolean, note: Boolean = true): Set<Long> {
        val around = from - 86_400 to to + 86_400
        val workouts = store.workoutsIn(around.first, around.second).filter { !it.fromFile }
        val others = othersWorkouts(around.first, around.second, sure)
        val before = leftOut
        // Not getting an answer isn't the same as not wanting one: then the last one holds.
        val unanswered = others == null && looksAtOthers(ExerciseSessionRecord::class)
        val shared = workouts.filter { w -> if (unanswered) w.start in before else others.orEmpty().any { SessionOverlap.same(Span(w.start, w.end), it) } }
        // What isn't stored any more isn't held back either.
        val after = before.filterNotTo(HashSet()) { it in around.first until around.second } - workouts.map { it.start }.toSet() + shared.map { it.start }
        if (note && after != before) prefs.edit().putStringSet("skipped_starts", after.mapTo(HashSet()) { it.toString() }).apply()
        return after
    }

    /** What Health Connect has from [from] to [to] of this app's own amounts and pulse, of these [types]. Null when it won't let it read them. */
    private suspend fun amountsThere(types: List<KClass<out Record>>, from: Long, to: Long): List<HealthConnectHours.Amount>? = try {
        types.flatMap { type ->
            HealthConnectSources.readAll(client(), type, from, to, context.packageName) { HealthConnectHours.Amount.of(it) }
        }
    } catch (failure: SecurityException) {
        LogBook.w("Health Connect: this app's own records can't be read, so its workouts aren't told apart from the rest of the day")
        null
    }

    /**
     * Versions before this one sent quarters of an hour that ran over the beginning and the end of a workout, and other apps gave it
     * part of the walk before. Once, that is put right for the workouts already there that the export no longer goes back to, the
     * newest first. Health Connect takes only so much at a time: should it refuse, the next export carries on from there.
     */
    private suspend fun cutAtWorkoutsOnce(writes: Set<String>, done: List<LongRange>) {
        val amounts = writes.intersect(AMOUNT_WRITES)
        if (amounts.isEmpty() || !can(writes, ExerciseSessionRecord::class)) return
        // Down to when it is done, on this phone.
        val phone = access.installation + " "
        val from = prefs.getString("cut_at_workouts", null)?.takeIf { it.startsWith(phone) }?.removePrefix(phone)?.toLongOrNull() ?: Long.MAX_VALUE
        fun doneTo(time: Long) = prefs.edit().putString("cut_at_workouts", phone + time).apply()
        if (from == 0L) return
        try {
            val now = System.currentTimeMillis() / 1000
            val sent = workoutsThere(0, now)
            val due = store.workouts().map { it.start }.filter { start -> start < from && start in sent && done.none { start in it } }
            HealthExportWindow.ranges(now, now, due).filter { range -> due.any { it in range } }.asReversed().forEach {
                write(amounts, it.first, it.last + 1)
                doneTo(it.first)
            }
            doneTo(0)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            LogBook.w("Health Connect: the amounts of earlier workouts weren't all put right (${failure.javaClass.simpleName})")
        }
    }

    /** Versions before this one left the first copy of a night or workout that was recorded again; once, over everything. */
    private suspend fun withdrawReplacedOnce(writes: Set<String>) {
        if (prefs.getString("replaced_checked", null) == access.installation) return
        val now = System.currentTimeMillis() / 1000
        try {
            if (withdrawReplaced(writes, store.earliest() ?: return, now)) prefs.edit().putString("replaced_checked", access.installation).apply()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            LogBook.w("Health Connect: the copies earlier versions left weren't all looked for (${failure.javaClass.simpleName})")
        }
    }

    /**
     * Versions before this one sent what the band calls total calories, which leaves out most of what the body burns at rest.
     * Health Connect works the total out by itself, from the active calories and the body, wherever no app wrote one. So once,
     * all of ours go; it never takes another app's.
     */
    private suspend fun withdrawTotalsOnce() {
        val type = TotalCaloriesBurnedRecord::class
        if (prefs.getString("totals_withdrawn", null) == access.installation || HealthPermission.getWritePermission(type) !in granted()) return
        try {
            client().deleteRecords(type, TimeRangeFilter.before(Instant.now()))
            prefs.edit().putString("totals_withdrawn", access.installation).apply()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            LogBook.w("Health Connect: the total calories of earlier versions weren't taken back (${failure.javaClass.simpleName})")
        }
    }

    /** The breathing of the nights the user hasn't hidden. */
    private fun shownBreathing(from: Long, to: Long) = store.breathing(from, to) - store.hiddenBreathing(from, to).toSet()

    /** One number a night, timed like its HRV. */
    private fun HealthStore.Breathing.record(meta: (String) -> Metadata) =
        RespiratoryRateRecord(Instant.ofEpochSecond(end), offset(tz), rate, meta("breathing-$start"))

    /**
     * Versions before this one sent another figure of the band's as the breathing of each night, under the same names. So once, all of ours go,
     * and what this app worked out since takes the place of what was sent, however long ago the night; it never takes another app's.
     */
    private suspend fun correctBreathingOnce(writes: Set<String>) {
        val type = RespiratoryRateRecord::class
        if (!can(writes, type) || prefs.getString("breathing_corrected", null) == access.installation) return
        try {
            val client = client()
            client.deleteRecords(type, TimeRangeFilter.before(Instant.now()))
            val version = System.currentTimeMillis()
            // The nights after these go with what is to be sent.
            val until = maxOf(prefs.getLong("last", 0L) / 1000, _history.value?.takeIf { it.covers("breathing") }?.next ?: 0L)
            val sent = shownBreathing(0, until).map { b -> b.record { Metadata.autoRecorded(DEVICE, "health-traxk-$it", version) } }
            HealthConnectSize.calls(sent).forEach { insert(client, it) }
            prefs.edit().putString("breathing_corrected", access.installation).apply()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            LogBook.w("Health Connect: the breathing sent by earlier versions wasn't put right (${failure.javaClass.simpleName})")
        }
    }

    /** The variability of the nights the user hasn't hidden, where it is one that Health Connect takes: from 1 to 200 ms. */
    private fun shownVariability(from: Long, to: Long) = store.hrv(from, to).filter { (it.rmssd ?: 0.0) in 1.0..200.0 }

    /** One RMSSD a night, timed at the end of the sleep, which is what the store looks at too. */
    private fun HealthStore.Hrv.record(meta: (String) -> Metadata) =
        HeartRateVariabilityRmssdRecord(Instant.ofEpochSecond(end), offset(tz), checkNotNull(rmssd), meta("hrv-$start"))

    /**
     * Versions before this one left the band's own error in the variability of a night. So once, each of ours there takes the number that is told here
     * now, however long ago the night, and goes when a night of the band has none any more. What only Health Connect has stays, and what the person
     * deleted there doesn't come back.
     */
    private suspend fun correctVariabilityOnce(writes: Set<String>) {
        val type = HeartRateVariabilityRmssdRecord::class
        if (!can(writes, type)) return
        // A night that still waits is told to nobody. Left out today, it would never go.
        store.fillHrv()
        val today = "${access.installation} ${NightlyHrv.ACCOUNT}"
        if (prefs.getString("variability_corrected", null) == today) return
        try {
            val client = client()
            val version = System.currentTimeMillis()
            val there = HealthConnectSources.readAll(client, type, 0, version / 1000 + 86_400, context.packageName) { record ->
                HealthConnectReplaced.start(record, "hrv")?.let { Span(it, record.time.epochSecond) to record.heartRateVariabilityMillis }
            }
            val told = shownVariability(0, Long.MAX_VALUE).associateBy { it.start }
            val wrong = there.mapNotNull { (night, ms) -> told[night.start]?.takeIf { it.rmssd != ms } }
            HealthConnectSize.calls(wrong.map { h -> h.record { Metadata.autoRecorded(DEVICE, "health-traxk-$it", version) } }).forEach { insert(client, it) }
            val ofTheBand = store.recordedSleeps(0, Long.MAX_VALUE).filter { !it.imported }.map { Span(it.start, it.end) }
            val gone = there.map { it.first }.filter { night -> night.start !in told && ofTheBand.any { HealthConnectReplaced.sameSleep(it, night) } }
            if (withdraw(client, type, gone.map { "health-traxk-hrv-${it.start}" }).size == gone.size) prefs.edit().putString("variability_corrected", today).apply()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            LogBook.w("Health Connect: the variability sent by earlier versions wasn't put right (${failure.javaClass.simpleName})")
        }
    }

    /** Takes back the copies [HealthConnectReplaced] finds of the records that [may] go. Returns false if Health Connect doesn't let them be read. */
    private suspend fun withdrawReplaced(writes: Set<String>, from: Long, to: Long, may: (KClass<out Record>) -> Boolean = { can(writes, it) }): Boolean {
        val replaced = HealthConnectReplaced(client(), context.packageName)
        val around = from - 86_400 to to + 86_400
        return try {
            if (may(SleepSessionRecord::class)) {
                val stored = (store.sleeps(around.first, around.second) + store.hiddenSleeps(around.first, around.second)).map { Span(it.recordedStart, it.recordedEnd) }
                withdrawNights(SleepSessionRecord::class, "sleep", replaced.starts(SleepSessionRecord::class, "sleep", from, to, stored, HealthConnectReplaced::sameSleep) { it.endTime.epochSecond })
            }
            if (may(HeartRateVariabilityRmssdRecord::class)) {
                val stored = (store.hrv(around.first, around.second) + store.hiddenHrv(around.first, around.second)).map { Span(it.start, it.end) }
                withdrawNights(HeartRateVariabilityRmssdRecord::class, "hrv", replaced.starts(HeartRateVariabilityRmssdRecord::class, "hrv", from, to, stored, HealthConnectReplaced::sameSleep) { it.time.epochSecond })
            }
            if (may(RespiratoryRateRecord::class)) {
                val stored = store.breathing(around.first, around.second).map { Span(it.start, it.end) }
                withdrawNights(RespiratoryRateRecord::class, "breathing", replaced.starts(RespiratoryRateRecord::class, "breathing", from, to, stored, HealthConnectReplaced::sameSleep) { it.time.epochSecond })
            }
            if (may(ExerciseSessionRecord::class)) {
                val stored = store.workoutsIn(around.first, around.second).filter { !it.fromFile }.map { Span(it.start, it.end) }
                val gone = replaced.starts(ExerciseSessionRecord::class, "workout", from, to, stored, SessionOverlap::same) { it.endTime.epochSecond }
                withdrawWorkouts(writes, gone)
            }
            true
        } catch (failure: SecurityException) {
            LogBook.w("Health Connect: this app's own records can't be read, so it isn't known whether any was recorded again")
            false
        }
    }

    /**
     * Takes back everything that was sent of the workouts begun at [starts], or only these [parts]. A workout some part of which stays there stays too,
     * and waits for the next export: by it what is left is found, and nothing else may come back to it.
     */
    private suspend fun withdrawWorkouts(writes: Set<String>, starts: List<Long>, parts: Map<KClass<out Record>, String> = WORKOUT_PARTS) {
        val client = client()
        val gone = parts.filterKeys { can(writes, it) }.entries.fold(starts) { left, (type, part) ->
            val gone = withdraw(client, type, left.map { "health-traxk-$part-$it" }).toSet()
            left.filter { "health-traxk-$part-$it" in gone }
        }
        (starts - gone.toSet()).forEach(store::queueWorkoutExport)
    }

    /** Takes back what was sent as [part] of the nights begun at [starts]. What stays there waits for the next export too. */
    private suspend fun withdrawNights(type: KClass<out Record>, part: String, starts: List<Long>) {
        val gone = withdraw(client(), type, starts.map { "health-traxk-$part-$it" }).toSet()
        starts.filter { "health-traxk-$part-$it" !in gone }.forEach(store::queueDayExport)
    }

    /**
     * All together, for each call counts and what isn't there is no error; only when that is refused one by one, so that one Health Connect won't let go
     * doesn't keep the others. Returns the ones that went without an error.
     */
    private suspend fun withdraw(client: HealthConnectClient, type: KClass<out Record>, ids: List<String>): List<String> = ids.chunked(CHUNK).flatMap { some ->
        try {
            client.deleteRecords(type, recordIdsList = emptyList(), clientRecordIdsList = some)
            some
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            if (some.size > 1) return@flatMap some.flatMap { withdraw(client, type, listOf(it)) }
            LogBook.w("Health Connect: a record wasn't withdrawn (${failure.javaClass.simpleName})")
            emptyList()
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
        private const val CHUNK = 1000

        /** How old another app's weight or pressure may be for Today. */
        const val RECENT_DAYS = 30L

        /** How far back a planned workout is still kept up to date. */
        private const val PLAN_DAYS = 30L

        private const val INTENSITY = "intensity"
        private const val MINDFULNESS = "mindfulness"
        private const val PLANNED = "planned"
        private const val STRENGTH = "strength"
        private const val VO2 = "VO₂ max"
        private const val VO2_ALONE = "vo2_alone"

        /** After the name of a kind: what Health Connect said of each one, that another app has it ([THEIRS]) or that none does. */
        private const val ASKED = "_asked"
        private const val THEIRS = "theirs"
        private const val WORKOUT_NOTES = "workout_notes"

        /** What the last export left in the settings, true only of the Health Connect it was sent to. */
        private val LAST_EXPORT = setOf("last", "result", "last_writes", "last_install", "last_skip_shared", "skipped_starts", "skipped_nights", "history", "erased")

        /** What goes of each workout under a name made of its start, by the word in that name. The workout itself comes last, for [withdrawWorkouts]. */
        private val WORKOUT_PARTS: Map<KClass<out Record>, String> = mapOf(
            SpeedRecord::class to "speed",
            StepsCadenceRecord::class to "cadence",
            CyclingPedalingCadenceRecord::class to "pedals",
            ElevationGainedRecord::class to "climb",
            Vo2MaxRecord::class to "vo2",
            ExerciseSessionRecord::class to "workout",
        )
        private val DEVICE = Device(Device.TYPE_FITNESS_BAND, "Xiaomi", "Smart Band 10")
        private val PHONE = Device(Device.TYPE_PHONE, Build.MANUFACTURER, Build.MODEL)

        /** [whole]: it isn't sent by periods. What there is of it is a short list, which [writeUserNotes] always goes through from the first to the last. */
        internal data class MetricSpec(val key: String, val permission: String, val feature: Int? = null, val whole: Boolean = false)

        internal val METRIC_SPECS: List<MetricSpec> = listOf(
            MetricSpec("steps", HealthPermission.getWritePermission(StepsRecord::class)),
            MetricSpec("distance", HealthPermission.getWritePermission(DistanceRecord::class)),
            MetricSpec("active kcal", HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class)),
            MetricSpec("heart rate", HealthPermission.getWritePermission(HeartRateRecord::class)),
            MetricSpec("resting HR", HealthPermission.getWritePermission(RestingHeartRateRecord::class)),
            MetricSpec("SpO2", HealthPermission.getWritePermission(OxygenSaturationRecord::class)),
            MetricSpec("sleep", HealthPermission.getWritePermission(SleepSessionRecord::class)),
            MetricSpec("workout", HealthPermission.getWritePermission(ExerciseSessionRecord::class)),
            MetricSpec("route", HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE),
            MetricSpec(VO2, HealthPermission.getWritePermission(Vo2MaxRecord::class)),
            MetricSpec("HRV", HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class)),
            MetricSpec("speed", HealthPermission.getWritePermission(SpeedRecord::class)),
            MetricSpec("cadence", HealthPermission.getWritePermission(StepsCadenceRecord::class)),
            MetricSpec("climb", HealthPermission.getWritePermission(ElevationGainedRecord::class)),
            MetricSpec("breathing", HealthPermission.getWritePermission(RespiratoryRateRecord::class)),
            MetricSpec(INTENSITY, HealthPermission.getWritePermission(ActivityIntensityRecord::class), HealthConnectFeatures.FEATURE_ACTIVITY_INTENSITY),
            MetricSpec(PLANNED, HealthPermission.getWritePermission(PlannedExerciseSessionRecord::class), HealthConnectFeatures.FEATURE_PLANNED_EXERCISE, whole = true),
            MetricSpec(MINDFULNESS, HealthPermission.getWritePermission(MindfulnessSessionRecord::class), HealthConnectFeatures.FEATURE_MINDFULNESS_SESSION, whole = true),
            // What the person's own scale and monitor measured, and the weight and height typed in the profile, by the keys of [ExternalKinds].
            MetricSpec("weight", HealthPermission.getWritePermission(WeightRecord::class), whole = true),
            MetricSpec(TypedBodyStore.HEIGHT, HealthPermission.getWritePermission(HeightRecord::class), whole = true),
            MetricSpec("body_fat", HealthPermission.getWritePermission(BodyFatRecord::class), whole = true),
            MetricSpec("bmr", HealthPermission.getWritePermission(BasalMetabolicRateRecord::class), whole = true),
            MetricSpec("pressure", HealthPermission.getWritePermission(BloodPressureRecord::class), whole = true),
        )

        /** What a kind is made of, where its permission doesn't say it: the steps and their cadence share one, and pedalling goes by that of the workouts. */
        private val MADE_OF: Map<String, Set<KClass<out Record>>> = mapOf(
            "steps" to setOf(StepsRecord::class),
            "cadence" to setOf(StepsCadenceRecord::class, CyclingPedalingCadenceRecord::class),
            "workout" to setOf(ExerciseSessionRecord::class),
        )

        val WRITE_PERMISSIONS: Set<String> = METRIC_SPECS.mapTo(linkedSetOf()) { it.permission }
        private val AMOUNTS = listOf(StepsRecord::class, DistanceRecord::class, ActiveCaloriesBurnedRecord::class)
        private val SERIES = listOf(SpeedRecord::class, StepsCadenceRecord::class, CyclingPedalingCadenceRecord::class, ElevationGainedRecord::class)

        /** What goes, or how it goes, by whether another app has the workout. */
        private val BY_WORKOUT = AMOUNTS + HeartRateRecord::class + SERIES
        private val AMOUNT_WRITES = HealthConnectHours.Amount.NAMES.keys.mapTo(HashSet()) { HealthPermission.getWritePermission(it) }

        /** What a night and a workout deleted here take with them there. */
        private val SLEEP_WRITES = setOf(SleepSessionRecord::class, HeartRateVariabilityRmssdRecord::class, RespiratoryRateRecord::class).mapTo(HashSet()) { HealthPermission.getWritePermission(it) }
        private val ERASED_WORKOUT_WRITES = AMOUNT_WRITES + WORKOUT_PARTS.keys.map { HealthPermission.getWritePermission(it) }
        private val EXERCISE_WRITES = setOf(HealthPermission.getWritePermission(ExerciseSessionRecord::class), HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE)

        /** Everything the app may ask for; [wanted] is what this phone knows. The cycle import asks for its own. */
        val PERMISSIONS: Set<String> = WRITE_PERMISSIONS + ExternalKinds.PERMISSIONS +
            setOf(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND, HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY)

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
