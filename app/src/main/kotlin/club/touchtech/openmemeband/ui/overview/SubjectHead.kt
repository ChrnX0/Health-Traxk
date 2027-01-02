package club.touchtech.openmemeband.ui.overview

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.overview.AreaView
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.NumberView
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.SubjectLook
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.insideText
import club.touchtech.openmemeband.ui.workouts.timeOfDay
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** What the top of a subject says: what the number is of, the number, and a sentence with what it means. [fill] is how far the object beside it goes, 0 to 1. */
internal class Head(val about: String, val figure: String?, val sentence: String, val fill: Float, val beats: Int? = null, val firstOnly: Boolean = false)

/** The days of the month on which something has a usual to be held against, and those on which all of it was within. */
private fun usualDays(month: List<MonthDay>): Pair<Int, Int> {
    val known = month.filter { it.slept != null && it.sleepUsual != null || it.heart != null && it.heartUsual != null || it.recovery != null && it.recoveryUsual != null }
    return known.count { !it.off } to known.size
}

internal fun AreaView.number(key: String): NumberView? = numbers.firstOrNull { it.kind.key == key }

private inline fun <reified T : Standing> Overview.standing(): T? = standings.firstNotNullOfOrNull { it as? T }

/** What [subject] says of the four weeks as a whole. */
@Composable
internal fun monthHead(subject: Subject, overview: Overview, month: List<MonthDay>): Head {
    val view = overview.areas.firstOrNull { it.area == subject.area }
    val resting = overview.areas.firstNotNullOfOrNull { it.number("resting_hr")?.value }?.roundToInt() ?: month.mapNotNull { it.heart }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
    val period = stringResource(R.string.ov_period)
    return when (subject) {
        Subject.MONTH -> {
            val (within, known) = usualDays(month)
            val said = stringResource(R.string.month_sentence, headline(overview))
            if (known == 0) Head(period, counted(R.plurals.count_days, month.count(subject::has)), said, 0.5f)
            else Head(period, stringResource(R.string.month_within, within, counted(R.plurals.count_days, known)), stringResource(R.string.month_within_said, said), within / known.toFloat(), firstOnly = true)
        }
        Subject.SLEEP -> {
            val mean = view?.number("sleep")?.value ?: month.mapNotNull { it.slept }.takeIf { it.isNotEmpty() }?.average()
            val usual = month.lastOrNull { it.sleepUsual != null }?.sleepUsual
            val said = usual?.let { usualSaid(length(it.first), length(it.last), counted(R.plurals.count_nights, month.count(subject::off)).takeIf { month.any(subject::off) }) }
            Head(stringResource(R.string.month_a_night), mean?.let { length(it.roundToInt()) }, said ?: stringResource(R.string.ov_head_learning) + ".", asleep(mean))
        }
        Subject.HEART -> {
            val usual = month.lastOrNull { it.heartUsual != null }?.heartUsual
            val said = usual?.let { usualSaid("${it.first}", "${it.last}", counted(R.plurals.count_days, month.count(subject::off)).takeIf { month.any(subject::off) }) }
            Head(stringResource(R.string.month_at_rest), resting?.let { numberText(HealthNumbers.RESTING_HR, it.toDouble()) }, said ?: stringResource(R.string.ov_head_learning) + ".", 1f, resting)
        }
        Subject.MOVEMENT -> {
            val points = overview.standing<Standing.Activity>()?.points
            // Without enough weeks to tell a usual one: what the last days had, and of how many of them that is known.
            val seen = month.takeLast(7).mapNotNull { it.active }
            when {
                points != null -> Head(stringResource(R.string.month_a_week), numberText(ACTIVE, points.toDouble()), stringResource(R.string.month_active_said), points / WEEK_GOAL)
                seen.isEmpty() -> Head(stringResource(R.string.month_these_seven), null, stringResource(R.string.month_active_none), 0f)
                else -> Head(
                    stringResource(R.string.month_these_seven), numberText(ACTIVE, seen.sum().toDouble()),
                    listOfNotNull(partly(seen.size, 7), stringResource(R.string.month_active_said)).joinToString(" "), seen.sum() / WEEK_GOAL,
                )
            }
        }
        Subject.PRESSURE -> {
            val standing = overview.standing<Standing.Pressure>()
            val all = standing?.period?.all
            if (all == null) dayHead(subject, month, subject.first(month), resting)
            else Head(
                stringResource(R.string.month_at_home, counted(R.plurals.count_measured, all.readings)), pressure(all.systolic, all.diastolic),
                stringResource(if (!standing.period.enough) R.string.month_pressure_few else if (all.high) R.string.month_pressure_above else R.string.month_pressure_below), vessel(all.systolic.toDouble()), resting,
            )
        }
        Subject.WEIGHT -> {
            val weight = view?.number("weight")
            val change = weight?.change
            val last = dayHead(subject, month, subject.first(month), resting)
            // The newest of all: who weighs more than once a day has one of them in the drawing.
            val newest = weight?.newest
            val about = newest?.let { dayName(LocalDate.ofEpochDay(it.day)) } ?: last.about
            val figure = weight?.figure() ?: last.figure
            if (change == null) Head(about, figure, last.sentence, last.fill) else Head(about, figure, (if (change.told) listOf(changedBy(change)) else changeSentences(change)).joinToString(" "), last.fill)
        }
    }
}

