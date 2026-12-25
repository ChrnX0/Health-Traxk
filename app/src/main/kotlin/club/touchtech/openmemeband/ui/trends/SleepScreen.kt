package club.touchtech.openmemeband.ui.trends

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.semantics
import club.touchtech.openmemeband.health.inBedMinutes
import club.touchtech.openmemeband.health.lengthMinutes
import club.touchtech.openmemeband.health.napMinutes
import club.touchtech.openmemeband.health.sleptMinutes
import club.touchtech.openmemeband.health.stretches
import club.touchtech.openmemeband.protocol.activity.Shares
import club.touchtech.openmemeband.protocol.activity.SocialJetLag
import club.touchtech.openmemeband.protocol.activity.SleptDay
import club.touchtech.openmemeband.protocol.activity.SleepDebt
import club.touchtech.openmemeband.protocol.activity.SleepNeed
import club.touchtech.openmemeband.protocol.activity.TodayStory
import club.touchtech.openmemeband.ui.components.FigureText
import club.touchtech.openmemeband.ui.components.beforeDays
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.components.onDays
import club.touchtech.openmemeband.ui.components.labelWidth
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import club.touchtech.openmemeband.health.workouts
import club.touchtech.openmemeband.ui.components.TableRow
import club.touchtech.openmemeband.ui.components.TableButton
import club.touchtech.openmemeband.ui.components.DataTableSheet
import club.touchtech.openmemeband.ui.components.EvenColumns
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.TextButton
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import club.touchtech.openmemeband.ui.theme.goTo
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.WearLogStore
import club.touchtech.openmemeband.protocol.activity.ShownDay
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.NightScore
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepEvidence
import club.touchtech.openmemeband.protocol.activity.SleepReadings
import club.touchtech.openmemeband.protocol.activity.SourcedSleepReadings
import club.touchtech.openmemeband.protocol.activity.SleepReadingSeries
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import club.touchtech.openmemeband.protocol.activity.SleepTimingSample
import club.touchtech.openmemeband.protocol.activity.SleepWeekPattern
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.InfoButton
import androidx.compose.ui.platform.LocalContext
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.UsualChanges
import club.touchtech.openmemeband.health.bedtime
import club.touchtech.openmemeband.health.ordinary
import club.touchtech.openmemeband.health.usualBefore
import club.touchtech.openmemeband.health.usualSleep
import club.touchtech.openmemeband.health.stagesOf
import club.touchtech.openmemeband.features.LifeModeSwitch
import club.touchtech.openmemeband.protocol.activity.KeptRecording
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.health.asOne
import club.touchtech.openmemeband.health.first
import club.touchtech.openmemeband.health.last
import club.touchtech.openmemeband.health.SleepDiaryStore.isAtypicalContext
import club.touchtech.openmemeband.protocol.activity.MorningSummary
import club.touchtech.openmemeband.protocol.activity.MotionStretch
import club.touchtech.openmemeband.protocol.activity.RoutineExperiment
import club.touchtech.openmemeband.protocol.activity.SleepConfidence
import club.touchtech.openmemeband.protocol.activity.SleepInterruptions
import club.touchtech.openmemeband.protocol.activity.SleepPeriodComparison
import club.touchtech.openmemeband.protocol.activity.SleepRegularity
import club.touchtech.openmemeband.protocol.activity.TimelineZone
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.startOfRange
import club.touchtech.openmemeband.ui.today.timeFormat
import club.touchtech.openmemeband.health.recordedSleepMinutes
import club.touchtech.openmemeband.health.whole
import club.touchtech.openmemeband.ui.components.NudgeCard
import club.touchtech.openmemeband.ui.components.FoldGroup
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.today.VitalGrid
import club.touchtech.openmemeband.ui.today.RangeBar
import club.touchtech.openmemeband.ui.today.headlineText
import club.touchtech.openmemeband.ui.today.out
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbTopBar
import club.touchtech.openmemeband.ui.components.PageCards
import club.touchtech.openmemeband.ui.components.PageColumn
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.components.TimelineZoneToggleCard
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.NightStages
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.position
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.OmbDialog
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.cpap.CpapSleepCard
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.health.SleepNight
import club.touchtech.openmemeband.ui.lists.FilledField
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.recordings.nightFacts
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.PeriodArrows
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.NightLightCard
import club.touchtech.openmemeband.ui.today.fullDate
import club.touchtech.openmemeband.ui.today.lightDayOf
import club.touchtech.openmemeband.ui.today.monthName
import club.touchtech.openmemeband.ui.today.rememberClock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Sleep: Day, Week and Month views.
 *
 * In Day view each page is one wake-up day with the main sleep in focus and any naps or secondary
 * sleep stretches from that same night/day shown as cards inside it. Week and Month views match
 * the metric detail screens' period views; tapping any bar or night opens that day in Day view.
 */
