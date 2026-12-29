package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.R
import android.net.Uri
import android.provider.OpenableColumns
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.SleepOverlap
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.mifitness.ExportRecord
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessExport
import club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.BitSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.io.inputstream.ZipInputStream

/**
 * Imports history from a Mi Fitness personal-data export (docs/protocol/spec-mi-fitness-export.md):
 * the password-protected zip(s), or CSVs the user already unzipped. Everything is read from the files
 * the user picks; nothing is fetched (the export's route links point at a Xiaomi server, so routes are
 * left out). The log gets structure only: member names, encryption, row and key counts. Never values.
 */
class MiFitnessImport(private val context: Context, private val store: HealthStore, private val scope: CoroutineScope) {
    data class State(
        val running: Boolean = false,
        val auditing: Boolean = false,
        val step: String? = null,
        val records: Int = 0,
        val audit: MiFitnessImportAudit.Report? = null,
        val result: String? = null,
        val error: String? = null,
    )

    private class PendingImport(val uris: List<Uri>, val password: CharArray) {
        fun wipe() {
            password.fill(' ')
        }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    @Volatile
    private var pending: PendingImport? = null

    private class Counts {
        /** By time: one minute or day can come in several rows, and in several files. Of the millions of minutes, a bit for each since 1970. */
        val minuteTimes = BitSet()
        val dayStarts = HashSet<Long>()
        val minutes get() = minuteTimes.cardinality()
        val days get() = dayStarts.size
        var manual = 0
        var sleeps = 0
        var workouts = 0
        var workoutsSkipped = 0
        var scores = 0

        /** Written once all files are read: a score can come ahead of its night, and of several records of one night the best stays. */
        val nights = ArrayList<ExportRecord.Sleep>()
        val pendingScores = ArrayList<ExportRecord.SleepScore>()
        var vo2 = 0
        var tables = 0
    }

    /** Dry-run audit of [uris] without writing to [store]. Keeps a copy of [password] in memory only while preview awaits confirmation. */
    fun audit(uris: List<Uri>, password: CharArray) {
        if (job?.isActive == true) {
            password.fill(' ')
            return
        }
        clearPending()
        job = scope.launch(Dispatchers.IO) {
            _state.value = State(running = true, auditing = true, step = context.getString(R.string.traxk_import_auditing))
            val stats = MiFitnessExport.Stats()
            val zone = ZoneId.systemDefault()
            try {
                val snapshot = store.readImportAuditSnapshot()
                val storedMinutes = HashMap<Long, StoredFields>()
                val accumulator = MiFitnessImportAudit.Accumulator(
                    existing = snapshot.toLookup(
                        dayRow = { summaryRow(store.readableDatabase, Instant.ofEpochSecond(it).atZone(zone).toLocalDate())?.ts },
                    ) { storedMinutes[it] ?: StoredFields.NONE },
                    dayStartResolver = { anchor -> dayStart(anchor, zone) },
                )
                for (uri in uris) {
                    val name = displayName(uri) ?: "file"
                    val table = MiFitnessExport.tableOf(name)
                    if (name.lowercase().endsWith(".csv")) {
                        if (table == null) {
                            accumulator.recordIgnoredFile()
                            LogBook.i("Import audit: skipped a CSV that isn't one of the health tables")
                            continue
                        }
                        context.contentResolver.openInputStream(uri)?.use {
                            auditTable(table, it, accumulator, stats, storedMinutes)
                        }
                    } else {
                        context.contentResolver.openInputStream(uri)?.use {
                            auditZip(it, password, accumulator, stats, storedMinutes)
                        }
                    }
                }
                val report = accumulator.build(stats)
                LogBook.i(
                    "Import audit: tables=${report.tablesFound}, ignored=${report.ignoredFiles}, rows=${report.totalRows}, " +
                        "valid=${report.validRecords}, pending=${report.pendingRecords}, duplicates=${report.duplicateRecords}, " +
                        "incompatible=${report.incompatibleRecords}",
                )
                if (report.tablesFound > 0 && report.hasPending) {
                    synchronized(this@MiFitnessImport) {
                        pending = PendingImport(uris, password.copyOf())
                    }
                }
                _state.value = State(audit = report)
            } catch (e: ZipException) {
                clearPending()
                val wrong = e.type == ZipException.Type.WRONG_PASSWORD || e.type == ZipException.Type.CHECKSUM_MISMATCH
                LogBook.w("Import audit: zip error ${e.type}")
                _state.value = State(
                    error = context.getString(
                        if (wrong) R.string.traxk_drive_password_wrong else R.string.traxk_import_failed,
                    ),
                )
            } catch (e: Exception) {
                clearPending()
                LogBook.w("Import audit failed", e)
                _state.value = State(error = context.getString(R.string.traxk_import_failed))
            } finally {
                password.fill(' ')
            }
        }
    }

