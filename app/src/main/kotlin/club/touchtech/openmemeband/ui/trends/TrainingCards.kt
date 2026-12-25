package club.touchtech.openmemeband.ui.trends

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.FitnessFatigue
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.Training
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.ui.components.AdaptiveCards
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.FigureText
import club.touchtech.openmemeband.ui.components.InfoButton
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.countForm
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.AveragePlace
import club.touchtech.openmemeband.ui.today.ReadinessLevelChip
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.firstInText
import club.touchtech.openmemeband.ui.today.readinessColor
import club.touchtech.openmemeband.ui.today.readinessReason
import club.touchtech.openmemeband.ui.today.word
import java.time.Instant
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

// ------------------------------------------------------------------ Labels (also used by the workout screen)

/** The band's training-load level: 1 low, 2 optimal, 3 high, 4 very high. */
@StringRes
internal fun loadLevelLabel(level: Int?): Int? = when (level) {
    1 -> R.string.trends_load_low
    2 -> R.string.trends_load_optimal
    3 -> R.string.trends_load_high
    4 -> R.string.trends_load_very_high
    else -> null
}

/** Training-effect level 1–6. */
@StringRes
internal fun effectLevelLabel(level: Int?): Int? = when (level) {
    1 -> R.string.workouts_te_none
    2 -> R.string.workouts_te_minor
    3 -> R.string.workouts_te_maintaining
    4 -> R.string.workouts_te_improving
    5 -> R.string.workouts_te_highly_improving
    6 -> R.string.workouts_te_overreaching
    else -> null
}

@StringRes
internal fun Training.Vo2Rating.label(): Int = when (this) {
    Training.Vo2Rating.POOR -> R.string.trends_vo2_poor
    Training.Vo2Rating.FAIR -> R.string.trends_vo2_fair
    Training.Vo2Rating.GOOD -> R.string.trends_vo2_good
    Training.Vo2Rating.EXCELLENT -> R.string.trends_vo2_excellent
    Training.Vo2Rating.SUPERIOR -> R.string.trends_vo2_superior
}

// ------------------------------------------------------------------ Section

/**
 * The Training section: load, form, Vitality, overnight HRV, recovery and VO₂ max side by side,
 * then readiness last. Full-width cards use uniform tile corners (no bento radii); each card
 * offers an info button explaining what the metric is and how to look at it. The VO₂ max has a page of its own, which [onVo2] opens.
 */
internal fun LazyListScope.trainingSection(t: Trends, training: TrainingPage, onVo2: () -> Unit, onInfo: (MetricInfo) -> Unit) {
    if (training.isEmpty) return
    item(key = "training_title") { SectionTitle(stringResource(R.string.trends_training)) }
    training.load?.let { load -> item(key = "training_load") { LoadCard(t, training.loadDays, load) { onInfo(MetricInfo.LOAD) } } }
    training.fitness?.let { f -> item(key = "training_fitness") { FitnessCard(t, f) { onInfo(MetricInfo.FORM) } } }
    training.vitality?.let { v -> item(key = "training_vitality") { VitalityCard(t, training.vitalityDays, v) { onInfo(MetricInfo.VITALITY) } } }
    training.hrv?.let { h -> item(key = "training_hrv") { HrvCard(t, h) { onInfo(if (h.weekUsual != null) MetricInfo.HRV_AVERAGE else MetricInfo.HRV) } } }
    val recovery = training.recovery
    val vo2 = training.vo2
    if (recovery != null || vo2 != null) {
        item(key = "training_row") {
            if (recovery != null && vo2 != null) {
                AdaptiveCards(
                    { m -> RecoveryTile(recovery, m, shared = true) { onInfo(MetricInfo.RECOVERY) } },
                    { m -> Vo2Tile(vo2, m, shared = true, onOpen = onVo2) { onInfo(MetricInfo.VO2) } },
                )
            } else {
                if (recovery != null) RecoveryTile(recovery) { onInfo(MetricInfo.RECOVERY) }
                if (vo2 != null) Vo2Tile(vo2, onOpen = onVo2) { onInfo(MetricInfo.VO2) }
            }
        }
    }
    training.readiness?.let { r -> item(key = "training_readiness") { ReadinessTrendCard(t, r) { onInfo(MetricInfo.READINESS) } } }
}