@Composable
fun SleepScreen(openOn: LocalDate? = null, openPeriod: Period = Period.DAY, sleepVm: SleepViewModel = viewModel()) {
    val hour = timeFormat()
    val health: HealthViewModel = viewModel()
    val stories: NightStoryViewModel = viewModel()
    val features: FeaturesViewModel = viewModel()
    val days by sleepVm.days.collectAsStateWithLifecycle()
    val sync by health.sync.collectAsStateWithLifecycle()
    val settings by features.settings.collectAsStateWithLifecycle()
    val support by features.bandSupport.collectAsStateWithLifecycle()
    val connected = bandConnected()
    LaunchedEffect(connected) { if (connected) health.syncIfStale() }
    val navigator = nav
    val goalHours = settings.dailyGoals.firstOrNull { it.kind == GoalKind.SLEEP }?.target ?: 8
    val title = stringResource(R.string.sleep_title)
    val syncSubtitle = syncText(sync, lower = false)
    var period by rememberSaveable { mutableStateOf(openPeriod) }
    // The wake-up date shown in Day view (as epochDay); null follows the latest day.
    var shownDay by rememberSaveable { mutableStateOf(openOn?.toEpochDay()) }
    val context = LocalContext.current
    val still = LocalReduceMotion.current
    var showHrvInfo by rememberSaveable { mutableStateOf(false) }
    var stageTable by retain { mutableStateOf<List<TableRow>?>(null) }
    // The open sheet, by the start of its session: a turned phone comes back to it with what was typed.
    var assistantStart by rememberSaveable { mutableStateOf<Long?>(null) }
    var diaryDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var adjustStart by rememberSaveable { mutableStateOf<Long?>(null) }
    var markStart by rememberSaveable { mutableStateOf<Long?>(null) }
    fun session(start: Long?) = start?.let { days.orEmpty().firstNotNullOfOrNull { day -> (listOf(day.main) + day.extras).firstOrNull { it.recordedStart == start } } }
    var showHidden by rememberSaveable { mutableStateOf(false) }
    val hidden by sleepVm.hidden.collectAsStateWithLifecycle()
    LaunchedEffect(hidden.isEmpty()) { if (hidden.isEmpty()) showHidden = false }
    val diaryVersion by SleepDiaryStore.changes.collectAsStateWithLifecycle()
    val modesVersion by LifeModeStore.changes.collectAsStateWithLifecycle()
    val saidVersion by UsualChanges.flow.collectAsStateWithLifecycle(UsualChanges.now)
    var compareOpen by rememberSaveable { mutableStateOf(false) }
    var readingsOpen by rememberSaveable { mutableStateOf(false) }
    var excludeAtypical by rememberSaveable { mutableStateOf(false) }
    var timelineZoneMode by rememberSaveable { mutableStateOf(TimelineZone.Mode.ORIGIN) }
    val noBeatsHiddenThrough by sleepVm.noBeatsHiddenThrough.collectAsStateWithLifecycle()
    val today by health.today.collectAsStateWithLifecycle()
    val firstDay = remember { Period.firstDayOfWeek() }

    PageColumn(Modifier.background(Omb.colors.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        val allDays = days
        if (allDays.isNullOrEmpty()) {
            OmbTopBar(title, onBack = { navigator.back() }, subtitle = syncSubtitle)
            if (allDays != null) PageCards(Modifier.page()) {
                item(key = "empty") { EmptySleep() }
                if (hidden.isNotEmpty()) item(key = "hidden") { HiddenButton(hidden.size) { showHidden = true } }
            }
            if (showHidden && hidden.isNotEmpty()) HiddenSleepsSheet(hidden, { sessionText(it, hour) }, { sleepVm.mark(it, null) }) { showHidden = false }
            return@PageColumn
        }

        val selectedDate = shownDay?.let(LocalDate::ofEpochDay) ?: allDays.last().date

        if (period == Period.DAY) {
            val pager = rememberPagerState(initialPage = allDays.indexOfDate(shownDay)) { allDays.size }
            LaunchedEffect(allDays, shownDay) {
                val target = allDays.indexOfDate(shownDay)
                if (target != pager.currentPage) pager.scrollToPage(target)
            }
            LaunchedEffect(allDays) {
                snapshotFlow { pager.settledPage }.collect { p ->
                    val clamped = p.coerceIn(0, allDays.lastIndex)
                    shownDay = if (clamped >= allDays.lastIndex) null else allDays[clamped].date.toEpochDay()
                }
            }
            val scope = rememberCoroutineScope()
            val currentIdx = pager.currentPage.coerceIn(0, allDays.lastIndex)
            val currentDay = allDays[currentIdx]
            // Read the nights either side ahead, so stepping to one shows its stages without a wait.
            LaunchedEffect(allDays, currentIdx) {
                listOf(currentIdx - 1, currentIdx + 1).forEach { i -> allDays.getOrNull(i)?.let { sleepVm.loadDay(it) } }
            }
            val topTzContext = remember(currentDay.main.start, currentDay.main.tz, currentZone()) { currentDay.main.timelineZoneContext() }
            val topZone: ZoneId = remember(topTzContext, timelineZoneMode) {
                ZoneOffset.ofTotalSeconds(topTzContext.effectiveOffsetSeconds(timelineZoneMode))
            }
            val subtitle = sleepDaySubtitle(currentDay.asOne, endedToday = currentDay.date == today, zone = topZone)

            Shows(currentDay.date)
            OmbTopBar(
                title = title,
                onBack = { navigator.back() },
                subtitle = subtitle,
                actions = {
                    PeriodArrows(
                        Period.DAY,
                        canPrevious = currentIdx > 0,
                        canNext = currentIdx < allDays.lastIndex,
                    ) { step ->
                        scope.launch { pager.goTo((currentIdx + step).coerceIn(0, allDays.lastIndex), still) }
                    }
                },
            )
            SleepPeriodSwitcher(period) { period = it }
            HorizontalPager(
                state = pager,
                modifier = Modifier.page(),
                key = { allDays[it].date.toEpochDay() },
                verticalAlignment = Alignment.Top,
            ) { page ->
                val day = allDays[page]
                // Read again after a sync even when the night itself is unchanged (its HRV may be new).
                val version by sleepVm.version.collectAsStateWithLifecycle()
                val known = remember(sleepVm, day, version) { sleepVm.cachedDay(day) }
                val loaded by produceState(known, day, version) { value = sleepVm.loadDay(day) }
                val recordingChanges by sleepVm.recordingChanges.collectAsStateWithLifecycle()
                val recordings by produceState(emptyList<KeptRecording>(), day, recordingChanges) { value = sleepVm.recordings(day) }
                val story by produceState<NightStory?>(null, day, version, saidVersion) {
                    value = if (day.main.nap) null else stories.load(day, version * 31 + saidVersion)
                }
                val lightDay = lightDayOf(day.date)
                val mainNight = remember(loaded, day) { loaded?.main ?: SleepNight(day.main, emptyList(), null) }
                val extras = loaded?.extras ?: day.extras.map { SleepNight(it, emptyList(), null) }
                // The longest stretch keeps its marks, averages and HRV; the hours and the stages are the whole night's.
                val shown = remember(day, mainNight) { day.copy(main = mainNight.session) }
                val night = remember(shown, mainNight, extras) {
                    shown.whole { s -> if (s === shown.main) mainNight.stages else extras.firstOrNull { it.session == s }?.stages.orEmpty() }.copy(hrv = mainNight.hrv)
                }
                val unusual by sleepVm.unusual.collectAsStateWithLifecycle()
                // All the night's stretches: a night broken in two is as long as both.
                val slept = remember(shown) { shown.sleptMinutes }
                val previous = remember(allDays, day, unusual) { unusual?.let { allDays.usualBefore(day.date, it) }.orEmpty() }
                val calendar by sleepVm.calendar.collectAsStateWithLifecycle()
                val usual = remember(allDays, day, unusual, calendar) { unusual?.let { marked -> calendar?.let { allDays.usualSleep(day.date, marked, it) } } }
                val stages = remember(allDays, shown, unusual) { unusual?.let { allDays.stagesOf(shown, it) } }
                val timing = remember(previous, day, calendar) { calendar?.let { previous.bedtime(it.kind(day.date), it) } }
                val weekPattern = remember(previous, calendar) {
                    calendar?.let { SleepWeekPattern.from(previous.map { night -> SleepTimingSample(night.first.start, night.last.end, night.first.tz) }, it) }
                }
                val diaryEntry = remember(context, day.date, diaryVersion) {
                    SleepDiaryStore.get(context, day.date.toEpochDay())
                }
                val confidence = remember(night, loaded?.readings) {
                    SleepConfidence.evaluate(
                        sessionStart = night.session.start,
                        sessionEnd = night.session.end,
                        stages = night.stages.map { SleepConfidence.Span(it.start, it.end) },
                        heartRateSamples = loaded?.readings?.heartRate?.samples?.size ?: 0,
                        spo2Samples = loaded?.readings?.oxygen?.samples?.size ?: 0,
                    )
                }
                val morningObservations = remember(night.session, slept, usual, timing, confidence) {
                    if (night.session.nap) emptyList()
                    else MorningSummary.build(
                        recordedSleepMinutes = slept,
                        usualSleep = usual,
                        sleepStartEpochSeconds = night.session.start,
                        tzOffsetSeconds = night.session.tz,
                        timing = timing,
                        confidence = confidence,
                    )
                }
                val lately = remember(allDays, page) { allDays.take(page + 1).takeLast(SleepNeed.LOOK_BACK_DAYS) }
                fun List<SleepDays.Day<HealthStore.Sleep>>.slept(work: WorkCalendar) = mapNotNull { night ->
                    night.sleptMinutes?.let { SleptDay(night.date.toEpochDay(), it + night.napMinutes, !work.works(night.date)) }
                }
                // The need and the two clocks of the week are of the ordinary nights. Sleep missed on the others was missed all the same.
                val ordinaryDays = remember(lately, unusual, calendar) { unusual?.let { marked -> calendar?.let { lately.ordinary(marked).slept(it) } } }
                val need = remember(ordinaryDays) { ordinaryDays?.let { SleepNeed.of(it, day.date.toEpochDay()) } }
                val debt = remember(lately, need, calendar) {
                    need?.let { needed -> calendar?.let { SleepDebt.of(lately.slept(it), needed, day.date.toEpochDay()) } }
                }
                // Each with whether the day it ended on was off.
                val fourWeeks = remember(lately, unusual, calendar) {
                    val start = day.date.minusDays(SocialJetLag.LOOK_BACK_DAYS.toLong())
                    unusual?.let { marked ->
                        calendar?.let { work -> lately.filter { it.date > start && !it.main.nap }.ordinary(marked).map { it to !work.works(it.date) } }
                    }
                }
                val jetLag = remember(fourWeeks) {
                    SocialJetLag.of(fourWeeks.orEmpty().map { (night, free) -> SocialJetLag.Night(night.first.start, night.last.end, night.first.tz, free) })
                }
                val regularity = remember(fourWeeks) {
                    SleepRegularity.compute(
                        fourWeeks.orEmpty().map { (night, free) ->
                            SleepRegularity.Night(
                                startEpochSeconds = night.first.start,
                                endEpochSeconds = night.last.end,
                                tzOffsetSeconds = night.first.tz,
                                isWeekendWake = free,
                            )
                        },
                    )
                }
                val interruptions = remember(night) {
                    SleepInterruptions.analyze(
                        sessionStart = night.session.start,
                        sessionEnd = night.session.end,
                        stages = night.stages.map { SleepInterruptions.StageSpan(it.start, it.end, it.stage) },
                    )
                }
                val allDiary = remember(context, diaryVersion) { SleepDiaryStore.all(context) }
                val wearChanges by WearLogStore.changes.collectAsStateWithLifecycle()
                val notes by context.features.usage.version.collectAsStateWithLifecycle()
                val offWrist by produceState(OffWrist(), night, wearChanges, notes) {
                    value = withContext(Dispatchers.IO) { timesOffWrist(context, health.store, day.main.recordedStart, night) }
                }
                // Local start dates of the recorded workouts, and of the walks among them.
                val workoutDays by produceState(emptySet<LocalDate>() to emptySet<LocalDate>(), allDays, version) {
                    value = withContext(Dispatchers.IO) {
                        val all = health.store.workouts()
                        fun dates(list: List<HealthStore.Workout>) =
                            list.mapTo(mutableSetOf()) { Instant.ofEpochSecond(it.start).atOffset(ZoneOffset.ofTotalSeconds(it.tz)).toLocalDate() }
                        dates(all) to dates(all.filter { Sports.of(it).gpxType == "walking" })
                    }
                }
                val factorRows = remember(allDays, page, allDiary, workoutDays, calendar) {
                    allDays.take(page + 1)
                        .filter { !it.main.nap }
                        .map {
                            val entry = allDiary[it.date.toEpochDay()]
                            RoutineExperiment.NightRow(
                                recordedMinutes = it.sleptMinutes,
                                quality = entry?.quality,
                                factors = buildSet {
                                    addAll(entry?.factors.orEmpty())
                                    // The day that ended with this night.
                                    if (it.date.minusDays(1) in workoutDays.first) add(FACTOR_TRAINED)
                                    if (it.date.minusDays(1) in workoutDays.second) add(FACTOR_WALKED)
                                },
                                day = it.date.toEpochDay(),
                                off = calendar?.works(it.date) == false,
                                logged = entry != null,
                            )
                        }
                }
                val hasAtypicalInWindow = remember(allDays, page, unusual) {
                    val prevStart = day.date.minusDays(55)
                    allDays.take(page + 1)
                        .filter { !it.main.nap && !it.date.isBefore(prevStart) && !it.date.isAfter(day.date) }
                        .any { it.date.toEpochDay() in unusual.orEmpty() }
                }
                val periodComparison = remember(allDays, page, allDiary, unusual, excludeAtypical) {
                    val curStart = day.date.minusDays(27)
                    val prevStart = day.date.minusDays(55)
                    fun keep(date: LocalDate): Boolean =
                        !excludeAtypical || date.toEpochDay() !in unusual.orEmpty()
                    val currentNights = allDays.take(page + 1)
                        .filter { !it.main.nap && !it.date.isBefore(curStart) && !it.date.isAfter(day.date) && keep(it.date) }
                        .map {
                            SleepPeriodComparison.NightEntry(
                                recordedMinutes = it.sleptMinutes,
                                bedtimeLocalMinute = SleepTiming.localMinute(it.first.start, it.first.tz),
                                perceivedQuality = allDiary[it.date.toEpochDay()]?.quality,
                            )
                        }
                    val previousNights = allDays.take(page + 1)
                        .filter { !it.main.nap && !it.date.isBefore(prevStart) && it.date.isBefore(curStart) && keep(it.date) }
                        .map {
                            SleepPeriodComparison.NightEntry(
                                recordedMinutes = it.sleptMinutes,
                                bedtimeLocalMinute = SleepTiming.localMinute(it.first.start, it.first.tz),
                                perceivedQuality = allDiary[it.date.toEpochDay()]?.quality,
                            )
                        }
                    SleepPeriodComparison.compare(currentNights, previousNights)
                }
                val tzContext = remember(night.session.start, night.session.tz, currentZone()) {
                    night.session.timelineZoneContext()
                }
                val displayZone: ZoneId = remember(tzContext, timelineZoneMode) {
                    ZoneOffset.ofTotalSeconds(tzContext.effectiveOffsetSeconds(timelineZoneMode))
                }
                PageCards {
                    item(key = "hero") { SleepHero(shown, loaded?.score, goalHours, displayZone, story, stages) }
                    if (mainNight.session.mark != null) {
                        item(key = "markedBadge") {
                            Text(stringResource(R.string.traxk_mark_badge), style = Omb.text.meta, color = Omb.colors.primary)
                        }
                    }
                    if (mainNight.session.recorded != null) {
                        item(key = "adjustedBadge") {
                            Text(
                                stringResource(R.string.traxk_adjust_badge),
                                style = Omb.text.meta,
                                color = Omb.colors.primary,
                            )
                        }
                    }
                    if (tzContext.differsFromCurrent) {
                        item(key = "timezone") {
                            TimelineZoneToggleCard(tzContext, timelineZoneMode) { timelineZoneMode = it }
                        }
                    }
                    item(key = "stages") {
                        StageTimeline(night, loaded?.motion.orEmpty(), loaded?.readings, loaded?.minuteReadings == true, loaded?.hrvReadings, displayZone, tzContext, timelineZoneMode)
                    }
                    item(key = "stageTiles") { StageTiles(night, stages) }
                    if (extras.isNotEmpty()) item(key = "naps") {
                        NapCards(extras, timelineZoneMode) { markStart = it.recordedStart }
                    }
                    story?.inBed?.let { inBed -> item(key = "inBed") { NightInBedCard(inBed, night, displayZone) } }
                    story?.moves?.let { moves -> item(key = "motion") { NightMotionCard(moves, loaded?.motion.orEmpty().isNotEmpty(), displayZone) } }
                    lightDay?.night?.let { light ->
                        item(key = "light") { NightLightCard(lightDay, light, rememberClock(displayZone)) { navigator.push(Route.LightMovement(day.date)) } }
                    }
                    loaded?.cpap?.let { both ->
                        item(key = "cpap") {
                            val proven by sleepVm.cpapProven.collectAsStateWithLifecycle()
                            CpapSleepCard(both, proven, displayZone) { navigator.turnTo(Route.CpapNight(both.night.evening)) { it is Route.CpapNight } }
                        }
                    }
                    if (!mainNight.session.nap) {
                        if (ordinaryDays != null) item(key = "need") { SleepNeedCard(need, debt, ordinaryDays.size) }
                        calendar?.takeIf { fourWeeks != null }?.let { item(key = "jetlag") { SocialJetLagCard(jetLag, regularity, it.free) } }
                    }
                    val s = mainNight.session
                    val vitals = story?.vitals.orEmpty()
                    if (vitals.any { it.metric != NightMetric.SLEEP_MINUTES }) item(key = "numbers") { VitalGrid(vitals) }
                    story?.low?.let { low -> item(key = "low") { NightLowCard(low, displayZone) } }
                    if (s.avgHr != null || s.avgSpo2 != null) item(key = "vitals") { Vitals(s) }
                    // The grid already has it beside its usual range.
                    if (vitals.none { it.metric == NightMetric.HRV }) mainNight.hrv?.let { hrv -> item(key = "hrv") { HrvStat(hrv) { showHrvInfo = true } } }
                    story?.let { found -> item(key = "ribbon") { NightStoryCards(found, displayZone) } }
                    if (loaded?.noBeats == true && noBeatsHiddenThrough.let { it == null || s.end > it }) {
                        item(key = "noBeats") {
                            NudgeCard(
                                icon = R.drawable.ic_monitor_heart,
                                title = stringResource(R.string.sleep_no_beats_title),
                                subtitle = stringResource(R.string.sleep_no_beats_sub),
                                action = stringResource(R.string.sleep_no_beats_action),
                                onAction = { navigator.push(Route.SettingsSub(SettingsPage.SLEEP_TRACKING)) },
                                closeLabel = stringResource(R.string.sleep_no_beats_close),
                                onClose = sleepVm::dismissNoBeats,
                            )
                        }
                    }
                    if (!mainNight.session.nap) item(key = "quickDiary") {
                        val mode = remember(context, day.date, modesVersion) { LifeModes.active(LifeModeStore.periods(context), day.date.toEpochDay())?.mode }
                        val bandAsks = support[BandSupport.setting(SettingKind.SLEEP_DIARY_REMINDER)] == true
                        SleepDiaryCard(sleepVm, day.date, previous, diaryEntry, mode, bandAsks, { navigator.turnTo(it) }) { diaryDay = day.date.toEpochDay() }
                    }
                    if (!mainNight.session.nap) item(key = "compare") {
                        FoldGroup(
                            stringResource(R.string.ux_sleep_compare), stringResource(R.string.ux_sleep_compare_sub), R.drawable.ic_history,
                            compareOpen, { compareOpen = !compareOpen },
                        ) {
                            if (morningObservations.isNotEmpty()) MorningSummaryCard(morningObservations)
                            SleepPatternCard(night.session, slept, usual, timing, weekPattern)
                            if (hasAtypicalInWindow || (periodComparison.current.nights >= 3 && periodComparison.previous.nights >= 3)) {
                                SleepPeriodComparisonCard(
                                    comparison = periodComparison,
                                    excludeAtypical = excludeAtypical,
                                    onToggleExcludeAtypical = if (hasAtypicalInWindow) ({ excludeAtypical = !excludeAtypical }) else null,
                                )
                            }
                            if (allDiary.isNotEmpty() || workoutDays.first.isNotEmpty()) FactorComparisonCard(factorRows)
                        }
                    }
                    loaded?.let { details ->
                        item(key = "evidence") {
                            FoldGroup(
                                stringResource(R.string.ux_sleep_readings), stringResource(R.string.ux_sleep_readings_sub), R.drawable.ic_monitor_heart,
                                readingsOpen, { readingsOpen = !readingsOpen },
                            ) {
                                details.breathing?.let { breaths ->
                                    NightBreathingCard(breaths, details.breathingStretches, vitals.firstOrNull { it.metric == NightMetric.BREATHING }, s, displayZone)
                                }
                                SleepEvidenceCard(night, details.readings, details.readingSources)
                                if (night.stages.isNotEmpty() || offWrist.times.isNotEmpty()) {
                                    SleepInterruptionsCard(interruptions, offWrist, displayZone)
                                }
                                if (night.stages.isNotEmpty()) {
                                    val rows = stageRows(night, displayZone)
                                    TableButton({ stageTable = rows })
                                }
                            }
                        }
                    }
                    item(key = "actions") {
                        RowGroup {
                            recordings.forEach { recording ->
                                row {
                                    NavRow(stringResource(R.string.rec_title), if (recordings.size > 1) nightFacts(recording) else null, icon = R.drawable.ic_waves) {
                                        navigator.turnTo(Route.NightRecording(recording.key))
                                    }
                                }
                            }
                            row { NavRow(stringResource(R.string.traxk_ai_sleep), icon = R.drawable.ic_help_outline) { assistantStart = day.main.recordedStart } }
                            row { NavRow(stringResource(R.string.traxk_adjust_action), icon = R.drawable.ic_schedule) { adjustStart = day.main.recordedStart } }
                            row { NavRow(stringResource(R.string.traxk_mark_action), icon = R.drawable.ic_edit) { markStart = day.main.recordedStart } }
                            if (hidden.isNotEmpty()) row {
                                NavRow(stringResource(R.string.traxk_mark_hidden_action, hidden.size), icon = R.drawable.ic_visibility_off) { showHidden = true }
                            }
                        }
                    }
                }
            }
        } else {
            key(period, today) {
                val pager = rememberPagerState(initialPage = period.pageOf(selectedDate, today, firstDay)) { period.pages }
                val scope = rememberCoroutineScope()
                val shownStart = period.startAt(pager.currentPage, today, firstDay)
                val subtitle = sleepPeriodSubtitle(period, shownStart, today)

                Shows(period to shownStart)
                OmbTopBar(
                    title = title,
                    onBack = { navigator.back() },
                    subtitle = subtitle,
                    actions = {
                        PeriodArrows(period, canPrevious = pager.currentPage > 0, canNext = pager.currentPage < period.last) { step ->
                            scope.launch { pager.goTo((pager.currentPage + step).coerceIn(0, period.last), still) }
                        }
                    },
                )
                SleepPeriodSwitcher(period) { next ->
                    // From a period stepped to, its own days: not the day looked at before.
                    if (selectedDate !in shownStart..period.endOf(shownStart)) shownDay = minOf(period.endOf(shownStart), today).toEpochDay()
                    period = next
                }
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.page(),
                    key = { it },
                    verticalAlignment = Alignment.Top,
                ) { page ->
                    val start = period.startAt(page, today, firstDay)
                    val flow = remember(period, start) { sleepVm.period(period, start) }
                    val initial = remember(period, start) { sleepVm.cachedPeriod(period, start) }
                    val pd by flow.collectAsStateWithLifecycle(initial)
                    val usual by remember(period, start) { sleepVm.usualAverages(period, start) }.collectAsStateWithLifecycle(UsualAverages())
                    PageCards {
                        val p = pd ?: return@PageCards
                        sleepPeriod(p, usual, goalHours, today, selectedDate) { picked ->
                            shownDay = picked.toEpochDay()
                            period = Period.DAY
                        }
                        if (p.past.any { it.main != null }) {
                            if (page > 0) item(key = "period-comparison") { SleepComparisonCard(sleepVm, p, minOf(4, page)) }
                            item(key = "report") {
                                val guardExport = rememberSensitiveExport()
                                PillButton(
                                    stringResource(R.string.traxk_sleep_pdf_export), { guardExport { health.shareSleepPdf(p.past.map { it.date to it.night }) } }, style = PillStyle.OUTLINED,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    stageTable?.let { DataTableSheet(title, it) { stageTable = null } }
    if (showHrvInfo) {
        MetricInfoDialog(MetricInfo.HRV) { showHrvInfo = false }
    }
    days?.firstOrNull { it.main.recordedStart == assistantStart }?.let { day ->
        SleepAssistantSheet(day, health, onDismiss = { assistantStart = null })
    }
    diaryDay?.let { epochDay ->
        val existing = remember(context, epochDay, diaryVersion) { SleepDiaryStore.get(context, epochDay) }
        SleepDiarySheet(epochDay, existing, onDismiss = { diaryDay = null })
    }
    session(adjustStart)?.let { session ->
        val tzContext = remember(session.start, session.tz, currentZone()) { session.timelineZoneContext() }
        val adjustZone: ZoneId = remember(tzContext, timelineZoneMode) {
            ZoneOffset.ofTotalSeconds(tzContext.effectiveOffsetSeconds(timelineZoneMode))
        }
        SleepAdjustSheet(session, adjustZone, { start, end -> sleepVm.setTimes(session, start, end) }) { adjustStart = null }
    }
    session(markStart)?.let { session ->
        SleepMarkSheet(session, sessionText(session, hour), { sleepVm.mark(session, it) }) { markStart = null }
    }
    if (showHidden && hidden.isNotEmpty()) HiddenSleepsSheet(hidden, { sessionText(it, hour) }, { sleepVm.mark(it, null) }) { showHidden = false }
}

@Composable
private fun HiddenButton(count: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick, Modifier.onPage().inLine()) { Text(stringResource(R.string.traxk_mark_hidden_action, count)) }
}

/**
 * "21 Dec 2026 · 13:10 → 13:40", or "21 Dec 2026, 23:10 → 22 Dec 2026, 06:40" past midnight, in the time zone the
 * session was recorded in.
 */
internal fun sessionText(s: HealthStore.Sleep, clock: DateTimeFormatter): String {
    val zone = ZoneOffset.ofTotalSeconds(s.timelineZoneContext().effectiveOffsetSeconds(TimelineZone.Mode.ORIGIN))
    val locale = java.util.Locale.getDefault()
    val dates = fullDate(locale)
    val from = dates.format(zoned(s.start, zone))
    val to = dates.format(zoned(s.end, zone))
    val start = clock.format(zoned(s.start, zone))
    val end = clock.format(zoned(s.end, zone))
    return if (from == to) "$from\u00A0· $start\u00A0→ $end" else "$from, $start\u00A0→ $to, $end"
}

@Composable
private fun SleepComparisonCard(vm: SleepViewModel, current: SleepPeriodData, maximum: Int) {
    val c = Omb.colors
    var offset by rememberSaveable(current.start) { mutableStateOf(1) }
    val otherStart = current.period.shift(current.start, -offset.toLong())
    val flow = remember(current.period, otherStart) { vm.period(current.period, otherStart) }
    val other by flow.collectAsStateWithLifecycle(vm.cachedPeriod(current.period, otherStart))
    val revision by vm.diaryRevision.collectAsStateWithLifecycle()
    val comparison by produceState<Pair<SleepComparison, SleepComparison>?>(null, current, other, revision, otherStart) {
        value = null
        value = other?.takeIf { it.start == otherStart }?.let { window ->
            vm.comparison(current.past) to vm.comparison(window.past.take(current.past.size))
        }
    }
    val dates = fullDate(uiLocale())
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.traxk_sleep_compare_periods), style = Omb.text.cardTitle, color = c.text)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (n in 1..maximum) {
                FilterChip(
                    selected = n == offset, onClick = { offset = n },
                    label = { Text(pluralStringResource(if (current.period == Period.MONTH) R.plurals.sleep_compare_months_before else R.plurals.sleep_compare_weeks_before, n, n)) },
                )
            }
        }
        comparison?.let { (latest, prior) ->
            listOf(current.start to latest, otherStart to prior).forEach { (date, stats) ->
                Text(stringResource(R.string.traxk_sleep_compare_since, dates.format(date)), style = Omb.text.rowTitle, color = c.text)
                val duration = stats.duration
                Text(
                    if (duration == null) stringResource(R.string.traxk_sleep_compare_missing)
                    else stringResource(R.string.traxk_sleep_pattern_history, hm(duration.medianMinutes), counted(R.plurals.count_nights_earlier, duration.nights)),
                    style = Omb.text.rowSub, color = c.textSecondary,
                )
                stats.bedtime?.let { timing ->
                    Text(stringResource(R.string.traxk_sleep_compare_regularity, timing.usualDeviationMinutes, counted(R.plurals.count_nights, timing.nights)),
                        style = Omb.text.rowSub, color = c.textSecondary)
                }
                if (stats.rated > 0) {
                    Text(pluralStringResource(R.plurals.traxk_sleep_compare_rested, stats.rated, stats.rested, stats.rated),
                        style = Omb.text.rowSub, color = c.textSecondary)
                }
            }
            Text(stringResource(R.string.traxk_sleep_compare_same_days, counted(R.plurals.count_days, current.past.size)),
                style = Omb.text.meta, color = c.textSecondary)
        }
    }
}

private val QUICK_FACTORS = setOf(
    SleepDiaryStore.Factor.CAFFEINE, SleepDiaryStore.Factor.LATE_WORKOUT, SleepDiaryStore.Factor.TRAVEL, SleepDiaryStore.Factor.SHIFT_WORK,
)

@Composable
private fun SleepDiaryCard(
    vm: SleepViewModel,
    date: LocalDate,
    /** The nights before that say what is usual. */
    usual: List<SleepDays.Day<HealthStore.Sleep>>,
    /** The longer morning diary, kept beside the quick answers. */
    full: SleepDiaryStore.Entry?,
    /** The life mode that was on this day, which makes the night an unusual one by itself. */
    mode: LifeMode?,
    /** Whether the band can ask for this every day, by itself. */
    bandAsks: Boolean,
    onOpen: (Route) -> Unit,
    onFull: () -> Unit,
) {
    val revision by vm.diaryRevision.collectAsStateWithLifecycle()
    val entry by produceState<SleepDiaryEntry?>(null, date, usual, revision) {
        value = vm.diary(date, usual)
    }
    val c = Omb.colors
    val record = entry
    var editTag by rememberSaveable(date.toEpochDay()) { mutableStateOf(false) }
    var more by rememberSaveable(date.toEpochDay()) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.traxk_sleep_diary), style = Omb.text.cardTitle, color = c.text)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SleepRating.entries.forEach { rating ->
                val label = when (rating) {
                    SleepRating.TIRED -> R.string.traxk_sleep_diary_tired
                    SleepRating.OKAY -> R.string.traxk_sleep_diary_okay
                    SleepRating.RESTED -> R.string.traxk_sleep_diary_rested
                }
                val selected = record?.rating == rating
                FilterChip(selected = selected, enabled = record != null,
                    onClick = { vm.rateNight(date, if (selected) null else rating) },
                    label = { Text(stringResource(label)) })
            }
        }
        full?.let {
            diaryGrades(it)?.let { grades -> Text(grades, style = Omb.text.rowSub, color = c.textSecondary) }
            if (it.note.isNotBlank()) Text(it.note, style = Omb.text.rowSub, color = c.textSecondary)
        }
        val factors = full?.factors.orEmpty()
        val answered = record != null && (full != null || record.tags.isNotEmpty())
        val open = more || answered
        FlowRow(Modifier.inLine(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!answered) TextButton(onClick = { more = !more }) { Text(stringResource(if (more) R.string.day_less else R.string.ux_diary_more)) }
            TextButton(onClick = onFull) { Text(stringResource(if (full == null) R.string.traxk_diary_title else R.string.traxk_diary_edit)) }
        }
        if (record != null && open) {
            Text(stringResource(R.string.traxk_diary_quality), style = Omb.text.tileLabel, color = c.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..5).forEach { quality ->
                    val selected = full?.quality == quality
                    FilterChip(selected = selected, onClick = { vm.rateQuality(date, if (selected) null else quality) },
                        label = { Text("$quality/5") })
                }
            }
            Text(stringResource(R.string.traxk_diary_tags), style = Omb.text.tileLabel, color = c.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // The common ones, and whatever else the full diary has for this morning.
                SleepDiaryStore.Factor.entries.filter { it in QUICK_FACTORS || (it != SleepDiaryStore.Factor.ATYPICAL && it.key in factors) }.forEach { factor ->
                    val on = factor.key in factors
                    FilterChip(selected = on, onClick = { vm.setFactor(date, factor, !on) }, label = { Text(stringResource(diaryFactorLabel(factor))) })
                }
                record.tags.forEach { label ->
                    FilterChip(selected = true, onClick = { vm.toggleNightTag(date, label) }, label = { Text(label) })
                }
            }
            TextButton(onClick = { editTag = true }, Modifier.inLine(), enabled = record.tags.size < 8) {
                Text(stringResource(R.string.traxk_diary_add_tag))
            }
            val said = full?.isAtypicalContext() == true
            val unusual = said || mode != null
            val marked = SleepDiaryStore.Factor.ATYPICAL.key in factors
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val name = stringResource(R.string.traxk_diary_unusual)
                Text(name, Modifier.weight(1f).forTheEye(), style = Omb.text.body)
                // Travel, illness or a shift change already make it one; those are taken back above, and a life mode where it was turned on.
                Switch(checked = unusual, modifier = Modifier.semantics { contentDescription = name }, enabled = marked || !unusual, onCheckedChange = { vm.setFactor(date, SleepDiaryStore.Factor.ATYPICAL, it) })
            }
            if (unusual) Text(
                if (mode == null) stringResource(R.string.traxk_diary_unusual_note)
                else stringResource(R.string.traxk_diary_unusual_mode, stringResource(LifeModeSwitch.name(mode))),
                style = Omb.text.rowSub, color = c.textSecondary,
            )
            // A trip or a flu is seldom one night, and here they are marked one by one.
            if (mode != null) TextButton(onClick = { onOpen(Route.LifeModes) }, Modifier.inLine()) { Text(stringResource(R.string.mode_title)) }
            else if (said) TextButton(onClick = { onOpen(Route.MarkDays(date, date, LifeModeStore.modeOf(factors))) }, Modifier.inLine()) { Text(stringResource(R.string.mode_from_diary)) }
            if (bandAsks) TextButton(onClick = { onOpen(Route.SettingsSub(SettingsPage.DIARY_REMINDER)) }, Modifier.inLine()) { Text(stringResource(R.string.diary_ask_link)) }
        }
        val rested = record?.rested
        val tired = record?.tired
        if (rested != null && tired != null) {
            Text(
                stringResource(R.string.traxk_sleep_diary_comparison, hm(rested.medianMinutes), counted(R.plurals.count_nights, rested.nights),
                    hm(tired.medianMinutes), counted(R.plurals.count_nights, tired.nights)),
                style = Omb.text.rowSub,
                color = c.textSecondary,
            )
        } else if (open) {
            Text(stringResource(R.string.traxk_sleep_diary_building), style = Omb.text.rowSub, color = c.textSecondary)
        }
    }
    if (editTag) {
        var label by rememberSaveable(date.toEpochDay()) { mutableStateOf("") }
        OmbDialog(
            onDismiss = { editTag = false },
            title = { Text(stringResource(R.string.traxk_diary_add_tag), style = Omb.text.cardTitle) },
            confirmButton = { PillButton(stringResource(R.string.alarms_save), { vm.toggleNightTag(date, label); editTag = false }, enabled = label.isNotBlank()) },
            dismissButton = { PillButton(stringResource(R.string.perm_not_now), { editTag = false }, style = PillStyle.TEXT) },
        ) { FilledField(stringResource(R.string.traxk_diary_tag_label), label, { label = it }, max = 32) }
    }
}

