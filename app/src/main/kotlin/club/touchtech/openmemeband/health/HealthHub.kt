package club.touchtech.openmemeband.health

import android.app.Notification
import android.content.Context
import android.os.SystemClock
import androidx.work.ExistingWorkPolicy
import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.airsense.PhoneAirSenseAir
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.delayWithSleep
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.omron.OmronNotice
import club.touchtech.openmemeband.omron.OmronReader
import club.touchtech.openmemeband.omron.OmronWake
import club.touchtech.openmemeband.omron.OmronWatch
import club.touchtech.openmemeband.omron.PhoneOmronAir
import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.omron.OmronModel
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Health data: file sync, the local store, Health Connect export, live stats and phone GPS for workouts. */
class HealthHub(private val context: Context, private val connection: BandLink, private val scope: CoroutineScope) {
    val store = HealthStore.get(context)
    private val healthConnectAccess = HealthConnectAccess.of(context)
    val healthConnect = HealthConnectExport(context, store, healthConnectAccess) { maxHeartRate() }

    /** Other apps' records, read from Health Connect. */
    val others = HealthConnectMirror(context, store, healthConnectAccess)
    private val syncPreferences = context.getSharedPreferences("health_connect_sync", Context.MODE_PRIVATE)
    private val pendingExportLock = Mutex()

    /** The nights the band recorded for the study of apnea. */
    val recordings = RecordingSyncer(context, connection, scope, store::bandNumber, store::isSleepDeleted)
    val syncer = ActivitySyncer(context, connection, scope, store, recordings = recordings)

    /** The nights of the CPAP, out of the person's myAir account. */
    internal val cpap = MyAirSyncer(context, store, scope)

    /** The same nights and more of each, straight from the machine: an AirSense 11 that the person paired with this phone. */
    internal val airSense = AirSenseReader(context, store, PhoneAirSenseAir(context), scope).apply {
        // Of a wearer that the band last saw asleep nobody knows anything once it is out of reach, and its battery may have ended with them asleep.
        asleep = { this@HealthHub.asleep && connection.isReady }
    }

    internal val omronAir = PhoneOmronAir(context)

    /** The person's own scale and blood pressure monitor, each read straight from the device. */
    internal val omron: Map<OmronModel, OmronReader> = OmronModel.entries.associateWith { OmronReader(it, context, store, omronAir, scope) }

    /** Has each of them read when it calls, if the person wants that. */
    internal val omronWatch: Map<OmronModel, OmronWatch> = omron.mapValues { (model, reader) ->
        OmronWatch(
            reader, omronAir, scope,
            alarm = { inMs, wakes -> OmronWake.ring(context, model, inMs, wakes) },
            tell = { OmronNotice.tell(context, model, it) },
        )
    }

    /** The profile's highest heart rate, given by the feature hub, which holds the profile. */
    var maxHeartRate: () -> Int? = { null }

    /** Shows on the wrist a notice that is on the phone under this id, on a band that says nothing by itself. Given by the feature hub. */
    var rhythmOnWrist: (id: Int, notice: Notification) -> Unit = { _, _ -> }

    /** Waits for the record of one that ended on the wrist. */
    val awaited = AwaitedWorkout(context, connection, scope, store) { if (loginRead) syncer.sync(background = true) }

    /** Follows a workout begun on the wrist. */
    val gps = PhoneGps(
        context, connection, scope, store, zones = ::zones, onNeedsPulse = { workoutPulse(WRIST, it) }, onOver = ::followPulse,
        onGoesOn = awaited::goesOn, onFinished = awaited::begin,
    )

    /** Runs one begun here, on the phone. */
    val phone = PhoneWorkout(
        context, connection, scope, store, zones = ::zones, gpsEnabled = { gps.enabled }, onOver = ::followPulse, onNeedsPulse = { workoutPulse(PHONE, it) },
    )

    /** The workout going on, whoever began it. There is only one: the band has room for no more. */
    val workout: StateFlow<PhoneGps.State> = joined(gps.state, phone.state) { wrist, own -> own.live ?: wrist }

