package club.touchtech.openmemeband.ui.overview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.overview.AreaView
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.ui.settings.externalText
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.pressure.PRESSURE
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.workouts.timeOfDay
import java.time.DayOfWeek
import java.time.ZoneId

/** One line of the calendar: the part of the health that it opens, whether there is anything to draw, and how. */
private class Track(
    val area: HealthArea,
    val title: Int,
    /** What the marks mean: nothing is drawn that isn't said. */
    val hint: Int,
    val height: Dp,
    val has: (MonthDay) -> Boolean,
    val draw: DrawScope.(List<MonthDay>, Inks) -> Unit,
)

/** The colours that the drawing takes from the theme, which a [DrawScope] can't read itself. [off] only says "outside your usual". */
private class Inks(val sleep: Color, val move: Color, val plain: Color, val faint: Color, val off: Color)

private val TRACKS = listOf(
    Track(HealthArea.SLEEP, R.string.ov_area_sleep, R.string.month_sleep_hint, 120.dp, { it.bed != null && it.wake != null }) { days, ink -> nights(days, ink) },
    Track(HealthArea.HEART, R.string.month_heart, R.string.month_usual_hint, 72.dp, { it.heart != null }) { days, ink ->
        stems(days, ink, { it.heart }, { it.heartUsual }, { it.heartOff })
    },
    Track(HealthArea.RECOVERY, R.string.readiness_title, R.string.month_recovery_hint, 72.dp, { it.recovery != null }) { days, ink ->
        stems(days, ink, { it.recovery }, { it.recoveryUsual }, { it.recoveryOff })
    },
    Track(HealthArea.MOVEMENT, R.string.ov_area_movement, R.string.month_move_hint, 72.dp, { it.active != null || it.strength }) { days, ink -> bars(days, ink) },
    Track(HealthArea.PRESSURE, R.string.month_pressure, R.string.month_pressure_hint, 80.dp, { it.systolic != null }) { days, ink -> pressures(days, ink) },
    Track(HealthArea.BODY, R.string.month_weight, R.string.month_weight_hint, 56.dp, { it.weight != null }) { days, ink -> weights(days, ink) },
)

/** The parts of the health that the calendar draws, and so don't need a row of their own below it. */
internal fun inMonth(month: List<MonthDay>): Set<HealthArea> = TRACKS.filter { track -> month.any(track.has) }.mapTo(LinkedHashSet()) { it.area }

/**
 * Four weeks as one calendar: a column is a day, and all lines share the columns, so that what happened together
 * stands one over the other. A finger on any line, as on every chart of the app, moves the day being read; the
 * two buttons do the same for who can't, or can't see the drawing.
 */
@Composable
internal fun Month(month: List<MonthDay>, areas: List<AreaView>, onOpen: (HealthArea) -> Unit) {
    val c = Omb.colors
    // At first the last day that stands out, which is what there is to look at; else the last with anything.
    val first = month.indexOfLast { it.off }.takeIf { it >= 0 } ?: month.indexOfLast { day -> TRACKS.any { it.has(day) } }.coerceAtLeast(0)
    var chosen by rememberSaveable { mutableIntStateOf(-1) }
    val selected = (if (chosen < 0) first else chosen).coerceIn(0, month.lastIndex)
    val inks = Inks(c.sleep, c.move, c.text, c.textSecondary.copy(alpha = 0.16f), c.energy)
    val day = month[selected]

    Column(Modifier.fillMaxWidth().onPage(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            Modifier.fillMaxWidth().saidAsOne().semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            WholeText(dayName(day.date), Omb.text.cardTitle, if (day.off) c.energy else c.text)
            WholeText(told(day), Omb.text.rowSub, c.text)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LineButton(stringResource(R.string.month_previous), { chosen = selected - 1 }, enabled = selected > 0)
            LineButton(stringResource(R.string.month_next), { chosen = selected + 1 }, enabled = selected < month.lastIndex)
        }
        WholeText(stringResource(R.string.month_how), Omb.text.rowSub, c.textSecondary)
        LabelsAlong(listOf(dayName(month.first().date), dayName(month.last().date)), Omb.text.meta, c.textSecondary)

        TRACKS.filter { track -> month.any(track.has) }.forEach { track ->
            val view = areas.firstOrNull { it.area == track.area }
            val title = stringResource(track.title)
            val hint = stringResource(track.hint)
            // The state in words, and only where there is one to tell.
            val state = view?.state?.takeIf { it == AreaView.State.ATTENTION || it == AreaView.State.CHANGED || it == AreaView.State.RECOMMENDED }
            val why = if (state == null) null else view.told().let { told -> listOfNotNull(stringResource(state.word), told.figure, told.line).joinToString("\u00A0· ") }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onOpen(track.area) }.saidAsOne(), verticalArrangement = Arrangement.Center) {
                    // In the colour of what can be pressed: the name leads to the page of this part.
                    WholeText(title, Omb.text.rowTitle, c.primary, Modifier.semantics { heading() })
                    if (why != null) WholeText(why, Omb.text.rowSub, view!!.state.ink())
                    WholeText(hint, Omb.text.meta, c.textSecondary)
                }
                ChartScrub(month.size, title, { i -> valueOf(track, month[i]) }) { picked ->
                    // The day under the finger is the one read above, and stays so after it lifts.
                    LaunchedEffect(picked) { if (picked != null) chosen = picked }
                    Canvas(Modifier.fillMaxWidth().height(track.height)) {
                    val step = size.width / month.size
                    month.forEachIndexed { i, d ->
                        if (d.date.dayOfWeek == DayOfWeek.SATURDAY || d.date.dayOfWeek == DayOfWeek.SUNDAY) drawRect(inks.faint.copy(alpha = 0.07f), Offset(i * step, 0f), Size(step, size.height))
                        // A day without this number is a dot at the foot, so that a gap can't pass for a low value.
                        if (!track.has(d)) drawCircle(c.textSecondary, 1.5.dp.toPx(), Offset((i + 0.5f) * step, size.height - 2.dp.toPx()))
                    }
                    track.draw(this, month, inks)
                    drawRect(if (day.off) inks.off else inks.plain, Offset(selected * step, 0f), Size(step, size.height), style = Stroke(1.5.dp.toPx()))
                    }
                }
            }
        }
    }
}

