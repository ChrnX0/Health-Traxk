package club.touchtech.openmemeband.ui.today

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.RestingBurn
import club.touchtech.openmemeband.protocol.activity.Shares
import club.touchtech.openmemeband.ui.components.QualityMark
import club.touchtech.openmemeband.ui.components.AdaptiveCards
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.protocol.activity.BodyEnergy
import club.touchtech.openmemeband.ui.components.TableRow
import club.touchtech.openmemeband.ui.components.TableButton
import club.touchtech.openmemeband.ui.components.DataTableSheet
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import club.touchtech.openmemeband.ui.theme.goTo
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.health.Counted
import club.touchtech.openmemeband.health.HealthStore.ReadingOrigin
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.protocol.activity.Extreme
import club.touchtech.openmemeband.protocol.activity.ManualKind
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.SampleQuality
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.StressSettings
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbTopBar
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.health.DayData
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.health.VitalReading
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Steps a minute of ordinary walking; turns "steps to go" into minutes. */
private const val STEPS_PER_MINUTE = 100

/** What every detail section gets. */
private class DetailContext(
    val day: LocalDate,
    val isToday: Boolean,
    val d: DayData,
    val extras: DayExtras?,
    /** Today's live numbers, also on the page of another day, whose week can hold today. */
    val liveToday: RealtimeStats?,
    val counted: Counted?,
    val vm: TodayViewModel,
    val bandSettings: Map<SettingKind, ByteArray>,
) {
    val live: RealtimeStats? get() = liveToday.takeIf { isToday }
    val dayStart: Long get() = day.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    val nowHour: Int? get() = if (isToday) LocalTime.now().hour else null

    /** Whether [second] of the day was slept through: in a sleep, and not in a waking spell of the night. */
    fun asleepAt(second: Int): Boolean {
        val at = dayStart + second
        val up = extras?.night?.stages.orEmpty().any { at in it.start until it.end && (it.stage == SleepStage.AWAKE || it.stage == SleepStage.OUT_OF_BED) }
        return !up && extras?.sleeps.orEmpty().any { at in it.start until it.end }
    }

    /** When [extreme] was, and the workout or the sleep it fell in. */
    @Composable
    fun moment(extreme: Extreme): String {
        val second = extreme.second ?: return stringResource(R.string.dayx_no_time)
        val time = rememberClock().ofDay(day, second)
        val workout = extras?.during?.firstOrNull { dayStart + second in it.start..it.end }
        return when {
            workout != null -> stringResource(R.string.today_sub, time, stringResource(Sports.of(workout).nameRes))
            asleepAt(second) -> stringResource(R.string.today_time_asleep, time)
            else -> time
        }
    }
}

/**
 * One health metric, opened from a Today tile: a day, a week or a month of it. Swipe or use the
 * arrows to step through periods; the last page is the one holding today.
 */
@Composable
fun MetricDetailScreen(
    metric: Metric,
    openOn: LocalDate? = null,
    openPeriod: Period = Period.DAY,
    health: HealthViewModel = viewModel(),
    vm: TodayViewModel = viewModel(),
    periods: PeriodViewModel = viewModel(),
) {
    val navigator = nav
    val link by vm.link.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val sharedDay by health.day.collectAsStateWithLifecycle()
    val today by health.today.collectAsStateWithLifecycle()
    // Opened on a day of its own (from Trends), it leaves the day Today shows alone.
    var ownDay by rememberSaveable { mutableStateOf(openOn?.toEpochDay()) }
    val day = ownDay?.let(LocalDate::ofEpochDay) ?: sharedDay
    val showDay: (LocalDate) -> Unit = { d ->
        if (openOn == null) health.showDay(d) else if (!d.isAfter(today)) ownDay = d.toEpochDay()
    }
    val live by health.live.collectAsStateWithLifecycle()
    val counted by health.counted.collectAsStateWithLifecycle()
    val bandSettings by vm.bandSettings.collectAsStateWithLifecycle()
    LaunchedEffect(day) { vm.setDay(day) }
    WarmNeighbourDays(health, vm, day)
    var period by rememberSaveable { mutableStateOf(openPeriod) }
    var editing by rememberSaveable { mutableStateOf(false) }
    val firstDay = remember { Period.firstDayOfWeek() }
    val still = LocalReduceMotion.current
    var table by remember { mutableStateOf<List<TableRow>?>(null) }

    val title = stringResource(
        when (metric) {
            Metric.STEPS -> R.string.h_steps
            Metric.HEART_RATE -> R.string.h_heart_rate
            Metric.STRESS -> R.string.h_stress
            Metric.SPO2 -> R.string.today_blood_oxygen
            Metric.CALORIES -> R.string.today_calories
            Metric.ENERGY -> R.string.truth_energy
        },
    )
    val openDay: (LocalDate) -> Unit = { d ->
        showDay(d)
        period = Period.DAY
    }

    Column(Modifier.fillMaxSize().background(Omb.colors.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        // A fresh pager per period (and per day, should the screen stay open past midnight).
        key(period, today) {
            val pager = rememberPagerState(initialPage = period.pageOf(day, today, firstDay)) { period.pages }
            val scope = rememberCoroutineScope()
            val shown = period.startAt(pager.currentPage, today, firstDay)
            val holdsToday = !today.isBefore(shown) && !today.isAfter(period.endOf(shown))
            if (period == Period.DAY) SyncDayPager(pager, day, today, showDay)
            val wantsLive = metric == Metric.STEPS || metric == Metric.HEART_RATE || metric == Metric.CALORIES
            LiveWatch(health, wantsLive && connected && holdsToday)

            OmbTopBar(
                title = title,
                onBack = { navigator.back() },
                subtitle = periodSubtitle(metric, period, shown, connected, pulseNow = live?.heartRate != null),
                actions = {
                    PeriodArrows(period, canPrevious = pager.currentPage > 0, canNext = pager.currentPage < period.last) { step ->
                        if (period == Period.DAY) {
                            showDay(day.plusDays(step.toLong()))
                        } else {
                            scope.launch { pager.goTo((pager.currentPage + step).coerceIn(0, period.last), still) }
                        }
                    }
                },
            )
            Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
                Segmented(
                    options = listOf(
                        Period.DAY to stringResource(R.string.today_period_day),
                        Period.WEEK to stringResource(R.string.today_period_week),
                        Period.MONTH to stringResource(R.string.today_period_month),
                    ),
                    selected = period,
                    onSelect = { next ->
                        // From a period stepped to, its own days: not the day looked at before.
                        if (period != Period.DAY && day !in shown..period.endOf(shown)) showDay(minOf(period.endOf(shown), today))
                        period = next
                    },
                )
            }
            HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), key = { it }, verticalAlignment = Alignment.Top) { page ->
                val start = period.startAt(page, today, firstDay)
                if (period == Period.DAY) {
                    val d = dayDataOf(health, start)
                    val ex = dayExtrasOf(vm, start)
                    DetailList {
                        if (d == null) return@DetailList
                        val isToday = start == today
                        val ctx = DetailContext(start, isToday, d, ex, live, counted, vm, bandSettings)
                        when (metric) {
                            Metric.STEPS -> stepsDetail(ctx)
                            Metric.HEART_RATE -> heartDetail(ctx)
                            Metric.STRESS -> stressDetail(ctx)
                            Metric.SPO2 -> spo2Detail(ctx)
                            Metric.CALORIES -> caloriesDetail(ctx, onEditGoals = { editing = true })
                            Metric.ENERGY -> energyDetail(ctx)
                        }
                        val readings = when (metric) {
                            Metric.HEART_RATE -> d.heartReadings
                            Metric.STRESS -> d.stressReadings
                            Metric.SPO2 -> d.oxygenReadings
                            Metric.ENERGY -> d.energyReadings
                            Metric.STEPS, Metric.CALORIES -> emptyList()
                        }
                        if (readings.isNotEmpty()) item(key = "reading-coverage") { ReadingCoverageCard(metric, d, readings, isToday) }
                        val counters = metric == Metric.STEPS || metric == Metric.CALORIES
                        if (counters && d.hourlySteps.any { it != null }) item(key = "hour-coverage") { HourCoverageCard(d, isToday) }
                        if (readings.isNotEmpty() || (metric == Metric.STEPS && d.hourlySteps.any { it != null })) item(key = "table") {
                            val rows = hourRows(metric, d, readings)
                            TableButton({ table = rows })
                        }
                    }
                } else {
                    val flow = remember(period, start) { periods.data(period, start) }
                    val initial = remember(period, start) { periods.cached(period, start) }
                    val pd by flow.collectAsStateWithLifecycle(initial)
                    DetailList {
                        val p = pd ?: return@DetailList
                        val x = PeriodContext(p, today, day, live, counted, vm, openDay)
                        when (metric) {
                            Metric.STEPS -> stepsPeriod(x)
                            Metric.HEART_RATE -> heartPeriod(x)
                            Metric.STRESS -> stressPeriod(x)
                            Metric.SPO2 -> spo2Period(x)
                            Metric.CALORIES -> caloriesPeriod(x)
                            Metric.ENERGY -> energyPeriod(x)
                        }
                        val known = x.past.count { it.of(metric) != null }
                        if (known > 0) {
                            item(key = "day-coverage") {
                                DetailCard {
                                    Text(stringResource(R.string.traxk_readings_coverage), style = Omb.text.cardTitle, color = Omb.colors.text)
                                    Text(stringResource(R.string.traxk_cover_days, known, x.past.size), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
                                }
                            }
                            item(key = "table") {
                                val rows = dayRows(metric, x.past)
                                TableButton({ table = rows })
                            }
                        }
                    }
                }
            }
        }
    }
    if (editing) DailyGoalsSheet(vm, onDismiss = { editing = false })
    table?.let { DataTableSheet(title, it) { table = null } }
}