    /** Executes the previously audited import and wipes its transient password afterwards. */
    fun confirmImport(afterImport: suspend () -> Unit) {
        val next = synchronized(this) { pending.also { pending = null } } ?: return
        start(next.uris, next.password, afterImport)
    }

    /** Clears any pending audit preview and wipes its transient password from memory. */
    fun cancelAudit() {
        clearPending()
        _state.update { if (it.running) it else State(result = it.result, error = it.error) }
    }

    private fun clearPending() {
        synchronized(this) {
            pending?.wipe()
            pending = null
        }
    }

    /** Starts an import of [uris]. [password] is used for this run only and wiped afterwards. */
    fun start(uris: List<Uri>, password: CharArray, afterImport: suspend () -> Unit) {
        if (job?.isActive == true) {
            password.fill(' ')
            return
        }
        clearPending()
        job = scope.launch(Dispatchers.IO) {
            _state.value = State(running = true, step = context.getString(R.string.traxk_import_opening))
            val counts = Counts()
            val stats = MiFitnessExport.Stats()
            val zone = ZoneId.systemDefault()
            try {
                for (uri in uris) {
                    val name = displayName(uri) ?: "file"
                    val table = MiFitnessExport.tableOf(name)
                    if (name.lowercase().endsWith(".csv")) {
                        if (table == null) {
                            LogBook.i("Import: skipped a CSV that isn't one of the health tables")
                            continue
                        }
                        context.contentResolver.openInputStream(uri)?.use { readTable(table, it, zone, counts, stats) }
                    } else {
                        context.contentResolver.openInputStream(uri)?.use { readZip(it, password, zone, counts, stats) }
                    }
                }
                store.importBatch { w -> writeSleeps(w, zone, counts) }
                store.notifyChanged()
                LogBook.i("Import: $stats")
                val summary = buildList {
                    if (counts.minutes > 0) add(context.resources.getQuantityString(R.plurals.traxk_import_minutes, counts.minutes, counts.minutes))
                    if (counts.days > 0) add(context.resources.getQuantityString(R.plurals.traxk_import_days, counts.days, counts.days))
                    if (counts.sleeps > 0) add(context.resources.getQuantityString(R.plurals.traxk_import_nights, counts.sleeps, counts.sleeps))
                    if (counts.scores > 0) add(context.resources.getQuantityString(R.plurals.traxk_import_scores, counts.scores, counts.scores))
                    if (counts.workouts > 0) add(context.resources.getQuantityString(R.plurals.traxk_import_workouts, counts.workouts, counts.workouts))
                    if (counts.manual > 0) add(context.resources.getQuantityString(R.plurals.traxk_import_measurements, counts.manual, counts.manual))
                    if (counts.vo2 > 0) add(context.resources.getQuantityString(R.plurals.traxk_import_vo2, counts.vo2, counts.vo2))
                }
                val result = when {
                    counts.tables == 0 -> context.getString(R.string.traxk_import_no_tables)
                    summary.isEmpty() -> context.getString(R.string.traxk_import_empty)
                    else -> context.getString(R.string.traxk_import_done, summary.joinToString())
                }
                LogBook.i("Import: $result")
                _state.value = State(
                    result = if (counts.workoutsSkipped > 0) {
                        "$result ${context.getString(R.string.traxk_import_duplicates, counts.workoutsSkipped)}"
                    } else {
                        result
                    },
                )
                runCatching { afterImport() }.onFailure { LogBook.w("After-import step failed", it) }
            } catch (e: ZipException) {
                val wrong = e.type == ZipException.Type.WRONG_PASSWORD || e.type == ZipException.Type.CHECKSUM_MISMATCH
                LogBook.w("Import: zip error ${e.type}")
                if (counts.tables > 0) store.notifyChanged()
                _state.value = State(
                    error = context.getString(
                        if (wrong) R.string.traxk_drive_password_wrong else R.string.traxk_import_failed,
                    ),
                )
            } catch (e: Exception) {
                LogBook.w("Import failed", e)
                if (counts.tables > 0) store.notifyChanged()
                _state.value = State(error = context.getString(R.string.traxk_import_failed))
            } finally {
                password.fill(' ')
            }
        }
    }