// ------------------------------------------------------------------ Cards

@Composable
private fun Card(container: Color, modifier: Modifier = Modifier, onOpen: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Column(
        modifier.fillMaxWidth().chartCard(OmbShapes.tile).clip(OmbShapes.tile).background(container)
            .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun Meta(text: String, color: Color) {
    WholeText(text, style = Omb.text.meta, color = color)
}

@Composable
private fun LevelChip(text: String, container: Color, content: Color) {
    Box(Modifier.heightIn(min = LEVEL_HEIGHT).clip(OmbShapes.label).background(container).padding(horizontal = 10.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        Text(text, style = Omb.text.meta.copy(fontWeight = FontWeight.Bold), color = content)
    }
}

/** "Today", a weekday within the week, else a date; and "today" when it stands [inside] a sentence. */
@Composable
private fun dayWord(date: LocalDate, locale: Locale, inside: Boolean = false): String = when {
    date == currentDate() -> word(R.string.h_today, inside)
    date.isAfter(currentDate().minusDays(7)) -> date.dayOfWeek.getDisplayName(TextStyle.FULL, locale).let { if (inside) it else it.firstInText() }
    else -> ShortDate.DAY.format(locale).format(date)
}

@Composable
private fun ReadinessTrendCard(t: Trends, r: ReadinessSnapshot, onInfo: () -> Unit) {
    val c = Omb.colors
    val locale = uiLocale()
    val score = r.latest.score ?: return
    val title = stringResource(R.string.readiness_title)
    Card(c.surfaceContainer) {
        TopWithLevel(title, onInfo, { ReadinessLevelChip(score.level) }) {
            TileTitle(R.drawable.ic_self_improvement, title, iconTint = c.primary, labelColor = c.text)
            Text(score.value.toString(), style = tileFigure, color = c.text)
        }
        val colors = Readiness.Level.entries.associateWith { readinessColor(it) }
        if (r.days.count { it != null } > 1) TrendBars(t, t.bars(r.days), title, c.primary, { it / 100f }, color = { colors.getValue(Readiness.level(it)) })
        Meta(dayWord(r.latest.date, locale) + (r.weekAvg?.let { "\u00A0· " + stringResource(R.string.trends_readiness_week, it) } ?: ""), c.textSecondary)
        Meta(readinessReason(score.reason), c.text)
        Meta(stringResource(R.string.trends_readiness_note), c.textSecondary)
    }
}

@Composable
private fun LoadCard(t: Trends, days: List<Int?>, load: LoadSnapshot, onInfo: () -> Unit) {
    val c = Omb.colors
    val locale = uiLocale()
    val bars = t.dailyBars(days)
    val max = (bars.filterNotNull().maxOrNull() ?: 0).coerceAtLeast(1).toFloat()
    val chip: @Composable () -> Unit = {
        loadLevelLabel(load.level)?.let { LevelChip(stringResource(it), c.primaryContainer, c.onPrimaryContainer) }
    }
    Card(c.surfaceContainer) {
        TopWithLevel(stringResource(R.string.trends_load_info_title), onInfo, chip) {
            TileTitle(R.drawable.ic_fitness_center, stringResource(R.string.trends_load_title), iconTint = c.primary, labelColor = c.text)
            FigureText(load.week?.toString(), tileFigure, c.text)
        }
        if (days.any { it != null }) {
            TrendBars(t, bars, stringResource(R.string.trends_load_title), c.primary, { it / max })
            Meta(stringResource(if (t.range == TrendRange.QUARTER) R.string.trends_load_bars_week else R.string.trends_load_bars), c.textSecondary)
        }
        load.day?.let { Meta(stringResource(R.string.trends_load_day, dayWord(load.date, locale), it), c.textSecondary) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FitnessCard(t: Trends, f: FitnessSnapshot, onInfo: () -> Unit) {
    val c = Omb.colors
    val fatigueColor = c.energy
    val title = stringResource(R.string.trends_form_title)
    val chip: @Composable () -> Unit = {
        f.zone?.let { z ->
            val (label, container, content) = when (z) {
                FitnessFatigue.Zone.FRESH_DETRAINING -> Triple(R.string.trends_form_very_fresh, c.surface, c.text)
                FitnessFatigue.Zone.FRESH -> Triple(R.string.trends_form_fresh, c.mintContainer, c.onMintContainer)
                FitnessFatigue.Zone.NEUTRAL -> Triple(R.string.trends_form_neutral, c.primaryContainer, c.onPrimaryContainer)
                FitnessFatigue.Zone.BUILDING -> Triple(R.string.trends_form_building, c.primaryContainer, c.onPrimaryContainer)
                FitnessFatigue.Zone.OVERREACHING -> Triple(R.string.trends_form_overreaching, c.sunContainer, c.onSunContainer)
            }
            LevelChip(stringResource(label), container, content)
        }
    }
    Card(c.surfaceContainer) {
        TopWithLevel(title, onInfo, chip) {
            TileTitle(R.drawable.ic_nav_trends, title, iconTint = c.primary, labelColor = c.text)
            Text(if (f.form > 0) "+${f.form}" else f.form.toString(), style = tileFigure, color = c.text)
        }
        if (f.fitnessDays.count { it != null } > 1) {
            val n = f.fitnessDays.size
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ChartScrub(
                    slots = n,
                    name = title,
                    tip = { i ->
                        val parts = listOfNotNull(
                            f.fitnessDays.getOrNull(i)?.let { stringResource(R.string.trends_form_fitness, it.roundToInt()) },
                            f.fatigueDays.getOrNull(i)?.let { stringResource(R.string.trends_form_fatigue, it.roundToInt()) },
                        )
                        dayTip(t, i, parts.takeIf { it.isNotEmpty() }?.joinToString("\u00A0· "))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    center = { i -> if (n <= 1) 0.5f else i / (n - 1f) },
                    guide = c.textSecondary.copy(alpha = 0.5f),
                ) { TwoLines(f.fitnessDays, f.fatigueDays, c.primary, fatigueColor, c.textSecondary.copy(alpha = 0.14f), Modifier.fillMaxWidth().height(56.dp)) }
                AxisLabels(t)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Legend(c.primary, stringResource(R.string.trends_form_fitness, f.fitness))
            Legend(fatigueColor, stringResource(R.string.trends_form_fatigue, f.fatigue))
        }
        val zoneText = when (f.zone) {
            FitnessFatigue.Zone.FRESH_DETRAINING -> R.string.trends_form_very_fresh_about
            FitnessFatigue.Zone.FRESH -> R.string.trends_form_fresh_about
            FitnessFatigue.Zone.NEUTRAL -> R.string.trends_form_neutral_about
            FitnessFatigue.Zone.BUILDING -> R.string.trends_form_building_about
            FitnessFatigue.Zone.OVERREACHING -> R.string.trends_form_overreaching_about
            null -> null
        }
        if (zoneText != null) {
            Meta(stringResource(zoneText), c.textSecondary)
        } else {
            Meta(
                pluralStringResource(R.plurals.trends_form_pending, f.historyDays, f.historyDays, FitnessFatigue.SETTLED_DAYS),
                c.textSecondary,
            )
        }
        Meta(stringResource(R.string.trends_form_note), c.textSecondary)
    }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(text, style = Omb.text.meta, color = Omb.colors.text)
    }
}

/** Two lines scaled to their observed range with faint guides so the chart has no dead bottom gap. */
@Composable
private fun TwoLines(a: List<Float?>, b: List<Float?>, colorA: Color, colorB: Color, guide: Color, modifier: Modifier) {
    Canvas(modifier) {
        val present = a.filterNotNull() + b.filterNotNull()
        val rawHi = present.maxOrNull() ?: return@Canvas
        val rawLo = present.minOrNull() ?: 0f
        val lo = (rawLo - maxOf(2f, (rawHi - rawLo) * 0.2f)).coerceAtLeast(0f)
        val hi = maxOf(rawHi + maxOf(2f, (rawHi - rawLo) * 0.1f), lo + 1f)
        val pad = 4.dp.toPx()
        val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
        drawLine(guide, Offset(0f, pad), Offset(size.width, pad), 1.dp.toPx(), pathEffect = dash)
        drawLine(guide, Offset(0f, size.height - pad), Offset(size.width, size.height - pad), 1.dp.toPx(), pathEffect = dash)
        fun x(i: Int) = if (a.size <= 1) size.width / 2 else size.width * i / (a.size - 1)
        fun y(v: Float) = pad + (size.height - 2 * pad) * (1f - ((v - lo) / (hi - lo)).coerceIn(0f, 1f))
        fun line(values: List<Float?>, color: Color) {
            val pts = values.withIndex().filter { it.value != null }
            if (pts.isEmpty()) return
            if (pts.size == 1) {
                drawCircle(color, radius = 3.dp.toPx(), center = Offset(x(pts[0].index), y(pts[0].value!!)))
                return
            }
            val path = Path()
            pts.forEachIndexed { k, p -> if (k == 0) path.moveTo(x(p.index), y(p.value!!)) else path.lineTo(x(p.index), y(p.value!!)) }
            drawPath(path, color, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        line(b, colorB)
        line(a, colorA)
    }
}

@Composable
private fun VitalityCard(t: Trends, days: List<Int?>, v: VitalitySnapshot, onInfo: () -> Unit) {
    val c = Omb.colors
    val on = c.move
    val locale = uiLocale()
    val bars = t.bars(days)
    // The band's goal is 100 over 7 days.
    val max = maxOf(100, bars.filterNotNull().maxOrNull() ?: 0).toFloat()
    Card(c.surfaceContainer) {
        TopWithLevel(stringResource(R.string.trends_vitality_info_title), onInfo) {
            TileTitle(R.drawable.ic_bolt, stringResource(R.string.trends_vitality_title), on, c.text)
            FigureText(v.total?.toString(), tileFigure, c.text)
        }
        if (days.any { it != null }) {
            TrendBars(t, bars, stringResource(R.string.trends_vitality_title), on, { it / max }, color = { if (it >= 100) on else on.copy(alpha = 0.55f) })
            Meta(stringResource(if (t.range == TrendRange.QUARTER) R.string.trends_vitality_bars_week else R.string.trends_vitality_bars), c.textSecondary)
        }
        v.today?.let { Meta(pluralStringResource(R.plurals.trends_vitality_day, countForm(it), dayWord(v.date, locale), it), c.textSecondary) }
        if (v.low != null || v.medium != null || v.high != null) {
            Meta(stringResource(R.string.trends_vitality_split, v.low ?: 0, v.medium ?: 0, v.high ?: 0), c.textSecondary)
        }
    }
}

@Composable
private fun HrvCard(t: Trends, h: HrvSnapshot, onInfo: () -> Unit) {
    val c = Omb.colors
    val locale = uiLocale()
    val bars = t.bars(h.days)
    val max = (bars.filterNotNull().maxOrNull() ?: 0).coerceAtLeast(1).toFloat()
    val title = stringResource(R.string.trends_hrv_title)
    val chip: @Composable () -> Unit = {
        when (h.position) {
            PersonalRange.Position.WITHIN -> LevelChip(stringResource(R.string.trends_hrv_within), c.primaryContainer, c.onPrimaryContainer)
            PersonalRange.Position.BELOW -> LevelChip(stringResource(R.string.trends_hrv_below), c.sunContainer, c.onSunContainer)
            PersonalRange.Position.ABOVE -> LevelChip(stringResource(R.string.trends_hrv_above), c.mintContainer, c.onMintContainer)
            null -> Unit
        }
    }
    Card(c.surfaceContainer) {
        TopWithLevel(title, onInfo, chip) {
            TileTitle(R.drawable.ic_monitor_heart, title, iconTint = c.heart, labelColor = c.text)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(h.last.toString(), style = tileFigure, color = c.text, modifier = Modifier.alignByBaseline())
                FigureUnit(stringResource(R.string.trends_hrv_unit), Modifier.alignByBaseline())
            }
        }
        if (h.days.count { it != null } > 1) TrendBars(t, bars, title, c.heart, { it / max }) { "$it\u00A0" + stringResource(R.string.trends_hrv_unit) }
        val night = if (h.date == currentDate()) {
            stringResource(R.string.sleep_last_night)
        } else {
            stringResource(R.string.trends_hrv_night, dayWord(h.date.minusDays(1), locale, inside = true))
        }
        Meta(night, c.textSecondary)
        val usual = h.usual
        if (usual != null) {
            Meta(stringResource(R.string.trends_hrv_range, usual.low.roundToInt(), usual.high.roundToInt()), c.textSecondary)
        } else {
            // The range comes from the nights before, but the one shown is a night the user has too.
            Meta(
                pluralStringResource(R.plurals.trends_hrv_range_pending, h.nightsBefore + 1, h.nightsBefore + 1, PersonalRange.MIN_NIGHTS + 1),
                c.textSecondary,
            )
        }
        h.weekAvg?.let {
            Meta(stringResource(R.string.trends_hrv_week, it), c.textSecondary)
            AveragePlace(h.weekUsual, it.toDouble())
        }
        Meta(stringResource(R.string.trends_hrv_note), c.textSecondary)
    }
}

/**
 * A card with a [figure] and no chart, which has its line for itself or [shared] with another. For itself it begins as the other cards do; beside
 * another the "?" stands on the figure's line, because on the title's it takes the room that its longest word needs. All of it but the "?" [opens]
 * the page of the metric, if there is one.
 */
@Composable
private fun FigureCard(
    @DrawableRes icon: Int, title: String, iconTint: Color, modifier: Modifier, shared: Boolean, onInfo: () -> Unit, figure: @Composable () -> Unit, opens: (() -> Unit)? = null,
    notes: @Composable () -> Unit,
) {
    val c = Omb.colors
    if (!shared) {
        Card(c.surfaceContainer, modifier, opens) {
            TopWithLevel(title, onInfo, withCard = opens != null) {
                TileTitle(icon, title, iconTint, c.text)
                figure()
            }
            notes()
        }
    } else {
        Column(
            modifier.fillMaxHeight().clip(OmbShapes.tile).background(c.surfaceContainer)
                .then(if (opens != null) Modifier.clickable(onClick = opens) else Modifier.saidAsOne()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TileTitle(icon, title, iconTint, c.text)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { figure() }
                InfoButton(stringResource(R.string.info_about, title), c.textSecondary, onInfo)
            }
            notes()
        }
    }
}

@Composable
private fun RecoveryTile(r: RecoverySnapshot, modifier: Modifier = Modifier, shared: Boolean = false, onInfo: () -> Unit) {
    val c = Omb.colors
    val locale = uiLocale()
    val figure = @Composable { Text(stringResource(R.string.trends_hours, r.hours), style = tileFigure, color = c.text) }
    FigureCard(R.drawable.ic_battery_charging, stringResource(R.string.trends_recovery), c.move, modifier, shared, onInfo, figure) {
        r.asOf?.let { at ->
            val date = Instant.ofEpochSecond(at).atZone(currentZone()).toLocalDate()
            val text = if (date == currentDate()) {
                stringResource(R.string.trends_as_of, clock(at))
            } else {
                stringResource(R.string.trends_as_of_day, dayWord(date, locale), clock(at))
            }
            Meta(text, c.textSecondary)
        }
    }
}

@Composable
private fun Vo2Tile(v: Vo2Snapshot, modifier: Modifier = Modifier, shared: Boolean = false, onOpen: () -> Unit, onInfo: () -> Unit) {
    val c = Omb.colors
    val locale = uiLocale()
    val figure = @Composable {
        // The unit goes under the figure where it has no room beside it. In two lines of its own it left the card too short for the date.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(v.value.toString(), style = tileFigure, color = c.text, modifier = Modifier.alignByBaseline())
            FigureUnit(stringResource(R.string.trends_vo2_unit), Modifier.alignByBaseline())
        }
    }
    FigureCard(R.drawable.ic_monitor_heart, stringResource(R.string.trends_vo2), c.heart, modifier, shared, onInfo, figure, onOpen) {
        v.rating?.let { Meta(stringResource(R.string.trends_vo2_rating, stringResource(it.label())), c.text) }
        val date = Instant.ofEpochSecond(v.time).atZone(currentZone()).toLocalDate()
        Meta(stringResource(R.string.trends_vo2_measured, dayWord(date, locale, inside = true)), c.textSecondary)
    }
}
