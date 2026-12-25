package club.touchtech.openmemeband.ui.today

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.AlertEpisode
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.FoldGroup
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType

/** What the band noticed by itself, as each metric's pages tell it; [how] is what it takes for the band to keep one. */
internal enum class Occurrences(val kinds: Set<BandAlertKind>, @StringRes val title: Int, @DrawableRes val icon: Int, vararg val how: Int) {
    RHYTHM(
        setOf(BandAlertKind.IRREGULAR_RHYTHM), R.string.occ_rhythm, R.drawable.ic_monitor_heart,
        R.string.occ_rhythm_how_check, R.string.occ_rhythm_how_false, R.string.occ_rhythm_how_none,
    ),
    PULSE(
        setOf(BandAlertKind.HIGH_HEART_RATE, BandAlertKind.LOW_HEART_RATE), R.string.occ_beyond, R.drawable.ic_favorite,
        R.string.occ_how_on, R.string.occ_how_pulse, R.string.occ_how_joined,
    ),
    OXYGEN(setOf(BandAlertKind.LOW_SPO2), R.string.occ_beyond, R.drawable.ic_water_drop, R.string.occ_how_on, R.string.occ_how_spo2, R.string.occ_how_joined),
    STRESS(
        setOf(BandAlertKind.HIGH_STRESS), R.string.occ_beyond, R.drawable.ic_self_improvement,
        R.string.occ_how_on, R.string.occ_how_stress, R.string.occ_how_joined,
    ),
    ;

    fun of(episodes: List<AlertEpisode>): List<AlertEpisode> = episodes.filter { it.kind in kinds }
}

/** Up to here every line is in sight. More take one line until it is opened. */
private const val FEW = 5

private class OccurrenceLine(val title: String, val sub: String?, val figure: String?, val onClick: (() -> Unit)? = null)

/** What the band noticed on a day, a line each. Nothing on a day without any. */
internal fun LazyListScope.occurrences(what: Occurrences, day: List<AlertEpisode>) {
    val episodes = what.of(day)
    if (episodes.isEmpty()) return
    item(key = "occurrences-$what") {
        val words = rememberOccurrenceWords()
        val lines = episodes.map { e ->
            if (what == Occurrences.RHYTHM) {
                OccurrenceLine(if (e.end > e.start) words.hours(e) else stringResource(R.string.occ_at, words.hours(e)), null, lasted(listOf(e)))
            } else {
                OccurrenceLine(words.kind(e.kind), words.hoursAndLimit(e), words.furthest(listOf(e)))
            }
        }
        OccurrenceList(what, lines, counted(R.plurals.alerts_rules_times, episodes.size), marked = true)
    }
}

/** What the band noticed in a week or a month: a line for each day and kind, which opens the day. */
internal fun LazyListScope.occurrences(what: Occurrences, x: PeriodContext) {
    val days = x.past.flatMap { d -> what.of(d.alerts).groupBy { it.kind }.toSortedMap().values.map { d.date to it } }
    if (days.isEmpty()) return
    item(key = "occurrences-$what") {
        val words = rememberOccurrenceWords()
        val times = days.sumOf { it.second.size }
        val lines = days.map { (date, episodes) ->
            val kind = episodes.first().kind
            val hours = words.hoursOrTimes(episodes)
            if (what == Occurrences.RHYTHM) {
                OccurrenceLine(dayName(date), hours, lasted(episodes)) { x.openDay(date) }
            } else {
                OccurrenceLine(dayName(date), stringResource(R.string.today_sub, words.kind(kind), hours), words.furthest(episodes)) { x.openDay(date) }
            }
        }
        val onDays = counted(R.plurals.count_days, days.distinctBy { it.first }.size)
        OccurrenceList(what, lines, stringResource(R.string.occ_times_in_days, counted(R.plurals.alerts_rules_times, times), onDays), marked = false)
    }
}

/** The line of Hoje on a day with an irregular rhythm. The page it opens has the rest: how long each took, and what it isn't. */
@Composable
internal fun RhythmRow(episodes: List<AlertEpisode>, onOpen: () -> Unit) {
    val c = Omb.colors
    RowGroup {
        row {
            NavRow(
                stringResource(R.string.occ_rhythm), rememberOccurrenceWords().hoursOrTimes(episodes), Occurrences.RHYTHM.icon,
                iconContainer = c.roseContainer, iconContent = c.onRoseContainer, onClick = onOpen,
            )
        }
    }
}

/** When it was, or how many times if more than one. */
@Composable
private fun OccurrenceWords.hoursOrTimes(episodes: List<AlertEpisode>): String =
    episodes.singleOrNull()?.let(::hours) ?: counted(R.plurals.alerts_rules_times, episodes.size)

@Composable
private fun OccurrenceList(what: Occurrences, lines: List<OccurrenceLine>, count: String, marked: Boolean) {
    val title = stringResource(what.title)
    val notes = what.how.map { stringResource(it) }.toTypedArray()
    val c = Omb.colors
    val list = @Composable {
        RowGroup {
            lines.forEach { line ->
                row {
                    val mark: (@Composable () -> Unit)? = if (marked) ({ Disc(what.icon, c.roseContainer, c.onRoseContainer) }) else null
                    if (line.figure == null) {
                        ListRow(line.title, line.sub, onClick = line.onClick, leading = mark)
                    } else {
                        FigureRow(line.title, line.sub, line.figure, OmbType.figureM.copy(fontSize = 18.sp), onClick = line.onClick, leading = mark)
                    }
                }
            }
            row { Box(Modifier.padding(horizontal = 16.dp)) { Explain(*notes) } }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (lines.size <= FEW) {
            SectionTitle(title)
            list()
        } else {
            var open by rememberSaveable { mutableStateOf(false) }
            FoldGroup(title, count, what.icon, open, { open = !open }, c.roseContainer, c.onRoseContainer) { list() }
        }
        // In sight even while the lines are not: nobody should have to look for it.
        if (what == Occurrences.RHYTHM) Footnote(stringResource(R.string.occ_rhythm_note))
    }
}

/** How long [episodes] took together; null when the band didn't tell when any ended. */
private fun lasted(episodes: List<AlertEpisode>): String? = episodes.sumOf { it.end - it.start }.takeIf { it > 0 }?.let { formatMinutes(((it + 59) / 60).toInt()) }
