package club.touchtech.openmemeband.ui.trends

import club.touchtech.openmemeband.health.CpapWithSleep
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.cpapOf
import club.touchtech.openmemeband.health.breathingStretches
import club.touchtech.openmemeband.health.breathing
import club.touchtech.openmemeband.health.breathingFor
import club.touchtech.openmemeband.health.over
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.byMorning
import club.touchtech.openmemeband.health.lengthMinutes
import club.touchtech.openmemeband.health.sleptMinutes
import club.touchtech.openmemeband.protocol.activity.BreathingStretch
import club.touchtech.openmemeband.protocol.activity.MinuteSleepReadings
import club.touchtech.openmemeband.protocol.activity.MotionStretch
import club.touchtech.openmemeband.health.anHour
import club.touchtech.openmemeband.health.motionStretches
import club.touchtech.openmemeband.health.nightMotions
import club.touchtech.openmemeband.health.minutes
import club.touchtech.openmemeband.health.nightHeart
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.DiscoveryHistory
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.allDaySleepRawFiles
import club.touchtech.openmemeband.health.hiddenSleeps
import club.touchtech.openmemeband.health.hrv
import club.touchtech.openmemeband.health.hrvFor
import club.touchtech.openmemeband.health.hrvRawFile
import club.touchtech.openmemeband.health.queueDayExport
import club.touchtech.openmemeband.health.sleepRawFile
import club.touchtech.openmemeband.health.sleepReadingSources
import club.touchtech.openmemeband.health.NightScore
import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.health.SleepAdjustmentsStore
import club.touchtech.openmemeband.health.SleepMarksStore
import club.touchtech.openmemeband.health.SleepScores
import club.touchtech.openmemeband.health.UsualChanges
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.health.first
import club.touchtech.openmemeband.health.pauses
import club.touchtech.openmemeband.health.recordedSleepMinutes
import club.touchtech.openmemeband.health.recordingsOf
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.stages
import club.touchtech.openmemeband.health.stretches
import club.touchtech.openmemeband.health.unusualDays
import club.touchtech.openmemeband.health.usualAverages
import club.touchtech.openmemeband.health.whole
import club.touchtech.openmemeband.health.whyNoNight
import club.touchtech.openmemeband.protocol.activity.KeptRecording
import club.touchtech.openmemeband.protocol.activity.MissingReadings
import club.touchtech.openmemeband.protocol.activity.NightHeart
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.PauseNight
import club.touchtech.openmemeband.protocol.activity.SleepBaseline
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.SleepReading
import club.touchtech.openmemeband.protocol.activity.SleepReadings
import club.touchtech.openmemeband.protocol.activity.SourcedSleepReadings
import club.touchtech.openmemeband.protocol.activity.SleepReadingSeries
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.discovery.AverageStages
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.ui.health.SleepNight
import club.touchtech.openmemeband.ui.today.Period
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One day on the Sleep screen with full stage/HRV/score details loaded for display. */
data class LoadedSleepDay(
    val date: LocalDate,
    /** The longest stretch, which the averages, the HRV and the user's corrections are about. */
    val main: SleepNight,
    val score: NightScore?,
    val extras: List<SleepNight>,
    /**
     * The main night came from a band sleep file that holds no beat-to-beat (RR) intervals at all
     * for it, so no HRV can be worked out (the band stops recording them when its sleep tracking
     * settings change, e.g. after a reset). False when it simply had too few clean beats.
     */
    val noBeats: Boolean = false,
    val readings: SleepReadings? = null,
    val hrvReadings: SleepReadingSeries? = null,
    val readingSources: SourcedSleepReadings? = null,
    /** Some of [readings] are the all-day minute readings, because no sleep file has them. */
    val minuteReadings: Boolean = false,
    /** The main night's breaths a minute, and in each stretch that shows them clearly when the sleep file is still here. */
    val breathing: HealthStore.Breathing? = null,
    val breathingStretches: List<BreathingStretch> = emptyList(),
    /** The night's lowest heart rate and its drop from the day before. */
    val heart: NightHeart? = null,
    /** When the wrist moved from the first stretch to the last, the time up between them too; empty when no sleep file tells. */
    val motion: List<MotionStretch> = emptyList(),
    /** The night of the CPAP that goes with it, when the user's myAir account had one. */
    val cpap: CpapWithSleep? = null,
)