    /** Hears how the heart settles once one is over. */
    private val after = AfterWorkout(context, scope, store, workout.map { it.running }) { workoutPulse(AFTER, it) }

    /** Whether the heart rate after a workout is still being heard, or waits to be written. */
    val hearingAfter: Boolean get() = after.busy

    /** The walk of six minutes, one of the tests done at home. It is no workout: nothing of it goes into the diary of those. */
    internal val walk = HomeWalk(context, scope, SpokenWalk(context, connection, scope)) { workoutPulse(WALK, it) }
    val importer = MiFitnessImport(context, store, scope)
    internal val routeTimes = RouteTimes(context, store)

    private val _live = MutableStateFlow<RealtimeStats?>(null)
    private val _liveUpdates = MutableSharedFlow<RealtimeStats>(extraBufferCapacity = 64)

    /** Latest 8/47 update while a screen is watching; null otherwise. */
    val live: StateFlow<RealtimeStats?> = _live.asStateFlow()
    /** Individual received packets, including equal values; these are not independent sensor samples. */
    val liveUpdates = _liveUpdates.asSharedFlow()

    /** Every 8/47, also those that come only for a workout with no screen open. */
    private val heard = MutableSharedFlow<RealtimeStats>(extraBufferCapacity = 64)

    /** Today's count as the band last gave it, for the screens that don't watch and for when it is out of reach. */
    val counters = TodayCounters(heard, workout.mapNotNull { s -> s.heartRate.takeIf { s.running } }.distinctUntilChanged(), scope)

    /** What ends with a link and what begins with a login take turns. */
    private val turns = Any()

    /** Set while a connection is in the history, so an attempt that never got through isn't logged as a drop. */
    @Volatile private var wasReady = false

    /** When that connection ended, by the clock that doesn't stop while the phone sleeps; null if there was none since the app began. */
    @Volatile private var lostAt: Long? = null

    /** Whether the sync that follows a login, see [followLogins], has begun on this connection. */
    @Volatile private var loginRead = false

    /** Whether it has had its turn, with all that it brings. */
    @Volatile private var loginSynced = false

    /** What the band last said of its wearer. It may have been out of reach since. */
    @Volatile private var asleep = false

    /** Looks for the CPAP since they last woke up, until it has told of the night. */
    private var lookingForNight: Job? = null

    @Volatile
    private var liveWatchers = 0

    /** Whether there are any: someone has a page open that shows what the band measures. */
    private val looked = MutableStateFlow(false)

    /** Those following a workout, or a walk of six minutes, that take its pulse from 8/47, with or without a screen open. */
    private val pulseFor = ConcurrentHashMap.newKeySet<String>()

    /** The number of each band heard since the app opened, by its address. */
    private val bandNumbers = ConcurrentHashMap<String, Int>()

    /** What runs while a screen watches. */
    private var watching: Job? = null

    /** When the last 8/47 came and when it was last asked for, by the clock that doesn't stop while the phone sleeps. */
    @Volatile
    private var liveHeardAt = 0L

    @Volatile
    private var liveAskedAt = 0L

    /** Whether that was for want of an answer. */
    @Volatile
    private var liveAskedAgain = false

