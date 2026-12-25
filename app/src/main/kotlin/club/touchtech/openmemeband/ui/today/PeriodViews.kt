package club.touchtech.openmemeband.ui.today

import androidx.annotation.StringRes
import club.touchtech.openmemeband.protocol.activity.DailyAverage
import club.touchtech.openmemeband.protocol.activity.DaysSoFar
import club.touchtech.openmemeband.ui.components.AdaptiveCards
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.forTheEye
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.health.Counted
import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.discovery.DayLevel
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.discoveries.amount
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import java.time.LocalDate
import kotlin.math.min

/** What every week or month section gets. */
internal class PeriodContext(
    val data: PeriodData,
    val today: LocalDate,
    /** The day the Day view shows; its label is highlighted. */
    val selected: LocalDate,
    live: RealtimeStats?,
    counted: Counted?,
    val vm: TodayViewModel,
    /** Opens the Day view on that day. */
    val openDay: (LocalDate) -> Unit,
    /** What the nights gave of the number that this page has of them; null until they are read. */
    val vitals: Vitals? = null,
    /** The stress of its days against what is usual in the hours each was read in. */
    val stress: Map<LocalDate, DayLevel> = emptyMap(),
) {
    val month: Boolean get() = data.period == Period.MONTH

    /** The period's days, today's topped up with the band's live counters and the pulse heard live. */
    val days: List<PeriodDay> = data.days.map { d -> if (live == null || d.date != today) d else d.withLive(live, counted) }

    /** Days up to today. */
    val past: List<PeriodDay> get() = days.filter { !it.future }

    /** How many of them can be asked for what [has] looks for. Today, still under way, only once it has it. */
    fun daysDue(has: (PeriodDay) -> Boolean): Int = past.let { p -> DaysSoFar.of(p.map(has), p.indexOfFirst { it.date == today }) }

    /** On how many days [pick] reached [goal]. */
    fun reached(goal: Int, pick: (PeriodDay) -> Int?): DaysSoFar.Tally = DaysSoFar.reached(days.map(pick), goal, days.indexOfFirst { it.date == today })

    fun average(pick: (PeriodDay) -> Int?): Int? = days.mapNotNull(pick).takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() }

    /** [average] for what adds up through the day: today, still under way, would pull it down. */
    fun dailyAverage(pick: (PeriodDay) -> Int?): Int? = DailyAverage.of(days.map(pick), days.indexOfFirst { it.date == today })

    /** What to call [dailyAverage]: it says so when today is left out. */
    @StringRes
    fun averageLabel(pick: (PeriodDay) -> Int?): Int =
        if (days.any { it.date == today && pick(it) != null } && days.any { it.date != today && pick(it) != null }) R.string.today_avg_full_days else R.string.today_avg_a_day

    fun total(pick: (PeriodDay) -> Int?): Int? = days.mapNotNull(pick).takeIf { it.isNotEmpty() }?.sum()
}

/** A period without readings: [what] the band noticed in it all the same, or that there is nothing. */
private fun LazyListScope.emptyPeriod(x: PeriodContext, vararg what: Occurrences) {
    if (x.past.all { d -> what.all { it.of(d.alerts).isEmpty() } }) {
        item(key = "empty") { NoDataCard(stringResource(if (x.month) R.string.today_no_data_month else R.string.today_no_data_week)) }
    }
    what.forEach { occurrences(it, x) }
}

// ------------------------------------------------------------------ Steps