/** The hours of a day that can have a reading: today, those that have begun. */
private fun hoursSoFar(hours: Int, isToday: Boolean): Int = if (isToday) minOf(LocalTime.now().hour + 1, hours) else hours

/** How much of the day the counters cover: an hour with no reading isn't an hour of zero steps. */
@Composable
private fun HourCoverageCard(d: DayData, isToday: Boolean) {
    val hours = hoursSoFar(d.hourlySteps.size, isToday)
    val known = d.hourlySteps.take(hours).count { it != null }
    DetailCard {
        Text(stringResource(R.string.traxk_readings_coverage), style = Omb.text.cardTitle, color = Omb.colors.text)
        Text(stringResource(R.string.traxk_cover_hours, known, hours), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    }
}

private fun PeriodDay.of(metric: Metric): Int? = when (metric) {
    Metric.STEPS -> steps
    Metric.HEART_RATE -> avgHr
    Metric.STRESS -> avgStress
    Metric.SPO2 -> avgSpo2
    Metric.CALORIES -> activeKcal
    Metric.ENERGY -> maxEnergy
}

@Composable
private fun written(metric: Metric, value: Int): String = when (metric) {
    Metric.STEPS -> formatInt(value)
    Metric.HEART_RATE -> stringResource(R.string.today_bpm_value, value)
    Metric.STRESS, Metric.ENERGY -> value.toString()
    Metric.SPO2 -> stringResource(R.string.today_percent, value)
    Metric.CALORIES -> stringResource(R.string.today_kcal, formatInt(value))
}

/** The day's chart, one line per hour that has something. */
@Composable
private fun hourRows(metric: Metric, d: DayData, readings: List<VitalReading>): List<TableRow> {
    val clock = rememberClock()
    if (metric == Metric.STEPS) {
        return d.hourlySteps.mapIndexedNotNull { h, v -> v?.let { TableRow(clock.ofDay(d.date, h * 3600), formatInt(it)) } }
    }
    return readings.groupBy { it.second / 3600 }.toSortedMap().map { (h, list) ->
        val values = list.map { it.value }
        val average = written(metric, values.average().roundToInt())
        TableRow(
            clock.ofDay(d.date, h * 3600),
            if (values.size == 1) average else stringResource(R.string.traxk_table_hour, average, written(metric, values.min()), written(metric, values.max()), values.size),
        )
    }
}

/** The week's or month's chart, one line per day up to today. */
@Composable
private fun dayRows(metric: Metric, past: List<PeriodDay>): List<TableRow> = past.map { day ->
    val value = day.of(metric)
    val low = when (metric) {
        Metric.HEART_RATE -> day.minHr
        Metric.SPO2 -> day.minSpo2
        Metric.ENERGY -> day.minEnergy
        else -> null
    }
    val high = if (metric == Metric.HEART_RATE) day.maxHr else null
    val parts = listOfNotNull(
        value?.let { written(metric, it) },
        low?.let { stringResource(R.string.traxk_table_low, written(metric, it)) },
        high?.let { stringResource(R.string.traxk_table_high, written(metric, it)) },
    )
    TableRow(dayName(day.date), if (parts.isEmpty()) stringResource(R.string.traxk_table_nothing) else parts.joinToString(" · "))
}

@Composable
private fun ReadingCoverageCard(metric: Metric, day: DayData, readings: List<VitalReading>, isToday: Boolean) {
    val c = Omb.colors
    val clock = rememberClock()
    val hours = (day.daySeconds + 3599) / 3600
    val counts = remember(readings) { readings.groupingBy { it.second / 3600 }.eachCount() }
    val sources = remember(readings) { readings.groupingBy { it.origin }.eachCount() }
    val quality = remember(readings, day.daySeconds) {
        SampleQuality.evaluate(readings.map { it.second }, day.daySeconds)
    }
    val latest = readings.last()
    var more by rememberSaveable { mutableStateOf(false) }
    // The band measures oxygen and stress far less often than the pulse, so each hour counts once for them.
    val stretch = if (metric == Metric.HEART_RATE) 600 else 3600
    val mark = remember(readings, day.daySeconds, isToday) {
        // The hours of today still to come are not missing readings.
        val until = if (isToday) LocalTime.now().toSecondOfDay().toLong().coerceIn(1, day.daySeconds.toLong()) else day.daySeconds.toLong()
        MetricQuality.ofReadings(readings.map { it.second.toLong() }, 0, until, stretch)
    }
    DetailCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.traxk_readings_coverage), Modifier.weight(1f), style = Omb.text.cardTitle, color = c.text)
            QualityMark(mark)
        }
        Text(
            pluralStringResource(R.plurals.traxk_readings_summary, readings.size, formatInt(readings.size), counts.size, counted(R.plurals.count_hours, hoursSoFar(hours, isToday))),
            style = Omb.text.rowSub,
            color = c.textSecondary,
        )
        ChartScrub(
            slots = hours,
            modifier = Modifier.fillMaxWidth(),
            tip = { hour ->
                val base = stringResource(R.string.traxk_readings_hour, clock.ofDay(day.date, hour * 3600), counted(R.plurals.count_readings, counts[hour] ?: 0))
                when {
                    quality != null && hour in quality.isolatedHourIndices ->
                        "$base · ${stringResource(R.string.traxk_quality_tag_isolated)}"
                    quality != null && hour in quality.sparseHourIndices ->
                        "$base · ${stringResource(R.string.traxk_quality_tag_sparse)}"
                    else -> base
                }
            },
        ) { picked ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(hours) { hour ->
                    val color = when {
                        hour == picked -> c.onPrimaryContainer
                        quality != null && (hour in quality.isolatedHourIndices || hour in quality.sparseHourIndices) ->
                            c.primary.copy(alpha = 0.45f)
                        hour in counts -> c.primary
                        else -> c.textSecondary.copy(alpha = 0.18f)
                    }
                    Box(Modifier.weight(1f).height(12.dp).clip(RoundedCornerShape(3.dp)).background(color))
                }
            }
        }
        PillButton(stringResource(if (more) R.string.ux_day_close else R.string.ux_coverage_more), { more = !more }, style = PillStyle.TEXT)
        if (more) {
            val singleReadingHours = counts.values.count { it == 1 }
            if (singleReadingHours > 0) {
                Text(stringResource(R.string.traxk_readings_single_hours, singleReadingHours),
                    style = Omb.text.rowSub, color = c.textSecondary)
            }
            quality?.let { q ->
                val levelText = stringResource(
                    when (q.level) {
                        SampleQuality.Level.GOOD -> R.string.traxk_quality_good
                        SampleQuality.Level.SPARSE -> R.string.traxk_quality_sparse
                        SampleQuality.Level.ISOLATED -> R.string.traxk_quality_isolated
                    },
                )
                val details = buildList {
                    if (q.isolatedSamples > 0) add(stringResource(R.string.traxk_quality_isolated_count, q.isolatedSamples))
                    if (q.sparseHours > 0) add(stringResource(R.string.traxk_quality_sparse_hours, q.sparseHours))
                    if (q.longestGapMinutes >= 60) {
                        add(stringResource(R.string.traxk_quality_longest_gap, formatMinutes(q.longestGapMinutes)))
                    }
                }.joinToString(" · ")
                val noteText = stringResource(R.string.traxk_quality_unchanged_note)
                val a11y = listOf(levelText, details, noteText).filter { it.isNotBlank() }.joinToString(". ")
                Column(
                    Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = a11y },
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        levelText,
                        style = Omb.text.rowSub,
                        color = if (q.level == SampleQuality.Level.ISOLATED) c.error else c.text,
                    )
                    if (details.isNotBlank()) {
                        Text(details, style = Omb.text.meta, color = c.textSecondary)
                    }
                    Text(noteText, style = Omb.text.meta, color = c.textSecondary)
                }
            }
            Text(
                stringResource(R.string.traxk_readings_latest, clock.ofDay(day.date, latest.second), stringResource(latest.origin.label())),
                style = Omb.text.rowSub,
                color = c.text,
            )
            Text(
                ReadingOrigin.entries.mapNotNull { origin ->
                    sources[origin]?.let { stringResource(R.string.traxk_readings_source_count, stringResource(origin.label()), formatInt(it)) }
                }.joinToString(" · "),
                style = Omb.text.meta,
                color = c.textSecondary,
            )
        }
    }
}

