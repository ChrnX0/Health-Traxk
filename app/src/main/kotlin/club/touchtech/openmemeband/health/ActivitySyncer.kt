package club.touchtech.openmemeband.health

import android.content.Context
import android.os.BatteryManager
import androidx.core.content.edit
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.ActivityKind
import club.touchtech.openmemeband.protocol.activity.ActivityResume
import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.activity.DailySummaryParser
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.SyncBatteryPolicy
import club.touchtech.openmemeband.protocol.activity.WorkoutParsers
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.rules.Elapsed
import club.touchtech.openmemeband.protocol.session.BandEvent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private fun syncPreferences(context: Context) = context.getSharedPreferences("activity_sync", Context.MODE_PRIVATE)

/**
 * When [band] was last asked for its files and sent every recent night it listed (Unix s): until then the store has its nights as the band
 * had them. Null before the first such pass.
 */
internal fun nightsTakenAt(context: Context, band: Int): Long? = syncPreferences(context).getLong(KEY_NIGHTS_TAKEN + band, 0L).takeIf { it > 0 }

private const val KEY_NIGHTS_TAKEN = "nights_taken_"

/**
 * Pulls activity files off the band one at a time (docs/protocol/spec-activity-sync.md §4): list
 * today's and earlier files, request each, store the raw file, then acknowledge it so the band can
 * drop it, and parse it into the health tables. The band also hands files over by itself (§7.2), and
 * those are kept the same way, whether or not a pass is running.
 */