internal fun LazyListScope.stepsPeriod(x: PeriodContext) {
    val counted = x.past.filter { it.steps != null }
    if (counted.isEmpty()) return emptyPeriod(x)
    item(key = "hero") {
        val c = Omb.colors
        val tally = x.reached(x.vm.target(GoalKind.STEPS)) { it.steps }
        Column(
            Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.waterContainer).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            FigureOf(formatInt(x.total { it.steps } ?: 0), stringResource(R.string.today_steps_lower), c.onWaterContainer)
            HeroStats(
                c.onWaterContainer,
                stringResource(x.averageLabel { it.steps }) to x.dailyAverage { it.steps }?.let(::formatInt),
                stringResource(R.string.today_goal_met) to stringResource(R.string.today_days_of, tally.met, counted(R.plurals.count_days, tally.of)),
            )
        }
    }
    item(key = "chart") {
        val c = Omb.colors
        val goal = x.vm.target(GoalKind.STEPS)
        val top = maxOf(counted.maxOf { it.steps ?: 0 }, goal).toFloat()
        val bars = x.days.map { d ->
            val v = d.steps?.takeIf { it > 0 }
            ChartBar(d.date, null, v?.toFloat(), if ((v ?: 0) >= goal) c.water else c.water.copy(alpha = 0.4f), tip = d.steps?.let { stepsText(it) })
        }
        DetailCard {
            CardHeader(stringResource(R.string.today_each_day), stringResource(R.string.today_goal_value, formatInt(goal)))
            PeriodChart(bars, 0f, top, if (x.month) 120.dp else 140.dp, stringResource(R.string.today_steps_per_day), x, goal = goal.toFloat(), goalColor = c.textSecondary.copy(alpha = 0.7f))
        }
    }
    item(key = "stats") {
        val best = counted.maxBy { it.steps ?: 0 }
        AdaptiveCards(
            { m ->
                StatCard(
                    R.drawable.ic_straighten, stringResource(R.string.h_distance),
                    x.total { it.distanceM }?.let { kmText(it, counted.any { d -> d.distanceM == null || d.activity.distanceIsPartial }) },
                    m.fillMaxHeight(),
                )
            },
            { m ->
                StatCard(
                    R.drawable.ic_flag, stringResource(R.string.today_best_day, shortDay(best.date, inside = true)), formatInt(best.steps ?: 0),
                    m.fillMaxHeight(),
                )
            },
        )
    }
    standingPeriod(x)
    dayList(x) { d -> DayRowText(d.steps?.let(::formatInt), d.distanceM?.let { kmText(it, d.activity.distanceIsPartial) }) }
}

// ------------------------------------------------------------------ Heart rate

internal fun LazyListScope.heartPeriod(x: PeriodContext) {
    val counted = x.past.filter { it.restingHr != null || it.avgHr != null || it.minHr != null }
    if (counted.isEmpty()) return emptyPeriod(x, Occurrences.RHYTHM, Occurrences.PULSE)
    item(key = "hero") {
        val c = Omb.colors
        val resting = x.average { it.restingHr }
        val avg = x.average { it.avgHr }
        val lo = counted.mapNotNull { it.minHr }.minOrNull()
        val hi = counted.mapNotNull { it.maxHr }.maxOrNull()
        Column(
            Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.roseContainer).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            FigureOf(
                (resting ?: avg)?.toString(),
                stringResource(if (resting != null) R.string.today_bpm_resting_avg else R.string.today_bpm_avg),
                c.onRoseContainer,
                size = 64,
            )
            AveragePlace(x.vitals?.usual, resting?.toDouble(), style = Omb.text.rowSub, ink = c.onRoseContainer)
            HeroStats(
                c.onRoseContainer,
                stringResource(R.string.h_average) to avg?.toString(),
                stringResource(R.string.h_range) to if (lo != null && hi != null) shortRange("$lo", "$hi") else null,
            )
        }
    }
    occurrences(Occurrences.RHYTHM, x)
    item(key = "chart") {
        val c = Omb.colors
        val values = counted.flatMap { listOfNotNull(it.minHr, it.maxHr, it.restingHr, it.avgHr) }
        val lo = (values.minOrNull() ?: 40) - 6f
        val hi = (values.maxOrNull() ?: 120) + 6f
        val bars = x.days.map { d ->
            val marks = listOfNotNull(d.avgHr?.let { it.toFloat() to c.onRoseContainer }, d.restingHr?.let { it.toFloat() to c.primary })
            if (d.minHr != null && d.maxHr != null) {
                ChartBar(d.date, d.minHr.toFloat(), d.maxHr.toFloat(), rangeColor(), marks, tip = stringResource(R.string.today_range, d.minHr, d.maxHr))
            } else {
                ChartBar(
                    d.date,
                    null,
                    null,
                    rangeColor(),
                    marks,
                    tip = d.avgHr?.let { stringResource(R.string.today_bpm_value, it) } ?: d.restingHr?.let { stringResource(R.string.today_resting_label, it) },
                )
            }
        }
        DetailCard {
            CardHeader(stringResource(R.string.today_each_day))
            PeriodChart(bars, lo, hi, if (x.month) 140.dp else 160.dp, stringResource(R.string.today_hr_per_day), x)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LegendItem(rangeColor(), stringResource(R.string.h_range))
                LegendItem(c.onRoseContainer, stringResource(R.string.h_average))
                LegendItem(c.primary, stringResource(R.string.h_resting))
            }
        }
    }
    usualDays(x, R.string.ux_vital_resting)
    occurrences(Occurrences.PULSE, x)
    dayList(x) { d ->
        val range = if (d.minHr != null && d.maxHr != null) stringResource(R.string.today_range, d.minHr, d.maxHr) else null
        val sub = when {
            d.restingHr != null && d.avgHr != null -> stringResource(R.string.today_hr_day_sub, d.restingHr.toString(), d.avgHr.toString())
            d.restingHr != null -> stringResource(R.string.today_resting, d.restingHr)
            d.avgHr != null -> stringResource(R.string.sleep_nap_hr, d.avgHr)
            else -> null
        }
        DayRowText(range ?: d.avgHr?.let { stringResource(R.string.today_bpm_value, it) }, sub)
    }
}

