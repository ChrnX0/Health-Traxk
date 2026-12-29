package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.HeartAtPace
import club.touchtech.openmemeband.protocol.activity.HeartDrift
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.StrengthRecords
import club.touchtech.openmemeband.protocol.activity.UsualCalories
import club.touchtech.openmemeband.protocol.activity.WorkoutStory
import club.touchtech.openmemeband.ui.band.locale
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.ribbon.drawRibbon
import club.touchtech.openmemeband.ui.ribbon.ribbonColors
import club.touchtech.openmemeband.ui.theme.Omb
import java.text.NumberFormat
import java.time.ZoneId
import kotlin.math.abs

/**
 * One exercise of the strength log done during the workout, how it went the time [before] without its warm-ups, the records that it [took] from other
 * sessions, when its own [session] began, and how high the [heart] rate went in its sets.
 */
internal data class LiftedExercise(
    val name: String,
    val sets: List<StrengthLog.Entry>,
    val before: List<StrengthLog.Entry>?,
    val took: List<StrengthRecords.Kind>,
    val session: Long,
    val heart: Int?,
)

/** What opens a workout: how it compares with the user's own, its ribbon, and what it asks of the next one. */
internal data class WorkoutStoryPage(
    val story: WorkoutStory.Story,
    val ribbon: DayRibbon.Day?,
    /** The ribbon's colour is against the usual heart rate of the sport, not only this workout's middle. */
    val againstUsual: Boolean,
    val lifts: List<LiftedExercise>,
    /** When the band reckons the user is recovered (Unix s); null when it didn't say or it has passed. */
    val recoveredAt: Long?,
    /** What workouts like this one burn a minute; null with too few of them. */
    val usualCalories: UsualCalories? = null,
    /** How far the heart rate falls in this workout and in the ones like it; null with too few of them. */
    val drops: DropsAlike? = null,
    /** What the pace of a run usually asks for of the heart; null for other sports, without a resting heart rate, or with too few runs to tell. */
    val heart: HeartAtPace? = null,
    /** How far the heart rate rose from one half of a run to the other; null where that can't be told. */
    val drift: HeartDrift? = null,
    /** Where the page begins on which the sets of this workout can still be written down (Unix s); null when they are, and for one that isn't done in sets. */
    val noteAt: Long? = null,
)

private val PACES = setOf(
    WorkoutStory.Kind.FASTER_SAME_HEART, WorkoutStory.Kind.SLOWER_SAME_HEART, WorkoutStory.Kind.FASTER_HEART_FOLLOWS, WorkoutStory.Kind.SLOWER_HEART_FOLLOWS,
)

@Composable
internal fun WorkoutConclusion(page: WorkoutStoryPage, zone: ZoneId) {
    val c = Omb.colors
    val ink = c.text
    val s = page.story
    val inPace = s.kind in PACES
    val inDrop = s.kind == WorkoutStory.Kind.RECOVERED_FASTER || s.kind == WorkoutStory.Kind.RECOVERED_SLOWER

    @Composable
    fun figure(value: Int) = if (inPace) stringResource(R.string.workouts_value_pace, pace(value)) else stringResource(R.string.workouts_value_bpm, value)
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(
                when (s.kind) {
                    WorkoutStory.Kind.RECOVERED_FASTER -> R.string.wstory_recovered_faster
                    WorkoutStory.Kind.RECOVERED_SLOWER -> R.string.wstory_recovered_slower
                    WorkoutStory.Kind.FASTER_SAME_HEART -> R.string.wstory_faster
                    WorkoutStory.Kind.SLOWER_SAME_HEART -> R.string.wstory_slower
                    WorkoutStory.Kind.CALMER_SAME_PACE -> R.string.wstory_calmer
                    WorkoutStory.Kind.HARDER_SAME_PACE -> R.string.wstory_harder
                    WorkoutStory.Kind.CALMER_FOR_PACE -> R.string.wstory_calmer_for_pace
                    WorkoutStory.Kind.HARDER_FOR_PACE -> R.string.wstory_harder_for_pace
                    WorkoutStory.Kind.FASTER_HEART_FOLLOWS -> R.string.wstory_faster_follows
                    WorkoutStory.Kind.SLOWER_HEART_FOLLOWS -> R.string.wstory_slower_follows
                    WorkoutStory.Kind.HEART_HIGHER -> R.string.wstory_heart_higher
                    WorkoutStory.Kind.HEART_LOWER -> R.string.wstory_heart_lower
                    WorkoutStory.Kind.USUAL -> R.string.wstory_usual
                    WorkoutStory.Kind.TOO_FEW -> R.string.wstory_too_few
                },
            ),
            style = Omb.text.cardTitle, color = ink,
        )
        val value = s.value
        val usual = s.usual
        if (value != null && usual != null) {
            Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (inDrop) stringResource(R.string.wstory_drop, value) else figure(value), style = Omb.text.figureS, color = ink)
                // Next to a pace of its own, the usual heart rate is the one at that pace.
                val about = if (page.heart != null && !inPace && !inDrop) R.string.wstory_usual_at_pace else R.string.wstory_usual_is
                Text(stringResource(about, figure(usual), counted(R.plurals.count_workouts, s.others)), style = Omb.text.rowSub, color = c.textSecondary)
            }
        } else if (s.kind == WorkoutStory.Kind.TOO_FEW) {
            Text(stringResource(R.string.wstory_too_few_why, WorkoutStory.MIN_OTHERS, s.others), style = Omb.text.rowSub, color = c.textSecondary)
        }
        page.recoveredAt?.let {
            Text(stringResource(R.string.wstory_next, dayName(it, zone, inside = true), timeOfDay(it, zone)), style = Omb.text.rowSub, color = c.textSecondary)
        }
    }
}

