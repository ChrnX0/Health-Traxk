package club.touchtech.openmemeband.ui.health

import android.app.Application
import android.database.sqlite.SQLiteException
import android.os.Bundle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.Counted
import club.touchtech.openmemeband.health.DayExtremes
import club.touchtech.openmemeband.health.Heard
import club.touchtech.openmemeband.health.Pulses
import club.touchtech.openmemeband.health.ExternalKinds
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.HealthConnectWorker
import club.touchtech.openmemeband.health.HealthDataExport
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.LocalRecords
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.health.PhoneDay
import club.touchtech.openmemeband.health.RecordCount
import club.touchtech.openmemeband.health.RecordKind
import club.touchtech.openmemeband.health.RecordTime
import club.touchtech.openmemeband.health.RouteExport
import club.touchtech.openmemeband.health.SleepPdfReport
import club.touchtech.openmemeband.health.SleepReportExport
import club.touchtech.openmemeband.health.alerts
import club.touchtech.openmemeband.health.external
import club.touchtech.openmemeband.health.externalCounts
import club.touchtech.openmemeband.health.hrvFor
import club.touchtech.openmemeband.health.localizedHealthExport
import club.touchtech.openmemeband.health.manual
import club.touchtech.openmemeband.health.measured
import club.touchtech.openmemeband.health.measuredUntil
import club.touchtech.openmemeband.health.minutes
import club.touchtech.openmemeband.health.missing
import club.touchtech.openmemeband.health.newestExternal
import club.touchtech.openmemeband.health.pendingHealthExportCount
import club.touchtech.openmemeband.health.pendingHealthFileCount
import club.touchtech.openmemeband.health.recorded
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.stages
import club.touchtech.openmemeband.health.summary
import club.touchtech.openmemeband.health.told
import club.touchtech.openmemeband.health.unparsedRawCount
import club.touchtech.openmemeband.health.workouts
import club.touchtech.openmemeband.omron.OmronReader
import club.touchtech.openmemeband.protocol.activity.AlertEpisode
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.Extreme
import club.touchtech.openmemeband.protocol.activity.HealthReportPeriod
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.MissingReadings
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.RoutePrivacy
import club.touchtech.openmemeband.protocol.activity.ShownDay
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.ui.settings.healthMetricLabel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class VitalReading(val second: Int, val value: Int, val origin: HealthStore.ReadingOrigin)

/** One day of synced data, already reduced for the dashboard. */
data class DayData(
    val date: LocalDate,
    val hasData: Boolean,
    val steps: Int?,
    val distanceM: Int?,
    val activeKcal: Int?,
    /** Resolved steps & active-calorie context used when overlaying live counters. */
    val activity: DailyTotals.DailyActivity = DailyTotals.DailyActivity(steps, activeKcal),
    val standingHours: Int?,
    val restingHr: Int?,
    val avgHr: Int?,
    val avgStress: Int?,
    val avgSpo2: Int?,
    val vitality: Int?,
    val vitalityToday: Int?,
    /** Steps per hour of the day; null for an hour with no reading at all (not worn, not synced). */
    val hourlySteps: List<Int?>,
    /** (seconds since local midnight, value) */
    val heartRate: List<Pair<Int, Int>>,
    val stress: List<Pair<Int, Int>>,
    val spo2: List<Pair<Int, Int>>,
    val manual: List<HealthStore.Manual>,
    val heartReadings: List<VitalReading>,
    val stressReadings: List<VitalReading>,
    val oxygenReadings: List<VitalReading>,
    /** The band's body-energy score, 1–100, minute by minute. */
    val energyReadings: List<VitalReading>,
    val daySeconds: Int,
    val extremes: DayExtremes,
    /** What the band noticed by itself, by when it began. */
    val alerts: List<AlertEpisode>,
    /** The times in which the band is known not to have been worn, and why, by when they began. */
    val missing: List<MissingReadings.Stretch> = emptyList(),
) {
    /** Whether the band was away for so much of the day that what is missing isn't waiting for a sync. */
    val explained: Boolean = MissingReadings.explain(missing, daySeconds.toLong())
    val minHr: Int? = extremes.lowestHr?.value
    val maxHr: Int? = extremes.highestHr?.value

    /** (seconds since local midnight, score) */
    val energy: List<Pair<Int, Int>> = energyReadings.map { it.second to it.value }

    /** The day with the pulse heard live in it: "131 bpm now" can't stand beside a day that never went over 74. */
    internal fun heard(counted: Counted?): DayData {
        val lowest = counted?.heardHere { it.lowest } ?: return this
        val highest = counted.heardHere { it.highest } ?: return this
        return copy(
            extremes = extremes.copy(
                lowestHr = Extreme.lowest(listOf(lowest), extremes.lowestHr),
                highestHr = Extreme.highest(listOf(highest), extremes.highestHr),
            ),
        )
    }

    /** The day's last pulse and its second, as in [heartRate]: those end at the last sync, and the band may have said one since. */
    internal fun lastPulse(counted: Counted?): Pair<Int, Int>? =
        listOfNotNull(heartRate.lastOrNull(), counted?.heardHere { it.last }).maxByOrNull { it.first }

    private fun Counted.heardHere(which: (Pulses) -> Heard): Pair<Int, Int>? {
        val heard = pulses?.takeIf { date == this@DayData.date }?.let(which) ?: return null
        return (heard.at - date.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()).toInt() to heard.bpm
    }
}