@Composable
private fun SleepPatternCard(sleep: HealthStore.Sleep, measured: Int?, usual: PersonalRange?, timing: SleepTiming?, weekPattern: SleepWeekPattern?) {
    val c = Omb.colors
    val guidance = when {
        measured == null -> stringResource(R.string.traxk_sleep_pattern_unknown)
        usual == null -> stringResource(R.string.traxk_sleep_pattern_building, PersonalRange.MIN_NIGHTS)
        else -> {
            val more = measured - usual.typical.value.roundToInt()
            when (usual.position(measured.toDouble())) {
                PersonalRange.Position.BELOW -> stringResource(R.string.traxk_sleep_pattern_short, hm(-more))
                PersonalRange.Position.ABOVE -> stringResource(R.string.traxk_sleep_pattern_long, hm(more))
                PersonalRange.Position.WITHIN -> stringResource(R.string.traxk_sleep_pattern_similar)
            }
        }
    }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.traxk_sleep_pattern), style = Omb.text.cardTitle, color = c.text)
        if (usual != null) {
            WholeText(
                stringResource(
                    R.string.traxk_pattern_sleep_reference, hm(usual.low.roundToInt()), onDays(hm(usual.high.roundToInt()), usual.of),
                    counted(R.plurals.count_nights, usual.typical.nights),
                ),
                style = Omb.text.rowSub, color = c.textSecondary,
            )
        }
        Text(guidance, style = Omb.text.body, color = c.text)
        if (timing != null) {
            val clock = timeFormat()
            val localTime = LocalTime.ofSecondOfDay(timing.typicalMinute * 60L)
            val difference = timing.difference(SleepTiming.localMinute(sleep.start, sleep.tz))
            Text(stringResource(R.string.traxk_sleep_bedtime, beforeDays(clock.format(localTime), timing.of), counted(R.plurals.count_nights, timing.nights)),
                style = Omb.text.rowTitle, color = c.text)
            val observation = when {
                abs(difference) < maxOf(30, timing.usualDeviationMinutes) -> stringResource(R.string.traxk_sleep_bedtime_close)
                difference > 0 -> stringResource(R.string.traxk_sleep_bedtime_later, hm(difference))
                else -> stringResource(R.string.traxk_sleep_bedtime_earlier, hm(-difference))
            }
            Text(observation, style = Omb.text.rowSub, color = c.textSecondary)
        }
        if (weekPattern != null) {
            val clock = timeFormat()
            fun time(minute: Int) = clock.format(LocalTime.ofSecondOfDay(minute * 60L))
            Text(stringResource(R.string.traxk_sleep_week_pattern), style = Omb.text.rowTitle, color = c.text)
            listOf(R.string.jetlag_work_nights to weekPattern.work, R.string.jetlag_free_nights to weekPattern.off)
                .forEach { (label, pattern) ->
                    Text(stringResource(R.string.traxk_sleep_week_pattern_row, stringResource(label), counted(R.plurals.count_nights, pattern.bedtime.nights),
                        time(pattern.bedtime.typicalMinute), time(pattern.midpoint.typicalMinute), time(pattern.wake.typicalMinute)),
                        style = Omb.text.rowSub, color = c.textSecondary)
                }
        }
    }
}

