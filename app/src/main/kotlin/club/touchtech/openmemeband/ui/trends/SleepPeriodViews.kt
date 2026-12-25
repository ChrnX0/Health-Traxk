package club.touchtech.openmemeband.ui.trends

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.asOne
import club.touchtech.openmemeband.health.first
import club.touchtech.openmemeband.health.inBedMinutes
import club.touchtech.openmemeband.health.last
import club.touchtech.openmemeband.health.napMinutes
import club.touchtech.openmemeband.health.naps
import club.touchtech.openmemeband.health.recordedSleepMinutes
import club.touchtech.openmemeband.protocol.activity.Shares
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.today.HeroStats
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.MissingReadings.Why
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.SleepStageAverages
import club.touchtech.openmemeband.protocol.activity.SleepStageMinutes
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.ui.components.AdaptiveCards
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.EvenColumns
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import club.touchtech.openmemeband.ui.today.AveragePlace
import club.touchtech.openmemeband.ui.today.CardHeader
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.NoDataCard
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.ShareBar
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.StatCard
import club.touchtech.openmemeband.ui.today.Swatch
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.timeFormat
import club.touchtech.openmemeband.ui.today.title
import club.touchtech.openmemeband.ui.today.weekdayLetter
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

private const val DASH = "—"

/** Week and Month sections for [SleepScreen], matching the metric detail screens' period views. Its averages are held against what was usual for them. */
internal fun LazyListScope.sleepPeriod(
    data: SleepPeriodData,
    averages: UsualAverages,
    goalHours: Int,
    today: LocalDate,
    selected: LocalDate?,
    onOpenDay: (LocalDate) -> Unit,
) {
    val month = data.period == Period.MONTH
    val usual = averages.numbers
    val counted = data.past.filter { it.asleepMin != null }
    // Every night, with or without stages; the ones without have times but no length.
    val nights = data.past.filter { it.main?.nap == false }
    if (counted.isEmpty()) {
        item(key = "empty") {
            NoDataCard(
                stringResource(if (nights.isNotEmpty()) R.string.sleep_no_stages_period else if (month) R.string.sleep_no_data_month else R.string.sleep_no_data_week),
                explained = data.noNight.size * 2 >= data.past.size,
            )
        }
        if (data.past.all { it.main == null }) {
            if (data.noNight.isNotEmpty()) missingNights(data, today)
            return
        }
    }
    val goalMin = goalHours * 60
    if (counted.isNotEmpty()) item(key = "hero") {
        val c = Omb.colors
        val on = c.onSleepContainer
        val avgMin = data.average { it.asleepMin }
        val avgScore = data.average { it.score?.value }
        val met = counted.count { (it.asleepMin ?: 0) >= goalMin }
        Column(
            Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.sleepContainer).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.sleep_avg_per_night), style = Omb.text.chip, color = on)
                Text(
                    avgMin?.let { hm(it) } ?: DASH,
                    style = Omb.text.figureHero.copy(lineHeight = 50.sp, letterSpacing = (-0.05).em),
                    color = on,
                )
                AveragePlace(usual[NightMetric.SLEEP_MINUTES], avgMin?.toDouble(), style = Omb.text.rowSub, ink = on)
            }
            HeroStats(
                on,
                stringResource(R.string.sleep_avg_score) to avgScore?.toString(),
                stringResource(R.string.today_goal_met) to stringResource(R.string.today_days_of, met, counted(R.plurals.count_days, counted.size)),
            )
        }
    }

    if (counted.isNotEmpty()) item(key = "chart") {
        val c = Omb.colors
        val short = c.sleep.copy(alpha = if (c.isDark) 0.45f else 0.35f)
        DetailCard {
            CardHeader(stringResource(R.string.sleep_each_night), stringResource(R.string.sleep_goal_label, goalHours))
            NightBars(
                data, { d -> d.asleepMin?.takeIf { it > 0 } }, { if (it >= goalMin) c.sleep else short }, line = goalMin, height = if (month) 120.dp else 140.dp,
                today = today, selected = selected, description = stringResource(R.string.sleep_per_night), onOpenDay = onOpenDay,
            )
            if (NightMetric.SLEEP_MINUTES in usual) Explain(stringResource(R.string.usual_average_how), stringResource(R.string.usual_average_sleep))
        }
    }

    val stageAverages = SleepStageAverages.from(data.past.filter { it.main?.nap == false }
        .map { SleepStageMinutes(it.deepMin, it.lightMin, it.remMin, it.awakeMin) })
    if (stageAverages != null) {
        item(key = "stages") {
            // It is worked out apart, so it can be of other nights: of those before the last change, or without one whose stages are only drawn.
            SleepStageAveragesCard(stageAverages, averages.stages?.takeIf { it.minutes == stageAverages }?.usual.orEmpty())
        }
    }

    val avgBed = averageSleepClock(nights.mapNotNull { it.night?.first?.let { s -> s.start to s.zone } }, shiftHour = 18)
    val avgWake = averageSleepClock(nights.mapNotNull { it.night?.last?.let { s -> s.end to s.zone } }, shiftHour = 18)
    val totalNaps = data.past.sumOf { it.night?.naps.orEmpty().size }
    val totalNapMin = data.past.sumOf { it.night?.napMinutes ?: 0 }
    val avgHr = data.average { it.avgHr }
    val avgSpo2 = data.average { it.avgSpo2 }
    val avgHrv = data.mean { it.hrv }
    val avgBreathing = data.mean { it.breathing }

    if (avgBed != null && avgWake != null) {
        item(key = "schedule") {
            val locale = uiLocale()
            AdaptiveCards(
                { m -> StatCard(R.drawable.ic_bedtime, stringResource(R.string.sleep_avg_bedtime), formatLocalTime(avgBed), m.fillMaxHeight()) },
                { m -> StatCard(R.drawable.ic_alarm, stringResource(R.string.sleep_avg_wake), formatLocalTime(avgWake), m.fillMaxHeight()) },
            )
        }
    }

    inBedPeriod(data, today, selected, onOpenDay)
    motionPeriod(data, today, selected, onOpenDay)

    if (avgHr != null || avgSpo2 != null || avgHrv != null || avgBreathing != null || totalNaps > 0) {
        item(key = "vitals") {
            val side = !largeText
            val hrv: @Composable (Modifier) -> Unit = { m ->
                StatCard(R.drawable.ic_monitor_heart, stringResource(R.string.sleep_hrv), avgHrv?.let { stringResource(R.string.sleep_hrv_value, it.roundToInt()) } ?: DASH, m) {
                    AveragePlace(usual[NightMetric.HRV], avgHrv)
                }
            }
            val naps: @Composable (Modifier) -> Unit = { m ->
                StatCard(
                    R.drawable.ic_bedtime,
                    stringResource(R.string.sleep_naps),
                    counted(R.plurals.sleep_naps_count, totalNaps, hm(totalNapMin)),
                    m,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (avgHr != null || avgSpo2 != null) {
                    AdaptiveCards(
                        { m -> StatCard(R.drawable.ic_favorite, stringResource(R.string.sleep_avg_hr), avgHr?.let { stringResource(R.string.sleep_bpm, it) } ?: DASH, m.fillMaxHeight()) },
                        { m ->
                            StatCard(R.drawable.ic_water_drop, stringResource(R.string.sleep_avg_spo2), avgSpo2?.let { stringResource(R.string.trends_percent, it) } ?: DASH, m.fillMaxHeight()) {
                                AveragePlace(usual[NightMetric.SPO2], avgSpo2?.toDouble())
                            }
                        },
                    )
                }
                if (avgBreathing != null) {
                    StatCard(
                        R.drawable.ic_self_improvement,
                        stringResource(R.string.truth_breathing),
                        stringResource(R.string.truth_breathing_value, avgBreathing),
                        Modifier.fillMaxWidth(),
                    ) { AveragePlace(usual[NightMetric.BREATHING], avgBreathing) }
                }
                when {
                    avgHrv != null && totalNaps > 0 -> AdaptiveCards({ m -> hrv(m.fillMaxHeight()) }, { m -> naps(m.fillMaxHeight()) })
                    avgHrv != null -> hrv(Modifier.fillMaxWidth())
                    totalNaps > 0 -> naps(Modifier.fillMaxWidth())
                }
            }
        }
    }

    if (!month) {
        val past = data.past
        if (past.isNotEmpty()) {
            item(key = "list-title") { SectionTitle(stringResource(R.string.sleep_night_by_night)) }
            item(key = "list") {
                val c = Omb.colors
                val locale = uiLocale()
                RowGroup {
                    past.forEach { d ->
                        row {
                            val sub = buildList {
                                val main = d.main
                                if (main?.nap == true) add(stringResource(R.string.sleep_nap))
                                if (main != null && !main.nap && d.asleepMin == null) add(stringResource(R.string.day_in_bed))
                                val from = d.night?.first
                                val to = d.night?.last
                                // The hours go with the length on the right: of the time in bed when that is all there is.
                                val start = from?.run { if (main?.recordedSleepMinutes == null) inBed ?: start else start }
                                if (start != null && to != null) add("${clock(start, from.zone)}\u00A0→ ${clock(to.end, to.zone)}")
                                d.score?.let { add(stringResource(R.string.sleep_row_score, it.value)) }
                                val naps = d.night?.naps.orEmpty().count { it !== main }
                                if (naps > 0) add(pluralStringResource(R.plurals.sleep_row_naps, naps, naps))
                            }.joinToString("\u00A0· ").ifEmpty { null }
                            ListRow(
                                title = dayName(d.date),
                                subtitle = sub,
                                onClick = if (d.main != null) ({ onOpenDay(d.date) }) else null,
                                trailing = {
                                    Text(
                                        (d.asleepMin ?: d.night?.asOne?.let { it.recordedSleepMinutes ?: it.inBedMinutes })?.let { hm(it) } ?: DASH,
                                        style = OmbType.figureM.copy(fontSize = 18.sp),
                                        color = if (d.asleepMin != null) c.text else c.textSecondary,
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    missingNights(data, today)
}

/** The days without sleep, by what the band was doing, and then those that nothing explains. */
private fun LazyListScope.missingNights(data: SleepPeriodData, today: LocalDate) {
    val missing = data.nightsMissing(today)
    if (missing.isEmpty()) return
    item(key = "missing-nights") {
        val c = Omb.colors
        val byCause = missing.groupBy { data.noNight[it]?.why }
        DetailCard {
            WholeText(stringResource(R.string.traxk_sleep_missing_dates), style = Omb.text.cardTitle, color = c.text)
            Why.entries.forEach { why -> byCause[why]?.let { MissingDates(stringResource(why.title), it) } }
            byCause[null]?.let { dates ->
                if (byCause.size > 1) MissingDates(stringResource(R.string.missing_unknown), dates) else Text(datesText(dates), style = Omb.text.rowSub, color = c.text)
                Text(stringResource(R.string.traxk_sleep_missing_dates_note), style = Omb.text.rowSub, color = c.textSecondary)
            }
        }
    }
}

@Composable
private fun MissingDates(cause: String, dates: List<LocalDate>) = Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    WholeText(cause, style = Omb.text.rowTitle, color = Omb.colors.text)
    Text(datesText(dates), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
}

/** "3 dez. a 5 dez. · 9 dez." */
@Composable
private fun datesText(dates: List<LocalDate>): String {
    val locale = uiLocale()
    val formatter = remember(locale) { ShortDate.DAY.format(locale) }
    return dates.stretches().map { run ->
        val from = formatter.format(run.start)
        if (run.start == run.endInclusive) from else stringResource(R.string.disc_span, from, formatter.format(run.endInclusive))
    }.joinToString("\u00A0· ")
}

/** Days in a row as one stretch: a month without the band is one line, not thirty dates. */
internal fun List<LocalDate>.stretches(): List<ClosedRange<LocalDate>> = sorted().fold(emptyList()) { runs, day ->
    val last = runs.lastOrNull()
    if (last != null && day == last.endInclusive.plusDays(1)) runs.dropLast(1) + listOf(last.start..day) else runs + listOf(day..day)
}

/** One bar a night with its [value], a stub where it isn't known, and a dashed [line] at one worth comparing with. Touched, a bar [say]s its value: a length in minutes, or else. */
@Composable
internal fun NightBars(
    data: SleepPeriodData,
    value: (SleepPeriodDay) -> Int?,
    color: (Int) -> Color,
    line: Int,
    height: Dp,
    today: LocalDate,
    selected: LocalDate?,
    description: String,
    onOpenDay: (LocalDate) -> Unit,
    say: @Composable (Int) -> String = { lengthOf(it) },
) {
    val c = Omb.colors
    val days = data.days
    val month = data.period == Period.MONTH
    val most = maxOf(line / 0.85f, data.past.maxOf { value(it) ?: 0 }.toFloat(), 1f)
    val gapDp = if (month) 3.dp else 8.dp
    val stub = c.textSecondary.copy(alpha = 0.2f)
    val lineColor = c.textSecondary.copy(alpha = 0.7f)
    val locale = uiLocale()
    val shortDay = remember(locale) { ShortDate.IN_PERIOD.format(locale) }
    fun opens(d: SleepPeriodDay) = !d.date.isAfter(today) && d.main != null
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChartScrub(
            slots = days.size,
            name = description,
            // Touch a night for its value; the arrow says a second tap opens it.
            tip = { i ->
                days.getOrNull(i)?.let { d ->
                    value(d)?.let { stringResource(R.string.today_sub, shortDay.format(d.date), say(it) + if (opens(d)) " ›" else "") }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            onOpen = { i -> days.getOrNull(i)?.takeIf(::opens)?.let { onOpenDay(it.date) } },
        ) { picked ->
            Canvas(Modifier.fillMaxWidth().height(height)) {
                val gap = gapDp.toPx()
                val w = (size.width - gap * (days.size - 1)) / days.size
                val radius = min(w / 2, (if (month) 4.dp else 10.dp).toPx())
                fun y(v: Float) = size.height * (1f - (v / most).coerceIn(0f, 1f))
                val at = y(line.toFloat())
                drawLine(lineColor, Offset(0f, at), Offset(size.width, at), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
                days.forEachIndexed { i, d ->
                    val left = i * (w + gap)
                    val v = value(d)
                    if (v == null) {
                        val h = 6.dp.toPx()
                        drawRoundRect(stub, Offset(left, size.height - h), Size(w, h), CornerRadius(min(h, w) / 2))
                    } else {
                        val top = min(y(v.toFloat()), size.height - 6.dp.toPx())
                        drawRoundRect(color(v).dimmedUnless(i == picked, picked != null), Offset(left, top), Size(w, size.height - top), CornerRadius(radius))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gapDp)) {
            days.forEach { d ->
                val label = when {
                    !month -> weekdayLetter(d.date)
                    (d.date.dayOfMonth - 1) % 7 == 0 -> d.date.dayOfMonth.toString()
                    else -> ""
                }
                val strong = d.date == selected
                Text(
                    label,
                    style = Omb.text.meta.copy(fontWeight = if (strong) FontWeight.ExtraBold else FontWeight.Bold),
                    color = if (strong) c.sleep else c.textSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.weight(1f).forTheEye().wrapContentWidth(unbounded = true),
                )
            }
        }
    }
}

@Composable
private fun SleepStageAveragesCard(averages: SleepStageAverages, usual: Map<SleepStage, IntRange>) {
    val c = Omb.colors
    val looks = sleepStageLooks().associateBy { it.stage }
    val entries = listOf(
        SleepStage.DEEP to averages.deep,
        SleepStage.LIGHT to averages.light,
        SleepStage.REM to averages.rem,
        SleepStage.AWAKE to averages.awake,
    )
    val percents = entries.map { it.first }.zip(Shares.percents(entries.map { it.second })).toMap()
    DetailCard {
        Text(stringResource(R.string.sleep_stage_avgs), style = Omb.text.cardTitle, color = c.text)
        Text(stringResource(R.string.traxk_sleep_complete_stages, counted(R.plurals.count_nights, averages.nights)), style = Omb.text.rowSub, color = c.textSecondary)
        ShareBar(entries.map { it.second.toFloat() to looks.getValue(it.first).color }, 16.dp, 3.dp, roundEach = false)
        EvenColumns(most = 2, gap = 20.dp, lineGap = 14.dp) {
            entries.forEach { (stage, min) ->
                val look = looks.getValue(stage)
                val pct = percents.getValue(stage)
                Row(Modifier.saidAsOne(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Swatch(look.color, size = 14.dp)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(look.label), style = Omb.text.rowTitle.copy(fontWeight = FontWeight.Bold), color = c.text)
                        Text("${hm(min)}\u00A0· $pct%", style = Omb.text.meta, color = c.textSecondary)
                        usual[stage]?.let { StagePlace(min, it) }
                    }
                }
            }
        }
        if (usual.isNotEmpty()) Column {
            Text(stringResource(R.string.stage_average_usual), style = Omb.text.rowSub, color = c.textSecondary)
            Explain(stringResource(R.string.stage_how_length), stringResource(R.string.usual_average_how), stringResource(R.string.stage_how_limits))
        }
    }
}

/** The place the night was slept in, so a night away keeps the hours it had there. */
private val HealthStore.Sleep.zone: ZoneId get() = if (tz in -64_800..64_800) ZoneOffset.ofTotalSeconds(tz) else ZoneId.systemDefault()

/** Averages wall-clock times wrapping cleanly across midnight by anchoring the day at [shiftHour]. */
internal fun averageSleepClock(times: List<Pair<Long, ZoneId>>, shiftHour: Int): LocalTime? {
    if (times.isEmpty()) return null
    val shiftMin = shiftHour * 60
    val avgOffset = times.map { (sec, zone) ->
        val t = Instant.ofEpochSecond(sec).atZone(zone).toLocalTime()
        val m = t.hour * 60 + t.minute
        if (m >= shiftMin) m - shiftMin else m + (24 * 60 - shiftMin)
    }.average()
    val totalMin = (Math.round(avgOffset).toInt() + shiftMin) % (24 * 60)
    return LocalTime.of(totalMin / 60, totalMin % 60)
}

@Composable
private fun formatLocalTime(time: LocalTime): String =
    timeFormat().format(time)