/**
 * What the end of the ribbon says. The band counts a workout's length on its own and it can be some seconds off the
 * clock: the page then keeps the band's. Further apart there were pauses, and the ribbon has them.
 */
internal fun ribbonLength(span: Long, seconds: Int): Int = if (abs(span - seconds) < PAUSE_S) seconds else span.toInt()

private const val PAUSE_S = 30

@Composable
internal fun WorkoutRibbon(ribbon: DayRibbon.Day, page: WorkoutStoryPage, seconds: Int) {
    val c = Omb.colors
    val colors = ribbonColors()
    val about = stringResource(if (page.againstUsual) R.string.wstory_ribbon_usual else R.string.wstory_ribbon_own)
    val knots = page.lifts.flatMap { it.sets }.filter { it.timed && it.at in ribbon.start..ribbon.end }.map { it.at }
    val span = (ribbon.end - ribbon.start).coerceAtLeast(1L)
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).saidAsOne().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.wstory_ribbon), style = Omb.text.cardTitle, color = c.text)
        Canvas(Modifier.fillMaxWidth().height(80.dp)) {
            fun x(at: Long) = size.width * (at - ribbon.start) / span
            drawRibbon(ribbon, colors, across = true, at = ::x)
            knots.forEach { at ->
                val centre = Offset(x(at), size.height / 2)
                drawCircle(c.surfaceContainer, 7.dp.toPx(), centre)
                drawCircle(c.text, 5.dp.toPx(), centre)
            }
        }
        LabelsAlong(listOf(clock(0), clock(ribbonLength(span, seconds))), Omb.text.meta, c.textSecondary)
        val notes = listOfNotNull(
            about,
            if (knots.isEmpty()) null else stringResource(R.string.wstory_knots),
            if (span - seconds >= PAUSE_S) stringResource(R.string.wstory_ribbon_pauses) else null,
        )
        Text(notes.joinToString(" "), style = Omb.text.rowSub, color = c.textSecondary)
    }
}

/** What was lifted in the workout, by the clock of [zone]. An exercise opens its own page, and so does the session that they were noted in. */
@Composable
internal fun WorkoutLifts(lifts: List<LiftedExercise>, zone: ZoneId, onSession: (Long) -> Unit, onOpen: (String) -> Unit) {
    val c = Omb.colors
    Column(Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(vertical = 10.dp)) {
        Text(stringResource(R.string.wstory_lifts), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = Omb.text.cardTitle, color = c.text)
        lifts.forEach { lift ->
            LiftRow({ onOpen(lift.name) }) {
                val (warmUps, sets) = lift.sets.partition { it.warmUp }
                WholeText(lift.name, style = Omb.text.rowTitle, color = c.text)
                if (sets.isNotEmpty()) Text(setsText(sets), style = Omb.text.body, color = c.text)
                if (warmUps.isNotEmpty()) Text(counted(R.plurals.oneset_warm_ups, warmUps.size), style = Omb.text.rowSub, color = c.textSecondary)
                lift.heart?.let { Text(stringResource(R.string.seth_exercise, stringResource(R.string.seth_up_to, it)), style = Omb.text.rowSub, color = c.textSecondary) }
                if (lift.took.isNotEmpty()) Text(stringResource(R.string.lift_to_beat, names(lift.took)), style = Omb.text.rowSub, color = c.text)
                lift.before?.let { Text(stringResource(R.string.wstory_lift_before, setsText(it)), style = Omb.text.rowSub, color = c.textSecondary) }
            }
        }
        lifts.groupBy { it.session }.forEach { (start, done) ->
            // Without the time of a single set there is neither rest nor heart rate to see there.
            val timed = done.any { lift -> lift.sets.any { it.timed } }
            LiftRow({ onSession(start) }) {
                Text(stringResource(R.string.seth_session, timeOfDay(start, zone)), style = Omb.text.rowTitle, color = c.text)
                Text(stringResource(if (timed) R.string.seth_session_sub else R.string.later_session_sub), style = Omb.text.rowSub, color = c.textSecondary)
            }
        }
    }
}

@Composable
private fun LiftRow(onClick: () -> Unit, texts: @Composable ColumnScope.() -> Unit) {
    TextWithSide(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 6.dp),
        side = { Chevron() },
    ) { Column(content = texts) }
}

/** "8 × 40 kg · 8 × 40 kg · 6", in the order they were done. */
@Composable
internal fun setsText(sets: List<StrengthLog.Entry>): String {
    val number = NumberFormat.getNumberInstance(locale())
    return sets.sortedBy { it.at }.map { s -> s.kg?.let { stringResource(R.string.wstory_set, s.reps, number.format(it)) } ?: s.reps.toString() }.joinToString("\u00A0· ")
}