@Composable
private fun SleepPeriodSwitcher(period: Period, onSelect: (Period) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
        Segmented(
            options = listOf(
                Period.DAY to stringResource(R.string.today_period_day),
                Period.WEEK to stringResource(R.string.today_period_week),
                Period.MONTH to stringResource(R.string.today_period_month),
            ),
            selected = period,
            onSelect = onSelect,
        )
    }
}

@Composable
private fun sleepPeriodSubtitle(period: Period, start: LocalDate, today: LocalDate): String = when (period) {
    Period.WEEK -> {
        val range = dateRange(start, period.endOf(start))
        if (period.startOf(today) == start) stringResource(R.string.today_sub, stringResource(R.string.today_this_week), range) else range
    }
    Period.MONTH -> if (period.startOf(today) == start) stringResource(R.string.today_this_month) else monthName(start)
    Period.DAY -> ""
}

/** The day's naps and secondary sleep stretches as cards under the main sleep. */
@Composable
private fun NapCards(naps: List<SleepNight>, zoneMode: TimelineZone.Mode, onCorrect: (HealthStore.Sleep) -> Unit) {
    val c = Omb.colors
    val locale = uiLocale()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(stringResource(R.string.sleep_naps))
        naps.forEach { nap ->
            val s = nap.session
            val napZone = remember(s.start, s.tz, zoneMode, currentZone()) {
                ZoneOffset.ofTotalSeconds(s.timelineZoneContext().effectiveOffsetSeconds(zoneMode))
            }
            var expanded by rememberSaveable(s.start) { mutableStateOf(false) }
            val hasDetails = nap.stages.isNotEmpty()
            val label = stringResource(if (s.nap) R.string.sleep_nap else R.string.sleep_extra)
            val metaParts = buildList {
                add("${clock(s.start, napZone)}\u00A0→ ${clock(s.end, napZone)}")
                if (!s.nap && s.recordedSleepMinutes == null) add(stringResource(R.string.day_in_bed))
                s.avgHr?.let { add(stringResource(R.string.sleep_nap_hr, it)) }
            }.joinToString("\u00A0· ")
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(OmbShapes.group)
                    .background(c.surfaceContainer)
                    .then(if (hasDetails) Modifier.clickable { expanded = !expanded } else Modifier)
                    .animateContentSize(if (LocalReduceMotion.current) snap() else spring())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(c.primaryContainer), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_bedtime), null, Modifier.size(18.dp), tint = c.onPrimaryContainer)
                    }
                    TextWithSide(
                        Modifier.weight(1f),
                        side = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(hm(s.recordedSleepMinutes ?: s.lengthMinutes), style = Omb.text.cardTitle.copy(fontSize = 18.sp), color = c.text)
                                if (hasDetails) {
                                    Icon(
                                        painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                                        null,
                                        Modifier.size(20.dp),
                                        tint = c.textSecondary,
                                    )
                                }
                            }
                        },
                    ) {
                        Column {
                            WholeText(label, style = Omb.text.rowTitle, color = c.text)
                            WholeText(metaParts, style = Omb.text.rowSub, color = c.textSecondary)
                        }
                    }
                }
                if (expanded && hasDetails) {
                    val looks = sleepStageLooks().associateBy { it.stage }
                    val parts = listOf(SleepStage.DEEP, SleepStage.LIGHT, SleepStage.REM, SleepStage.AWAKE)
                        .map { it to nap.minutes(it) }
                        .filter { it.second > 0 }
                    if (parts.isNotEmpty()) {
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            parts.forEach { (stage, min) ->
                                val look = looks.getValue(stage)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(look.color))
                                    Text("${stringResource(look.label)} ${hm(min)}", style = Omb.text.meta, color = c.textSecondary)
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = { onCorrect(s) }, Modifier.inLine()) {
                    Text(stringResource(if (s.mark == null) R.string.traxk_mark_action else R.string.traxk_mark_badge))
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Helpers

private fun HealthStore.Sleep.timelineZoneContext(): TimelineZone.Context {
    val currentOffset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(start)).totalSeconds
    return TimelineZone.resolve(tz, currentOffset)
}

private fun zoned(seconds: Long, zone: ZoneId = ZoneId.systemDefault()): ZonedDateTime = Instant.ofEpochSecond(seconds).atZone(zone)

/**
 * A night is named after the evening it began (sleep that starts after midnight still counts). Sleep that began in the
 * afternoon or evening and ended before midnight is that same day's, not the night before's.
 */
internal fun HealthStore.Sleep.nightDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate {
    val began = zoned(start, zone)
    return if (nap || began.hour >= 12) began.toLocalDate() else began.toLocalDate().minusDays(1)
}

/** The page for [epochDay], or the night before it if that day has none; the latest when it's null. */
private fun List<SleepDays.Day<HealthStore.Sleep>>.indexOfDate(epochDay: Long?): Int =
    ShownDay.nearestIndex(map { it.date }, epochDay?.let(LocalDate::ofEpochDay))

private fun SleepNight.minutes(stage: SleepStage): Int {
    val s = session
    val reported = when (stage) {
        SleepStage.DEEP -> s.deepMin
        SleepStage.LIGHT -> s.lightMin
        SleepStage.REM -> s.remMin
        SleepStage.AWAKE -> s.awakeMin
        else -> null
    }
    return reported ?: (stages.filter { it.stage == stage }.sumOf { (it.end - it.start).toInt() } / 60)
}

@Composable
private fun EmptySleep() {
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.h_no_sleep_title), style = Omb.text.cardTitle, color = Omb.colors.text)
        Text(stringResource(R.string.h_no_sleep_body), style = Omb.text.body, color = Omb.colors.textSecondary)
    }
}