private fun ReadingOrigin.label(): Int = when (this) {
    ReadingOrigin.BAND -> R.string.traxk_readings_source_band
    ReadingOrigin.MI_FITNESS -> R.string.traxk_readings_source_import
    ReadingOrigin.UNKNOWN -> R.string.traxk_readings_source_unknown
}

/** One page of a detail screen: the 16 dp gutter of a pushed screen, clear of the navigation bar. */
@Composable
private fun DetailList(content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        content()
        item(key = "nav-bar") { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
    }
}

/** "Today · updates live", "This week · 24–30 Nov", "October 2026". Connected isn't enough for a live heart rate: the band may be off the wrist. */
@Composable
private fun periodSubtitle(metric: Metric, period: Period, start: LocalDate, connected: Boolean, pulseNow: Boolean): String {
    val today = currentDate()
    return when (period) {
        Period.DAY -> {
            val isToday = start == today
            val what = when (metric) {
                Metric.STEPS -> if (isToday && connected) stringResource(R.string.today_sub_steps_live) else null
                Metric.HEART_RATE -> if (isToday && pulseNow) stringResource(R.string.today_sub_heart_live) else null
                Metric.STRESS -> stringResource(R.string.today_sub_stress)
                Metric.SPO2 -> stringResource(R.string.today_spo2)
                Metric.CALORIES -> stringResource(R.string.today_sub_calories)
                Metric.ENERGY -> stringResource(R.string.truth_energy_sub)
            }
            what?.let { stringResource(R.string.today_sub, dayName(start), it) } ?: dayName(start)
        }
        Period.WEEK -> {
            val range = dateRange(start, period.endOf(start))
            if (period.startOf(today) == start) stringResource(R.string.today_sub, stringResource(R.string.today_this_week), range) else range
        }
        Period.MONTH -> if (period.startOf(today) == start) stringResource(R.string.today_this_month) else monthName(start)
    }
}

// ------------------------------------------------------------------ Steps

private fun LazyListScope.stepsDetail(x: DetailContext) {
    val d = x.d
    val steps = d.activity.withLive(x.live.takeIf { x.isToday }).steps
    if (steps == null) {
        item(key = "empty") { NoDataCard() }
        return
    }
    item(key = "hero") {
        val c = Omb.colors
        val goal = x.vm.target(GoalKind.STEPS)
        val left = goal - steps
        Column(
            Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.waterContainer).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            FigureOf(formatInt(steps), stringResource(R.string.h_steps_of, formatInt(goal)), c.onWaterContainer)
            Track(steps / goal.toFloat(), c.surface, c.onWaterContainer, 12.dp)
            val note = when {
                left <= 0 -> stringResource(R.string.today_goal_reached)
                x.isToday -> stringResource(R.string.today_steps_to_go, formatInt(left), counted(R.plurals.count_minutes, (left + STEPS_PER_MINUTE - 1) / STEPS_PER_MINUTE))
                else -> stringResource(R.string.today_steps_short, formatInt(left))
            }
            Text(note, style = noteStyle(), color = c.onWaterContainer)
        }
    }
    item(key = "hours") {
        val c = Omb.colors
        val clock = rememberClock()
        val now = x.nowHour
        val peak = d.hourlySteps.withIndex().maxByOrNull { it.value ?: 0 }?.takeIf { (it.value ?: 0) > 0 }
        DetailCard {
            CardHeader(stringResource(R.string.today_by_hour), peak?.let { stringResource(R.string.today_peak_at, formatInt(it.value ?: 0), clock.hour(it.index)) })
            val bars = hourBars(d.hourlySteps, now, ahead = c.textSecondary.copy(alpha = 0.2f), none = c.water.copy(alpha = 0.3f)) { i ->
                if (i == now) c.water else c.water.copy(alpha = 0.6f)
            }
            ChartWithAxis(c.textSecondary) {
                Bars(bars, 120.dp, stringResource(R.string.h_steps_by_hour)) { h ->
                    if (now != null && h > now) null else hourTip(clock, h, d.hourlySteps[h]?.let { stepsText(it) } ?: stringResource(R.string.today_nothing_recorded))
                }
            }
        }
    }
    val standing = listOfNotNull(d.standingHours, x.live?.standingHours).maxOrNull()
    if (standing != null) item(key = "standing") {
        StandingCard(standing, d.standingHours, x.extras?.standing, x.extras?.usualStanding, x.vm.target(GoalKind.STANDING))
    }
    item(key = "stats") {
        val dash = "—"
        val active = x.extras?.inputs?.let { if (x.isToday) it.withLive(x.live) else it }?.activeKcal
            ?: d.activity.withLive(x.live.takeIf { x.isToday }).activeKcal
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AdaptiveCards(
                { m -> StatCard(R.drawable.ic_straighten, stringResource(R.string.h_distance), d.distanceM?.let { kmText(it, d.activity.distanceIsPartial) } ?: dash, m.fillMaxHeight()) },
                { m -> StatCard(R.drawable.ic_local_fire, stringResource(R.string.today_active_calories), active?.let { stringResource(R.string.today_kcal, formatInt(it)) } ?: dash, m.fillMaxHeight()) },
            )
            if (d.vitality != null) StatCard(R.drawable.ic_bolt, stringResource(R.string.today_vitality_week), d.vitality.toString(), Modifier.fillMaxWidth())
        }
    }
    weekCard(x, GoalKind.STEPS) { it.steps }
}