/** On how many of the [judged] days a number was [out] of what was usual; when on none, that it was in it on all of them. */
@Composable
private fun DaysOut(out: Int, judged: Int) {
    val c = Omb.colors
    Text(
        stringResource(if (out > 0) R.string.disc_usual_days_out else R.string.disc_usual_days_within, if (out > 0) out else judged, counted(R.plurals.count_days, judged)),
        style = Omb.text.rowSub, color = if (out > 0) c.energy else c.textSecondary,
    )
}

/**
 * Each day's [PeriodContext.vitals] on the range that was usual that morning. The answer first: on how many of the days it was out of it. Nothing
 * until some day has a range, unless the page has the [average] of the nights nowhere else: then that comes before all, and needs no range.
 */
private fun LazyListScope.usualDays(x: PeriodContext, @StringRes name: Int, @StringRes about: Int? = null, average: Boolean = false) {
    val vitals = x.vitals ?: return
    // Only of these days: just after a move to another week the nights of the one before are still there.
    val nights = x.days.mapNotNull { vitals.days[it.date] }
    val judged = nights.filter { it.position != null }
    if (if (average) nights.isEmpty() else judged.isEmpty()) return
    item(key = "usual") {
        val c = Omb.colors
        val title = stringResource(name)
        val out = judged.count { it.position.out }
        val ink = nights.first().metric.tint()
        val band = ink.copy(alpha = 0.25f)
        val bars = x.days.map { d ->
            val v = vitals.days[d.date]
            val told = v?.let { amount(it.metric, it.value) }
            ChartBar(
                d.date, v?.range?.low?.toFloat(), v?.range?.high?.toFloat(), band, listOfNotNull(v?.let { it.value.toFloat() to if (it.position.out) c.energy else ink }),
                tip = told?.let { if (v.position == null) it else stringResource(R.string.today_sub, it, stringResource(v.position.place)) },
            )
        }
        val shown = nights.flatMap { listOfNotNull(it.value, it.range?.low, it.range?.high) }
        val room = ((shown.max() - shown.min()) / 10).coerceAtLeast(1.0)
        DetailCard {
            CardHeader(title)
            if (average) Column {
                val mean = nights.map { it.value }.average()
                Text(stringResource(R.string.usual_average_nights, amount(nights.first().metric, mean)), style = Omb.text.rowSub, color = c.text)
                AveragePlace(vitals.usual, mean, style = Omb.text.rowSub)
            }
            if (judged.isNotEmpty()) DaysOut(out, judged.size)
            PeriodChart(bars, (shown.min() - room).toFloat(), (shown.max() + room).toFloat(), if (x.month) 120.dp else 140.dp, stringResource(R.string.disc_usual_daily, title), x)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (judged.isNotEmpty()) LegendItem(band, stringResource(R.string.disc_usual_title))
                LegendItem(ink, title)
                if (out > 0) LegendItem(c.energy, stringResource(R.string.disc_usual_out))
            }
            Explain(
                *listOfNotNull(
                    about?.let { stringResource(it) },
                    if (judged.isNotEmpty()) stringResource(R.string.disc_usual_how, PersonalRange.WINDOW_DAYS / 7) else null,
                    vitals.usual?.let { stringResource(R.string.usual_average_how) },
                ).toTypedArray(),
            )
        }
    }
}