/** One day of one line, for the bubble over the finger and for a screen reader that steps along it. */
@Composable
private fun valueOf(track: Track, day: MonthDay): String {
    val value = when {
        !track.has(day) -> stringResource(R.string.month_no_value)
        track.area == HealthArea.SLEEP -> day.slept?.let { numberText(HealthNumbers.SLEEP, it.toDouble()) } ?: stringResource(R.string.month_no_value)
        track.area == HealthArea.HEART -> numberText(HealthNumbers.RESTING_HR, day.heart!!.toDouble())
        track.area == HealthArea.RECOVERY -> stringResource(R.string.month_said_recovery, day.recovery!!)
        track.area == HealthArea.MOVEMENT -> stringResource(R.string.month_said_active, day.active ?: 0)
        track.area == HealthArea.PRESSURE -> externalText(PRESSURE, day.systolic!!.toDouble(), day.diastolic!!.toDouble())
        else -> numberText(HealthNumbers.WEIGHT, day.weight!!)
    }
    return "${dayName(day.date)}\u00A0· $value"
}

/** The chosen day in words: all that was measured, each number with its name, and the usual beside what is out of it. */
@Composable
private fun told(day: MonthDay): String {
    val zone = ZoneId.systemDefault()
    @Composable
    fun clock(minutes: Int) = timeOfDay(day.date.atStartOfDay(zone).toEpochSecond() + minutes * 60L, zone)
    val lines = mutableListOf<String>()
    if (day.bed != null && day.wake != null) lines += stringResource(R.string.month_said_night, clock(day.bed), clock(day.wake))
    day.slept?.let {
        val slept = numberText(HealthNumbers.SLEEP, it.toDouble())
        lines += stringResource(if (day.sleepOff) R.string.month_said_slept_off else R.string.month_said_slept, slept)
    }
    day.heart?.let {
        val usual = day.heartUsual
        lines += if (day.heartOff && usual != null) stringResource(R.string.month_said_heart_off, it, usual.first, usual.last) else stringResource(R.string.month_said_heart, it)
    }
    day.recovery?.let {
        val usual = day.recoveryUsual
        lines += if (day.recoveryOff && usual != null) stringResource(R.string.month_said_recovery_off, it, usual.first, usual.last) else stringResource(R.string.month_said_recovery, it)
    }
    day.active?.let { lines += stringResource(R.string.month_said_active, it) }
    if (day.strength) lines += stringResource(R.string.month_said_strength)
    if (day.systolic != null && day.diastolic != null) lines += externalText(PRESSURE, day.systolic.toDouble(), day.diastolic.toDouble())
    day.weight?.let { lines += numberText(HealthNumbers.WEIGHT, it) }
    return if (lines.isEmpty()) stringResource(R.string.month_said_nothing) else lines.joinToString("\u00A0· ")
}

/** Each night a bar from lying down to getting up, on one clock for all of them, with a dashed line at midnight. */
private fun DrawScope.nights(days: List<MonthDay>, ink: Inks) {
    val step = size.width / days.size
    val top = minOf(days.mapNotNull { it.bed }.minOrNull() ?: 0, 0) - 15
    val foot = maxOf(days.mapNotNull { it.wake }.maxOrNull() ?: 480, 360) + 15
    fun y(minutes: Int) = (minutes - top) * size.height / (foot - top)
    dashed(y(0), ink)
    days.forEachIndexed { i, d ->
        if (d.bed == null || d.wake == null) return@forEachIndexed
        drawRect(if (d.sleepOff) ink.off else ink.sleep, Offset((i + 0.18f) * step, y(d.bed)), Size(step * 0.64f, (y(d.wake) - y(d.bed)).coerceAtLeast(2f)))
    }
}