/** "14:00 · 1,520 steps": what a touched hour of a day chart says. */
@Composable
internal fun hourTip(clock: Clock, hour: Int, value: String): String = stringResource(R.string.today_sub, clock.hour(hour), value)

/** "1,520 steps". */
@Composable
internal fun stepsText(steps: Int): String = formatInt(steps) + " " + stringResource(R.string.today_steps_lower)

/** "8,412 of 10,000 steps": the big figure with its goal beside it. */
@Composable
internal fun FigureOf(figure: String, of: String, color: Color, size: Int = 56) {
    Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(figure, style = OmbType.figureXL.copy(fontSize = size.sp, letterSpacing = (-1 / 28f).em), color = color, maxLines = 1)
        Text(of, style = Omb.text.cardTitle.copy(fontWeight = FontWeight.Bold), color = color, modifier = Modifier.padding(bottom = 8.dp))
    }
}

/** "This week" with the goal tally, for steps and calories. */
private fun LazyListScope.weekCard(x: DetailContext, kind: GoalKind, value: (WeekDay) -> Int?) {
    val stored = x.extras?.week ?: return
    item(key = "week") {
        val c = Omb.colors
        val goal = x.vm.target(kind)
        val today = currentDate()
        val week = stored.map { if (it.date == today) it.copy(activity = it.activity.withLive(x.liveToday)) else it }
        val counted = week.filter { !it.date.isAfter(today) && value(it) != null }
        val met = counted.count { (value(it) ?: 0) >= goal }
        val steps = kind == GoalKind.STEPS
        val hue = if (steps) c.water else c.move
        val bars = week.map { w ->
            val v = value(w)?.takeIf { !w.date.isAfter(today) }
            val color = when {
                w.date == x.day -> hue
                (v ?: 0) >= goal -> hue.copy(alpha = 0.6f)
                else -> hue.copy(alpha = 0.3f)
            }
            WeekBar(w.date, v, color)
        }
        DetailCard {
            // The week of an older day has its dates, not "this week".
            val title = if (week.any { it.date == today }) stringResource(R.string.today_this_week) else dateRange(week.first().date, week.last().date)
            CardHeader(title, if (counted.isNotEmpty()) stringResource(R.string.today_goal_met_days, met, counted(R.plurals.count_days, counted.size)) else null)
            WeekBars(
                bars, x.day,
                height = if (steps) 76.dp else 120.dp,
                description = title,
                goal = goal,
                goalColor = if (steps) null else c.textSecondary.copy(alpha = 0.7f),
            ) { bar ->
                val v = bar.value
                when {
                    v != null -> stringResource(R.string.today_sub, dayName(bar.date), if (steps) stepsText(v) else stringResource(R.string.today_kcal, formatInt(v)))
                    // Days still to come have nothing to say; past ones without a sync say so.
                    !bar.date.isAfter(today) -> stringResource(R.string.today_sub, dayName(bar.date), stringResource(R.string.today_nothing_recorded))
                    else -> null
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Heart rate

private fun LazyListScope.heartDetail(x: DetailContext) {
    val d = x.d
    val liveHr = x.live?.heartRate
    val last = d.lastPulse(x.counted)
    val manual = d.manual.filter { it.kind == ManualKind.HEART_RATE || it.kind == ManualKind.BLOOD_PRESSURE || it.kind == ManualKind.TEMPERATURE }
    val unread = last == null && liveHr == null
    // Without a single reading, what is left of the day is what the band says of all of it.
    val summaryOnly = unread && listOf(d.avgHr, d.minHr, d.maxHr).any { it != null }
    if (unread && !summaryOnly && manual.isEmpty()) {
        item(key = "empty") { NoDataCard() }
    } else {
        item(key = "hero") {
            val c = Omb.colors
            val clock = rememberClock()
            val value = liveHr ?: last?.second ?: d.avgHr
            Column(
                Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.roseContainer).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FigureOf(
                        value?.toString() ?: "—",
                        when {
                            liveHr != null -> stringResource(R.string.today_bpm_now)
                            last != null -> stringResource(R.string.today_bpm_at, clock.ofDay(d.date, last.first))
                            value != null -> stringResource(R.string.today_bpm_avg)
                            else -> stringResource(R.string.today_bpm)
                        },
                        c.onRoseContainer,
                        size = 64,
                    )
                    Spacer(Modifier.weight(1f))
                    if (liveHr != null) LivePill()
                }
                val range = if (d.minHr != null && d.maxHr != null) "${d.minHr}–${d.maxHr}" else null
                HeroStats(
                    c.onRoseContainer,
                    *listOfNotNull(
                        stringResource(R.string.h_resting) to d.restingHr?.toString(),
                        // The figure above is the average already.
                        if (summaryOnly) null else stringResource(R.string.h_average) to d.avgHr?.toString(),
                        stringResource(R.string.h_range) to range,
                    ).toTypedArray(),
                )
            }
        }
        if (d.heartRate.isNotEmpty()) item(key = "day") { HeartDayCard(x) }
        if (summaryOnly) item(key = "summary") {
            SummaryOnlyCard { HighestAndLowest(d.extremes.highestHr, d.extremes.lowestHr, marks = null) { x.moment(it) } }
        }
        if (manual.isNotEmpty()) {
            item(key = "manual-title") { SectionTitle(stringResource(R.string.h_manual)) }
            item(key = "manual") { ManualGroup(manual) }
        }
    }
    item(key = "settings") {
        val navigator = nav
        val hr = x.bandSettings[SettingKind.HEART_RATE]?.let { HeartRateSettings.read(it) }
        SettingsLink(R.drawable.ic_settings, stringResource(R.string.today_hr_settings), heartSettingsLine(hr)) {
            navigator.push(Route.SettingsSub(SettingsPage.HEART_RATE))
        }
    }
}

@Composable
private fun LivePill() {
    val c = Omb.colors
    Row(
        Modifier.heightIn(min = 28.dp).clip(CircleShape).background(c.onRoseContainer).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(c.roseContainer))
        Text(stringResource(R.string.today_live), style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = 0.6.sp), color = c.roseContainer)
    }
}

/** Label-over-figure blocks side by side on a coloured hero; with large text, one line each so no word breaks. */
@Composable
internal fun HeroStats(color: Color, vararg stats: Pair<String, String?>) {
    if (largeText) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            stats.forEach { (label, value) ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Omb.colors.surface.copy(alpha = 0.7f)).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(label, style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = color, modifier = Modifier.weight(1f))
                    Text(value ?: "—", style = OmbType.figureM, color = color)
                }
            }
        }
    } else {
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            stats.forEach { (label, value) -> HeroStat(label, value, color, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String?, color: Color, modifier: Modifier) {
    val c = Omb.colors
    Column(modifier.fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(c.surface.copy(alpha = 0.7f)).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = color, maxLines = 2)
        Text(value ?: "—", style = OmbType.figureM, color = color, maxLines = 2)
    }
}

@Composable
private fun HeartDayCard(x: DetailContext) {
    val d = x.d
    val c = Omb.colors
    val clock = rememberClock()
    val highest = d.extremes.highestHr
    val lowest = d.extremes.lowestHr
    // Whole twenties, so the scale beside the line reads in round numbers.
    val lo = ((listOfNotNull(lowest?.value, d.restingHr).minOrNull() ?: 40) - 4) / 20 * 20f
    val hi = ((highest?.value ?: 120) + 4 + 19) / 20 * 20f
    fun mark(extreme: Extreme?, filled: Boolean) = extreme?.second?.let { DayMark(it, extreme.value, filled) }
    DetailCard {
        CardHeader(stringResource(R.string.today_through_day))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ScoreAxis(listOf(hi, (hi + lo) / 2, lo).map { it.toInt().toString() })
        ChartWithAxis(c.textSecondary, Modifier.weight(1f)) {
            Box {
                DayLine(
                    listOf(LineSeries(d.heartRate, c.heart, fill = c.roseContainer.copy(alpha = 0.7f), gap = readingGap(d.heartRate), range = c.heart.copy(alpha = 0.3f))),
                    lo, hi, 140.dp, stringResource(R.string.h_heart_rate),
                    reference = d.restingHr?.toFloat(),
                    referenceColor = c.onRoseContainer.copy(alpha = 0.25f),
                    grid = c.textSecondary.copy(alpha = 0.2f),
                    marks = listOfNotNull(mark(highest, filled = true), mark(lowest, filled = false)),
                ) { second, bpm -> stringResource(R.string.today_sub, clock.ofDay(d.date, second), stringResource(R.string.today_bpm_value, bpm)) }
                if (d.restingHr != null) {
                    val y = 140f * (1 - (d.restingHr - lo) / (hi - lo)) - 20f
                    Text(
                        stringResource(R.string.today_resting_label, d.restingHr),
                        style = Omb.text.meta,
                        color = c.onRoseContainer.copy(alpha = 0.7f),
                        // On its own patch of card colour: late in the day the line runs behind it.
                        modifier = Modifier.align(Alignment.TopEnd).offset(y = y.coerceIn(0f, 120f).dp)
                            .clip(RoundedCornerShape(6.dp)).background(c.surfaceContainer.copy(alpha = 0.85f)).padding(horizontal = 4.dp),
                    )
                }
            }
        }
        }
        HighestAndLowest(highest, lowest, marks = c.heart) { x.moment(it) }
        Explain(stringResource(R.string.dayx_how_source), stringResource(R.string.dayx_how_line))
    }
}

