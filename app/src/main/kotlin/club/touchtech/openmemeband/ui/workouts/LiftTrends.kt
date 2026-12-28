package club.touchtech.openmemeband.ui.workouts

import android.icu.text.ListFormatter
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.LiftTrend
import club.touchtech.openmemeband.protocol.activity.LiftTrend.Change
import club.touchtech.openmemeband.protocol.activity.LiftTrend.Stretch
import club.touchtech.openmemeband.protocol.activity.StrengthRecords
import club.touchtech.openmemeband.protocol.activity.StrengthRecords.Exercise
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.monthName
import club.touchtech.openmemeband.ui.today.rangeText
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.time.Instant
import java.time.LocalDate
import kotlin.math.abs

/** An [exercise] and how much more is lifted in it than before: no [trend] when it wasn't done in the last weeks. */
internal data class Lifted(val exercise: Exercise, val trend: LiftTrend?) {
    /** How it went over the last weeks; null while there are too few sessions to tell. */
    val change: Change? get() = trend?.weeks?.change
}

/** The exercises written down, or only the one called [name], each held against before; null until they are known. */
@Composable
internal fun rememberLifted(name: String? = null): List<Lifted>? {
    val today = currentDate()
    val zone = currentZone()
    return rememberStrengthLog(name, today, zone) { sessions ->
        StrengthRecords.of(sessions).filter { name == null || it.isCalled(name) }.map { Lifted(it, LiftTrend.of(it.days, today, zone)) }
    }
}

/** Whether there is anything to compare already, in the last weeks or in the year. */
internal val LiftTrend.tells: Boolean get() = weeks.change != null || year != null

/** How much more is lifted than before: over the last weeks and, from half a year on, over the year. Only for a [trend] that [tells]. */
@Composable
internal fun LiftTrendCard(trend: LiftTrend) = Card {
    val loaded = trend.loaded
    val year = trend.year
    CardHead(stringResource(R.string.gain_title), null, R.drawable.ic_history, Omb.colors.move)
    Note(stringResource(if (loaded) R.string.gain_about else R.string.gain_about_body))
    Compared(stringResource(R.string.gain_weeks, LiftTrend.WEEKS), trend.weeks, loaded) { dateRange(day(it.from), day(it.to)) }
    if (year != null) {
        Compared(stringResource(R.string.gain_since, monthName(day(year.from), inside = true)), year, loaded) { stringResource(R.string.gain_ends, LiftTrend.END_WEEKS) }
    }
    Explain(
        *listOfNotNull(
            R.string.gain_how_set.takeIf { loaded },
            if (loaded) R.string.gain_how_range else R.string.gain_how_range_body,
            R.string.gain_how_light,
            R.string.gain_how_year.takeIf { year != null },
            if (loaded) R.string.gain_how_limits else R.string.gain_how_limits_body,
            if (loaded) R.string.gain_how_tested else R.string.gain_how_tested_body,
        ).map { stringResource(it) }.toTypedArray(),
    )
}

/** What a [stretch] came to, and what [held] says was held against what. Nothing while there are too few sessions in it. */
@Composable
private fun Compared(label: String, stretch: Stretch, loaded: Boolean, held: @Composable (Stretch) -> String) {
    val change = stretch.change ?: return
    Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = Omb.text.tileLabel, color = Omb.colors.textSecondary)
        WholeText(told(change, loaded), style = Omb.text.figureM, color = Omb.colors.text)
        if (!change.more && !change.less && change != SAME) Note(stringResource(R.string.gain_between, inside(change.low, loaded), inside(change.high, loaded)))
        Note("${held(stretch)}\u00A0· ${counted(R.plurals.lift_sessions, stretch.sessions)}")
        if (stretch.light > 0) Note(counted(R.plurals.gain_light, stretch.light))
    }
}