class ActivitySyncer(
    context: Context,
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val store: HealthStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** What brings the night recordings once everything else is here. */
    private val recordings: RecordingSyncer? = null,
) {
    data class Status(
        val running: Boolean = false,
        val step: String? = null,
        val done: Int = 0,
        val total: Int = 0,
        val savedFiles: Int = 0,
        val lastSyncMillis: Long? = null,
        val lastResult: String? = null,
        val interrupted: Boolean = false,
        val batterySavingActive: Boolean = false,
        val deferredCount: Int = 0,
    )

    private val appContext = context.applicationContext
    private val prefs = syncPreferences(context)
    private val _batteryAdaptive = MutableStateFlow(
        prefs.getBoolean(KEY_BATTERY_ADAPTIVE, BandSyncPlan.reduceOnLowBattery(context)),
    )
    val batteryAdaptive: StateFlow<Boolean> = _batteryAdaptive.asStateFlow()
    var batteryAdaptiveEnabled: Boolean
        get() = _batteryAdaptive.value
        set(value) {
            prefs.edit { putBoolean(KEY_BATTERY_ADAPTIVE, value) }
            _batteryAdaptive.value = value
        }

    private val _status = MutableStateFlow(
        Status(
            lastSyncMillis = prefs.getLong("last_success", 0L).takeIf { it > 0 },
            lastResult = prefs.getString("result", null),
            interrupted = prefs.getBoolean("interrupted", false),
        ),
    )
    val status: StateFlow<Status> = _status.asStateFlow()
    private val _completedWithData = MutableSharedFlow<Long>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Something new is here since the last time this was said: a pass over the band's files ended, or the band handed a file over by itself. */
    internal val completedWithData = _completedWithData.asSharedFlow()

    private val inbox = Channel<Any>(Channel.UNLIMITED)

    /** Every file that came whole, with the band that sent it. They are kept one at a time and in the order they came: of a night the last one is the longest. */
    private val arrived = Channel<Pair<String, ActivityFile>>(Channel.UNLIMITED)

    /** The file that a pass has just asked for. */
    @Volatile
    private var askedFor: ActivityFileId? = null

    /** The files that came whole since the last pass began, each with a mark of what was in it. */
    private val taken = ConcurrentHashMap<String, Int>()

    /** Files kept that nobody has been told of. A pass tells of them all at its end, also of those that came in between by themselves. */
    private val untold = AtomicInteger()

    @Volatile
    private var passing = false

    /** What became of a file that came whole. */
    private class Kept(val id: ActivityFileId, val ok: Boolean)

    @Volatile
    private var job: Job? = null

    /** Someone asked while a pass was running. Its file lists are older than that, so one more pass follows. */
    @Volatile
    private var again = false
    private var lastAuto = 0L

    /** Told the number of a band whose file has light or movement. Given by the feature hub, which remembers what each band has shown to work. */
    @Volatile
    var onLight: (band: Int) -> Unit = {}

    /** Told when something of the history was lost with a damaged page, for whoever else brings nights here. */
    @Volatile
    var onLost: () -> Unit = {}
    private val ingest = HealthIngest(store) { onLight(it) }
    private val recoverSavedFiles = scope.launch(io, start = CoroutineStart.LAZY) { if (readWaiting() > 0) tellOfSaved() }

    /** The next pass tells of them, even if it brings nothing itself. */
    private fun tellOfSaved() {
        prefs.edit { putBoolean(KEY_NEWS, true) }
        store.notifyChanged()
    }

    private val rereading = Any()

    /** What was on a damaged page of the history may still be in the files that the band sent. */
    private fun readAgain(): Int = synchronized(rereading) {
        if (!store.damaged.reread) return 0
        runCatching { store.damaged.whileMending { store.rebuild(ingest::ingest) }.also { onLost() } }
            .onSuccess { store.damaged.reread = false }
            .onFailure { LogBook.w("Activity: what was lost couldn't be read again yet", it) }
            .getOrDefault(0)
    }

    /** Reads the files that are here and never were: the app was closed right after one came, or the phone had no room for what is in it. */
    private fun readWaiting(): Int {
        var read = readAgain()
        val waiting = store.pendingRawFiles().iterator()
        while (true) {
            // Never while another one is being kept, or the older copy of a file could be read after the newer one.
            synchronized(ingest) {
                if (!waiting.hasNext()) {
                    if (read > 0) LogBook.i("Activity: recovered $read saved files")
                    return read
                }
                if (ingest.ingest(waiting.next())) read++
            }
        }
    }

    private data class Checkpoint(val address: String, val savedAt: Long, val files: Set<ActivityFileId>)

    private fun loadCheckpoint(address: String, band: Int): Checkpoint? {
        val savedAt = prefs.getLong("resume_saved_at", 0L)
        if (!ActivityResume.valid(savedAt, System.currentTimeMillis(), RESUME_WINDOW_MS, prefs.getString("resume_address", null), address)) return null
        val files = ActivityResume.parseKeys(prefs.getStringSet("resume_files", emptySet()).orEmpty())
            .filterTo(mutableSetOf()) { store.receivedAt(it, band) != null }
        return files.takeIf { it.isNotEmpty() }?.let { Checkpoint(address, savedAt, it) }
    }

    private fun saveCheckpoint(checkpoint: Checkpoint?) {
        val edit = prefs.edit()
        if (checkpoint == null) {
            edit.remove("resume_address").remove("resume_saved_at").remove("resume_files")
        } else {
            edit.putString("resume_address", checkpoint.address)
                .putLong("resume_saved_at", checkpoint.savedAt)
                .putStringSet("resume_files", checkpoint.files.map { it.key() }.toSet())
        }
        // Persist after each stored file so a process death cannot erase the whole checkpoint.
        if (!edit.commit()) LogBook.w("Activity: could not persist transfer checkpoint")
    }

    // Counters for the diagnostics report.
    private var filesOk = 0
    private var filesHandedOver = 0
    private var filesBad = 0
    private var filesTimedOut = 0
    private val versionsSeen = sortedSetOf<String>()

    fun start() {
        recoverSavedFiles.start()
        scope.launch { connection.activity.collect(::onActivity) }
        scope.launch(io) {
            recoverSavedFiles.join()
            for ((address, file) in arrived) take(address, file)
        }
        scope.launch(io) {
            recoverSavedFiles.join()
            // The history can also be mended with the app going on, days after its start.
            store.damaged.state.collect { if (readAgain() > 0) tellOfSaved() }
        }
    }

    private fun onActivity(event: BandEvent) {
        // Without a link nobody can tell whose file it is. The band lists again what was never acknowledged.
        val address = connection.readyAddress ?: return
        val inPass = job?.isActive == true
        if (inPass) inbox.trySend(event)
        when (event) {
            is BandEvent.ActivityFileReceived -> arrived.trySend(address to event.file)
            is BandEvent.ActivityFileError -> if (!inPass) LogBook.w("Activity: a file that nobody asked for was dropped: ${event.reason}")
            else -> Unit
        }
    }

    /**
     * Keeps a file that came whole. Nobody may have asked for it: a Band 10 hands its night over as its wearer gets up, and once more as it
     * closes it, about an hour later. Nothing else would bring the end of that night before the next pass.
     */
    private fun take(address: String, file: ActivityFile) {
        if (file.id == askedFor) {
            askedFor = null
            LogBook.i("Activity: got ${file.id.kind.label} v${file.id.version}, ${file.raw.size} bytes")
        } else {
            // Were the same file a band's answer to every acknowledgement, the two would never stop. The next pass asks for what is still listed.
            if (taken[file.id.key()] == file.raw.contentHashCode()) return
            filesHandedOver++
            LogBook.i("Activity: the band handed over ${file.id.kind.label} v${file.id.version}, ${file.raw.size} bytes")
        }
        if (file.id.isProfile) return
        val ok = runCatching { keep(ActivityFile(file.id, file.raw, store.bandNumber(address)), address) }
            .onFailure { LogBook.w("Activity: it couldn't be kept", it) }.getOrDefault(false)
        if (ok) untold.incrementAndGet()
        if (job?.isActive == true) inbox.trySend(Kept(file.id, ok))
        if (!passing && untold.getAndSet(0) > 0) {
            // Some only look at a night once a whole pass had nothing more of it, and such a pass may bring nothing itself.
            prefs.edit { putBoolean(KEY_NEWS, true) }
            store.notifyChanged()
            _completedWithData.tryEmit(System.currentTimeMillis())
        }
    }

    /** The user's own profile, which is neither asked for nor acknowledged. */
    private val ActivityFileId.isProfile get() = type == 0 && subtype == SUBTYPE_PROFILE

    /** Called from the feature hub for 8/1 and 8/2 replies. */
    fun onBand(event: Incoming.ActivityFileIds) {
        if (job?.isActive == true) inbox.trySend(event) else LogBook.i("Activity: unrequested file list (${event.ids?.size} ids)")
    }

    /**
     * Syncs unless one ran within [minGapMillis]. Returns false when nothing was started. Without a gap the caller
     * knows of something new, like the end of a workout: during a pass that request waits for its end.
     */
    @Synchronized
    fun sync(background: Boolean, minGapMillis: Long = 0L): Boolean {
        val address = connection.readyAddress ?: return false
        if (job?.isCompleted == false) {
            if (minGapMillis <= 0L) again = true
            return false
        }
        val now = System.currentTimeMillis()
        if (Elapsed.within(now, lastAuto, minGapMillis) || Elapsed.within(now, status.value.lastSyncMillis ?: 0L, minGapMillis)) return false
        lastAuto = now
        again = false
        val pass = scope.launch(io) {
            recoverSavedFiles.join()
            if (connection.readyAddress == address) run(background, address)
            if (connection.readyAddress == address) bringRecordings(address)
        }
        job = pass
        // Cancelled means the link dropped: the next connection syncs by itself.
        pass.invokeOnCompletion { cause -> if (cause == null) syncAgain() }
        return true
    }

    @Synchronized
    private fun syncAgain() {
        if (again) sync(background = true)
    }

    /** What is cut short here hasn't been: whoever asks once the band is back isn't too soon. */
    @Synchronized
    fun onDisconnected() {
        job?.cancel()
        lastAuto = 0L
    }

    suspend fun awaitInterruptedSync() {
        job?.takeIf { it.isCancelled }?.join()
    }

    /** Waits for the sync that is running, if any, and for the pass that was asked for meanwhile. */
    suspend fun awaitSync() {
        do {
            val pass = job
            pass?.join()
        } while (job !== pass)
    }

    /** Re-parses every stored raw file, e.g. after a parser fix. Imported history stays. */
    fun reparseAll() = scope.launch(io) {
        runCatching { store.rebuild(ingest::ingest) }
            .onSuccess {
                store.notifyChanged()
                LogBook.i("Activity: re-parsed $it files")
            }
            .onFailure { LogBook.w("Activity: re-parsing failed, the data is unchanged", it) }
    }

    /**
     * Once after the schema-2 upgrade: fills the new training columns (recovery, load level, Vitality
     * by intensity, VO₂ max, training effect levels) from the stored raw files, so history shows them
     * without a sync, and logs each file's census. Other columns are left alone.
     */
    fun backfillOnce() = scope.launch(io) {
        if (prefs.getInt("training_backfill", 0) >= 1) return@launch
        var days = 0
        var workouts = 0
        val result = runCatching {
            store.trainingRawFiles().forEach { (file, receivedAt) ->
                val parsed = runCatching {
                    when (file.id.kind) {
                        ActivityKind.DAILY_SUMMARY -> DailySummaryParser.parse(file)?.also {
                            store.backfillSummary(it.value, receivedAt)
                            days++
                        }
                        ActivityKind.WORKOUT_SUMMARY -> WorkoutParsers.summary(file)?.also {
                            store.backfillWorkout(WorkoutIngest.run { it.value.toStore(file.id.timestamp) })
                            workouts++
                        }
                        ActivityKind.SLEEP_DETAILS -> SleepParsers.parse(file)
                        else -> null
                    }
                }.getOrNull()
                parsed?.census?.let { LogBook.i("Activity: $it") }
            }
        }
        result.onFailure { LogBook.w("Activity: training backfill failed", it) }
        if (result.isSuccess) {
            prefs.edit { putInt("training_backfill", 1) }
            LogBook.i("Activity: training backfill: $days daily summaries, $workouts workouts")
            if (days + workouts > 0) store.notifyChanged()
        }
    }

    /**
     * Once after the schema-3 upgrade: computes nightly HRV from the stored all-day sleep files, so
     * past nights show it without a sync. Sleep rows are left alone. New files get theirs on ingest.
     * Version 2 runs it again so overlapping sessions keep the most complete night.
     */
    fun hrvBackfillOnce() = scope.launch(io) {
        val needsHrv = prefs.getInt("hrv_backfill", 0) < HRV_BACKFILL
        val needsSleepReadings = !prefs.getBoolean("sleep_readings_by_session", false)
        if (!needsHrv && !needsSleepReadings) return@launch
        var files = 0
        var nights = 0
        val result = runCatching {
            store.allDaySleepRawFiles().forEach { file ->
                val sessions = runCatching { SleepParsers.parse(file)?.value }.getOrNull() ?: return@forEach
                files++
                if (needsHrv) nights += SleepIngest.hrv(store, file, sessions)
                if (needsSleepReadings) store.correctSleepReadings(file, sessions)
            }
        }
        result.onFailure { LogBook.w("Activity: HRV backfill failed", it) }
        if (result.isSuccess) {
            prefs.edit {
                if (needsHrv) putInt("hrv_backfill", HRV_BACKFILL)
                if (needsSleepReadings) putBoolean("sleep_readings_by_session", true)
            }
            LogBook.i("Activity: HRV backfill: $files sleep files, $nights nights")
            if (files > 0) store.notifyChanged()
        }
    }

    /** Once: brings back the nights that a nap or a short piece of sleep had replaced, see [rereadSleepFiles]. */
    fun recoverNightsOnce() = scope.launch(io) {
        if (prefs.getBoolean("nights_recovered", false)) return@launch
        runCatching { store.rereadSleepFiles { SleepIngest.ingest(store, it) } }
            .onSuccess {
                prefs.edit { putBoolean("nights_recovered", true) }
                LogBook.i("Activity: read $it sleep files again")
                if (it > 0) store.notifyChanged()
            }
            .onFailure { LogBook.w("Activity: reading the sleep files again failed", it) }
    }

    /** Once: joins the workouts an import or a file had stored a second time, see [joinWorkoutTwins]. */
    fun joinWorkoutTwinsOnce() = scope.launch(io) {
        if (prefs.getBoolean("workout_twins_joined", false)) return@launch
        runCatching { store.joinWorkoutTwins() }
            .onSuccess {
                prefs.edit { putBoolean("workout_twins_joined", true) }
                LogBook.i("Activity: joined $it workouts stored twice")
                if (it > 0) store.notifyChanged()
            }
            .onFailure { LogBook.w("Activity: joining workouts failed", it) }
    }

    /** Once after the schema-9 upgrade: see [fillDropped]. */
    fun fillDroppedOnce() = scope.launch(io) {
        if (prefs.getBoolean("dropped_fields_backfill", false)) return@launch
        runCatching { store.fillDropped() }
            .onSuccess { (minutes, workouts) ->
                prefs.edit { putBoolean("dropped_fields_backfill", true) }
                LogBook.i("Activity: filled $minutes minutes and the speed of $workouts workouts")
            }
            .onFailure { LogBook.w("Activity: filling the dropped fields failed", it) }
    }

    /** Once after the schema-11 upgrade: see [fillSummaryFields]. */
    fun fillSummaryFieldsOnce() = scope.launch(io) {
        if (prefs.getBoolean("summary_fields_backfill", false)) return@launch
        runCatching { store.fillSummaryFields() }
            .onSuccess { (days, nights, workouts) ->
                prefs.edit { putBoolean("summary_fields_backfill", true) }
                LogBook.i("Activity: filled the times of $days days, the time in bed of $nights nights and the fields of $workouts workouts")
                if (days + nights + workouts > 0) store.notifyChanged()
            }
            .onFailure { LogBook.w("Activity: filling the summary fields failed", it) }
    }

    /** Once after the schema-12 upgrade: see [fillMotion]. */
    fun fillMotionOnce() = fillNightsOnce("sleep_motion_backfill", "movement", store::fillMotion)

    /** Once after the schema-18 upgrade: see [fillBreathing]. */
    fun fillBreathingOnce() = fillNightsOnce("breathing_from_beats", "breathing", store::fillBreathing)

    private fun fillNightsOnce(done: String, figure: String, fill: () -> Int) = scope.launch(io) {
        if (prefs.getBoolean(done, false)) return@launch
        runCatching(fill)
            .onSuccess {
                prefs.edit { putBoolean(done, true) }
                LogBook.i("Activity: filled the $figure of $it nights")
                if (it > 0) store.notifyChanged()
            }
            .onFailure { LogBook.w("Activity: filling the $figure of past nights failed", it) }
    }

    /** Once: brings back the minutes that another band's zeros had replaced, see [recoverMinutes]. */
    fun recoverMinutesOnce() = scope.launch(io) {
        if (prefs.getBoolean("minutes_recovered", false)) return@launch
        runCatching { store.recoverMinutes() }
            .onSuccess {
                prefs.edit { putBoolean("minutes_recovered", true) }
                LogBook.i("Activity: recovered $it minutes")
                if (it > 0) store.notifyChanged()
            }
            .onFailure { LogBook.w("Activity: recovering minutes failed", it) }
    }

    /** Once after the schema-14 upgrade: see [readAlertFiles]. */
    fun readAlertsOnce() = scope.launch(io) {
        if (prefs.getBoolean("alerts_read", false)) return@launch
        runCatching { store.readAlertFiles(ingest::ingest) }
            .onSuccess {
                prefs.edit { putBoolean("alerts_read", true) }
                LogBook.i("Activity: read $it stored files of occurrences")
                if (it > 0) store.notifyChanged()
            }
            .onFailure { LogBook.w("Activity: reading the stored files of occurrences failed", it) }
    }

    private suspend fun run(background: Boolean, address: String) {
        while (inbox.tryReceive().isSuccess) Unit
        _status.update { it.copy(running = true, step = "Listing files", done = 0, total = 0, savedFiles = 0, deferredCount = 0) }
        // What was kept since the pass began, also what the band sent by itself.
        val came = mutableSetOf<ActivityFileId>()
        var complete = false
        // Every file was asked for, even if one never came: what did come is whole and can be used.
        var passed = false
        var batterySavingActive = false
        var deferredCount = 0
        var result = "Interrupted"
        // Also true if the process dies before the end below.
        prefs.edit { putBoolean("interrupted", true) }
        val band = store.bandNumber(address)
        val asked = System.currentTimeMillis() / 1_000
        val resume = loadCheckpoint(address, band)
        val saved = resume?.files.orEmpty()
        val finished = saved.toMutableSet()
        passing = true
        taken.clear()
        try {
            untold.addAndGet(readWaiting())
            val current = linkedSetOf<ActivityFileId>()
            val earlier = linkedSetOf<ActivityFileId>()
            var missingList = false
            // To the band, someone who asks for the files is up, and it ends the night it is recording.
            val asleep = !background && store.inTheMiddleOfTheNight(appContext)
            if (asleep) LogBook.i("Activity: asked for in the middle of the night, so the band isn't told")
            for (today in listOf(true, false)) {
                val ask = if (today) ActivitySync.todayIds(background || asleep) else ActivitySync.pastIds()
                // Asked for as soon as the band logs in, it may get lost among all that is said then.
                val answer = listOf(LIST_AGAIN_MS, LIST_TIMEOUT_MS - LIST_AGAIN_MS).firstNotNullOfOrNull { wait ->
                    if (!connection.send(ask, if (today) "today's file list" else "earlier file list")) return
                    withTimeoutOrNull(wait) { awaitList(today, onKept = came::add) }
                }
                val list = answer?.ids
                if (list == null) {
                    LogBook.w("Activity: ${if (answer == null) "no" else "malformed"} ${if (today) "today" else "earlier"} list from the band")
                    missingList = true
                    continue
                }
                LogBook.i("Activity: ${if (today) "today" else "earlier"} list: ${list.size} files ${list.joinToString { "${it.kind.label} v${it.version}" }}")
                val target = if (today) current else earlier
                target += list.filterNot { it.isProfile }
            }
            // Today can change under the same file ID, and so can the night, which the band lists with the
            // earlier files while it grows. Only reuse the other completed earlier files, during a short
            // reconnect, and only after confirming which IDs are current.
            val reusable = if (missingList) emptySet() else saved.intersect(earlier).filterNot { it in current || SyncBatteryPolicy.isSleepKind(it.kind) }.toSet()
            val bandBattery = (connection.state.value as? LinkState.Connected)?.battery?.levelPercent
            val decision = SyncBatteryPolicy.plan(
                enabled = batteryAdaptiveEnabled,
                bandBatteryPercent = bandBattery,
                phoneBatteryPercent = phoneBatteryPercent(),
                currentIds = current,
                earlierIds = earlier,
                reusableEarlierIds = reusable,
                defaultOrder = FETCH_ORDER,
            )
            batterySavingActive = decision.active
            val queue = decision.selected
            deferredCount = decision.deferred.size
            if (reusable.isNotEmpty()) LogBook.i("Activity: resuming transfer, ${reusable.size} earlier files already stored")
            if (decision.active) {
                LogBook.i("Activity: battery-adaptive sync active (${decision.reason}), ${queue.size} prioritized, $deferredCount historical files deferred")
            }
            _status.update {
                it.copy(
                    step = "Fetching",
                    total = queue.size,
                    batterySavingActive = batterySavingActive,
                    deferredCount = deferredCount,
                )
            }
            val missing = mutableListOf<ActivityFileId>()
            for ((i, id) in queue.withIndex()) {
                // One that came by itself after it was listed is gone from the band, which says nothing when asked for it.
                val received = id in came || fetch(id, onKept = came::add)
                if (!received) {
                    missing += id
                } else if (id in earlier && id !in current && finished.add(id)) {
                    saveCheckpoint(Checkpoint(address, System.currentTimeMillis(), finished.toSet()))
                }
                _status.update { it.copy(done = i + 1, savedFiles = came.size) }
            }
            // A dropped link makes every request after it fail at once, before the cancellation gets here.
            passed = connection.readyAddress == address
            val awaited = if (passed && !missingList) missing - lostCauses(missing) else missing
            complete = !missingList && awaited.isEmpty()
            // An older night that never came takes nothing from the last one.
            if (!missingList && awaited.none { SyncBatteryPolicy.isSleepKind(it.kind) && it.timestamp > asked - RECENT_NIGHT_S }) {
                prefs.edit { putLong(KEY_NIGHTS_TAKEN + band, asked) }
            }
            // Files that came without being asked for are kept, but don't count here.
            val came = queue.size - missing.size
            result = when {
                !complete -> "Incomplete: $came of ${queue.size} files"
                deferredCount > 0 -> "$came of ${queue.size} files ($deferredCount deferred on low battery)"
                queue.isEmpty() -> "Nothing new"
                else -> "$came of ${queue.size} files"
            }
            LogBook.i("Activity: sync done, $result")
        } finally {
            askedFor = null
            // From here on what comes is told of as it comes.
            passing = false
            // Cut short (the link dropped, or an error): what was kept before that still has to show.
            val brought = untold.getAndSet(0) > 0
            if (brought) store.notifyChanged()
            val checkpoint = when {
                (complete && deferredCount == 0) || finished.isEmpty() -> null
                finished == saved -> resume
                else -> Checkpoint(address, System.currentTimeMillis(), finished)
            }
            saveCheckpoint(checkpoint)
            val now = System.currentTimeMillis()
            // Kept across a cut sync: the next one may find those files already here and store nothing itself.
            val news = brought || prefs.getBoolean(KEY_NEWS, false)
            prefs.edit {
                putBoolean(KEY_NEWS, news && !passed)
                if (complete) putLong("last_success", now)
                putString("result", result)
                putBoolean("interrupted", !complete)
            }
            _status.update {
                it.copy(
                    running = false,
                    step = null,
                    lastSyncMillis = if (complete) now else it.lastSyncMillis,
                    lastResult = result,
                    interrupted = !complete,
                    batterySavingActive = batterySavingActive,
                    deferredCount = deferredCount,
                )
            }
            if (passed && news) _completedWithData.tryEmit(now)
        }
    }

    /**
     * The last part of a pass. A recording takes a minute or more, and only who keeps the phone awake waits for it: what the rest brought
     * is in use already. The screens count it as the sync going on.
     */
    private suspend fun bringRecordings(address: String) {
        if (recordings == null || status.value.batterySavingActive) return
        try {
            recordings.run(address, giveWay = { again }) { done, total ->
                _status.update { it.copy(running = true, step = "Night recordings", done = done, total = total) }
            }
        } finally {
            _status.update { it.copy(running = false, step = null) }
        }
    }

    /**
     * Notes the [missing] files of a whole pass, and tells which of them are given up on. The band can keep listing a file it never sends;
     * once it failed [LOST_AFTER] passes in a row it no longer makes the sync count as incomplete, though it is still asked for.
     */
    private fun lostCauses(missing: List<ActivityFileId>): Set<ActivityFileId> {
        val before = prefs.getStringSet(KEY_MISSING, emptySet()).orEmpty().associate { it.substringBeforeLast('=') to (it.substringAfterLast('=').toIntOrNull() ?: 0) }
        val now = missing.associate { it.key() to (before[it.key()] ?: 0) + 1 }
        prefs.edit { putStringSet(KEY_MISSING, now.map { (key, times) -> "$key=$times" }.toSet()) }
        return missing.filterTo(HashSet()) { now.getValue(it.key()) >= LOST_AFTER }
    }

    /** The band's answer, which has no IDs when it couldn't be read. */
    private suspend fun awaitList(today: Boolean, onKept: (ActivityFileId) -> Unit): Incoming.ActivityFileIds {
        while (true) {
            val e = inbox.receive()
            if (e is Kept && e.ok) onKept(e.id)
            if (e is Incoming.ActivityFileIds && e.today == today) return e
        }
    }

    /** Stores the raw file, then acks it (so the band may drop it), then parses it. Returns whether it was read; if not, the next pass tries again. */
    private fun keep(file: ActivityFile, address: String): Boolean = synchronized(ingest) {
        if (file.raw[ActivityFile.SIZE_PREFIX - 1].toInt() != 0) LogBook.w("Activity: reserved byte not zero")
        store.putRaw(file)
        // By now the band may be gone and another one here.
        if (connection.readyAddress == address) connection.send(ActivitySync.ack(file.id), "ack ${file.id.kind.label}")
        taken[file.id.key()] = file.raw.contentHashCode()
        filesOk++
        versionsSeen += "${file.id.kind.label} v${file.id.version}"
        ingest.ingest(file)
    }

    /**
     * Requests one file and waits until it is kept, giving up after [FILE_TIMEOUT_MS] without a chunk. Files
     * that come meanwhile without being asked for (seen: a fresh details file right after acking the old one)
     * are kept too, and the wait goes on. Returns whether the requested file is here.
     */
    private suspend fun fetch(id: ActivityFileId, onKept: (ActivityFileId) -> Unit): Boolean {
        askedFor = id
        if (!connection.send(ActivitySync.request(listOf(id)), "request ${id.kind.label}")) return false
        var whole = false
        while (true) {
            // Once it is whole only the store is waited for, and that can be busy for minutes: while it reads all its files again, say.
            val e = if (whole) inbox.receive() else withTimeoutOrNull(FILE_TIMEOUT_MS) { inbox.receive() }
            when (e) {
                null -> {
                    filesTimedOut++
                    LogBook.w("Activity: ${id.kind.label} v${id.version} timed out")
                    return false
                }
                is BandEvent.ActivityFileReceived -> if (e.file.id == id) whole = true
                is Kept -> {
                    if (e.ok) onKept(e.id)
                    if (e.id == id) return e.ok
                }
                is BandEvent.ActivityFileError -> {
                    filesBad++
                    LogBook.w("Activity: ${if (whole) "another file" else id.kind.label} dropped: ${e.reason}")
                    if (!whole) return false
                }
                else -> Unit // chunk progress resets the timeout; stray lists are ignored
            }
        }
    }

    private fun phoneBatteryPercent(): Int? = runCatching {
        appContext.getSystemService(BatteryManager::class.java)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 }
    }.getOrNull()

    fun report(): List<String> = listOf(
        "Activity sync: last ${status.value.lastSyncMillis?.let { java.text.DateFormat.getDateTimeInstance().format(it) } ?: "never"} " +
            "(${status.value.lastResult ?: "-"}); this run: $filesOk stored, $filesHandedOver sent by the band itself, $filesBad bad, $filesTimedOut timed out",
        "Battery-adaptive sync: ${if (batteryAdaptiveEnabled) "on" else "off"}" +
            if (status.value.deferredCount > 0) " (${status.value.deferredCount} deferred)" else "",
        "Activity files seen: ${versionsSeen.joinToString().ifEmpty { "none" }}",
        "Health store: ${store.counts().entries.joinToString { "${it.key} ${it.value}" }}",
    ) + store.filledIn().map { "Filled in by the band, $it" }

    private companion object {
        const val KEY_BATTERY_ADAPTIVE = "battery_adaptive_sync"
        const val KEY_NEWS = "unannounced_news"
        const val KEY_MISSING = "missing_files"
        const val LOST_AFTER = 3
        const val RECENT_NIGHT_S = 2 * 86_400L
        const val HRV_BACKFILL = 2
        const val LIST_TIMEOUT_MS = 20_000L
        const val LIST_AGAIN_MS = 5_000L
        const val FILE_TIMEOUT_MS = 10_000L
        const val RESUME_WINDOW_MS = 15 * 60_000L
        const val SUBTYPE_PROFILE = 5

        /** Oldest first; for one workout the summary, then details, then GPS. */
        val FETCH_ORDER = compareBy<ActivityFileId>({ it.timestamp }, { it.zoneQuarterHours }, { it.type }, { it.subtype }, {
            when (it.detailType) { 1 -> 0; 0 -> 1; else -> it.detailType }
        }, { it.version })
    }
}