/** The latest heart rate, blood pressure and temperature taken on the band. */
@Composable
private fun ManualGroup(manual: List<club.touchtech.openmemeband.health.HealthStore.Manual>) {
    val c = Omb.colors
    val clock = rememberClock()
    val latest = listOf(ManualKind.HEART_RATE, ManualKind.BLOOD_PRESSURE, ManualKind.TEMPERATURE).mapNotNull { k -> manual.lastOrNull { it.kind == k } }
    val rows = latest.map { m ->
        val (icon, title, value) = when (m.kind) {
            ManualKind.HEART_RATE -> Triple(R.drawable.ic_favorite, stringResource(R.string.h_heart_rate), stringResource(R.string.today_bpm_value, m.value))
            ManualKind.BLOOD_PRESSURE -> Triple(R.drawable.ic_monitor_heart, stringResource(R.string.h_bp), "${m.value}/${m.value2 ?: "—"}")
            else -> Triple(R.drawable.ic_thermostat, stringResource(R.string.h_skin_temp), stringResource(R.string.today_celsius, "%.1f".format(Locale.getDefault(), m.value / 100.0)))
        }
        Triple(icon, title to readingTime(m.time, clock), value)
    }
    RowGroup {
        rows.forEach { (icon, text, value) ->
            row {
                ListRow(
                    title = text.first,
                    subtitle = text.second,
                    leading = { Disc(icon, c.roseContainer, c.onRoseContainer) },
                    trailing = { Text(value, style = OmbType.figureM.copy(fontSize = 18.sp), color = c.text) },
                )
            }
        }
    }
}

@Composable
private fun heartSettingsLine(s: HeartRateSettings?): String {
    if (s == null) return stringResource(R.string.today_settings_generic)
    if (!s.enabled) return stringResource(R.string.today_hr_off)
    val every = if (s.intervalMinutes == 0) stringResource(R.string.today_hr_smart) else pluralStringResource(R.plurals.today_hr_every, s.intervalMinutes, s.intervalMinutes)
    val alerts = when {
        s.highAlert && s.lowAlert -> stringResource(R.string.today_alert_both, s.highThreshold, s.lowThreshold)
        s.highAlert -> stringResource(R.string.today_alert_above, s.highThreshold)
        s.lowAlert -> stringResource(R.string.today_alert_below, s.lowThreshold)
        else -> stringResource(R.string.today_alerts_off)
    }
    return stringResource(R.string.today_sub, every, alerts)
}

// ------------------------------------------------------------------ Stress

internal enum class StressBand(val label: Int) {
    RELAXED(R.string.today_stress_relaxed_cap),
    NORMAL(R.string.today_stress_normal_cap),
    MEDIUM(R.string.today_stress_medium_cap),
    HIGH(R.string.today_stress_high_cap),
    ;

    companion object {
        fun of(v: Int) = when {
            v < 40 -> RELAXED
            v < 60 -> NORMAL
            v < 80 -> MEDIUM
            else -> HIGH
        }
    }
}

/** The bar from lowest to highest heart rate: seen against the card, and the marks seen against it. */
@Composable
internal fun rangeColor(): Color = if (Omb.colors.isDark) Omb.colors.onRoseContainer.copy(alpha = 0.3f) else Color(0xFFDDA5B4)

@Composable
internal fun StressBand.color(): Color = when (this) {
    // The container tones all but vanish on a card: "on" tones in the dark, mid tones in the light.
    StressBand.RELAXED -> if (Omb.colors.isDark) Omb.colors.onMintContainer else Color(0xFF4A957B)
    StressBand.NORMAL -> if (Omb.colors.isDark) Omb.colors.onSunContainer else Color(0xFFB0822A)
    StressBand.MEDIUM -> if (Omb.colors.isDark) Omb.colors.onRoseContainer.copy(alpha = 0.55f) else Color(0xFFC0708A)
    StressBand.HIGH -> Omb.colors.onRoseContainer
}