// ------------------------------------------------------------------ Stress

internal fun LazyListScope.stressPeriod(x: PeriodContext) {
    val counted = x.past.filter { it.avgStress != null }
    if (counted.isEmpty()) return emptyPeriod(x, Occurrences.STRESS)
    item(key = "heroes") {
        val c = Omb.colors
        val avg = x.average { it.avgStress }
        val calmest = counted.minBy { it.avgStress ?: 0 }
        AdaptiveCards(
            { m ->
                HeroTile(
                    c.mintContainer, c.onMintContainer, R.drawable.ic_self_improvement, stringResource(R.string.h_average),
                    avg?.toString(),
                    avg?.let { stressLevel(it) } ?: stringResource(R.string.today_no_readings),
                    modifier = m.fillMaxHeight(),
                )
            },
            { m ->
                HeroTile(
                    c.sunContainer, c.onSunContainer, R.drawable.ic_calendar_today, stringResource(R.string.today_calmest_day),
                    calmest.avgStress?.toString(),
                    dayName(calmest.date),
                    modifier = m.fillMaxHeight(),
                )
            },
        )
    }
    item(key = "chart") {
        val c = Omb.colors
        val judged = x.days.mapNotNull { x.stress[it.date]?.position }
        val bars = x.days.map { d ->
            val said = d.avgStress?.let { "$it\u00A0· " + stressLevel(it) }
            val position = x.stress[d.date]?.position
            ChartBar(
                d.date, null, d.avgStress?.toFloat(), d.avgStress?.let { StressBand.of(it).color() } ?: c.primary,
                tip = if (said != null && position != null) stringResource(R.string.today_sub, said, stringResource(position.place)) else said,
                place = position,
            )
        }
        DetailCard {
            CardHeader(stringResource(R.string.today_each_day), stringResource(R.string.today_avg_a_day))
            if (judged.isNotEmpty()) DaysOut(judged.count { it.out }, judged.size)
            PeriodChart(bars, 0f, 100f, if (x.month) 120.dp else 140.dp, stringResource(R.string.today_stress_per_day), x)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StressBand.entries.forEach { LegendItem(it.color(), stringResource(it.label)) }
                PersonalRange.Position.entries.filter { it.out && it in judged }.forEach { ArrowItem(it) }
            }
            if (judged.isNotEmpty()) StressReason()
        }
    }
    occurrences(Occurrences.STRESS, x)
    dayList(x) { d ->
        val level = d.avgStress?.let { stressLevel(it) }
        val place = x.stress[d.date]?.position
        DayRowText(d.avgStress?.toString(), if (level != null && place.out) stringResource(R.string.today_sub, level, stringResource(place.place)) else level)
    }
}

// ------------------------------------------------------------------ Body energy

internal fun LazyListScope.energyPeriod(x: PeriodContext) {
    val counted = x.past.filter { it.maxEnergy != null }
    if (counted.isEmpty()) return emptyPeriod(x)
    item(key = "heroes") {
        val c = Omb.colors
        val best = counted.maxBy { it.maxEnergy ?: 0 }
        AdaptiveCards(
            { m ->
                HeroTile(
                    c.mintContainer, c.onMintContainer, R.drawable.ic_battery_charging, stringResource(R.string.truth_energy_avg_high),
                    x.average { it.maxEnergy }?.toString(),
                    stringResource(R.string.truth_energy_avg_low, x.average { it.minEnergy } ?: 0),
                    modifier = m.fillMaxHeight(),
                )
            },
            { m ->
                HeroTile(
                    c.sunContainer, c.onSunContainer, R.drawable.ic_calendar_today, stringResource(R.string.truth_energy_best_day),
                    best.maxEnergy?.toString(),
                    dayName(best.date),
                    modifier = m.fillMaxHeight(),
                )
            },
        )
    }
    item(key = "chart") {
        val c = Omb.colors
        val bars = x.days.map { d ->
            ChartBar(
                d.date, d.minEnergy?.toFloat(), d.maxEnergy?.toFloat(), c.move,
                tip = d.maxEnergy?.let { stringResource(R.string.truth_energy_range, it, d.minEnergy ?: it) },
            )
        }
        DetailCard {
            CardHeader(stringResource(R.string.today_each_day))
            PeriodChart(bars, 0f, 100f, if (x.month) 120.dp else 140.dp, stringResource(R.string.truth_energy_per_day), x)
            LegendItem(c.move, stringResource(R.string.truth_energy_bar))
        }
    }
    dayList(x) { d -> DayRowText(d.maxEnergy?.toString(), d.minEnergy?.let { stringResource(R.string.truth_energy_lowest, it) }) }
}