internal enum class SleepRating { TIRED, OKAY, RESTED }

internal data class SleepDiaryEntry(
    val rating: SleepRating?,
    val tired: SleepBaseline?,
    val rested: SleepBaseline?,
    /** The user's own words; what the diary has a name for is in [SleepDiaryStore]. */
    val tags: Set<String>,
)

internal data class SleepComparison(
    val duration: SleepBaseline?,
    val bedtime: SleepTiming?,
    val rested: Int,
    val rated: Int,
)

/** One day inside a Sleep Week or Month period view. */
data class SleepPeriodDay(
    val date: LocalDate,
    val future: Boolean,
    val main: HealthStore.Sleep?,
    val extras: List<HealthStore.Sleep>,
    /** The night in all its stretches; null for a night without stages and for a day with only naps. */
    val asleepMin: Int?,
    val deepMin: Int?,
    val lightMin: Int?,
    val remMin: Int?,
    val awakeMin: Int?,
    val score: NightScore?,
    val avgHr: Int?,
    val avgSpo2: Int?,
    val hrv: Double?,
    val breathing: Double?,
    /** Movements an hour. */
    val moves: Int? = null,
) {
    /** The night in all its stretches, with the naps of the day; null on a day without sleep. */
    internal val night: SleepDays.Day<HealthStore.Sleep>? get() = main?.let { SleepDays.Day(date, it, extras) }
}

/** What was usual for the averages of a week or month of sleep: of the numbers of its nights, and of their stages beside the average itself. */
internal data class UsualAverages(val numbers: Map<NightMetric, PersonalRange> = emptyMap(), val stages: AverageStages? = null)

/** A week or month of sleep data for [SleepScreen]. */
data class SleepPeriodData(
    val period: Period,
    val start: LocalDate,
    val days: List<SleepPeriodDay>,
    /** Of the days without sleep, those for which the band says why. */
    val noNight: Map<LocalDate, MissingReadings.Stretch> = emptyMap(),
) {
    val end: LocalDate get() = period.endOf(start)
    val past: List<SleepPeriodDay> get() = days.filter { !it.future }

    /** How many nights there can be so far. Last night's, on [today], isn't missing before it comes. */
    fun nightsDue(today: LocalDate): Int = past.count { it.date != today || it.night != null }

    /** The days that are over and have no sleep at all. */
    fun nightsMissing(today: LocalDate): List<LocalDate> = past.filter { it.date.isBefore(today) && it.main == null }.map { it.date }

    fun average(pick: (SleepPeriodDay) -> Int?): Int? = mean { pick(it)?.toDouble() }?.let { Math.round(it).toInt() }

    fun mean(pick: (SleepPeriodDay) -> Double?): Double? = past.mapNotNull(pick).takeIf { it.isNotEmpty() }?.average()
}

/**
 * Loads grouped sleep days (main sleep + same-day naps/extra stretches) and calendar Week / Month
 * views straight from [HealthStore].
 */
class SleepViewModel(application: Application) : AndroidViewModel(application) {
    private val store = application.features.health.store
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** [today] is part of it: past midnight, what was the future is not any more. */
    private data class PeriodKey(val period: Period, val start: LocalDate, val today: LocalDate = LocalDate.now())