private fun LazyListScope.stressDetail(x: DetailContext) {
    val d = x.d
    val spot = d.manual.lastOrNull { it.kind == ManualKind.STRESS }
    val summaryOnly = d.stress.isEmpty() && listOf(d.avgStress, d.extremes.highestStress, d.extremes.lowestStress).any { it != null }
    if (d.stress.isEmpty() && !summaryOnly && spot == null) {
        item(key = "empty") { NoDataCard() }
    } else {
        item(key = "hero") {
            val c = Omb.colors
            val avg = d.avgStress
            val latest = d.stress.lastOrNull()?.second ?: spot?.value
            val headline = avg ?: latest
            Column(
                Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.sunContainer).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                FigureOf(
                    headline?.toString() ?: "—",
                    headline?.let { stressLevel(it) } ?: stringResource(R.string.h_stress),
                    c.onSunContainer,
                    size = 64,
                )
                HeroStats(
                    c.onSunContainer,
                    *listOfNotNull(
                        latest?.let { stringResource(R.string.today_stress_latest) to it.toString() },
                        stringResource(R.string.h_lowest) to d.extremes.lowestStress?.value?.toString(),
                        stringResource(R.string.today_stress_highest) to d.extremes.highestStress?.value?.toString(),
                    ).toTypedArray(),
                )
            }
        }
        if (d.stress.isNotEmpty()) item(key = "chart") { StressChartCard(d) }
        if (summaryOnly) item(key = "summary") { SummaryOnlyCard() }
        if (d.stress.isNotEmpty()) item(key = "zones") { ZonesCard(d.stress.map { it.second }) }
        if (spot != null) {
            item(key = "spot") {
                SpotCard(stringResource(R.string.today_stress_spot), readingTime(spot.time, rememberClock()), spot.value.toString())
            }
        }
    }
    item(key = "settings") {
        val navigator = nav
        val s = x.bandSettings[SettingKind.STRESS]?.let { StressSettings.read(it) }
        val line = if (s == null) {
            stringResource(R.string.today_settings_generic)
        } else {
            stringResource(
                R.string.today_sub,
                stringResource(if (s.allDay) R.string.today_all_day else R.string.today_on_demand),
                stringResource(if (s.relaxReminder) R.string.today_relax_on else R.string.today_relax_off),
            )
        }
        SettingsLink(R.drawable.ic_settings, stringResource(R.string.today_stress_settings), line) {
            navigator.push(Route.SettingsSub(SettingsPage.STRESS))
        }
    }
}

@Composable
internal fun HeroTile(bg: Color, fg: Color, icon: Int, label: String, value: String, meta: String, modifier: Modifier) {
    Column(
        modifier.clip(OmbShapes.group).background(bg).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(icon), null, Modifier.size(18.dp), tint = fg)
            Text(label, style = Omb.text.chip.copy(fontWeight = FontWeight.Bold), color = fg, maxLines = 2)
        }
        Text(value, style = OmbType.figureHero, color = fg, maxLines = 1)
        Spacer(Modifier.weight(1f))
        Text(meta, style = noteStyle(), color = fg)
    }
}

/** The scale beside a day's chart, top to bottom: 0 to 100 unless told otherwise. */
@Composable
private fun ScoreAxis(marks: List<String> = listOf("100", "50", "0")) {
    val style = Omb.text.meta.copy(lineHeight = Omb.text.meta.fontSize)
    Column(
        Modifier.height(140.dp).width(labelWidth(marks, style).coerceAtLeast(26.dp)),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.End,
    ) {
        marks.forEach { Text(it, style = style, color = Omb.colors.textSecondary, maxLines = 1, softWrap = false) }
    }
}