/** [hrv] is the night's overnight RMSSD in ms, when one could be worked out (never for naps). */
data class SleepNight(val session: HealthStore.Sleep, val stages: List<HealthStore.Stage>, val hrv: Double? = null)

/** The day shown is written to [saved], so that the app comes back to it after Android ended it in the background. */
class HealthViewModel(application: Application, saved: SavedStateHandle) : AndroidViewModel(application) {
    private val hub = application.features.health
    val store = hub.store

    /** The account of the CPAP's maker: whether somebody is signed in, and how the readings go. */
    internal val cpap: StateFlow<MyAirSyncer.State> = hub.cpap.state

    /** The CPAP itself: whether it is paired with this phone, and how the readings go. */
    internal val airSense: StateFlow<AirSenseReader.State> = hub.airSense.state

    /** The person's own scale and blood pressure monitor. */
    internal val omron: Map<OmronModel, StateFlow<OmronReader.State>> = hub.omron.mapValues { it.value.state }
    val sync = hub.syncer.status
    val liveUpdates = hub.liveUpdates
    val healthConnect = hub.healthConnect.status

    /** How far the whole history is on its way to Health Connect, while one is. */
    val history = hub.healthConnect.history

    /** Bumps when the stored data changes. */
    val changes get() = store.changes

    internal val pendingHealthFiles = combine(store.changes, healthConnect) { _, _ -> store.pendingHealthFileCount() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val workout = hub.workout

    /** The workouts begun from here. */
    val phone = hub.phone

    /** The last one that ended on the wrist, until it is in the list. */
    val awaited = hub.awaited

    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val _today = MutableStateFlow(LocalDate.now())

    /** The current date. Screens read it from here, so they move on when midnight passes. */
    val today: StateFlow<LocalDate> = _today.asStateFlow()

    private val _day = MutableStateFlow(saved.get<Bundle>(SHOWN)?.let(::shownBefore) ?: _today.value)
    val day: StateFlow<LocalDate> = _day.asStateFlow()

    /** The day in [before], unless it was the date itself: that moves on with the calendar. */
    private fun shownBefore(before: Bundle): LocalDate =
        ShownDay.afterDateChange(LocalDate.ofEpochDay(before.getLong(SHOWN)), LocalDate.ofEpochDay(before.getLong(DATE)), _today.value)

    /** What the band had counted today when it last said so; null until it does. */
    val counted: StateFlow<Counted?> = combine(hub.counters.state, _today) { days, today -> days[today] }
        .stateIn(viewModelScope, SharingStarted.Eagerly, hub.counters.state.value[_today.value])

    /** [counted], with the pulse of the band's latest packet while a screen watches. */
    val live: StateFlow<RealtimeStats?> = combine(hub.live, counted, ::now)
        .stateIn(viewModelScope, SharingStarted.Eagerly, now(hub.live.value, counted.value))

    /** Only the pulse comes from the packet itself: its count has no date, and just after midnight it can still be yesterday's. */
    private fun now(live: RealtimeStats?, counted: Counted?): RealtimeStats? =
        counted?.stats?.copy(heartRate = live?.heartRate) ?: live?.let { RealtimeStats(null, null, it.heartRate, null) }

    /** Looks at the calendar again; a screen that was on today follows it. */
    fun followDate() {
        PhoneDay.follow()
        val now = LocalDate.now()
        val before = _today.value
        if (now == before) return
        _today.value = now
        _day.value = ShownDay.afterDateChange(_day.value, before, now)
    }

    private val _toast = Channel<String>(Channel.BUFFERED)

    /** One-shot messages, each delivered once and in order. */
    val toast: Flow<String> = _toast.receiveAsFlow()

    init {
        saved.setSavedStateProvider(SHOWN) {
            Bundle().apply {
                putLong(SHOWN, _day.value.toEpochDay())
                putLong(DATE, _today.value.toEpochDay())
            }
        }
        viewModelScope.launch {
            val app = getApplication<Application>()
            hub.healthConnect.historySent.collect { history ->
                val kind = history.only
                tell(
                    when {
                        history.sent.isEmpty() -> app.getString(R.string.traxk_hc_no_records)
                        kind == null -> app.getString(R.string.hcx_history_sent)
                        else -> app.getString(R.string.hcx_kind_sent, app.getString(healthMetricLabel(kind)))
                    },
                )
            }
        }
    }

    private val days = DayCache(store.changes, ::load)

    /** What's already known about [date], to show before [dayData] has loaded it afresh. */
    fun cachedDay(date: LocalDate): DayData? = days.cached(date)?.heard(counted.value)

    /** One day's data for a pager page, reloaded when the store changes. */
    fun dayData(date: LocalDate): Flow<DayData> = combine(days.flow(date), counted) { day, counted -> day.heard(counted) }.distinctUntilChanged()

    /** Reads [date] for a page that is about to show it, unless it is known already. */
    suspend fun know(date: LocalDate) = days.know(date)

    /** Reads the days next to [date] ahead of time, so stepping to one shows it without a wait. */
    fun warmAround(date: LocalDate) {
        val today = LocalDate.now()
        // Only the latest day's neighbours matter; stepping on quickly drops the read-ahead before it.
        warming?.cancel()
        warming = viewModelScope.launch {
            listOf(date.minusDays(1), date.plusDays(1), date.minusDays(2)).filter { !it.isAfter(today) }.forEach { days.warm(it) }
        }
    }

    private var warming: Job? = null

    val nights: StateFlow<List<SleepNight>?> = store.changes.map {
        // Include all supported saved offsets around the 30 local dates shown in reports.
        val (from, to) = HealthReportPeriod.sleepQueryBounds(LocalDate.now(zone), 30)
        val nights = store.sleeps(from, to)
        val stages = store.stages(nights)
        nights.map { SleepNight(it, stages.getValue(it), if (it.nap) null else store.hrvFor(it.start, it.end)) }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val workouts: StateFlow<List<HealthStore.Workout>?> = store.changes.map { store.workouts().map(store::told) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Shows [date], unless it hasn't come yet. */
    fun showDay(date: LocalDate) {
        if (!date.isAfter(LocalDate.now())) _day.value = date
    }

    fun syncNow() {
        hub.syncer.sync(background = false)
    }

    fun syncIfStale() {
        hub.syncIfStale()
    }

    fun watchLive(on: Boolean) = hub.watchLive(on)

    /** Tells [message] over whatever is open. */
    fun tell(message: String) {
        _toast.trySend(message)
    }

    private val _healthConnectEnabled = MutableStateFlow(hub.healthConnect.enabled)
    val healthConnectEnabledFlow: StateFlow<Boolean> = _healthConnectEnabled.asStateFlow()

    fun setHealthConnect(on: Boolean) {
        hub.setAutomaticHealthConnect(on)
        _healthConnectEnabled.value = on
    }

    val healthConnectEnabled: Boolean get() = hub.healthConnect.enabled

    fun healthConnectAvailability() = hub.healthConnect.availability()

    /** What the user allowed, or null when Health Connect gives no answer, which isn't the same as nothing. */
    suspend fun healthConnectGranted(): Set<String>? = hub.healthConnect.grantedOrNull()

    fun healthConnectTypeStatuses() = hub.healthConnect.typeStatuses()

    /** What to ask Health Connect for on this phone. */
    suspend fun healthConnectWanted(): Set<String> = withContext(Dispatchers.IO) { hub.healthConnect.wanted() }

    internal suspend fun latestPressure(): ExternalRow? = withContext(Dispatchers.IO) { hub.healthConnect.latestPressure() }

    /** How the reading of other apps' records is going. */
    val others = hub.others.state

    /** Goes on when the page that asked for it is left. */
    fun readOthers(minGapSeconds: Long = 60L): Job = viewModelScope.launch { hub.readOthers(minGapSeconds = minGapSeconds) }

    /** Whether what other apps record comes in now. Otherwise what was copied before stays as it is, until the user erases it. */
    suspend fun readsOthers(): Boolean = healthConnectEnabled && healthConnectGranted().orEmpty().let { granted -> ExternalKinds.ALL.any { it.permission in granted } }

    /** Erases what was copied from other apps, only here. */
    fun forgetOthers() {
        viewModelScope.launch(Dispatchers.IO) {
            val count = hub.others.forget()
            tell(getApplication<Application>().getString(R.string.traxk_delete_done_count, count))
        }
    }

    /** The newest of every kind. Of what adds up, the whole day so far by that app: one of its records alone says nothing. */
    internal suspend fun otherAppsNewest(): Map<String, ExternalRow> = withContext(Dispatchers.IO) {
        hub.store.newestExternal(System.currentTimeMillis() / 1000).mapValues { (key, row) ->
            val kind = ExternalKinds.byKey(key)
            if (kind?.allDay != true) return@mapValues row
            val day = Instant.ofEpochSecond(row.start).atZone(ZoneId.systemDefault()).toLocalDate()
            fun at(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
            row.copy(value = hub.store.external(key, at(day), at(day.plusDays(1))).filter { it.app == row.app }.sumOf { it.value })
        }
    }

    internal suspend fun otherAppsCounts(): Map<String, Int> = withContext(Dispatchers.IO) { hub.store.externalCounts() }

    /** All that the own devices and other apps have of [kind] from [from] until [to], newest first. A measurement that both have is there twice. */
    internal suspend fun recorded(kind: String, from: Long, to: Long): List<ExternalRow> = withContext(Dispatchers.IO) { hub.store.recorded(kind, from, to) }

    /** The last of them, however long ago. */
    internal suspend fun lastMeasured(kind: String): ExternalRow? = withContext(Dispatchers.IO) { hub.store.measured(kind, 0, measuredUntil(), limit = 1).firstOrNull() }

    /** All of it, or [only] one kind. */
    fun sendHistory(only: String? = null) {
        hub.askForHistory(only)
    }

    fun stopHistory() {
        hub.dropHistory()
        tell(getApplication<Application>().getString(R.string.hcx_history_stopped))
    }

    /** Sends and reads, in that order. */
    fun exportNow(full: Boolean = false) {
        viewModelScope.launch {
            launch { hub.readOthers(minGapSeconds = 0L) }
            val result = withContext(Dispatchers.IO) { hub.healthConnect.export(full) }
            hub.goOnWithHistory()
            tell(localizedHealthExport(getApplication(), result))
        }
    }

    fun shareRoute(
        workout: Long,
        format: RouteExport.Format,
        trimEndpointsMeters: Double = 0.0,
        zones: List<RoutePrivacy.Zone> = emptyList(),
    ) {
        viewModelScope.launch {
            runCatching { RouteExport.share(getApplication(), store, workout, format, trimEndpointsMeters, zones) }.onFailure {
                LogBook.w("Route export failed", it)
                tell(getApplication<Application>().getString(R.string.traxk_export_failed))
            }
        }
    }

    internal suspend fun sleepReport(night: SleepDays.Day<HealthStore.Sleep>) = SleepReportExport.report(store, night)

    fun shareSleepPdf(nights: List<Pair<LocalDate, SleepDays.Day<HealthStore.Sleep>?>>) {
        viewModelScope.launch {
            try {
                SleepPdfReport.share(getApplication(), store, nights)
            } catch (failure: kotlinx.coroutines.CancellationException) {
                throw failure
            } catch (failure: Exception) {
                LogBook.w("Sleep PDF export failed", failure)
                tell(getApplication<Application>().getString(R.string.traxk_export_failed))
            }
        }
    }

    val batteryAdaptiveSync: StateFlow<Boolean> = hub.syncer.batteryAdaptive

    fun setBatteryAdaptiveSync(enabled: Boolean) {
        hub.syncer.batteryAdaptiveEnabled = enabled
    }

    val importState = hub.importer.state

    /** Audits a Mi Fitness export without modifying local health data (item 018). */
    fun auditMiFitness(uris: List<android.net.Uri>, password: CharArray) {
        hub.importer.audit(uris, password)
    }

    /** Confirms a previously audited Mi Fitness import; then sends the last month to Health Connect if that is on. */
    fun confirmMiFitnessImport() {
        hub.importer.confirmImport(::exportImported)
    }

    /** An import brings days from before the last export, which a usual one no longer goes back to. A history on its way may be past them. */
    private suspend fun exportImported() {
        if (hub.healthConnect.enabled) hub.healthConnect.export(full = true)
        history.value?.let { hub.askForHistory(it.only) }
    }

    /** Cancels a pending Mi Fitness audit preview and wipes its transient password from memory. */
    fun cancelMiFitnessAudit() {
        hub.importer.cancelAudit()
    }

    override fun onCleared() {
        val st = hub.importer.state.value
        if (st.audit != null && !st.running) {
            hub.importer.cancelAudit()
        }
        super.onCleared()
    }

    fun shareCsv() {
        viewModelScope.launch {
            runCatching { HealthDataExport.shareCsv(getApplication(), store, hub.counters.state.value) }.onFailure {
                LogBook.w("CSV export failed", it)
                tell(getApplication<Application>().getString(R.string.traxk_export_failed))
            }
        }
    }

    fun shareJson() {
        viewModelScope.launch {
            try {
                HealthDataExport.shareJson(getApplication(), store, hub.counters.state.value)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                LogBook.w("JSON export failed", error)
                tell(getApplication<Application>().getString(R.string.traxk_json_failed))
            }
        }
    }

    fun shareRawFiles() {
        viewModelScope.launch {
            try {
                RouteExport.shareRawFiles(getApplication(), store)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                LogBook.w("Raw export failed", error)
                tell(getApplication<Application>().getString(R.string.traxk_export_failed))
            }
        }
    }

    fun reparse() {
        hub.syncer.reparseAll()
        tell(getApplication<Application>().getString(R.string.traxk_reparse_started))
    }

    data class SyncQueueSummary(
        val rawFiles: Int,
        val unparsedFiles: Int,
        val pendingHealthConnect: Int,
    )

    suspend fun counts(vararg tables: String): Map<String, Int> = withContext(Dispatchers.IO) { store.counts(*tables) }

    suspend fun syncQueueSummary(): SyncQueueSummary = withContext(Dispatchers.IO) {
        val rawCount = store.counts("raw_files")["raw_files"] ?: 0
        SyncQueueSummary(
            rawFiles = rawCount,
            unparsedFiles = store.unparsedRawCount(),
            pendingHealthConnect = store.pendingHealthExportCount(),
        )
    }

    private val records = LocalRecords(application, store)

    internal suspend fun countRecords(kind: RecordKind, time: RecordTime): RecordCount = withContext(Dispatchers.IO) { records.count(kind, time) }

    /** With [there], what was sent of them leaves Health Connect too: at once, or as soon as it can. */
    internal fun deleteRecords(kind: RecordKind, time: RecordTime, there: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val said = try {
                val gone = records.delete(kind, time, hub.healthConnect.takeIf { there })
                if (there) HealthConnectWorker.enqueue(app)
                app.getString(R.string.traxk_delete_done_count, gone)
            } catch (e: SQLiteException) {
                // To delete takes room too, for the database first writes down what changes. And it is with a full phone that one comes here.
                LogBook.w("Records weren't deleted (${e.javaClass.simpleName})")
                app.getString(R.string.traxk_delete_failed)
            }
            tell(said)
        }
    }

    private val _phoneGpsEnabled = MutableStateFlow(hub.gps.enabled)
    val phoneGpsEnabledFlow: StateFlow<Boolean> = _phoneGpsEnabled.asStateFlow()

    fun setPhoneGps(on: Boolean) {
        hub.useLocation(on)
        _phoneGpsEnabled.value = on
    }

    private fun load(date: LocalDate): DayData {
        val (start, end) = LocalDayWindow.bounds(date, zone)
        val minutes = store.minutes(start, end)
        val summary = store.summary(date)
        val manual = store.manual(start, end)
        fun rel(t: Long) = (t - start).toInt()
        val hourly = MutableList<Int?>(24) { null }
        minutes.forEach { m ->
            m.steps?.let {
                // By the clock: on a day the clocks change, hours since midnight are not the hour it was.
                val h = Instant.ofEpochSecond(m.time).atZone(zone).hour
                hourly[h] = (hourly[h] ?: 0) + it
            }
        }
        val minuteSteps = minutes.mapNotNull { it.steps }.takeIf { it.isNotEmpty() }?.sum()
        fun readings(
            kind: ManualKind,
            value: (HealthStore.Minute) -> Int?,
            origin: (HealthStore.Minute) -> HealthStore.ReadingOrigin,
        ): List<VitalReading> {
            val regular = minutes.mapNotNull { m -> value(m)?.let { VitalReading(rel(m.time), it, origin(m)) } }
            val spot = manual.filter { it.kind == kind }.map { VitalReading(rel(it.time), it.value, it.origin) }
            return (regular + spot).sortedBy { it.second }
        }
        val heartReadings = readings(ManualKind.HEART_RATE, HealthStore.Minute::hr, HealthStore.Minute::hrOrigin)
        val stressReadings = readings(ManualKind.STRESS, HealthStore.Minute::stress, HealthStore.Minute::stressOrigin)
        val oxygenReadings = readings(ManualKind.SPO2, HealthStore.Minute::spo2, HealthStore.Minute::spo2Origin)
        val hrs = heartReadings.map { it.second to it.value }
        val stress = stressReadings.map { it.second to it.value }
        val spo2 = oxygenReadings.map { it.second to it.value }
        fun avg(list: List<Pair<Int, Int>>) = list.takeIf { it.isNotEmpty() }?.map { it.second }?.average()?.roundToInt()
        val minuteKcal = minutes.mapNotNull { it.activeKcal }.takeIf { it.isNotEmpty() }?.sum()
        val minuteKcalFloor = DailyTotals.kcalFloor(minutes.map { it.activeKcal })
        val activity = DailyTotals.resolve(minuteSteps, minuteKcal, minuteKcalFloor, summary?.toSummaryCounters())
        return DayData(
            date = date,
            hasData = minutes.isNotEmpty() || summary != null || manual.isNotEmpty(),
            steps = activity.steps,
            distanceM = minutes.mapNotNull { it.distance }.takeIf { it.isNotEmpty() }?.sum(),
            activeKcal = activity.activeKcal,
            activity = activity,
            standingHours = summary?.standingHours,
            restingHr = summary?.restingHr,
            avgHr = summary?.avgHr ?: avg(hrs),
            avgStress = summary?.avgStress ?: avg(stress),
            avgSpo2 = summary?.avgSpo2 ?: avg(spo2),
            vitality = summary?.vitalityTotal,
            vitalityToday = summary?.vitalityToday,
            hourlySteps = hourly,
            heartRate = hrs,
            stress = stress,
            spo2 = spo2,
            manual = manual,
            heartReadings = heartReadings,
            stressReadings = stressReadings,
            oxygenReadings = oxygenReadings,
            // Only the band writes this one; no import carries it.
            energyReadings = minutes.mapNotNull { m -> m.energy?.let { VitalReading(rel(m.time), it, HealthStore.ReadingOrigin.BAND) } },
            daySeconds = (end - start).toInt(),
            extremes = DayExtremes.of(hrs, spo2, stress, summary, start, (end - start).toInt()),
            alerts = store.alerts(start, end),
            missing = store.missing(start, end),
        )
    }

    private companion object {
        /** The day shown, and what the date was then. */
        const val SHOWN = "day_shown"
        const val DATE = "date"
    }
}