// ------------------------------------------------------------------ Blood oxygen

private fun LazyListScope.oxygenAsleep(x: PeriodContext) = usualDays(x, R.string.today_during_sleep, about = R.string.disc_usual_oxygen, average = true)

internal fun LazyListScope.spo2Period(x: PeriodContext) {
    val counted = x.past.filter { it.avgSpo2 != null || it.minSpo2 != null }
    if (counted.isEmpty()) {
        // Until the nights are read too, nobody knows that there is nothing.
        if (x.vitals?.days?.isEmpty() == true) return emptyPeriod(x, Occurrences.OXYGEN)
        oxygenAsleep(x)
        return occurrences(Occurrences.OXYGEN, x)
    }
    item(key = "hero") {
        val lowest = counted.filter { it.minSpo2 != null }.minByOrNull { it.minSpo2 ?: 100 }
        OxygenHero(stringResource(R.string.h_average), x.average { it.avgSpo2 }, lowest?.minSpo2, lowest?.let { shortDay(it.date) })
    }
    item(key = "chart") {
        val c = Omb.colors
        val floor = minOf(85, (counted.mapNotNull { it.minSpo2 ?: it.avgSpo2 }.minOrNull() ?: 85) - 2).toFloat()
        val bars = x.days.map { d ->
            ChartBar(
                d.date, null, d.avgSpo2?.toFloat(), c.water, listOfNotNull(d.minSpo2?.let { it.toFloat() to c.onRoseContainer }),
                // A day with only a lowest reading still has its red dot to read.
                tip = d.avgSpo2?.let { stringResource(R.string.today_percent, it) }
                    ?: d.minSpo2?.let { stringResource(R.string.today_lowest_value, it) },
            )
        }
        DetailCard {
            CardHeader(stringResource(R.string.today_each_day), stringResource(R.string.today_percent_scale, floor.toInt()))
            PeriodChart(bars, floor, 100f, if (x.month) 120.dp else 140.dp, stringResource(R.string.today_spo2_per_day), x)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LegendItem(c.water, stringResource(R.string.h_average))
                LegendItem(c.onRoseContainer, stringResource(R.string.h_lowest))
            }
        }
    }
    oxygenAsleep(x)
    occurrences(Occurrences.OXYGEN, x)
    dayList(x) { d ->
        DayRowText(d.avgSpo2?.let { stringResource(R.string.today_percent, it) }, d.minSpo2?.let { stringResource(R.string.today_lowest_value, it) })
    }
}

// ------------------------------------------------------------------ Calories