@Composable
private fun StressChartCard(d: DayData) {
    val c = Omb.colors
    val clock = rememberClock()
    DetailCard {
        CardHeader(
            stringResource(R.string.today_through_day),
            d.extremes.highestStress?.let { peak ->
                // The band's summary says how high it went, never when.
                peak.second?.let { stringResource(R.string.today_max_at, peak.value, clock.ofDay(d.date, it)) } ?: stringResource(R.string.dayx_max, peak.value)
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ScoreAxis()
            Column(Modifier.weight(1f)) {
                ChartWithAxis(c.textSecondary) {
                    DayLine(
                        listOf(LineSeries(d.stress, c.energy, width = 3.dp, fill = c.sunContainer.copy(alpha = 0.7f), gap = readingGap(d.stress), range = c.energy.copy(alpha = 0.3f))),
                        0f, 100f, 140.dp, stringResource(R.string.h_stress),
                        grid = c.textSecondary.copy(alpha = 0.2f),
                    ) { second, value -> stringResource(R.string.today_sub, clock.ofDay(d.date, second), "$value · " + stressLevel(value)) }
                }
            }
        }
    }
}

@Composable
private fun ZonesCard(values: List<Int>) {
    val c = Omb.colors
    val counts = StressBand.entries.associateWith { b -> values.count { StressBand.of(it) == b } }
    val percents = StressBand.entries.zip(Shares.percents(StressBand.entries.map { counts.getValue(it) })).toMap()
    DetailCard {
        Text(stringResource(R.string.today_stress_levels), style = Omb.text.cardTitle, color = c.text)
        ShareBar(StressBand.entries.map { counts.getValue(it).toFloat() to it.color() }, 16.dp, 3.dp, roundEach = false)
        StressBand.entries.chunked(if (largeText) 1 else 2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                pair.forEach { b ->
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Swatch(b.color(), size = 14.dp)
                        Text(stringResource(b.label), style = Omb.text.rowTitle.copy(fontWeight = FontWeight.Bold), color = c.text, modifier = Modifier.weight(1f))
                        Text(stringResource(R.string.today_percent, percents.getValue(b)), style = Omb.text.rowTitle, color = c.text)
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Body energy

private fun LazyListScope.energyDetail(x: DetailContext) {
    val d = x.d
    val energy = BodyEnergy.of(d.energy)
    if (energy == null) {
        item(key = "empty") { NoDataCard() }
    } else {
        item(key = "hero") {
            val c = Omb.colors
            val clock = rememberClock()
            // The night that ended this day, to say how charged it left you.
            val woke = x.extras?.night?.session?.end?.let { (it - x.dayStart).toInt() }?.takeIf { it in 0 until d.daySeconds }
            Column(
                Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.mintContainer).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                FigureOf(energy.last.toString(), stringResource(R.string.truth_energy_at, clock.ofDay(d.date, energy.lastSecond)), c.onMintContainer, size = 64)
                HeroStats(
                    c.onMintContainer,
                    stringResource(R.string.truth_energy_wake) to woke?.let { BodyEnergy.near(d.energy, it) }?.toString(),
                    stringResource(R.string.truth_energy_high) to energy.high.toString(),
                    stringResource(R.string.truth_energy_low) to energy.low.toString(),
                )
            }
        }
        item(key = "chart") { EnergyChartCard(d) }
        item(key = "balance") {
            AdaptiveCards(
                { m -> StatCard(R.drawable.ic_battery_charging, stringResource(R.string.truth_energy_gained), "+${energy.gained}", m.fillMaxHeight()) },
                { m -> StatCard(R.drawable.ic_bolt, stringResource(R.string.truth_energy_spent), "−${energy.spent}", m.fillMaxHeight()) },
            )
        }
    }
    item(key = "about") {
        DetailCard {
            Text(stringResource(R.string.truth_energy_about_title), style = Omb.text.cardTitle, color = Omb.colors.text)
            Text(stringResource(R.string.truth_energy_about), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
    }
}

@Composable
private fun EnergyChartCard(d: DayData) {
    val c = Omb.colors
    val clock = rememberClock()
    DetailCard {
        CardHeader(stringResource(R.string.today_through_day))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ScoreAxis()
            Column(Modifier.weight(1f)) {
                ChartWithAxis(c.textSecondary) {
                    DayLine(
                        listOf(LineSeries(d.energy, c.move, width = 3.dp, fill = c.mintContainer.copy(alpha = 0.7f))),
                        0f, 100f, 140.dp, stringResource(R.string.truth_energy),
                        grid = c.textSecondary.copy(alpha = 0.2f),
                    ) { second, value -> stringResource(R.string.today_sub, clock.ofDay(d.date, second), value.toString()) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Blood oxygen

private fun LazyListScope.spo2Detail(x: DetailContext) {
    val d = x.d
    val spot = d.manual.lastOrNull { it.kind == ManualKind.SPO2 }
    val night = x.extras?.night
    // The night that ended this morning, in seconds of this day (its evening half is the day before).
    val sleepSpan = night?.let { n ->
        val from = (n.session.start - x.dayStart).coerceIn(0, 86_400).toInt()
        val to = (n.session.end - x.dayStart).coerceIn(0, 86_400).toInt()
        (from to to).takeIf { to > from }
    }
    val lowest = d.extremes.lowestSpo2
    val known = d.avgSpo2 != null || lowest != null
    if (!known && spot == null) {
        item(key = "empty") { NoDataCard() }
    } else {
        if (known) {
            item(key = "hero") {
                val c = Omb.colors
                val clock = rememberClock()
                val average: @Composable (Modifier) -> Unit = { m ->
                    Column(m) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(painterResource(R.drawable.ic_water_drop), null, Modifier.size(18.dp), tint = c.onWaterContainer)
                            Text(
                                stringResource(if (x.isToday) R.string.today_average_today else R.string.h_average),
                                style = Omb.text.chip.copy(fontWeight = FontWeight.Bold),
                                color = c.onWaterContainer,
                            )
                        }
                        Text(
                            d.avgSpo2?.let { stringResource(R.string.today_percent, it) } ?: "—",
                            style = OmbType.figureXL.copy(fontSize = 64.sp, letterSpacing = (-0.0312).em), color = c.onWaterContainer, maxLines = 1,
                        )
                    }
                }
                val low: @Composable () -> Unit = {
                    if (lowest != null) {
                        val time = lowest.second?.let { clock.ofDay(d.date, it) } ?: stringResource(R.string.dayx_no_time)
                        val asleep = lowest.second?.let(x::asleepAt) == true
                        Column(
                            Modifier.clip(RoundedCornerShape(20.dp)).background(c.surface).padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.End,
                        ) {
                            Text(stringResource(R.string.h_lowest), style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = c.text)
                            Text(stringResource(R.string.today_percent, lowest.value), style = OmbType.figureM.copy(fontSize = 22.sp), color = c.onRoseContainer)
                            Text(if (asleep) stringResource(R.string.today_time_asleep, time) else time, style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = c.text)
                        }
                    }
                }
                val hero = Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.waterContainer).padding(20.dp)
                if (largeText) {
                    Column(hero, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        average(Modifier)
                        low()
                    }
                } else {
                    Row(hero, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        average(Modifier.weight(1f))
                        low()
                    }
                }
            }
            if (d.spo2.isNotEmpty()) item(key = "hours") { Spo2HoursCard(d, x.nowHour, sleepSpan, night?.session) } else item(key = "summary") { SummaryOnlyCard() }
        }
        if (night != null && sleepSpan != null) {
            val during = d.spo2.filter { it.first in sleepSpan.first until sleepSpan.second }
            val recordedAverage = night.session.avgSpo2
            val avg = recordedAverage ?: during.takeIf { it.isNotEmpty() }?.map { it.second }?.average()?.roundToInt()
            if (avg != null) {
                item(key = "sleep") {
                    val c = Omb.colors
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.surfaceContainer).padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Disc(R.drawable.ic_bedtime, c.waterContainer, c.onWaterContainer, size = 44.dp, radius = 14.dp, iconSize = 22.dp)
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.today_during_sleep), style = Omb.text.rowTitle, color = c.text)
                            Text(stringResource(if (recordedAverage != null) R.string.traxk_sleep_oxygen_night_average else R.string.traxk_sleep_oxygen_day_average, avg),
                                style = Omb.text.rowSub, color = c.textSecondary)
                            if (during.isNotEmpty()) Text(
                                stringResource(R.string.traxk_sleep_oxygen_day_below, during.count { it.second < SPO2_LOW }, counted(R.plurals.count_readings, during.size), SPO2_LOW),
                                style = Omb.text.rowSub, color = c.textSecondary,
                            )
                        }
                    }
                }
            }
        }
        if (spot != null) {
            item(key = "spot") {
                SpotCard(stringResource(R.string.today_spo2_spot), readingTime(spot.time, rememberClock()), stringResource(R.string.today_percent, spot.value))
            }
        }
    }
    item(key = "settings") {
        val navigator = nav
        val s = x.bandSettings[SettingKind.SPO2]?.let { SpO2Settings.read(it) }
        val line = if (s == null) {
            stringResource(R.string.today_settings_generic)
        } else {
            val mode = stringResource(
                when (s.mode) {
                    0 -> R.string.today_on_demand
                    1 -> R.string.today_during_sleep
                    else -> R.string.today_all_day
                },
            )
            val alert = if (s.lowAlert) stringResource(R.string.today_alert_below_percent, s.lowThreshold) else stringResource(R.string.today_alerts_off)
            stringResource(R.string.today_sub, mode, alert)
        }
        SettingsLink(R.drawable.ic_settings, stringResource(R.string.today_spo2_settings), line) {
            navigator.push(Route.SettingsSub(SettingsPage.BLOOD_OXYGEN))
        }
    }
}

@Composable
private fun Spo2HoursCard(d: DayData, nowHour: Int?, sleepSpan: Pair<Int, Int>?, sleep: HealthStore.Sleep?) {
    val c = Omb.colors
    val clock = rememberClock()
    val hourly = (0 until 24).map { h -> d.spo2.filter { it.first / 3600 == h }.map { it.second }.takeIf { it.isNotEmpty() }?.average()?.roundToInt() }
    val bars = hourly.mapIndexed { h, v ->
        when {
            v == null -> Bar(null, c.textSecondary.copy(alpha = 0.2f))
            else -> Bar(((v - 85) / 15f).coerceIn(0.06f, 1f), if (v < SPO2_LOW) c.onRoseContainer else c.water)
        }
    }.let { list -> if (nowHour != null) list.mapIndexed { h, b -> if (h > nowHour) Bar(null, c.textSecondary.copy(alpha = 0.2f)) else b } else list }
    DetailCard {
        CardHeader(stringResource(R.string.today_through_day), stringResource(R.string.today_spo2_scale))
        ChartWithAxis(c.textSecondary) {
            Box {
                if (sleepSpan != null) SpanBehind(sleepSpan.first, sleepSpan.second, c.waterContainer.copy(alpha = 0.6f), 124.dp)
                Bars(bars, 124.dp, stringResource(R.string.today_spo2)) { h ->
                    hourly[h]?.takeIf { nowHour == null || h <= nowHour }?.let { hourTip(clock, h, stringResource(R.string.today_percent, it)) }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // The night's own times: the shaded part is cut at midnight, but the sleep began before it.
            if (sleepSpan != null && sleep != null) {
                LegendItem(c.waterContainer, stringResource(R.string.today_asleep_range, clock.at(sleep.start), clock.at(sleep.end)))
            }
            if (hourly.any { it != null && it < SPO2_LOW }) LegendItem(c.onRoseContainer, stringResource(R.string.today_below_percent, SPO2_LOW))
        }
    }
}

// ------------------------------------------------------------------ Calories

private fun LazyListScope.caloriesDetail(x: DetailContext, onEditGoals: () -> Unit) {
    val d = x.d
    val inputs = x.extras?.inputs?.let { if (x.isToday) it.withLive(x.live) else it }
    val active = inputs?.activeKcal ?: d.activity.withLive(x.live.takeIf { x.isToday }).activeKcal
    val ex = x.extras
    if (active == null) {
        item(key = "empty") { NoDataCard() }
    } else {
        item(key = "hero") { CaloriesHero(active, x) }
        if (ex != null) {
            item(key = "hours") { CaloriesHoursCard(ex, x) }
            item(key = "sources") { SourcesCard(ex, active) }
        }
        weekCard(x, GoalKind.CALORIES) { it.activeKcal }
    }
    item(key = "goal") {
        SettingsLink(
            R.drawable.ic_flag,
            stringResource(R.string.today_calorie_goal, formatInt(x.vm.target(GoalKind.CALORIES))),
            stringResource(R.string.today_calorie_goal_sub),
            onEditGoals,
        )
    }
}

@Composable
private fun CaloriesHero(active: Int, x: DetailContext) {
    val c = Omb.colors
    val goal = x.vm.target(GoalKind.CALORIES)
    val left = goal - active
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.mintContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FigureOf(formatInt(active), stringResource(R.string.today_of_kcal, formatInt(goal)), c.onMintContainer, size = 64)
                Text(
                    when {
                        left <= 0 -> stringResource(R.string.today_goal_reached)
                        x.isToday -> stringResource(R.string.today_kcal_left, formatInt(left))
                        else -> stringResource(R.string.today_kcal_short, formatInt(left))
                    },
                    style = Omb.text.chip.copy(fontWeight = FontWeight.SemiBold),
                    color = c.onMintContainer.copy(alpha = 0.85f),
                )
            }
            Disc(R.drawable.ic_local_fire, c.onMintContainer.copy(alpha = 0.15f), c.onMintContainer, size = 48.dp, radius = 16.dp, iconSize = 24.dp)
        }
        Track(active / goal.toFloat(), c.onMintContainer.copy(alpha = 0.25f), c.onMintContainer, 10.dp)
        val settings by x.vm.settings.collectAsStateWithLifecycle()
        settings.profile?.let { profile ->
            val now = rememberMillis(60_000L)
            val gone = if (x.isToday) ((now / 1000 - x.dayStart) / 86_400.0).coerceIn(0.0, 1.0) else 1.0
            val rest = (RestingBurn.perDay(profile, x.day) * gone).roundToInt()
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InverseStat(stringResource(R.string.today_total_burned), stringResource(R.string.today_kcal, formatInt(active + rest)), Modifier.weight(1f))
                InverseStat(stringResource(R.string.today_resting_estimated), stringResource(R.string.today_kcal, formatInt(rest)), Modifier.weight(1f))
            }
            Text(stringResource(R.string.today_resting_how), style = Omb.text.rowSub, color = c.onMintContainer.copy(alpha = 0.85f))
        }
    }
}

@Composable
internal fun InverseStat(label: String, value: String, modifier: Modifier) {
    val c = Omb.colors
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(20.dp)).background(c.onMintContainer.copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(label, style = Omb.text.rowSub.copy(fontWeight = FontWeight.Bold), color = c.onMintContainer.copy(alpha = 0.85f), maxLines = 2)
        Text(value, style = OmbType.figureM, color = c.onMintContainer, maxLines = 2)
    }
}