    private val periodCache = object : LinkedHashMap<PeriodKey, Pair<Long, SleepPeriodData>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<PeriodKey, Pair<Long, SleepPeriodData>>?) = size > CACHE
    }

    /** All sleep days in the store, grouped one per wake-up day, oldest first. */
    val days: StateFlow<List<SleepDays.Day<HealthStore.Sleep>>?> = store.changes.map {
        val now = System.currentTimeMillis() / 1000
        val all = store.sleeps(0L, now + 86_400L)
        all.byDay(zone)
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Sessions the user hid, newest first, to be brought back. */
    val hidden: StateFlow<List<HealthStore.Sleep>> = store.changes.map { store.hiddenSleeps() }
        .flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Says what [session] really is, or takes that back with null. The recorded session stays as it is. */
    fun mark(session: HealthStore.Sleep, kind: SleepMarks.Kind?) {
        viewModelScope.launch(Dispatchers.IO) {
            SleepMarksStore.set(store.context, session.recordedStart, session.recordedEnd, kind)
            corrected(session)
        }
    }

    /** Gives [session] the times the user remembers; the recorded ones take that back. */
    fun setTimes(session: HealthStore.Sleep, start: Long, end: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            SleepAdjustmentsStore.save(store.context, session.recordedStart, session.recordedEnd, start, end)
            corrected(session)
        }
    }

    /** Every screen reads the night again, and it goes to Health Connect again, however long that takes. */
    private fun corrected(session: HealthStore.Sleep) {
        store.queueDayExport(session.recordedStart)
        store.notifyChanged()
    }

    /** Loaded days by the day as it was grouped, so a day already seen (or read ahead) shows at once. */
    private val dayCache = object : LinkedHashMap<SleepDays.Day<HealthStore.Sleep>, LoadedSleepDay>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SleepDays.Day<HealthStore.Sleep>, LoadedSleepDay>?) = size > CACHE
    }

    private var dayCacheVersion = 0L

    /** [day] with its details, if it has been loaded since the store last changed. */
    fun cachedDay(day: SleepDays.Day<HealthStore.Sleep>): LoadedSleepDay? = synchronized(dayCache) {
        val version = store.changes.value
        if (version != dayCacheVersion) {
            dayCache.clear()
            dayCacheVersion = version
        }
        dayCache[day]
    }

    /** Counts up whenever the store changes; a day's details are read again when it does. */
    val version: StateFlow<Long> get() = store.changes

    /** Moves when a night recording comes, grows or goes; a day's are read again when it does. */
    val recordingChanges: StateFlow<Long> get() = RecordingStore.changes

    /** What the band recorded for the apnea study while [day] was slept, the first one first. */
    suspend fun recordings(day: SleepDays.Day<HealthStore.Sleep>): List<KeptRecording> = withContext(Dispatchers.IO) { store.recordingsOf(day, getApplication()) }

    /** Where in the night of [day] the beats carry the sign of pauses in the breathing. It takes a moment, so only a page that shows it asks. */
    suspend fun pauses(day: SleepDays.Day<HealthStore.Sleep>): PauseNight = withContext(Dispatchers.IO) { store.pauses(day.stretches) }

    /** Whether the nights of the CPAP are known to be read right; until then their card is in testing. */
    val cpapProven: StateFlow<Boolean> = application.features.settingMemory.records.map { MyAirSyncer.PROOF in it.proven }
        .stateIn(viewModelScope, SharingStarted.Eagerly, MyAirSyncer.PROOF in application.features.settingMemory.records.value.proven)

    /** Loads stages, HRV and score for one sleep day off the main thread. */
    suspend fun loadDay(day: SleepDays.Day<HealthStore.Sleep>): LoadedSleepDay = cachedDay(day) ?: withContext(Dispatchers.IO) {
        val version = store.changes.value
        val mainStages = store.stages(day.main)
        val mainHrv = if (day.main.nap) null else store.hrvFor(day.main.start, day.main.end)
        val mainNight = SleepNight(day.main, mainStages, mainHrv)
        val extras = day.extras.map { s -> SleepNight(s, store.stages(s), null) }
        val (night, stages) = day.whole { s -> if (s === day.main) mainStages else extras.first { it.session === s }.stages }
        val score = SleepScores.of(store, night, stages)
        val readingFiles = if (day.main.imported) emptyList() else store.allDaySleepRawFiles(night.start, night.end).toList()
        val readingSources = store.sleepReadingSources(night, readingFiles)
        val readingFileId = readingSources.heartRate?.file ?: readingSources.oxygen?.file
        val source = store.hrvRawFile(day.main.start, day.main.end)
            ?: readingFiles.firstOrNull { it.id == readingFileId }
            ?: store.sleepRawFile(day.main.recordedStart)
        val rr = source?.takeUnless { day.main.nap }?.let { runCatching { SleepParsers.rrIntervals(it) }.getOrNull() }
        val noBeats = rr != null && mainHrv == null && mainStages.isNotEmpty() &&
            (day.main.recordedSleepMinutes ?: day.main.lengthMinutes) >= MIN_HRV_MINUTES &&
            rr.timesMs.none { it in day.main.start * 1000 until day.main.end * 1000 }
        val fromFile = readingSources.readings
        // A night brought in from another app has no sleep file, and a file can hold only a few readings;
        // the day's minutes may still have the night.
        val minutes = store.minutes(night.start, night.end)
        fun fuller(file: SleepReadingSeries?, values: List<Pair<Long, Int?>>) =
            MinuteSleepReadings.fuller(file, MinuteSleepReadings.series(values, night.start, night.end), night.start, night.end)
        val readings = SleepReadings(
            fuller(fromFile.heartRate, minutes.map { it.time to it.hr }),
            fuller(fromFile.oxygen, minutes.map { it.time to it.spo2 }),
        )
        val minuteReadings = readings != fromFile
        // Only name a file as the source of the readings that came from it.
        val shownSources = SourcedSleepReadings(
            readingSources.heartRate?.takeIf { it.series == readings.heartRate },
            readingSources.oxygen?.takeIf { it.series == readings.oxygen },
        )
        val hrvReadings = rr?.let {
            val segments = mainStages.map { st -> SleepSegment(st.start, st.end, st.stage) }
            val windows = NightlyHrv.compute(it, day.main.start, day.main.end, segments).cleanWindows
            val points = windows.map { (start, value) ->
                val end = minOf(start + NightlyHrv.WINDOW_S, day.main.end)
                SleepReading(start + (end - start) / 2, value.roundToInt())
            }
            points.takeIf { p -> p.isNotEmpty() }?.let { p -> SleepReadingSeries(NightlyHrv.WINDOW_S.toInt(), p) }
        }
        val breathing = if (day.main.nap || day.main.imported) null else store.breathingFor(day.main.start, day.main.end)
        val breathingStretches = breathing?.let(store::breathingStretches).orEmpty().filter { it.end > day.main.start && it.start < day.main.end }
        LoadedSleepDay(
            day.date, mainNight, score, extras, noBeats, readings, hrvReadings, shownSources, minuteReadings, breathing, breathingStretches,
            if (day.main.nap) null else store.nightHeart(night.start, readings.heartRate?.samples.orEmpty()),
            if (day.main.nap || day.main.imported) emptyList() else store.motionStretches(night.start, night.end),
            store.cpapOf(day.date, SleepNight(night, stages)),
        ).also {
            // Kept only if nothing was synced while it was being read; otherwise it may already be old.
            synchronized(dayCache) { if (version == dayCacheVersion && version == store.changes.value) dayCache[day] = it }
        }
    }

    /** Only touched off the main thread: the first read loads the file from disk. */
    private val notes by lazy { application.getSharedPreferences("sleep_notes", Context.MODE_PRIVATE) }
    private val _diaryRevision = MutableStateFlow(0L)
    private val diaryWrites = Mutex()

    /** Moves with anything said about a morning: in the quick card, in the diary or by a life mode. */
    val diaryRevision: StateFlow<Long> = combine(_diaryRevision, SleepDiaryStore.changes, LifeModeStore.changes) { quick, diary, modes -> quick + diary + modes }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    /** The mornings that say nothing of what is usual; null until they have been read, so no page counts one of them at first. */
    internal val unusual: StateFlow<Set<Long>?> = combine(SleepDiaryStore.changes, LifeModeStore.changes) { _, _ -> unusualDays(application) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Which days the user works and which they have off, for what a night is held against; null until it has been read. */
    internal val calendar: StateFlow<WorkCalendar?> = combine(WorkWeekStore.changes, DaysOffStore.changes) { _, _ -> DaysOffStore.calendar(application) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The answers of [date], and how long the user slept on [usual] nights that left them rested or tired. */
    internal suspend fun diary(
        date: LocalDate,
        usual: List<SleepDays.Day<HealthStore.Sleep>>,
    ): SleepDiaryEntry = withContext(Dispatchers.IO) {
        fun rating(day: LocalDate) = notes.getString("rating_${day.toEpochDay()}", null)?.let { saved ->
            SleepRating.entries.firstOrNull { it.name == saved }
        }
        val groups = usual.groupBy { rating(it.date) }
        fun reference(key: SleepRating) = SleepBaseline.from(
            groups[key].orEmpty().map { it.sleptMinutes },
        )
        SleepDiaryEntry(
            rating(date), reference(SleepRating.TIRED), reference(SleepRating.RESTED),
            notes.getStringSet("tags_${date.toEpochDay()}", emptySet()).orEmpty().toSet(),
        )
    }

    internal suspend fun comparison(days: List<SleepPeriodDay>): SleepComparison = withContext(Dispatchers.IO) {
        val unusual = unusualDays(getApplication())
        val regular = days.filterNot { it.date.toEpochDay() in unusual }
        val ratings = regular.mapNotNull { notes.getString("rating_${it.date.toEpochDay()}", null) }
        SleepComparison(
            SleepBaseline.from(regular.map { it.asleepMin }),
            SleepTiming.from(regular.mapNotNull { row -> row.night?.first?.let { SleepTiming.localMinute(it.start, it.tz) } }),
            rested = ratings.count { it == SleepRating.RESTED.name },
            rated = ratings.size,
        )
    }

    internal fun rateNight(date: LocalDate, rating: SleepRating?) {
        updateDiary { notes.edit().putString("rating_${date.toEpochDay()}", rating?.name).apply() }
    }

    internal fun rateQuality(date: LocalDate, quality: Int?) = answer(date) { it.copy(quality = quality) }

    internal fun setFactor(date: LocalDate, factor: SleepDiaryStore.Factor, on: Boolean) =
        answer(date) { it.copy(factors = if (on) it.factors + factor.key else it.factors - factor.key) }

    private fun answer(date: LocalDate, change: (SleepDiaryStore.Entry) -> SleepDiaryStore.Entry) =
        updateDiary { SleepDiaryStore.update(getApplication(), date.toEpochDay(), change) }

    internal fun toggleNightTag(date: LocalDate, label: String) {
        val tag = label.trim().take(32)
        if (tag.isBlank() || tag.any { it.isISOControl() }) return
        updateDiary {
            val key = "tags_${date.toEpochDay()}"
            val tags = notes.getStringSet(key, emptySet()).orEmpty()
            val existing = tags.firstOrNull { it.equals(tag, ignoreCase = true) }
            val updated = when {
                existing != null -> tags - existing
                tags.size < 8 -> tags + tag
                else -> tags
            }
            notes.edit().putStringSet(key, updated.ifEmpty { null }).apply()
        }
    }

    private fun updateDiary(write: () -> Unit) {
        viewModelScope.launch {
            diaryWrites.withLock {
                withContext(Dispatchers.IO) { write() }
                _diaryRevision.update { it + 1 }
            }
        }
    }

    /** When the card was closed in this session; earlier closings are read from [notes]. */
    private val noBeatsClosedNow = MutableStateFlow<Long?>(null)

    /**
     * The "no HRV" card is hidden on nights that ended at or before this time (Unix s); null shows
     * it on every such night. Once closed it stays hidden until the band records HRV again, so it
     * comes back only for nights after that, when the beats go missing anew.
     */
    val noBeatsHiddenThrough: StateFlow<Long?> = combine(store.changes, noBeatsClosedNow) { _, closedNow ->
        val at = closedNow ?: notes.getLong(K_NO_BEATS_DISMISSED, 0L).takeIf { it > 0 }
        at?.let { store.hrv(it, Long.MAX_VALUE).firstOrNull()?.end ?: Long.MAX_VALUE }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Long.MAX_VALUE)

    fun dismissNoBeats() {
        val now = System.currentTimeMillis() / 1000
        noBeatsClosedNow.value = now
        viewModelScope.launch(Dispatchers.IO) { notes.edit().putLong(K_NO_BEATS_DISMISSED, now).apply() }
    }

    fun cachedPeriod(period: Period, start: LocalDate): SleepPeriodData? =
        synchronized(periodCache) { periodCache[PeriodKey(period, start)]?.second }

    fun period(period: Period, start: LocalDate): Flow<SleepPeriodData> {
        val key = PeriodKey(period, start)
        return store.changes.map { version ->
            synchronized(periodCache) { periodCache[key] }?.takeIf { it.first == version }?.second
                ?: loadPeriod(period, start).also { synchronized(periodCache) { periodCache[key] = version to it } }
        }.flowOn(Dispatchers.IO)
    }

    /** What was usual for the averages of the nights of the period; again when a night, a marked day or a day off changes. */
    internal fun usualAverages(period: Period, start: LocalDate): Flow<UsualAverages> = combine(store.changes, UsualChanges.flow) { _, _ ->
        val last = minOf(period.endOf(start), LocalDate.now())
        val history = DiscoveryHistory.upTo(getApplication(), store, last, zone, first = start)
        UsualAverages(history.usualAverages(start, last), history.averageStages(start.toEpochDay(), last.toEpochDay()))
    }.flowOn(Dispatchers.IO)

    private fun loadPeriod(period: Period, first: LocalDate): SleepPeriodData {
        val last = period.endOf(first)
        val today = LocalDate.now()
        val count = ChronoUnit.DAYS.between(first, last).toInt() + 1
        val fromSec = first.minusDays(2).atStartOfDay(zone).toEpochSecond()
        val toSec = last.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val rawSleeps = store.sleeps(fromSec, toSec)
        val byDay = rawSleeps.byDay(zone)
        val grouped = byDay.associateBy { it.date }
        val hrvByDay = store.hrv(fromSec, toSec).byMorning(byDay)
        val nights = store.whole(byDay)
        val breathing = store.breathing(fromSec, toSec)
        val motions = store.nightMotions(byDay)

        val days = (0 until count).map { i ->
            val date = first.plusDays(i.toLong())
            if (date.isAfter(today)) {
                return@map SleepPeriodDay(date, true, null, emptyList(), null, null, null, null, null, null, null, null, null, null)
            }
            val day = grouped[date]
            val main = day?.main
            val night = nights[date]
            val slept = main?.takeUnless { it.nap }
            // The stages of the whole night, so they add up to its length. A second stretch without any adds none.
            fun minutes(stage: SleepStage): Int? = night?.takeIf { !it.session.nap }?.let { stageMin(it.session, it.stages, stage) }
            SleepPeriodDay(
                date = date,
                future = false,
                main = main,
                extras = day?.extras.orEmpty(),
                asleepMin = day?.sleptMinutes,
                deepMin = minutes(SleepStage.DEEP),
                lightMin = minutes(SleepStage.LIGHT),
                remMin = minutes(SleepStage.REM),
                awakeMin = minutes(SleepStage.AWAKE),
                score = night?.let { SleepScores.of(it.session, it.stages, rawSleeps) },
                avgHr = slept?.avgHr,
                avgSpo2 = slept?.avgSpo2,
                hrv = hrvByDay[date],
                breathing = slept?.takeUnless { it.imported }?.let { breathing.over(it.start, it.end) }?.rate,
                moves = motions[date]?.first?.anHour,
            )
        }
        val data = SleepPeriodData(period, first, days)
        return data.copy(noNight = store.whyNoNight(data.nightsMissing(today), zone))
    }

    private fun stageMin(s: HealthStore.Sleep, stages: List<HealthStore.Stage>, stage: SleepStage): Int? {
        val reported = when (stage) {
            SleepStage.DEEP -> s.deepMin
            SleepStage.LIGHT -> s.lightMin
            SleepStage.REM -> s.remMin
            SleepStage.AWAKE -> s.awakeMin
            else -> null
        }
        if (reported != null) return reported
        if (stages.isEmpty()) return null
        return stages.filter { it.stage == stage }.sumOf { (it.end - it.start).toInt() } / 60
    }

    companion object {
        private const val CACHE = 24

        /** An hour asleep: the least that can give a nightly HRV (NightlyHrv.MIN_WINDOWS 5-minute windows). */
        private const val MIN_HRV_MINUTES = (NightlyHrv.MIN_WINDOWS * NightlyHrv.WINDOW_S / 60).toInt()
        private const val K_NO_BEATS_DISMISSED = "no_beats_dismissed_at"
    }
}