internal fun LazyListScope.caloriesPeriod(x: PeriodContext) {
    val counted = x.past.filter { it.activeKcal != null }
    if (counted.isEmpty()) return emptyPeriod(x)
    item(key = "hero") {
        val c = Omb.colors
        val tally = x.reached(x.vm.target(GoalKind.CALORIES)) { it.activeKcal }
        Column(
            Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.mintContainer).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            TextWithSide(
                Modifier.fillMaxWidth(), beside = Alignment.Top,
                side = { Disc(R.drawable.ic_local_fire, c.onMintContainer.copy(alpha = 0.15f), c.onMintContainer, size = 48.dp, radius = 16.dp, iconSize = 24.dp) },
            ) {
                FigureOf(formatInt(x.total { it.activeKcal } ?: 0), stringResource(R.string.today_kcal_active), c.onMintContainer)
            }
            HeroStats(
                c.onMintContainer,
                stringResource(x.averageLabel { it.activeKcal }) to x.dailyAverage { it.activeKcal }?.let { stringResource(R.string.today_kcal, formatInt(it)) },
                stringResource(R.string.today_goal_met) to stringResource(R.string.today_days_of, tally.met, counted(R.plurals.count_days, tally.of)),
                container = c.onMintContainer.copy(alpha = 0.12f),
            )
        }
    }
    item(key = "chart") {
        val c = Omb.colors
        val goal = x.vm.target(GoalKind.CALORIES)
        val top = maxOf(counted.maxOf { it.activeKcal ?: 0 }, goal).toFloat()
        val bars = x.days.map { d ->
            val v = d.activeKcal?.takeIf { it > 0 }
            ChartBar(d.date, null, v?.toFloat(), if ((v ?: 0) >= goal) c.primary else c.primary.copy(alpha = 0.35f), tip = d.activeKcal?.let { stringResource(R.string.today_kcal, formatInt(it)) })
        }
        DetailCard {
            CardHeader(stringResource(R.string.today_each_day), stringResource(R.string.today_goal_kcal, formatInt(goal)))
            PeriodChart(bars, 0f, top, if (x.month) 120.dp else 140.dp, stringResource(R.string.today_kcal_per_day), x, goal = goal.toFloat(), goalColor = c.textSecondary.copy(alpha = 0.7f))
        }
    }
    dayList(x) { d ->
        val goal = x.vm.target(GoalKind.CALORIES)
        val v = d.activeKcal
        DayRowText(
            v?.let { stringResource(R.string.today_kcal, formatInt(it)) },
            v?.let { if (it >= goal) stringResource(R.string.today_goal_met) else stringResource(R.string.today_kcal_short, formatInt(goal - it)) },
        )
    }
}

// ------------------------------------------------------------------ Shared parts

/** A day row's figure (right) and line under the date. */
internal class DayRowText(val figure: String?, val sub: String?)

/** "Day by day": a row per day of the week so far, newest last like the chart; tap to open the day. */
private fun LazyListScope.dayList(x: PeriodContext, line: @Composable (PeriodDay) -> DayRowText) {
    if (x.month) return
    val days = x.past
    if (days.isEmpty()) return
    item(key = "list-title") { SectionTitle(stringResource(R.string.today_day_by_day)) }
    item(key = "list") {
        val c = Omb.colors
        RowGroup {
            days.forEach { d ->
                row {
                    val l = line(d)
                    FigureRow(
                        dayName(d.date), l.sub, l.figure, OmbType.figureM.copy(fontSize = 18.sp), if (l.figure != null) c.text else c.textSecondary,
                        onClick = { x.openDay(d.date) },
                    )
                }
            }
        }
    }
}

/** A day of the week or month that the page is about: "Qua. 24", and "qua. 24" when it stands [inside] a sentence. */
@Composable
internal fun shortDay(date: LocalDate, inside: Boolean = false): String =
    ShortDate.IN_PERIOD.format(LocalConfiguration.current.locales[0]).format(date).let { if (inside) it else it.firstInText() }

/**
 * One day of a period chart: a bar from [from] (or the chart's floor) up to [to], or a flat stub
 * when [to] is null, plus dots at [marks] (value, colour).
 */
internal class ChartBar(
    val date: LocalDate,
    val from: Float?,
    val to: Float?,
    val color: Color,
    val marks: List<Pair<Float, Color>> = emptyList(),
    /** What the day's bar says when touched ("8,412 steps"); null when the day has nothing to show. */
    val tip: String? = null,
    /** Where the day falls in what is usual, for a bar whose colour already tells something else: out of it, it has an arrow over it. */
    val place: PersonalRange.Position? = null,
)

/** An arrow [wide] across around [center]: up for above what is usual, down for below. */
private fun DrawScope.arrow(place: PersonalRange.Position, center: Offset, wide: Float, color: Color) {
    val tip = center.y + if (place == PersonalRange.Position.ABOVE) -wide * 0.4f else wide * 0.4f
    val base = 2 * center.y - tip
    drawPath(Path().apply { moveTo(center.x, tip); lineTo(center.x - wide / 2, base); lineTo(center.x + wide / 2, base); close() }, color)
}

