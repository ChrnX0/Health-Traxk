package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.features.Incoming
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Health data: file sync, the local store, Health Connect export, live stats and phone GPS for workouts. */
class HealthHub(private val context: Context, private val connection: BandLink, private val scope: CoroutineScope) {
    val store = HealthStore.get(context)
    val healthConnect = HealthConnectExport(context, store)
    private val syncPreferences = context.getSharedPreferences("health_connect_sync", Context.MODE_PRIVATE)
    private val pendingExportLock = Mutex()
    val syncer = ActivitySyncer(context, connection, scope, store)

    /** The profile's highest heart rate, given by the feature hub, which holds the profile. */
    var maxHeartRate: () -> Int? = { null }
    val gps = PhoneGps(
        context, connection, scope, store,
        zones = { sport -> EffortCalc.limits(context, maxHeartRate(), sport, System.currentTimeMillis() / 1000) },
    ) { syncer.sync(background = true) }
    val importer = MiFitnessImport(context, store, scope)

    private val _live = MutableStateFlow<RealtimeStats?>(null)
    private val _liveUpdates = MutableSharedFlow<RealtimeStats>(extraBufferCapacity = 64)

    /** Latest 8/47 update while a screen is watching; null otherwise. */
    val live: StateFlow<RealtimeStats?> = _live.asStateFlow()
    /** Individual received packets, including equal values; these are not independent sensor samples. */
    val liveUpdates = _liveUpdates.asSharedFlow()

    /** Set while a connection is in the history, so an attempt that never got through isn't logged as a drop. */
    @Volatile private var wasReady = false

    @Volatile
    private var liveWatchers = 0
    private var liveSync: Job? = null

    fun start() {
        if (healthConnect.enabled) HealthConnectWorker.schedulePeriodic(context)
        SleepBriefing.schedule(context)
        BandSyncPlan.schedule(context)
        BedtimeReminder.schedule(context)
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
                club.touchtech.openmemeband.backup.DriveBackup.get(context).enqueueNow()
                scope.launch(Dispatchers.IO) { runCatching { PersonalAlertNotifier.check(context, store) } }
                if (SleepBriefing.enabled(context)) {
                    SleepBriefing.onNewData(context)
                } else {
                    scope.launch(Dispatchers.IO) { runCatching { MorningNotification.maybeNotifyLatestNight(context, store) } }
                }
            }
        }
        syncer.start()
        syncer.backfillOnce()
        syncer.hrvBackfillOnce()
        syncer.fillDroppedOnce()
        gps.start()
        scope.launch {
            connection.state.map { it is LinkState.Connected }.distinctUntilChanged().collectLatest { connected ->
                if (!connected) return@collectLatest
                club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore.record(context, connected = true, note = "ready")
                wasReady = true
                delay(SYNC_AFTER_LOGIN_MS)
                syncer.awaitInterruptedSync()
                if (connection.isReady) {
                    syncAutomatically()
                    if (liveWatchers > 0) connection.send(ActivitySync.realtime(true), "live stats on")
                }
            }
        }
        scope.launch {
            while (true) {
                delay(BACKGROUND_SYNC_MS)
                syncAutomatically(minGapMillis = BACKGROUND_SYNC_MS / 2)
            }
        }
    }

    fun setAutomaticHealthConnect(enabled: Boolean) {
        healthConnect.enabled = enabled
        if (enabled) {
            HealthConnectWorker.schedulePeriodic(context)
            HealthConnectWorker.enqueue(context)
        } else {
            HealthConnectWorker.cancel(context)
        }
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

    fun onDisconnected() {
        if (wasReady) {
            wasReady = false
            club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore.record(context, connected = false, note = "disconnected")
        }
        syncer.onDisconnected()
        gps.onDisconnected()
        _live.value = null
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.ActivityFileIds -> syncer.onBand(event)
            is Incoming.Realtime -> if (liveWatchers > 0) {
                _live.value = event.stats
                _liveUpdates.tryEmit(event.stats)
            } else {
                connection.send(ActivitySync.realtime(false), "live stats off (nobody watching)")
            }
            else -> gps.onBand(event)
        }
    }

    /** Screens call this when they show or hide live steps and heart rate. */
    @Synchronized
    fun watchLive(on: Boolean) {
        liveWatchers = (liveWatchers + if (on) 1 else -1).coerceAtLeast(0)
        if (on && liveWatchers == 1) {
            connection.send(ActivitySync.realtime(true), "live stats on")
            // Live readings arrive separately. Leave the initial file sync to onReady(), then fetch
            // history in batches so live data and feature setup don't trigger competing startup work.
            liveSync?.cancel()
            liveSync = scope.launch {
                while (true) {
                    delay(LIVE_SYNC_MS)
                    syncAutomatically(minGapMillis = LIVE_SYNC_MS / 2)
                }
            }
        }
        if (!on && liveWatchers == 0) {
            liveSync?.cancel()
            liveSync = null
            connection.send(ActivitySync.realtime(false), "live stats off")
            _live.value = null
        }
    }

    /** Opening the health screens syncs, at most every 5 minutes. */
    fun syncIfStale() = syncer.sync(background = false, minGapMillis = SCREEN_SYNC_GAP_MS)

    internal fun syncNearWake() = syncAutomatically(minGapMillis = 10 * 60_000L)

    private fun syncAutomatically(minGapMillis: Long = 0L): Boolean =
        syncer.sync(background = true, minGapMillis = minGapMillis)

    fun report(): List<String> = syncer.report() + gps.report() +
        listOf("Health Connect: ${if (healthConnect.enabled) "on" else "off"}, last ${healthConnect.status.value.lastResult ?: "never"}")

    fun log(line: String) = LogBook.i(line)

    private companion object {
        const val SYNC_AFTER_LOGIN_MS = 8_000L
        const val BACKGROUND_SYNC_MS = 60 * 60_000L
        const val SCREEN_SYNC_GAP_MS = 5 * 60_000L
        const val LIVE_SYNC_MS = 5 * 60_000L
    }
}
