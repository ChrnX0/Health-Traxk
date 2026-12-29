package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.LightCalc
import club.touchtech.openmemeband.health.LightRhythm
import club.touchtech.openmemeband.protocol.activity.LightMovement
import club.touchtech.openmemeband.protocol.activity.RestActivity
import club.touchtech.openmemeband.ui.band.locale
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Columns
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.components.standingOut
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.SealedTitle
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The two weeks that end with the day shown: the bright light of each day, and all their hours together. Nothing without a day measured. */
internal fun LazyListScope.twoWeeks(weeks: LightRhythm, today: LocalDate, onDay: (LocalDate) -> Unit) {
    val measured = weeks.days.count { it.light != null }
    if (measured == 0) return
    // One day alone has nothing to be held against.
    val several = measured > 1
    item(key = "weeks") { SectionTitle(stringResource(R.string.light_two_weeks, ShortDate.DAY.format(locale()).format(weeks.days.last().date))) }
    if (several) item(key = "days") { EachDayCard(weeks.days, today, onDay) }
    item(key = "rhythm") { RhythmCard(weeks, hours = several) }
}

/** The chart of the days is never taller than this many minutes would make it, so that three of them don't look like a summer. */
private const val DAYS_SCALE = 60

/** The bright light of each day; the one shown is at the end, in full colour. */
@Composable
private fun EachDayCard(days: List<LightRhythm.Day>, today: LocalDate, onDay: (LocalDate) -> Unit) {
    val c = Omb.colors
    val title = stringResource(R.string.light_each_day)
    val names = ShortDate.WEEKDAY.format(locale())
    val ends = ShortDate.DAY.format(locale())
    val minutes = days.map { day -> day.light?.takeIf { it.quality.usable }?.brightMinutes }
    val top = maxOf(minutes.maxOf { it ?: 0 }, DAYS_SCALE).toFloat()
    val average = LightCalc.averageBright(days.associate { it.date to it.light }, today)
    DetailCard {
        CardHeader(title, average?.let { stringResource(R.string.light_average, formatMinutes(it)) })
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ChartScrub(
                slots = days.size,
                name = title,
                tip = { i ->
                    days.getOrNull(i)?.let { day ->
                        val says = stringResource(R.string.today_sub, names.format(day.date).firstInText(), brightText(day.light))
                        // The arrow says a second tap opens the day.
                        if (i == days.lastIndex) says else "$says ›"
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                mirrorInRtl = true,
                onOpen = { i -> onDay(days[i].date) },
            ) { picked ->
                Columns(days.size, 110.dp, 5.dp) { i ->
                    val color = if (minutes[i] == null) c.textSecondary.copy(alpha = 0.3f).dimmedUnless(i == picked, picked != null)
                    else c.energy.standingOut(i == days.lastIndex, i == picked, picked != null)
                    if (days[i].light == null) emptyList() else listOf((minutes[i] ?: 0) / top to color)
                }
            }
            LabelsAlong(listOf(days.first(), days.last()).map { ends.format(it.date) }, Omb.text.meta, c.textSecondary)
        }
        Explain(stringResource(R.string.light_how_average))
    }
}

/** "1h 35m", or why there is no number. */
@Composable
internal fun brightText(light: LightMovement.Day?): String = when {
    light == null -> stringResource(R.string.today_no_readings)
    !light.quality.usable -> stringResource(R.string.active_few)
    else -> formatMinutes(light.brightMinutes)
}

/** With [hours], those of each day under one another; and the numbers of the rhythm, or how many days they still wait for. */
@Composable
private fun RhythmCard(weeks: LightRhythm, hours: Boolean) {
    val c = Omb.colors
    val measures = weeks.measures
    DetailCard {
        SealedTitle(measures?.quality) { Text(stringResource(R.string.light_rhythm), style = Omb.text.cardTitle, color = c.text) }
        if (measures == null) {
            Text(
                stringResource(R.string.light_rhythm_few, RestActivity.MIN_DAYS, RestActivity.WHOLE_DAY_HOURS, counted(R.plurals.count_days, weeks.wholeDays)),
                style = Omb.text.body, color = c.textSecondary,
            )
        }
        if (hours) HoursOfDays(weeks.days)
        if (measures != null) {
            val time = timeFormat()
            Measure(stringResource(R.string.light_alike), stringResource(R.string.light_alike_sub), hundredths(measures.stability))
            Measure(stringResource(R.string.light_breaks), stringResource(R.string.light_breaks_sub), hundredths(measures.variability))
            Measure(stringResource(R.string.light_contrast), stringResource(R.string.light_contrast_sub), hundredths(measures.amplitude))
            Measure(stringResource(R.string.light_still_hours), stringResource(R.string.light_begin_at), time.format(measures.restStart))
            Measure(stringResource(R.string.light_active_hours), stringResource(R.string.light_begin_at), time.format(measures.activeStart))
        }
        val notes = listOfNotNull(
            stringResource(R.string.light_how_grid).takeIf { hours },
            measures?.let { stringResource(R.string.light_how_names, it.days) },
            stringResource(R.string.light_how_reliable),
            stringResource(R.string.light_how_routine).takeIf { measures != null },
        )
        Explain(*notes.toTypedArray())
    }
}

private fun hundredths(value: Double): String = "%.2f".format(Locale.getDefault(), value)

@Composable
private fun Measure(name: String, about: String, value: String) {
    val c = Omb.colors
    TextWithSide(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, side = { Text(value, style = Omb.text.figureS, color = c.text) }) {
        Column {
            WholeText(name, style = Omb.text.rowTitle, color = c.text)
            WholeText(about, style = Omb.text.rowSub, color = c.textSecondary)
        }
    }
}

private val DAY_ROW = 14.dp

/** An hour measured without a movement still shows: only one nobody measured is blank. */
private const val STILL_ALPHA = 0.1f

/** By its square root: one hour of sport would leave all the others alike. */
private fun strength(share: Float): Float = STILL_ALPHA + (1 - STILL_ALPHA) * sqrt(share)

/** A row for each day and a square for each hour, as studies of rest and activity draw them: what repeats itself is a column. */
@Composable
private fun HoursOfDays(days: List<LightRhythm.Day>) {
    val c = Omb.colors
    val clock = rememberClock()
    val date = ShortDate.DAY.format(locale())
    val ends = listOf(days.first(), days.last()).map { date.format(it.date) }
    val gutter = labelWidth(ends, Omb.text.meta) + 8.dp
    val height = DAY_ROW * days.size
    val top = days.maxOf { day -> day.movement.maxOf { it ?: 0 } }.coerceAtLeast(1).toFloat()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row {
            Column(Modifier.width(gutter).height(height), verticalArrangement = Arrangement.SpaceBetween) {
                ends.forEach { Text(it, Modifier.forTheEye(), style = Omb.text.meta, color = c.textSecondary, maxLines = 1) }
            }
            ChartScrub(
                slots = 24,
                name = stringResource(R.string.light_rhythm_hours, days.size),
                tip = { hour ->
                    val values = days.mapNotNull { it.movement[hour] }
                    val says = when {
                        values.isEmpty() -> stringResource(R.string.today_no_readings)
                        values.min() == values.max() -> stringResource(R.string.light_average, formatInt(values.first()))
                        else -> stringResource(R.string.light_average_range, formatInt(values.average().roundToInt()), formatInt(values.min()), formatInt(values.max()))
                    }
                    hourTip(clock, hour, says)
                },
                modifier = Modifier.weight(1f).height(height),
                lead = gutter,
            ) { picked ->
                Canvas(Modifier.fillMaxSize()) {
                    val gap = 1.5.dp.toPx()
                    val wide = size.width / 24
                    val tall = size.height / days.size
                    days.forEachIndexed { row, day ->
                        day.movement.forEachIndexed { hour, movement ->
                            if (movement != null) {
                                val color = c.move.copy(alpha = strength(movement / top)).dimmedUnless(hour == picked, picked != null)
                                drawRect(color, Offset(wide * hour, tall * row), Size(wide - gap, tall - gap))
                            }
                        }
                    }
                }
            }
        }
        HourAxis(c.textSecondary, Modifier.padding(start = gutter))
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.light_less), Modifier.forTheEye(), style = Omb.text.note, color = c.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) { listOf(0f, 0.1f, 0.4f, 1f).forEach { Swatch(c.move.copy(alpha = strength(it))) } }
            Text(stringResource(R.string.light_more), Modifier.forTheEye(), style = Omb.text.note, color = c.textSecondary)
        }
        Text(stringResource(R.string.light_blank), style = Omb.text.note, color = c.textSecondary)
    }
}