/** What the arrows over the bars say. */
@Composable
private fun ArrowItem(place: PersonalRange.Position) {
    val c = Omb.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.size(12.dp)) { arrow(place, center, 10.dp.toPx(), c.text) }
        Text(stringResource(place.place), style = noteStyle(), color = c.textSecondary)
    }
}

/**
 * A bar per day of a week or month between [lo] and [hi], with an optional dashed [goal] line.
 * Week bars are labelled by weekday, month bars every seventh day. Touching a bar shows its day
 * and [ChartBar.tip]; tapping the bar again opens that day.
 */
@Composable
private fun PeriodChart(
    bars: List<ChartBar>,
    lo: Float,
    hi: Float,
    height: Dp,
    description: String,
    x: PeriodContext,
    goal: Float? = null,
    goalColor: Color? = null,
) {
    val c = Omb.colors
    val month = x.month
    val gapDp = if (month) 3.dp else 8.dp
    val stub = c.textSecondary.copy(alpha = 0.2f)
    val range = (hi - lo).coerceAtLeast(1f)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChartScrub(
            slots = bars.size,
            name = description,
            // The arrow says a second tap opens the day.
            tip = { i ->
                bars.getOrNull(i)?.let { b ->
                    // A past day with nothing still says so, and can be opened like the rest.
                    val says = b.tip ?: stringResource(R.string.today_nothing_recorded).takeIf { !b.date.isAfter(x.today) }
                    says?.let { stringResource(R.string.today_sub, shortDay(b.date), "$it ›") }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            onOpen = { i -> bars.getOrNull(i)?.takeIf { !it.date.isAfter(x.today) }?.let { x.openDay(it.date) } },
        ) { picked ->
            PeriodBars(bars, lo, range, height, month, gapDp, stub, c.text, goal, goalColor, picked)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gapDp)) {
            bars.forEach { b ->
                val label = when {
                    !month -> weekdayLetter(b.date)
                    (b.date.dayOfMonth - 1) % 7 == 0 -> b.date.dayOfMonth.toString()
                    else -> ""
                }
                val strong = b.date == x.selected
                Text(
                    label,
                    style = Omb.text.meta.copy(fontWeight = if (strong) FontWeight.ExtraBold else FontWeight.Bold),
                    color = if (strong) c.primary else c.textSecondary,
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
private fun PeriodBars(
    bars: List<ChartBar>,
    lo: Float,
    range: Float,
    height: Dp,
    month: Boolean,
    gapDp: Dp,
    stub: Color,
    ink: Color,
    goal: Float?,
    goalColor: Color?,
    picked: Int?,
) {
    Canvas(Modifier.fillMaxWidth().height(height)) {
        val gap = gapDp.toPx()
        val w = (size.width - gap * (bars.size - 1)) / bars.size
        val radius = min(w / 2, (if (month) 4.dp else 10.dp).toPx())
        fun y(v: Float) = size.height * (1 - ((v - lo) / range).coerceIn(0f, 1f))
        if (goal != null && goalColor != null) {
            val gy = y(goal)
            drawLine(goalColor, Offset(0f, gy), Offset(size.width, gy), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        }
        bars.forEachIndexed { i, b ->
            val left = i * (w + gap)
            if (b.to == null) {
                val h = 6.dp.toPx()
                drawRoundRect(stub, Offset(left, size.height - h), Size(w, h), CornerRadius(min(h, w) / 2))
            } else {
                val bottom = b.from?.let { y(it) } ?: size.height
                val top = min(y(b.to), bottom - 4.dp.toPx())
                drawRoundRect(b.color.dimmedUnless(i == picked, picked != null), Offset(left, top), Size(w, bottom - top), CornerRadius(radius))
                val wide = min(w, 10.dp.toPx())
                b.place?.takeIf { it.out }?.let { arrow(it, Offset(left + w / 2, (top - wide).coerceAtLeast(wide / 2)), wide, ink) }
            }
            val dot = min(w / 2, 4.dp.toPx())
            b.marks.forEach { (v, color) -> drawCircle(color, dot, Offset(left + w / 2, y(v))) }
        }
    }
}