/** A value of each day as a square at the end of a stem from the middle of what was usual that day, with the usual behind it. */
private fun DrawScope.stems(days: List<MonthDay>, ink: Inks, of: (MonthDay) -> Int?, usual: (MonthDay) -> IntRange?, off: (MonthDay) -> Boolean) {
    val step = size.width / days.size
    val values = days.mapNotNull(of) + days.mapNotNull(usual).flatMap { listOf(it.first, it.last) }
    val low = values.min() - 1
    val high = values.max() + 1
    val dot = 5.dp.toPx()
    fun y(value: Float) = dot / 2 + (high - value) * (size.height - dot) / (high - low)
    val middle = days.mapNotNull(of).average().toFloat()
    days.forEachIndexed { i, d ->
        val range = usual(d)
        if (range != null) drawRect(ink.faint, Offset(i * step, y(range.last.toFloat())), Size(step, y(range.first.toFloat()) - y(range.last.toFloat())))
        val value = of(d) ?: return@forEachIndexed
        val colour = if (off(d)) ink.off else ink.plain
        val x = (i + 0.5f) * step
        val from = range?.let { (it.first + it.last) / 2f } ?: middle
        drawLine(colour, Offset(x, y(from)), Offset(x, y(value.toFloat())), 1.5.dp.toPx())
        drawRect(colour, Offset(x - dot / 2, y(value.toFloat()) - dot / 2), Size(dot, dot))
    }
}

/** Active minutes as bars from the foot, and a square under the day of a strength workout. */
private fun DrawScope.bars(days: List<MonthDay>, ink: Inks) {
    val step = size.width / days.size
    val mark = 5.dp.toPx()
    val foot = size.height - mark * 2
    val most = (days.mapNotNull { it.active }.maxOrNull() ?: 0).coerceAtLeast(1)
    drawLine(ink.faint, Offset(0f, foot), Offset(size.width, foot), 1.dp.toPx())
    days.forEachIndexed { i, d ->
        val height = (d.active ?: 0) * foot / most
        drawRect(ink.move, Offset((i + 0.18f) * step, foot - height), Size(step * 0.64f, height))
        if (d.strength) drawRect(ink.plain, Offset((i + 0.5f) * step - mark / 2, foot + mark / 2), Size(mark, mark))
    }
}

/** A line from the low to the high number of each day measured, against the two limits of a pressure taken at home. */
private fun DrawScope.pressures(days: List<MonthDay>, ink: Inks) {
    val step = size.width / days.size
    val values = days.flatMap { listOfNotNull(it.systolic, it.diastolic) } + HomePressure.SYSTOLIC_LIMIT + HomePressure.DIASTOLIC_LIMIT
    val low = values.min() - 5
    val high = values.max() + 5
    fun y(value: Int) = (high - value) * size.height / (high - low)
    dashed(y(HomePressure.SYSTOLIC_LIMIT), ink)
    dashed(y(HomePressure.DIASTOLIC_LIMIT), ink)
    days.forEachIndexed { i, d ->
        if (d.systolic == null || d.diastolic == null) return@forEachIndexed
        val x = (i + 0.5f) * step
        val colour = if (d.pressureAlarm) ink.off else ink.plain
        drawLine(colour, Offset(x, y(d.systolic)), Offset(x, y(d.diastolic)), 2.dp.toPx())
        listOf(d.systolic, d.diastolic).forEach { drawLine(colour, Offset(x - step * 0.3f, y(it)), Offset(x + step * 0.3f, y(it)), 2.dp.toPx()) }
    }
}

/** The weighings joined by a line, on a scale of at least two kilos, or a hundred grams would look like a cliff. */
private fun DrawScope.weights(days: List<MonthDay>, ink: Inks) {
    val step = size.width / days.size
    val values = days.mapNotNull { it.weight }
    val middle = (values.max() + values.min()) / 2
    val span = maxOf(values.max() - values.min(), 2.0)
    val dot = 6.dp.toPx()
    fun y(value: Double) = (size.height / 2 - (value - middle) / span * (size.height - dot)).toFloat()
    val points = days.mapIndexedNotNull { i, d -> d.weight?.let { Offset((i + 0.5f) * step, y(it)) } }
    points.zipWithNext { a, b -> drawLine(ink.plain.copy(alpha = 0.6f), a, b, 1.dp.toPx()) }
    points.forEach { drawRect(ink.plain, Offset(it.x - dot / 2, it.y - dot / 2), Size(dot, dot)) }
}

private fun DrawScope.dashed(y: Float, ink: Inks) =
    drawLine(ink.plain.copy(alpha = 0.35f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