/** Which [exercises] went up over the last weeks, which went down and which did neither. Only for when there is a change to tell in one of them. */
@Composable
internal fun LiftTrendsCard(exercises: List<Lifted>) = Card {
    val told = exercises.mapNotNull { e -> e.trend?.let { t -> t.weeks.change?.let { Went(e.exercise.name, it, t.loaded) } } }
    val lacking = exercises.count { it.trend != null && it.change == null }
    CardHead(stringResource(R.string.gain_title), null, R.drawable.ic_history, Omb.colors.move)
    Note(stringResource(R.string.gain_list_about, LiftTrend.WEEKS))
    Group(R.string.gain_up, told.filter { it.change.more }.sortedWith(BY_SIZE)) { all -> all.forEach { HowMuch(it) } }
    Group(R.string.gain_down, told.filter { it.change.less }.sortedWith(BY_SIZE)) { all -> all.forEach { HowMuch(it) } }
    Group(R.string.gain_none, told.filter { !it.change.more && !it.change.less }) { all ->
        WholeText(ListFormatter.getInstance(uiLocale()).format(all.map { it.name }), style = Omb.text.body, color = Omb.colors.text)
    }
    if (lacking > 0) Note(counted(R.plurals.gain_lacking, lacking))
    Explain(stringResource(R.string.gain_list_how), stringResource(R.string.gain_list_chance))
}

private class Went(val name: String, val change: Change, val loaded: Boolean)

/** The greatest change first. Repetitions can't be held against a load, so they come after. */
private val BY_SIZE = compareBy<Went>({ !it.loaded }, { -abs(it.change.low + it.change.high) })

/** The exercises that went the same way, under the name of it. Nothing when there are none. */
@Composable
private fun Group(@StringRes title: Int, those: List<Went>, content: @Composable (List<Went>) -> Unit) {
    if (those.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(title), Modifier.semantics { heading() }, style = Omb.text.tileLabel, color = Omb.colors.textSecondary)
        content(those)
    }
}

/** The name of an exercise and how much more, or less, is lifted in it: which of the two, the title over it says. */
@Composable
private fun HowMuch(e: Went) = BothEnds(
    Modifier.saidAsOne(),
    { WholeText(e.name, style = Omb.text.body, color = Omb.colors.text) },
    { WholeText(size(e.change, e.loaded), style = Omb.text.figureS, color = Omb.colors.text) },
)

/** What an exercise still lacks to be held against before; null when it [tells] already. */
@Composable
internal fun LiftTrend.lacks(): String? = when {
    tells -> null
    weeks.sessions < LiftTrend.MIN_SESSIONS -> counted(R.plurals.gain_missing, LiftTrend.MIN_SESSIONS - weeks.sessions)
    else -> stringResource(R.string.gain_span, LiftTrend.MIN_DAYS / 7)
}

// ---------------------------------------------------------------- Words

/** "4% to 14% more", "2 to 5 reps fewer", or that there is no clear change. */
@Composable
private fun told(change: Change, loaded: Boolean): String = when {
    change.more -> stringResource(R.string.gain_more, size(change, loaded))
    change.less -> stringResource(less(loaded), size(change, loaded))
    change == SAME -> stringResource(R.string.gain_same)
    else -> stringResource(R.string.gain_none)
}

/** One end of a range that has zero in it: "3% less", "the same", "4% more". */
@Composable
private fun inside(end: Int, loaded: Boolean): String = when {
    end > 0 -> stringResource(R.string.gain_more, amounts(end, end, loaded))
    end < 0 -> stringResource(less(loaded), amounts(-end, -end, loaded))
    else -> stringResource(R.string.gain_as_much)
}

/** How much it is of a [change] to one side, from the least to the most. */
@Composable
private fun size(change: Change, loaded: Boolean) = if (change.more) amounts(change.low, change.high, loaded) else amounts(-change.high, -change.low, loaded)

/** "4% to 14%", "2 to 5 reps". */
@Composable
private fun amounts(first: Int, last: Int, loaded: Boolean): String {
    val end = if (loaded) "${count(last)}%" else counted(R.plurals.lift_reps, last)
    return if (first == last) end else rangeText(if (loaded) "${count(first)}%" else count(first), end)
}

private fun less(loaded: Boolean) = if (loaded) R.string.gain_less else R.string.gain_fewer

@Composable
private fun day(session: Long): LocalDate = Instant.ofEpochSecond(session).atZone(currentZone()).toLocalDate()

/** Not a change, and not a doubt either. */
private val SAME = Change(0, 0)