/** What [subject] says of one day. */
@Composable
internal fun dayHead(subject: Subject, month: List<MonthDay>, i: Int, resting: Int?): Head {
    val day = month[i]
    val name = dayName(day.date)
    if (!subject.has(day)) return Head(name, null, stringResource(R.string.month_no_day), 0f)
    return when (subject) {
        Subject.MONTH -> {
            val score = day.recovery
            val usual = day.recoveryUsual
            val said = if (score != null && usual != null) place(score, usual, "${usual.first}", "${usual.last}") else null
            val what = listOfNotNull(
                stringResource(R.string.month_out_sleep).takeIf { day.sleepOff }, stringResource(R.string.month_out_heart).takeIf { day.heartOff },
            )
            val off = if (what.isEmpty()) null else stringResource(R.string.month_out, listed(what))
            Head(
                name, score?.let { stringResource(R.string.month_of_hundred, it) },
                listOfNotNull(said?.let { stringResource(R.string.month_recovery_said, it.insideText()) } ?: stringResource(R.string.month_no_score), off).joinToString(" "),
                (score ?: 50) / 100f, firstOnly = true,
            )
        }
        Subject.SLEEP -> {
            val slept = day.slept ?: (day.wake!! - day.bed!!)
            val zone = ZoneId.systemDefault()
            val start = day.date.atStartOfDay(zone).toEpochSecond()
            val hours = stringResource(R.string.month_from_to, timeOfDay(start + day.bed!! * 60L, zone), timeOfDay(start + day.wake!! * 60L, zone))
            val usual = day.sleepUsual?.let { place(slept, it, length(it.first), length(it.last)) }
            Head(name, length(slept), listOfNotNull(hours, usual).joinToString(" "), asleep(slept.toDouble()))
        }
        Subject.HEART -> {
            val rate = day.heart!!
            val usual = day.heartUsual?.let { place(rate, it, "${it.first}", "${it.last}") }
            Head(name, numberText(HealthNumbers.RESTING_HR, rate.toDouble()), usual ?: stringResource(R.string.ov_head_learning) + ".", 1f, rate)
        }
        Subject.MOVEMENT -> {
            // The days before the first one drawn aren't known here, so the earliest say nothing of a week.
            val days = if (i < 6) emptyList() else (i - 6..i).mapNotNull { month[it].active }
            val week = days.sum()
            val said = if (days.isEmpty()) stringResource(R.string.month_active_said) else listOfNotNull(stringResource(R.string.month_until, numberText(ACTIVE, week.toDouble())), partly(days.size, 7)).joinToString(" ")
            val strength = stringResource(R.string.month_strength).takeIf { day.strength }
            Head(name, day.active?.let { numberText(ACTIVE, it.toDouble()) }, listOfNotNull(said, strength).joinToString(" "), week / WEEK_GOAL)
        }
        Subject.PRESSURE -> {
            Head(
                stringResource(R.string.month_mmhg, name), pressure(day.systolic!!, day.diastolic!!),
                stringResource(if (day.pressureAlarm) R.string.month_pressure_alarm else R.string.month_pressure_day),
                vessel(day.systolic.toDouble()), day.heart ?: resting,
            )
        }
        Subject.WEIGHT -> {
            // One weighing taken from another is mostly water. Whether the weight changed is said of the four weeks, by the one account of the scale.
            val said = stringResource(if (i == month.indexOfFirst(subject::has)) R.string.month_weight_first else R.string.month_weight_day)
            val all = month.mapNotNull { it.weight }
            val span = maxOf(all.max() - all.min(), 2.0)
            Head(name, numberText(HealthNumbers.WEIGHT, day.weight!!), said, (0.5 + (day.weight!! - (all.max() + all.min()) / 2) / span).toFloat())
        }
    }
}