    fun start() {
        if (healthConnect.enabled) {
            HealthConnectWorker.schedulePeriodic(context)
            if (healthConnect.history.value != null) HealthConnectWorker.sendHistory(context, ExistingWorkPolicy.KEEP)
        }
        SleepBriefing.schedule(context)
        BandSyncPlan.schedule(context)
        BedtimeReminder.schedule(context)
        NoteNotice.schedule(context)
        DailySummary.schedule(context)
        scope.launch {
            val integrations = SyncIntegrations.get(context)
            integrations.schedule()
            syncer.completedWithData.collect(integrations::afterBandSync)
        }
        scope.launch {
            SleepBriefing.onNewData(context)
            store.changes.filter { it != 0L }.collect {
                val generation = syncPreferences.getLong("generation", 0L) + 1L
                syncPreferences.edit().putLong("generation", generation).apply()
                if (healthConnect.enabled) HealthConnectWorker.enqueue(context)
                club.touchtech.openmemeband.backup.DriveBackup.get(context).onNewData()
                scope.launch(Dispatchers.IO) { runCatching { PersonalAlertNotifier.check(context, store) } }
                scope.launch(Dispatchers.IO) { runCatching { IrregularRhythmNotice.check(context, store, onWrist = rhythmOnWrist) } }
                if (SleepBriefing.coversToday(context)) {
                    SleepBriefing.onNewData(context)
                } else {
                    scope.launch(Dispatchers.IO) { runCatching { MorningNotification.maybeNotifyLatestNight(context, store) } }
                }
            }
        }
        scope.launch {
            // Notes that go to Health Connect too: breathing sessions, planned workouts, strength sets, how hard a workout was, a weight or height typed.
            merge(WellbeingStore.changes.drop(1), TrainingPlanStore.changes.drop(1), StrengthLogStore.changes.drop(1), FeltEffortStore.changes.drop(1), TypedBodyStore.changes.drop(1)).collect {
                syncPreferences.edit().putLong("generation", syncPreferences.getLong("generation", 0L) + 1L).apply()
                if (healthConnect.enabled) HealthConnectWorker.enqueue(context)
            }
        }
        recordings.start()
        syncer.onLost = {
            cpap.lost()
            airSense.lost()
        }
        syncer.start()
        syncer.backfillOnce()
        syncer.correctSleepReadingsOnce()
        syncer.recoverNightsOnce()
        syncer.joinWorkoutTwinsOnce()
        syncer.fillDroppedOnce()
        syncer.fillSummaryFieldsOnce()
        syncer.fillMotionOnce()
        syncer.fillBreathingOnce()
        syncer.recoverMinutesOnce()
        syncer.readAlertsOnce()
        cpap.start()
        airSense.readIfDue()
        gps.start()
        phone.takeUp()
        scope.launch { syncer.completedWithData.collect { gps.onSynced() } }
        scope.launch { store.changes.collect { awaited.onSynced() } }
        scope.launch { followLogins() }
        scope.launch {
            while (true) {
                delayWithSleep(BACKGROUND_SYNC_MS)
                syncAutomatically(minGapMillis = BACKGROUND_SYNC_MS / 2)
                cpap.readIfDue()
                airSense.readIfDue()
            }
        }
    }

    /** Notes each login of the band and reads what it has: at once for whoever is looking, a few seconds later in the background. */
    internal suspend fun followLogins() {
        connection.state.map { (it as? LinkState.Connected)?.login }.distinctUntilChanged().collectLatest { login ->
            loginRead = false
            loginSynced = false
            if (login == null) return@collectLatest
            val goneMs = synchronized(turns) {
                // Lost and back before this looked: what was going on with the band before ends first.
                if (wasReady) end()
                club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore.record(context, connected = true, note = "ready")
                wasReady = true
                lostAt?.let { SystemClock.elapsedRealtime() - it } ?: Long.MAX_VALUE
            }
            phone.onConnected()
            // The settings have the link to themselves first, but nobody should wait for the day because of them.
            withTimeoutOrNull(SYNC_AFTER_LOGIN_MS) { looked.first { it } }
            syncer.awaitInterruptedSync()
            if (connection.isReady) {
                // Whoever is looking is up. The page may have asked for the files already, and then that pass will do.
                syncer.sync(background = !looked.value, minGapMillis = 1)
                loginRead = true
                // A page asks as soon as it knows of the band, but not one that never noticed that it was gone.
                if ((liveWatchers > 0 || pulseFor.isNotEmpty()) && liveAskedAt <= (lostAt ?: 0L)) askLive("live stats on")
                // Not after the rest: the recording of a night takes minutes, and gives way to who waits for a workout.
                awaited.onConnected()
                syncer.awaitSync()
                gps.onSynced(reconnected = true)
            }
            loginSynced = true
            // Whoever left the phone at home may have ended a workout at the door. Nothing tells of that one, and its record takes a while.
            // Nor may anything tell the end of the one that was going on as the link was lost.
            fun mayBeOver() = goneMs >= LONG_GONE_MS || gps.unsure
            LOOK_AGAIN_MS.forEach { wait ->
                if (mayBeOver()) delayWithSleep(wait)
                if (mayBeOver()) syncAutomatically()
            }
        }
    }