@Composable
private fun CaloriesHoursCard(ex: DayExtras, x: DetailContext) {
    val c = Omb.colors
    val clock = rememberClock()
    val now = x.nowHour
    val workoutHours = (0 until 24).associateWith { h ->
        val hs = x.dayStart + h * 3600
        ex.workouts.firstOrNull { it.start < hs + 3600 && it.end > hs }
    }
    val bars = hourBars(ex.hourlyKcal, now, ahead = c.textSecondary.copy(alpha = 0.2f), none = c.primary.copy(alpha = 0.4f)) { h ->
        if (workoutHours[h] != null) c.sunContainer else c.primary
    }
    val peak = ex.hourlyKcal.withIndex().maxByOrNull { it.value ?: 0 }?.takeIf { (it.value ?: 0) > 0 }
    val note = peak?.let { p ->
        val w = workoutHours[p.index]
        if (w != null) stringResource(R.string.today_sub, clock.hour(p.index), stringResource(Sports.of(w).nameRes)) else stringResource(R.string.today_peak_hour, clock.hour(p.index))
    }
    DetailCard {
        CardHeader(stringResource(R.string.today_through_day), note)
        ChartWithAxis(c.textSecondary) {
            Bars(bars, 96.dp, stringResource(R.string.today_calories_by_hour)) { h ->
                if (now != null && h > now) {
                    null
                } else {
                    val kcal = ex.hourlyKcal[h]?.let { stringResource(R.string.today_kcal, formatInt(it)) } ?: stringResource(R.string.today_nothing_recorded)
                    hourTip(clock, h, workoutHours[h]?.let { stringResource(R.string.today_sub, kcal, stringResource(Sports.of(it).nameRes)) } ?: kcal)
                }
            }
        }
    }
}

@Composable
private fun SourcesCard(ex: DayExtras, active: Int) {
    val c = Omb.colors
    val clock = rememberClock()
    val navigator = nav
    fun kcal(w: HealthStore.Workout) = ex.workoutKcal[w.start] ?: 0
    val workouts = ex.workouts.filter { kcal(it) > 0 }
    val fromWorkouts = workouts.sumOf(::kcal).coerceAtMost(active)
    val movement = (active - fromWorkouts).coerceAtLeast(0)
    DetailCard {
        Text(stringResource(R.string.today_sources), style = Omb.text.cardTitle, color = c.text)
        ShareBar(listOf(fromWorkouts.toFloat() to c.sunContainer, movement.toFloat() to c.primary), 12.dp, 4.dp, roundEach = true)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            workouts.forEach { w ->
                val minutes = ((w.durationS ?: (w.end - w.start).toInt()) / 60).coerceAtLeast(1)
                SourceRow(
                    R.drawable.ic_directions_run, c.sunContainer, c.onSunContainer,
                    stringResource(Sports.of(w).nameRes),
                    stringResource(R.string.today_sub, clock.at(w.start), formatMinutes(minutes)),
                    kcal(w),
                ) { navigator.push(Route.Workout(w.start)) }
            }
            SourceRow(
                R.drawable.ic_directions_walk, c.primaryContainer, c.onPrimaryContainer,
                stringResource(R.string.today_everyday_movement), stringResource(R.string.today_everyday_movement_sub), movement, null,
            )
        }
    }
}

@Composable
private fun SourceRow(icon: Int, bg: Color, fg: Color, title: String, subtitle: String, kcal: Int, onClick: (() -> Unit)?) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Disc(icon, bg, fg, size = 40.dp)
        Column(Modifier.weight(1f)) {
            Text(title, style = Omb.text.rowTitle, color = c.text)
            Text(subtitle, style = Omb.text.rowSub, color = c.textSecondary)
        }
        Text(formatInt(kcal), style = OmbType.figureM.copy(fontSize = 18.sp), color = c.text)
    }
}