@Composable
private fun sleepDaySubtitle(s: HealthStore.Sleep, endedToday: Boolean, zone: ZoneId = ZoneId.systemDefault()): String {
    val locale = uiLocale()
    val day = DateTimeFormatter.ofPattern("EEE", locale)
    return when {
        s.nap && endedToday -> stringResource(R.string.h_last_nap)
        s.nap -> stringResource(R.string.sleep_nap_on, ShortDate.WEEKDAY.format(locale).format(s.nightDate(zone)))
        s.nightDate(zone) == zoned(s.end, zone).toLocalDate() ->
            stringResource(R.string.sleep_same_day, ShortDate.WEEKDAY.format(locale).format(s.nightDate(zone)))
        endedToday -> stringResource(R.string.sleep_last_night_of, day.format(s.nightDate(zone)), day.format(zoned(s.end, zone)))
        else -> stringResource(
            R.string.sleep_night_of_dated,
            day.format(s.nightDate(zone)),
            day.format(zoned(s.end, zone)),
            // The day it ended: the date this night has in every list, in Histórico and in Descobertas.
            ShortDate.DAY.format(locale).format(zoned(s.end, zone)),
        )
    }
}

// ------------------------------------------------------------------ Hero

/** Time asleep (deep + light + REM) as the headline; time in bed, the goal and the score with it. */
@Composable
private fun SleepHero(
    day: SleepDays.Day<HealthStore.Sleep>, score: NightScore?, goalHours: Int, displayZone: ZoneId, story: NightStory?, stages: NightStages?,
) {
    val c = Omb.colors
    val on = c.onSleepContainer
    val locale = uiLocale()
    val s = day.main
    val whole = day.asOne
    // The night in all its stretches, naps apart; a page with only a nap shows the nap's own length.
    val measured = if (s.nap) s.recordedSleepMinutes else day.sleptMinutes
    val hasRecordedStages = measured != null
    val asleep = measured ?: whole.inBedMinutes
    val napMin = if (s.nap) 0 else day.napMinutes
    // Said of the figure below, which follows the times the user corrected.
    val headline = story?.let { TodayStory.past(TodayStory.Facts(sleptMinutes = measured, sleepNormal = it.length.normal, inBedMinutes = whole.inBedMinutes)) }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.sleepContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
    if (headline != null) Text(headlineText(headline, today = false), style = Omb.text.sheetTitle, color = on)
    TextWithSide(below = 8.dp, side = { if (score != null) ScoreCookie(score) }) {
        Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (story == null) Text(
                stringResource(if (hasRecordedStages) R.string.sleep_asleep else R.string.traxk_sleep_window),
                style = Omb.text.chip, color = on,
            )
            Text(hm(asleep), style = Omb.text.figureHero.copy(lineHeight = 50.sp, letterSpacing = (-0.05).em), color = on)
            Text(
                stringResource(R.string.sleep_in_bed, clock(whole.inBed ?: whole.start, displayZone), clock(whole.end, displayZone), hm(whole.inBedMinutes)),
                style = Omb.text.body,
                color = on,
            )
            if (day.stretches.size > 1 && hasRecordedStages) {
                Text(
                    stringResource(R.string.sleep_in_parts, day.stretches.size, hm(s.recordedSleepMinutes ?: s.lengthMinutes)),
                    style = Omb.text.rowSub, color = on,
                )
            }
            if (!s.nap && !hasRecordedStages) Text(stringResource(R.string.day_in_bed_why), style = Omb.text.rowSub, color = on)
            if (!s.nap && hasRecordedStages) {
                val goal = goalHours * 60
                Text(
                    when {
                        asleep < goal -> stringResource(R.string.sleep_short_of_goal, hm(goal - asleep), goalHours)
                        asleep > goal -> stringResource(R.string.sleep_over_goal, hm(asleep - goal), goalHours)
                        else -> stringResource(R.string.sleep_met_goal, goalHours)
                    },
                    style = Omb.text.rowSub,
                    color = on,
                )
            }
            if (napMin > 0 && hasRecordedStages) {
                Text(
                    stringResource(R.string.sleep_total_with_naps, hm(asleep + napMin)),
                    style = Omb.text.meta,
                    color = on.copy(alpha = 0.85f),
                )
            }
        }
    }
    story?.let { NightWhy(it, stages, on) }
    }
}