    fun setAutomaticHealthConnect(enabled: Boolean) {
        healthConnect.enabled = enabled
        if (enabled) {
            HealthConnectWorker.schedulePeriodic(context)
            HealthConnectWorker.enqueue(context)
            goOnWithHistory()
        } else {
            HealthConnectWorker.cancel(context)
        }
    }

    /** Whether what another app already has is left out. Changed, what was held back goes, or what is there twice is taken back. */
    fun leaveSharedOut(on: Boolean) {
        healthConnect.skipShared = on
        if (healthConnect.enabled) HealthConnectWorker.enqueue(context)
    }

    /** Returns false on a transient failure so the system can retry with backoff. */
    internal suspend fun exportPending(): Boolean = pendingExportLock.withLock {
        if (!healthConnect.enabled) return@withLock true
        val generation = syncPreferences.getLong("generation", 0L)
        val hasPending = generation != syncPreferences.getLong("exported", 0L)
        when (healthConnect.exportAutomatically(hasPending)) {
            HealthConnectExport.AutomaticResult.EXPORTED ->
                syncPreferences.edit().putLong("exported", generation).apply()
            HealthConnectExport.AutomaticResult.SKIPPED -> Unit
            HealthConnectExport.AutomaticResult.RETRY -> return@withLock false
        }
        true
    }

    /** Everything, or [only] one kind, goes to Health Connect from the first day there is. It takes minutes, and goes on with the app closed. */
    fun askForHistory(only: String? = null): Job = scope.launch(Dispatchers.IO) {
        healthConnect.askForHistory(only)
        goOnWithHistory()
    }

    /** What is left of it goes now, whenever the next try would have been. */
    fun goOnWithHistory() {
        if (healthConnect.history.value != null) HealthConnectWorker.sendHistory(context, ExistingWorkPolicy.REPLACE)
    }

    fun dropHistory() {
        healthConnect.dropHistory()
        HealthConnectWorker.cancelHistory(context)
    }

    /** The history that was asked for, piece by piece. False when the rest is to be tried again later. */
    internal suspend fun sendHistory(): Boolean {
        while (healthConnect.enabled) {
            val history = healthConnect.history.value ?: break
            // After the last piece all counts as sent, so what is new since it was asked for goes before.
            if (history.ends && !exportPending()) {
                healthConnect.holdHistory()
                return false
            }
            if (!healthConnect.sendHistory()) return false
        }
        return true
    }

    /** Reads what other apps changed in Health Connect, unless that was done less than [minGapSeconds] ago. Turned off, only tells when it was. */
    suspend fun readOthers(background: Boolean = false, minGapSeconds: Long = OTHERS_GAP_S) {
        withContext(Dispatchers.IO) { if (healthConnect.enabled) others.pull(background, minGapSeconds) else others.recall() }
    }

    /** The band is out of reach. Told by another thread, which may come so late that the band is back: then what has begun with it, [followLogins], goes on. */
    fun onDisconnected() = synchronized(turns) { if (!connection.isReady) end() }