/** What is recommended in a week, which closes the ring. */
private const val WEEK_GOAL = 150f
private const val NIGHT_GOAL = 8 * 60.0

private fun asleep(minutes: Double?): Float = ((minutes ?: 0.0) / NIGHT_GOAL).toFloat()

/** How wide the vessel opens: closed at 80, all the way at 180. */
private fun vessel(systolic: Double): Float = ((systolic - 80) / 100).toFloat()

/** Without its unit, which stands over it: beside the two numbers there is no room for that. */
private fun pressure(systolic: Int, diastolic: Int) = "$systolic/$diastolic"

/** Says so where only [known] of [all] days were measured. */
@Composable
private fun partly(known: Int, all: Int): String? = if (known >= all) null else stringResource(R.string.month_partly, counted(R.plurals.count_days, known))

@Composable
private fun length(minutes: Int): String = numberText(HealthNumbers.SLEEP, minutes.toDouble())

@Composable
private fun usualSaid(low: String, high: String, out: String?): String =
    stringResource(R.string.month_usual, range(low, high)) + " " + if (out == null) stringResource(R.string.month_usual_all) else stringResource(R.string.month_usual_out, out)

@Composable
private fun place(value: Int, usual: IntRange, low: String, high: String): String =
    stringResource(if (value < usual.first) R.string.month_below else if (value > usual.last) R.string.month_above else R.string.month_inside, range(low, high))

/** From [low] to [high], in one line where both are short. */
@Composable
private fun range(low: String, high: String): String = stringResource(if (low.length + high.length <= 8) R.string.month_range else R.string.month_range_long, low, high)

/** [text] with its digits large and the rest as small words, or all but the first number small. */
private fun inParts(text: String, firstOnly: Boolean): AnnotatedString = buildAnnotatedString {
    fun large(c: Char) = c.isDigit() || c in "/.,:"
    val cut = if (firstOnly) text.indexOfFirst { !large(it) }.let { if (it < 0) text.length else it } else text.length
    var i = 0
    while (i < text.length) {
        val big = i < cut && large(text[i])
        var end = i
        while (end < text.length && (end < cut && large(text[end])) == big) end++
        if (big) {
            append(text, i, end - 1)
            // The digits stand close together, and a word isn't one of them.
            withStyle(SpanStyle(letterSpacing = 0.03.em)) { append(text, end - 1, end) }
        } else withStyle(SpanStyle(fontSize = 0.4.em, letterSpacing = 0.em)) { append(text, i, end) }
        i = end
    }
}

/** [text] in one line, as large as there is room for it. */
@Composable
private fun Figure(text: AnnotatedString, ink: Color) = BoxWithConstraints {
    val measurer = rememberTextMeasurer()
    val styles = listOf(Omb.text.figurePage, Omb.text.figureXXL, Omb.text.figureXL, Omb.text.figureL, Omb.text.figureM)
    val style = styles.firstOrNull { measurer.measure(text, it, softWrap = false, maxLines = 1).size.width <= constraints.maxWidth } ?: styles.last()
    WholeText(text, style, ink)
}