private const val COOKIE =
    "M100 2L106 4L112 9L117 14L122 17L128 17L135 15L143 14L149 15L153 20L156 27L158 34L161 39L166 42L173 44L180 47L185 51L186 57L185 65L183 72L183 78L186 83L191 88L196 94L198 100L196 106L191 112L186 117L183 122L183 128L185 135L186 143L185 149L180 153L173 156L166 158L161 161L158 166L156 173L153 180L149 185L143 186L135 185L128 183L122 183L117 186L112 191L106 196L100 198L94 196L88 191L83 186L78 183L72 183L65 185L57 186L51 185L47 180L44 173L42 166L39 161L34 158L27 156L20 153L15 149L14 143L15 135L17 128L17 122L14 117L9 112L4 106L2 100L4 94L9 88L14 83L17 78L17 72L15 65L14 57L15 51L20 47L27 44L34 42L39 39L42 34L44 27L47 20L51 15L57 14L65 15L72 17L78 17L83 14L88 9L94 4Z"

/** The score on a scalloped "cookie" (the design's 200-unit shape, drawn at 104 dp). */
@Composable
private fun ScoreCookie(score: NightScore) {
    val c = Omb.colors
    val path = remember { PathParser().parsePathString(COOKIE).toPath() }
    val description = stringResource(R.string.sleep_score_desc, score.value)
    Box(Modifier.size(104.dp).clearAndSetSemantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            scale(size.width / 200f, size.height / 200f, pivot = Offset.Zero) { drawPath(path, c.sleep) }
        }
        // The cookie has a fixed size, so its text can only grow a little with the font size.
        val density = LocalDensity.current
        val capped = Density(density.density, minOf(density.fontScale, 1.15f))
        CompositionLocalProvider(LocalDensity provides capped) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${score.value}", style = Omb.text.figureL.copy(fontSize = 34.sp, lineHeight = 34.sp, letterSpacing = 0.sp), color = c.surfaceContainer)
                Text(
                    stringResource(R.string.sleep_score),
                    style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold),
                    color = c.surfaceContainer,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ Stages

internal data class StageLook(val stage: SleepStage, val label: Int, val color: Color)

@Composable
internal fun sleepStageLooks(): List<StageLook> {
    val c = Omb.colors
    return listOf(
        StageLook(SleepStage.DEEP, R.string.sleep_deep, c.sleep),
        StageLook(SleepStage.LIGHT, R.string.sleep_light, c.sleep.copy(alpha = if (c.isDark) 0.45f else 0.4f)),
        StageLook(SleepStage.REM, R.string.sleep_rem, c.water),
        StageLook(SleepStage.AWAKE, R.string.sleep_awake, c.energy),
    )
}

/** With the two that are drawn as another: sleep that the band didn't stage, as light sleep, and being out of bed, as being awake. */
@Composable
internal fun everyStageLook(): Map<SleepStage, StageLook> {
    val looks = sleepStageLooks().associateBy { it.stage }
    fun drawnAs(other: SleepStage, stage: SleepStage, label: Int) = stage to StageLook(stage, label, looks.getValue(other).color)
    return looks + drawnAs(SleepStage.LIGHT, SleepStage.SLEEPING, R.string.sleep_asleep) + drawnAs(SleepStage.AWAKE, SleepStage.OUT_OF_BED, R.string.traxk_sleep_out_of_bed)
}

/** Lanes top to bottom: awake, REM, light, deep. */
private fun lane(stage: SleepStage): Int = when (stage) {
    SleepStage.AWAKE, SleepStage.OUT_OF_BED -> 0
    SleepStage.REM -> 1
    SleepStage.LIGHT, SleepStage.SLEEPING -> 2
    SleepStage.DEEP -> 3
}

@Composable
private fun StageTimeline(
    n: SleepNight,
    motion: List<MotionStretch>,
    readings: SleepReadings?,
    minuteReadings: Boolean,
    hrvReadings: SleepReadingSeries?,
    displayZone: ZoneId,
    tzContext: TimelineZone.Context,
    zoneMode: TimelineZone.Mode,
) {
    val c = Omb.colors
    val locale = uiLocale()
    val looks = everyStageLook()
    val s = n.session
    val clockFormat = timeFormat().withZone(displayZone)
    fun at(time: Long) = ((time - s.start).toFloat() / (s.end - s.start)).coerceIn(0f, 1f)
    Column(
        Modifier.fillMaxWidth().chartCard(OmbShapes.tile).clip(OmbShapes.tile).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.sleep_stages_title), style = Omb.text.tileLabel, color = c.text)
        Text(
            stringResource(if (s.imported) R.string.traxk_sleep_source_import else R.string.traxk_sleep_source_band),
            style = Omb.text.rowSub,
            color = c.textSecondary,
        )
        if (tzContext.differsFromCurrent) {
            Text(
                stringResource(R.string.traxk_tz_shown_in, tzContext.activeLabel(zoneMode)),
                style = Omb.text.meta,
                color = c.primary,
            )
        }
        if (s.end <= s.start) return@Column
        if (n.stages.isEmpty()) {
            Text(stringResource(R.string.sleep_no_stages), style = Omb.text.rowSub, color = c.textSecondary)
        } else {
            SleepStagesPlot(n, clockFormat, { at(it) }, looks)
        }
        MotionLane(motion, s, clockFormat)
        if (readings != null && (readings.heartRate != null || readings.oxygen != null)) {
            readings.heartRate?.let {
                SleepReadingPlot(R.string.traxk_sleep_hr_series, it, s, clockFormat, c.heart)
            }
            readings.oxygen?.let {
                SleepReadingPlot(R.string.traxk_sleep_oxygen_series, it, s, clockFormat, c.water)
            }
            if (minuteReadings) Text(stringResource(R.string.truth_sleep_minutes), style = Omb.text.rowSub, color = c.textSecondary)
        } else {
            val averages = s.avgHr != null || s.avgSpo2 != null
            Text(stringResource(if (averages) R.string.truth_sleep_averages_only else R.string.traxk_sleep_no_series), style = Omb.text.rowSub, color = c.textSecondary)
        }
        hrvReadings?.let {
            SleepReadingPlot(R.string.traxk_sleep_hrv_series, it, s, clockFormat, c.heart)
            Text(stringResource(R.string.traxk_sleep_hrv_source), style = Omb.text.rowSub, color = c.textSecondary)
        }
        TimeAxis(s.start, s.end, displayZone, clockFormat, Modifier.fillMaxWidth().padding(start = stageLaneStart()))
    }
}