    private fun end() {
        if (wasReady) {
            wasReady = false
            lostAt = SystemClock.elapsedRealtime()
            club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore.record(context, connected = false, note = "disconnected")
        }
        syncer.onDisconnected()
        gps.onDisconnected()
        phone.onDisconnected()
        awaited.onDisconnected()
        _live.value = null
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.ActivityFileIds -> syncer.onBand(event)
            is Incoming.StudyFileIds -> recordings.onBand(event)
            // One still in the queue when the link dropped would come back as a live reading.
            is Incoming.Realtime -> if (!connection.isReady) {
                return
            } else if (liveWatchers > 0 || pulseFor.isNotEmpty()) {
                val stats = event.stats.copy(band = bandInUse())
                gps.onPulse(stats)
                phone.onPulse(stats)
                after.onPulse(stats)
                walk.onPulse(stats)
                heard.tryEmit(stats)
                if (liveWatchers > 0) {
                    liveHeardAt = SystemClock.elapsedRealtime()
                    _live.value = stats
                    _liveUpdates.tryEmit(stats)
                }
            } else {
                connection.send(ActivitySync.realtime(false), "live stats off (nobody watching)")
            }
            else -> if (!phone.onBand(event)) {
                gps.onBand(event)
            } else if (phone.state.value.live != null) {
                // With one of the phone's own going, the wrist's is over, whether anyone heard of that or not.
                gps.giveWay()
            } else {
                // The page of one that is just over, or already that of the next one.
                ((event as? Incoming.Workout)?.message as? WorkoutMessage.Open)?.let(gps::overheard)
            }
        }
    }

    /** The number of the band that is talking, see [bandNumber]: what it counts is only its own. */
    private fun bandInUse(): Int = connection.readyAddress?.let { address -> bandNumbers.getOrPut(address) { store.bandNumber(address) } } ?: 1

    /** Screens call this when they show or hide live steps and heart rate. */
    @Synchronized
    fun watchLive(on: Boolean) {
        liveWatchers = (liveWatchers + if (on) 1 else -1).coerceAtLeast(0)
        if (on && liveWatchers == 1) {
            askLive("live stats on")
            // Beside a live number, what is stored shouldn't be as old as the last time somebody watched one.
            if (loginSynced) syncIfStale()
            watching?.cancel()
            watching = scope.launch {
                // The live numbers are not stored: what the band measures meanwhile comes in its files.
                launch {
                    while (true) {
                        delay(LIVE_SYNC_MS)
                        syncAutomatically(minGapMillis = LIVE_SYNC_MS / 2)
                    }
                }
                while (true) {
                    delay(LIVE_CHECK_MS)
                    renewLive()
                }
            }
        }
        if (!on && liveWatchers == 0) {
            watching?.cancel()
            watching = null
            if (pulseFor.isEmpty()) connection.send(ActivitySync.realtime(false), "live stats off")
            _live.value = null
        }
        // Only now, as what waits for it asks for the number itself if nobody has.
        looked.value = liveWatchers > 0
    }

    private fun askLive(why: String, again: Boolean = false) {
        liveAskedAt = SystemClock.elapsedRealtime()
        liveAskedAgain = again
        connection.send(ActivitySync.realtime(true), why)
    }

    /**
     * Nobody has timed whether the band counts aloud every second or only when a number changes. So when it goes quiet it is
     * asked again, which tells a steady pulse from one that stopped coming, and that one isn't live any more. A first request without an
     * answer is made again as soon: it may have got lost among all that is said after a login.
     */
    private fun renewLive() {
        val now = SystemClock.elapsedRealtime()
        val quiet = now - liveHeardAt
        if (quiet < LIVE_QUIET_MS) return
        if (quiet >= LIVE_OLD_MS) _live.value = null
        val gap = if (_live.value != null || !liveAskedAgain) LIVE_QUIET_MS else LIVE_ASK_AGAIN_MS
        if (connection.isReady && now - liveAskedAt >= gap) askLive("live stats on (none came)", again = true)
    }

    @Synchronized
    private fun workoutPulse(who: String, on: Boolean) {
        if (on) {
            pulseFor += who
            connection.send(ActivitySync.realtime(true), "live stats on (workout)")
        } else if (pulseFor.remove(who) && pulseFor.isEmpty() && liveWatchers == 0) {
            connection.send(ActivitySync.realtime(false), "live stats off (workout)")
        }
    }

    private fun followPulse() = after.begin()

    /** Whether a workout outdoors may use the phone's location. */
    fun useLocation(on: Boolean) {
        gps.setEnabled(on)
        phone.checkLocation()
    }

    private fun zones(sport: Int) = EffortCalc.limits(context, maxHeartRate(), sport, System.currentTimeMillis() / 1000)

    /** Opening the health screens syncs, at most every 5 minutes. */
    fun syncIfStale() = syncer.sync(background = false, minGapMillis = SCREEN_SYNC_GAP_MS)

    /** Someone opened the app and wants to see what the band has measured since. Right after a login its own sync is about to do that. */
    fun onAppOpened() {
        // A workout just ended doesn't wait for the five minutes.
        if (loginSynced && !syncIfStale()) awaited.look()
        cpap.readIfDue(opened = true)
        airSense.readIfDue(opened = true)
        // With the app closed Android may not have let it see what other apps have.
        if (healthConnect.enabled && healthConnect.history.value?.failed == true) goOnWithHistory()
    }

    /** Returns once the night is in: the phone is kept awake only as long as this takes. */
    internal suspend fun syncNearWake() {
        syncAutomatically(minGapMillis = 10 * 60_000L)
        syncer.awaitSync()
    }

    /** The band says that its wearer fell asleep or woke up, and once they are up the night is fetched without anyone opening the app. */
    fun onAsleep(now: Boolean) {
        val wokeUp = asleep && !now
        asleep = now
        if (!wokeUp) return
        scope.launch {
            delayWithSleep(NIGHT_KEPT_MS, lookMillis = NIGHT_KEPT_MS / 10)
            syncAutomatically()
        }
        lookingForNight?.cancel()
        lookingForNight = scope.launch { airSense.lookForNight() }
    }

    private fun syncAutomatically(minGapMillis: Long = 0L): Boolean =
        syncer.sync(background = true, minGapMillis = minGapMillis)

    fun report(): List<String> = syncer.report() + recordings.report() + cpap.report() + airSense.report() + omronReport() + gps.report() + awaited.report() + phone.report() + after.report() + walk.report() +
        listOf("Health Connect: ${if (healthConnect.enabled) "on" else "off"}, last ${healthConnect.status.value.lastResult ?: "never"}") +
        listOfNotNull(healthConnect.history.value?.let { "Health Connect, ${it.only ?: "whole"} history: ${(it.done * 100).toInt()}% sent${if (it.failed) ", the last try failed" else ""}" }) +
        others.state.value.let { listOf("Health Connect, other apps: ${if (it.lastReadMillis == null) "never read" else "read"}, failed: ${it.failed.ifEmpty { "none" }}") }

    private fun omronReport() = omron.flatMap { (model, reader) -> reader.report() + listOfNotNull(omronWatch.getValue(model).report()?.let { "$reader $it" }) }

    fun log(line: String) = LogBook.i(line)

    private companion object {
        const val WRIST = "wrist"
        const val PHONE = "phone"
        const val AFTER = "after"
        const val WALK = "walk"
        const val SYNC_AFTER_LOGIN_MS = 8_000L

        /** Out of reach for this long the band may have begun and ended a workout that it keeps. */
        const val LONG_GONE_MS = 60_000L

        /** After the sync of a login. The only real record that was timed was there after 6 minutes, and not yet after 5 seconds. */
        val LOOK_AGAIN_MS = listOf(10_000L, 20_000L, 60_000L, 5 * 60_000L)
        const val BACKGROUND_SYNC_MS = 60 * 60_000L
        const val SCREEN_SYNC_GAP_MS = 5 * 60_000L

        /** Room for the band to write down the night that it says is over. Nobody has timed that. */
        const val NIGHT_KEPT_MS = 10_000L
        const val OTHERS_GAP_S = 5 * 60L
        const val LIVE_SYNC_MS = 5 * 60_000L
        const val LIVE_CHECK_MS = 5_000L
        const val LIVE_QUIET_MS = 10_000L
        const val LIVE_OLD_MS = 20_000L
        const val LIVE_ASK_AGAIN_MS = 30_000L
    }
}

/**
 * What [join] makes of two states, worked out whenever someone asks. A `stateIn` has the old answer until a coroutine of its own had its
 * turn, and what goes by the first answer, such as a rule that ends with the workout, would act on it.
 */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private fun <A, B, T> joined(a: StateFlow<A>, b: StateFlow<B>, join: (A, B) -> T): StateFlow<T> = object : StateFlow<T> {
    override val value: T get() = join(a.value, b.value)
    override val replayCache: List<T> get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        combine(a, b) { one, other -> join(one, other) }.distinctUntilChanged().collect(collector)
        awaitCancellation()
    }
}