/** The names of the subjects, side by side: the one in sight leads, and they go along with the finger. */
@Composable
internal fun SubjectNames(stage: Stage, look: SubjectLook) {
    val scroll = rememberScrollState()
    val lefts = remember(stage.subjects) { List(stage.subjects.size) { mutableIntStateOf(0) } }
    LaunchedEffect(stage, scroll) {
        snapshotFlow {
            val page = stage.page.value.coerceIn(0f, stage.subjects.lastIndex.toFloat())
            val a = floor(page).toInt()
            val b = minOf(a + 1, stage.subjects.lastIndex)
            lefts[a].intValue + (lefts[b].intValue - lefts[a].intValue) * (page - a) to scroll.maxValue
        }.collect { (to, _) -> scroll.scrollTo(to.roundToInt()) }
    }
    Row(
        // To both edges of the screen, where the names come from and go to.
        Modifier.layout { names, constraints ->
            val edge = EDGE.roundToPx()
            val laid = names.measure(constraints.copy(minWidth = constraints.maxWidth + 2 * edge, maxWidth = constraints.maxWidth + 2 * edge))
            layout(constraints.maxWidth, laid.height) { laid.place(-edge, 0) }
        }.horizontalScroll(scroll, enabled = false).padding(horizontal = EDGE + 4.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        stage.subjects.forEachIndexed { i, subject ->
            val on = stage.at == i
            Box(
                Modifier
                    .onPlaced { lefts[i].intValue = it.positionInParent().x.roundToInt() }
                    .graphicsLayer { alpha = 1f - 0.5f * abs(stage.page.value - i).coerceIn(0f, 1f) }
                    .selectable(on, interactionSource = null, indication = null, role = Role.Tab) { stage.go(subject) }
                    .heightIn(min = 48.dp)
                    .then(if (on) Modifier.semantics { heading() } else Modifier),
                contentAlignment = Alignment.CenterStart,
            ) { WholeText(stringResource(subject.title), Omb.text.screenTitle, look.ink) }
        }
    }
}

/** What the page keeps free at its sides. */
internal val EDGE = 16.dp

/** The tops of all subjects, one over the other, as high as the highest of them, so that nothing under them moves from subject to subject or from day to day. */
@Composable
internal fun Heads(stage: Stage, looks: List<SubjectLook>, heads: List<Head>, now: Head, onPlay: () -> Unit) {
    val most = remember { mutableStateOf(0 to 0) }
    Layout(
        {
            stage.subjects.forEachIndexed { i, subject ->
                val on = stage.at == i
                Box(
                    Modifier
                        .graphicsLayer {
                            val away = i - stage.page.value
                            alpha = (1f - abs(away) * 1.7f).coerceIn(0f, 1f)
                            if (!stage.still) translationX = away * size.width * 0.72f
                        }
                        .then(if (on) Modifier else Modifier.clearAndSetSemantics {}),
                ) { HeadView(subject, if (on) now else heads[i], looks[i], on, onPlay) }
            }
        },
        Modifier.fillMaxWidth(),
    ) { parts, constraints ->
        val laid = parts.map { it.measure(constraints.copy(minHeight = 0)) }
        val (width, before) = most.value
        val high = maxOf(laid.maxOf { it.height }, if (width == constraints.maxWidth) before else 0)
        if (most.value != constraints.maxWidth to high) most.value = constraints.maxWidth to high
        layout(constraints.maxWidth, high) { laid.forEachIndexed { i, it -> if (abs(i - stage.at) <= 1) it.place(0, 0) } }
    }
}

@Composable
private fun HeadView(subject: Subject, head: Head, look: SubjectLook, on: Boolean, onPlay: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f).saidAsOne(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                WholeText(head.about, Omb.text.note, look.ink)
                if (head.figure != null) Figure(inParts(head.figure, head.firstOnly), look.strong)
                else WholeText(stringResource(R.string.month_no_value), Omb.text.hero, look.ink)
            }
            LivingObject(subject, head, look, on, onPlay)
        }
        WholeText(head.sentence, Omb.text.lead, look.ink)
    }
}