/** Room for the names of the lanes beside the chart; everything under it starts where the chart does. */
@Composable
internal fun stageLaneWidth() = labelWidth(stageLaneLabels() + stringResource(R.string.move_lane), Omb.text.meta).coerceIn(64.dp, 140.dp)

/** Where the lanes start, past their names. */
@Composable
internal fun stageLaneStart() = stageLaneWidth() + 4.dp

/** A lane is as tall as its name, however large the text. */
@Composable
internal fun stageLaneHeight() = (with(LocalDensity.current) { Omb.text.meta.fontSize.toDp() } * 1.4f).coerceAtLeast(26.dp)

/** From the top lane down, in the order of [lane]. */
@Composable
private fun stageLaneLabels() = listOf(R.string.sleep_awake, R.string.sleep_rem, R.string.sleep_light, R.string.sleep_deep).map { stringResource(it) }

private data class StageSpan(val start: Long, val end: Long, val stage: SleepStage?)

@Composable
private fun SleepEvidenceCard(night: SleepNight, readings: SleepReadings?, sources: SourcedSleepReadings?) {
    val s = night.session
    val evidence = remember(night.stages, s.start, s.end, readings) {
        SleepEvidence.of(s.start, s.end, night.stages.map { SleepSegment(it.start, it.end, it.stage) }, readings)
    }
    val distribution = remember(readings?.oxygen, s.start, s.end) {
        readings?.oxygen?.samples.orEmpty().asSequence()
            .filter { it.time in s.start until s.end }
            .distinctBy { it.time }.groupingBy { it.value / 5 * 5 }.eachCount().toSortedMap()
    }
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.traxk_sleep_evidence), style = Omb.text.cardTitle, color = c.text)
        Text(stringResource(R.string.traxk_sleep_evidence_stages, evidence.stagedPercent),
            style = Omb.text.rowSub, color = c.textSecondary)
        listOf(Triple(R.string.traxk_sleep_hr_series, evidence.heartRate, sources?.heartRate),
            Triple(R.string.traxk_sleep_oxygen_series, evidence.oxygen, sources?.oxygen))
            .forEach { (label, coverage, source) ->
                if (coverage != null) {
                    Text(
                        stringResource(R.string.traxk_sleep_evidence_samples, stringResource(label), counted(R.plurals.count_readings, coverage.count), coverage.percent),
                        style = Omb.text.rowSub, color = c.textSecondary,
                    )
                    if (source != null) Text(
                        stringResource(R.string.traxk_sleep_reading_source, source.series.intervalSeconds),
                        style = Omb.text.rowSub, color = c.textSecondary,
                    )
                } else {
                    Text(stringResource(R.string.traxk_sleep_evidence_missing, stringResource(label)),
                        style = Omb.text.rowSub, color = c.textSecondary)
                }
            }
        if (distribution.isNotEmpty()) {
            Text(stringResource(R.string.traxk_sleep_evidence_oxygen_bands), style = Omb.text.tileLabel, color = c.text)
            val largest = distribution.values.max()
            val ranges = distribution.keys.map { stringResource(R.string.traxk_sleep_evidence_oxygen_bin, it, minOf(it + 4, 100)) }
            val rangeWidth = labelWidth(ranges, Omb.text.meta).coerceAtLeast(68.dp)
            distribution.values.zip(ranges).forEach { (count, range) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(range, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, softWrap = false, modifier = Modifier.width(rangeWidth))
                    Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(4.dp)).background(c.surface)) {
                        Box(Modifier.fillMaxWidth(count.toFloat() / largest).height(6.dp).background(c.primary))
                    }
                    Text(count.toString(), style = Omb.text.meta, color = c.textSecondary)
                }
            }
        }
        val byStage = evidence.heartRateByStage.filter { it.samples >= 3 }
        if (byStage.isNotEmpty()) {
            Text(stringResource(R.string.traxk_sleep_evidence_heart_by_stage), style = Omb.text.tileLabel, color = c.text)
            val names = sleepStageLooks().associateBy { it.stage }
            byStage.forEach { average ->
                Text(
                    stringResource(
                        R.string.traxk_sleep_evidence_stage_row, stringResource(names.getValue(average.stage).label),
                        average.medianBpm, counted(R.plurals.count_readings, average.samples),
                    ),
                    style = Omb.text.rowSub, color = c.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun SleepStagesPlot(
    night: SleepNight,
    clockFormat: DateTimeFormatter,
    at: (Long) -> Float,
    looks: Map<SleepStage, StageLook>,
) {
    val c = Omb.colors
    val s = night.session
    val spans = remember(night.stages, s.start, s.end) {
        buildList {
            var cursor = s.start
            for (stage in night.stages.sortedBy { it.start }) {
                val from = maxOf(cursor, stage.start)
                val to = minOf(s.end, stage.end)
                if (from >= to) continue
                if (cursor < from) add(StageSpan(cursor, from, null))
                add(StageSpan(from, to, stage.stage))
                cursor = to
            }
            if (cursor < s.end) add(StageSpan(cursor, s.end, null))
        }
    }
    if (spans.any { it.stage == null }) {
        Text(stringResource(R.string.traxk_sleep_stage_gaps), style = Omb.text.rowSub, color = c.textSecondary)
    }
    val laneLabels = stageLaneLabels()
    val lane = stageLaneHeight()
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Column(Modifier.width(stageLaneWidth())) {
            laneLabels.forEach {
                Box(Modifier.height(lane), contentAlignment = Alignment.CenterStart) {
                    Text(it, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, softWrap = false)
                }
            }
        }
        val grid = c.textSecondary.copy(alpha = 0.15f)
        val span = (s.end - s.start).toFloat()

        ChartScrub(
            slots = spans.size,
            name = stringResource(R.string.sleep_stages_title),
            tip = { i ->
                spans.getOrNull(i)?.let { st ->
                    val name = st.stage?.let { looks.getValue(it).label } ?: R.string.traxk_sleep_stage_missing
                    stringResource(
                        R.string.sleep_stage_tip,
                        stringResource(name),
                        clockFormat.format(Instant.ofEpochSecond(st.start)),
                        clockFormat.format(Instant.ofEpochSecond(st.end)),
                        hm(((st.end - st.start) / 60).toInt().coerceAtLeast(1)),
                    )
                }
            },
            modifier = Modifier.weight(1f),
            center = { i -> spans[i].let { (at(it.start) + at(it.end)) / 2 } },
            slotAt = { f ->
                val time = minOf(s.end - 1, s.start + (f * span).toLong())
                spans.indexOfFirst { time >= it.start && time < it.end }
            },
            lead = stageLaneStart(),
        ) { picked ->
            Canvas(Modifier.fillMaxWidth().height(lane * 4)) {
                val unit = size.height / 104f
                for (i in 0 until 4) drawRect(grid, Offset(0f, (12 + 26 * i) * unit), Size(size.width, unit))
                spans.forEachIndexed { i, st ->
                    val stage = st.stage ?: return@forEachIndexed
                    val x0 = size.width * at(st.start)
                    val x1 = size.width * at(st.end)
                    val w = x1 - x0
                    if (w <= 0f) return@forEachIndexed
                    val y = (3 + 26 * lane(stage)) * unit
                    drawRoundRect(looks.getValue(stage).color.dimmedUnless(i == picked, picked != null), Offset(x0, y), Size(w, 20 * unit), CornerRadius(5.dp.toPx()))
                }
            }
        }
    }
}

@Composable
private fun SleepReadingPlot(
    label: Int,
    series: SleepReadingSeries,
    session: HealthStore.Sleep,
    clockFormat: DateTimeFormatter,
    color: Color,
) {
    val samples = series.samples
    val min = remember(samples) { samples.minOf { it.value } }
    val max = remember(samples) { samples.maxOf { it.value } }
    val title = stringResource(label)
    val c = Omb.colors
    Text(title, style = Omb.text.tileLabel, color = c.text)
    Text(
        stringResource(R.string.traxk_sleep_sample_range, counted(R.plurals.count_readings, samples.size), min, max),
        style = Omb.text.rowSub,
        color = c.textSecondary,
    )
    fun x(time: Long) = (time - session.start).toFloat() / (session.end - session.start)
    val names = stageLaneStart()
    ChartScrub(
        slots = samples.size,
        name = title,
        tip = { i ->
            val reading = samples[i]
            stringResource(R.string.traxk_sleep_sample_at, title, reading.value, clockFormat.format(Instant.ofEpochSecond(reading.time)))
        },
        modifier = Modifier.fillMaxWidth().padding(start = names),
        center = { i -> x(samples[i].time) },
        guide = c.textSecondary.copy(alpha = 0.3f),
        lead = names,
    ) { picked ->
        Canvas(Modifier.fillMaxWidth().height(48.dp)) {
            var last: Offset? = null
            var lastTime = 0L
            val rim = 4.dp.toPx()
            samples.forEachIndexed { i, reading ->
                val ratio = if (min == max) 0.5f else (reading.value - min).toFloat() / (max - min)
                val point = Offset(x(reading.time) * size.width, rim + (1f - ratio) * (size.height - 2 * rim))
                last?.takeIf { reading.time - lastTime <= series.intervalSeconds * 3 / 2 }?.let {
                    drawLine(color, it, point, strokeWidth = 1.5.dp.toPx())
                }
                drawCircle(color, (if (picked == i) 3.dp else 1.5.dp).toPx(), point)
                last = point
                lastTime = reading.time
            }
        }
    }
}

/** Start and end, and whole hours between (every 2 h on long nights), at their true positions. Where large text leaves no room for both in a line, the end goes under the start. */
@Composable
internal fun TimeAxis(start: Long, end: Long, zone: ZoneId, clockFormat: DateTimeFormatter, modifier: Modifier) {
    val ticks = remember(start, end, zone) {
        val out = mutableListOf(start)
        val hours = (end - start) / 3600f
        if (hours >= 1.5f) {
            val step = if (hours >= 4f) 2 else 1
            var t = Instant.ofEpochSecond(start).atZone(zone).truncatedTo(ChronoUnit.HOURS).plusHours(1)
            while (t.toEpochSecond() < end) {
                val sec = t.toEpochSecond()
                if (t.hour % step == 0 && sec - start >= 40 * 60 && end - sec >= 40 * 60) out += sec
                t = t.plusHours(1)
            }
        }
        out += end
        out
    }
    val color = Omb.colors.textSecondary
    Layout(
        modifier = modifier,
        content = { ticks.forEach { Text(clockFormat.format(Instant.ofEpochSecond(it)), Modifier.forTheEye(), style = Omb.text.meta, color = color, maxLines = 1, softWrap = false) } },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val height = placeables.maxOfOrNull { it.height } ?: 0
        val gap = 8.dp.roundToPx()
        // Start and end always show; middle ticks only where they don't collide.
        val xs = ticks.indices.map { i ->
            val f = (ticks[i] - start).toFloat() / (end - start).coerceAtLeast(1)
            (f * width - placeables[i].width / 2f).toInt().coerceIn(0, (width - placeables[i].width).coerceAtLeast(0))
        }
        val endLeft = xs.last()
        val shownIdx = mutableListOf(0)
        for (i in 1 until ticks.lastIndex) {
            val prev = shownIdx.last()
            if (xs[i] >= xs[prev] + placeables[prev].width + gap && xs[i] + placeables[i].width + gap <= endLeft) shownIdx += i
        }
        val under = placeables.first().width + gap > endLeft
        layout(width, if (under) 2 * height else height) {
            shownIdx.forEach { placeables[it].place(xs[it], 0) }
            placeables.last().place(endLeft, if (under) height else 0)
        }
    }
}

/** The night, one line per stage as recorded. */
@Composable
private fun stageRows(n: SleepNight, zone: ZoneId): List<TableRow> {
    val locale = uiLocale()
    val names = sleepStageLooks().associate { it.stage to stringResource(it.label) }
    return n.stages.sortedBy { it.start }.map {
        TableRow(
            stringResource(R.string.today_time_range, clock(it.start, zone), clock(it.end, zone)),
            stringResource(R.string.today_sub, names[it.stage] ?: stringResource(if (it.stage == SleepStage.OUT_OF_BED) R.string.traxk_table_stage_out else R.string.traxk_table_stage_unknown), hm(((it.end - it.start) / 60).toInt())),
        )
    }
}

/** Each stage of the night, held against what is usual in one as long; under them, how that is told or when it will be. */
@Composable
private fun StageTiles(n: SleepNight, stages: NightStages?) {
    val looks = sleepStageLooks()
    val minutes = looks.associate { it.stage to n.minutes(it.stage) }
    val total = minutes.values.sum()
    if (total <= 0) return
    val pct = minutes.keys.zip(Shares.percents(minutes.values.toList())).toMap()
    val maxPct = pct.values.maxOrNull()?.coerceAtLeast(1) ?: 1
    val byStage = looks.associateBy { it.stage }
    val c = Omb.colors
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        EvenColumns(most = 2, gap = 12.dp) {
            listOf(SleepStage.DEEP, SleepStage.LIGHT, SleepStage.REM, SleepStage.AWAKE).forEach {
                StageTile(byStage.getValue(it), minutes.getValue(it), pct.getValue(it), fill = pct.getValue(it) / maxPct.toFloat(), stages?.usual?.get(it))
            }
        }
        if (stages?.usual?.isNotEmpty() == true) Column(Modifier.onPage()) {
            Text(stringResource(R.string.stage_usual), style = Omb.text.rowSub, color = c.textSecondary)
            Explain(
                stringResource(R.string.stage_how_length), stringResource(R.string.stage_how_usual), stringResource(R.string.stage_how_out),
                stringResource(R.string.stage_how_limits),
            )
        } else if (stages?.minutes?.asleep != null) {
            Text(stringResource(R.string.low_learning, PersonalRange.MIN_NIGHTS), Modifier.onPage(), style = Omb.text.rowSub, color = c.textSecondary)
        }
    }
}

@Composable
private fun StageTile(look: StageLook, minutes: Int, pct: Int, fill: Float, usual: IntRange?) {
    val c = Omb.colors
    val on = c.text
    Column(
        Modifier.clip(OmbShapes.tile).background(c.surfaceContainer).saidAsOne().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(12.dp).clip(RoundedCornerShape(2.dp)).background(look.color))
            Text(stringResource(look.label), style = Omb.text.chip, color = on)
        }
        Text(hm(minutes), style = Omb.text.figureL.copy(fontSize = 22.sp, lineHeight = 24.sp, letterSpacing = (-0.025).em), color = on)
        if (usual == null) Box(
            Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.surface),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (fill > 0f) Box(Modifier.fillMaxWidth(fill.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(look.color))
        } else {
            RangeBar(minutes.toDouble(), usual.first.toDouble(), usual.last.toDouble(), look.color.copy(alpha = 1f))
            StagePlace(minutes, usual)
        }
        Text(stringResource(R.string.sleep_pct_night, pct), style = Omb.text.meta, color = c.textSecondary)
    }
}