    private fun displayName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun auditZip(
        input: InputStream,
        password: CharArray,
        accumulator: MiFitnessImportAudit.Accumulator,
        stats: MiFitnessExport.Stats,
        storedMinutes: MutableMap<Long, StoredFields>,
    ) {
        ZipInputStream(BufferedInputStream(input, 1 shl 16), password.takeIf { it.isNotEmpty() }).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val table = MiFitnessExport.tableOf(entry.fileName)
                if (table == null) {
                    accumulator.recordIgnoredFile()
                    continue
                }
                LogBook.i("Import audit: reading ${table.suffix} (encrypted ${entry.isEncrypted}, ${entry.encryptionMethod})")
                auditTable(
                    table,
                    object : FilterInputStream(zip) { override fun close() = Unit },
                    accumulator,
                    stats,
                    storedMinutes,
                )
            }
        }
    }

    /** [storedMinutes] is what the store has of the minutes of each batch, for as long as [accumulator] looks at it: a file has millions. */
    private fun auditTable(
        table: MiFitnessExport.Table,
        input: InputStream,
        accumulator: MiFitnessImportAudit.Accumulator,
        stats: MiFitnessExport.Stats,
        storedMinutes: MutableMap<Long, StoredFields>,
    ) {
        accumulator.recordTableFound()
        _state.update { it.copy(step = context.getString(label(table))) }
        val now = System.currentTimeMillis() / 1000
        val batch = ArrayList<ExportRecord>(AUDIT_BATCH)
        fun flush() {
            if (batch.isEmpty()) return
            storedMinutes.clear()
            storedMinutes += store.minuteFields(batch.mapNotNull { (it as? ExportRecord.Minute)?.time })
            batch.forEach(accumulator::inspect)
            batch.clear()
            _state.update { it.copy(records = stats.records) }
        }
        MiFitnessExport.read(table, input, now, stats) { r ->
            batch += r
            if (batch.size >= AUDIT_BATCH) flush()
        }
        flush()
    }

    private fun readZip(input: InputStream, password: CharArray, zone: ZoneId, counts: Counts, stats: MiFitnessExport.Stats) {
        ZipInputStream(BufferedInputStream(input, 1 shl 16), password.takeIf { it.isNotEmpty() }).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val table = MiFitnessExport.tableOf(entry.fileName) ?: continue
                LogBook.i("Import: reading ${table.suffix} (encrypted ${entry.isEncrypted}, ${entry.encryptionMethod})")
                // The CSV reader closes what it reads; keep the zip open for the next member.
                readTable(table, object : FilterInputStream(zip) { override fun close() = Unit }, zone, counts, stats)
            }
        }
    }

    private fun readTable(table: MiFitnessExport.Table, input: InputStream, zone: ZoneId, counts: Counts, stats: MiFitnessExport.Stats) {
        counts.tables++
        _state.update { it.copy(step = context.getString(label(table))) }
        val now = System.currentTimeMillis() / 1000
        val batch = ArrayList<ExportRecord>(BATCH)
        fun flush() {
            if (batch.isEmpty()) return
            store.importBatch { w -> batch.forEach { write(w, it, zone, counts) } }
            batch.clear()
            _state.update { it.copy(records = stats.records) }
        }
        MiFitnessExport.read(table, input, now, stats) { r ->
            batch += r
            if (batch.size >= BATCH) flush()
        }
        flush()
    }

    private fun label(table: MiFitnessExport.Table) = when (table) {
        MiFitnessExport.Table.FITNESS_DATA -> R.string.traxk_import_vitals
        MiFitnessExport.Table.DAILY -> R.string.traxk_import_daily
        MiFitnessExport.Table.WORKOUTS -> R.string.traxk_import_exercise
    }

    private fun offset(zone: ZoneId, t: Long) = zone.rules.getOffset(Instant.ofEpochSecond(t)).totalSeconds

    /**
     * A daily row's Time is most likely local midnight; if it falls exactly on a UTC midnight, read it
     * as a UTC date instead (spec §3 rule 3, unconfirmed). Returns local midnight of that date here.
     */
    private fun dayStart(anchor: Long, zone: ZoneId): Long {
        val date = if (Math.floorMod(anchor, 86_400L) == 0L) {
            Instant.ofEpochSecond(anchor).atOffset(ZoneOffset.UTC).toLocalDate()
        } else {
            Instant.ofEpochSecond(anchor).atZone(zone).toLocalDate()
        }
        return LocalDate.from(date).atStartOfDay(zone).toEpochSecond()
    }

    private fun write(w: HealthImportWriter, r: ExportRecord, zone: ZoneId, counts: Counts) {
        when (r) {
            is ExportRecord.Minute -> {
                if (w.minute(r.time, offset(zone, r.time), r.steps, r.distanceM, r.kcal, r.heartRate, r.spo2, r.stress)) {
                    counts.minuteTimes.set((r.time / 60).toInt())
                }
            }
            is ExportRecord.Manual -> if (w.manual(r.time, r.kind, r.value)) counts.manual++
            is ExportRecord.SleepScore -> counts.pendingScores += r
            is ExportRecord.Vo2Max -> if (w.vo2(r.time, r.value, r.level)) counts.vo2++
            is ExportRecord.Daily -> {
                val start = dayStart(r.dayAnchor, zone)
                val standing = r.standHours?.let { if (it >= 24) 0xFFFFFF else (1 shl it) - 1 }
                val day = w.day(
                    start,
                    offset(zone, start),
                    listOf(
                        r.steps, r.kcal, r.restingHr, r.avgHr, r.minHr, r.maxHr, r.avgStress, r.minStress, r.maxStress,
                        r.avgSpo2, r.minSpo2, r.maxSpo2, standing,
                    ),
                )
                val training = w.dayTraining(
                    start,
                    offset(zone, start),
                    listOf(
                        r.loadDay, r.loadWeek, r.loadLevel, r.vitalityTotal, r.vitalityLow, r.vitalityMedium, r.vitalityHigh,
                        r.vitalitySuggestedType, r.vitalitySuggestedMin,
                    ),
                )
                if (day || training) counts.dayStarts += start
            }
            is ExportRecord.Sleep -> counts.nights += r
            is ExportRecord.Workout -> {
                val workout = HealthStore.Workout(
                    start = r.start,
                    end = r.end,
                    tz = r.zoneOffsetSeconds ?: offset(zone, r.start),
                    sport = r.sport,
                    fileSubtype = r.protoType ?: 0,
                    durationS = r.durationS,
                    distanceM = r.distanceM,
                    kcal = r.kcal,
                    avgHr = r.avgHr,
                    maxHr = r.maxHr,
                    minHr = r.minHr,
                    steps = r.steps,
                    avgPaceS = r.avgPaceS,
                    avgCadence = r.avgCadence,
                    ascentM = r.ascentM,
                    descentM = r.descentM,
                    load = r.load,
                    effect = r.effect,
                    vo2max = r.vo2max,
                    vo2maxLevel = r.vo2maxLevel,
                    recoveryHours = r.recoveryHours,
                    anaerobicEffect = r.anaerobicEffect,
                    loadLevel = r.loadLevel,
                )
                if (w.workout(workout)) counts.workouts++ else if (w.hasWorkout(workout)) counts.workoutsSkipped++
            }
        }
    }

    private fun writeSleeps(w: HealthImportWriter, zone: ZoneId, counts: Counts) {
        for (r in counts.nights.sortedWith(compareBy(SleepOverlap.bestFirst) { MiFitnessExport.overlapOf(it.session) })) {
            val s = r.session
            val added = w.sleep(
                HealthStore.Sleep(
                    start = s.start,
                    end = s.end,
                    tz = if (r.zoneKnown) s.zoneOffsetSeconds else offset(zone, s.start),
                    deepMin = s.deepMin ?: s.segments.minutesOf(SleepStage.DEEP),
                    lightMin = s.lightMin ?: s.segments.minutesOf(SleepStage.LIGHT),
                    remMin = s.remMin ?: s.segments.minutesOf(SleepStage.REM),
                    awakeMin = s.awakeMin ?: s.segments.minutesOf(SleepStage.AWAKE),
                    score = s.score,
                    avgHr = s.avgHr,
                    avgSpo2 = s.avgSpo2,
                    nap = s.nap,
                    source = s.source,
                ),
                s.segments.map { HealthStore.Stage(it.start, it.end, it.stage) },
            )
            if (added) counts.sleeps++
        }
        // A night that is here without a score gains it from any record of it, and from the rows that only have scores.
        val scores = counts.nights.mapNotNull { r -> r.session.score?.let { ExportRecord.SleepScore(r.session.start, it) } } + counts.pendingScores
        counts.scores = scores.count { w.sleepScore(it.bedtime, it.score) }
    }

    private fun List<club.touchtech.openmemeband.protocol.activity.SleepSegment>.minutesOf(stage: SleepStage): Int? =
        filter { it.stage == stage }.takeIf { it.isNotEmpty() }?.sumOf { (it.end - it.start).toInt() }?.div(60)

    private companion object {
        const val BATCH = 5_000
        const val AUDIT_BATCH = 500
    }
}