/** Where the [minutes] of a stage fall in what is [usual] of it. */
@Composable
internal fun StagePlace(minutes: Int, usual: IntRange) {
    val place = usual.position(minutes)
    val words = when (place) {
        PersonalRange.Position.ABOVE -> R.string.ux_disc_above
        PersonalRange.Position.BELOW -> R.string.ux_disc_below
        PersonalRange.Position.WITHIN -> R.string.ux_disc_within
    }
    val last = hm(usual.last)
    WholeText(stringResource(words, startOfRange(hm(usual.first), last), last), Omb.text.meta, if (place.out) Omb.colors.energy else Omb.colors.textSecondary)
}

// ------------------------------------------------------------------ Vitals

@Composable
private fun Vitals(s: HealthStore.Sleep) {
    val c = Omb.colors
    EvenColumns(most = if (largeText) 1 else 2, gap = 12.dp) {
        VitalTile(R.drawable.ic_favorite, s.avgHr?.let { stringResource(R.string.sleep_bpm, it) }, stringResource(R.string.sleep_avg_hr), c.heart)
        VitalTile(R.drawable.ic_water_drop, s.avgSpo2?.let { stringResource(R.string.trends_percent, it) }, stringResource(R.string.sleep_avg_spo2), c.water)
    }
}

/** The night's overnight HRV (RMSSD), worked out from the band's beat-to-beat intervals. */
@Composable
private fun HrvStat(rmssd: Double, onInfo: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(R.drawable.ic_monitor_heart), null, Modifier.size(22.dp), tint = c.heart)
        Column(Modifier.weight(1f).saidAsOne()) {
            Text(
                stringResource(R.string.sleep_hrv_value, Math.round(rmssd).toInt()),
                style = Omb.text.figureM.copy(fontSize = 22.sp, lineHeight = 24.sp, letterSpacing = 0.sp),
                color = c.text,
            )
            Text(stringResource(R.string.sleep_hrv), style = Omb.text.meta, color = c.text)
        }
        InfoButton(stringResource(R.string.info_about, stringResource(R.string.sleep_hrv)), c.text, onInfo)
    }
}

@Composable
private fun VitalTile(icon: Int, value: String?, label: String, tint: Color) {
    val c = Omb.colors
    Column(Modifier.clip(OmbShapes.group).background(c.surfaceContainer).saidAsOne().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(icon), null, Modifier.size(16.dp), tint = tint)
            Text(label, style = Omb.text.rowSub, color = c.textSecondary)
        }
        FigureText(value, Omb.text.figureM, c.text)
    }
}
