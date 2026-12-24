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
        val clock = rememberClock()
        val lines = episodes.map { e ->
            val hours = hours(e, clock)
            if (what == Occurrences.RHYTHM) {
                OccurrenceLine(hours, null, lasted(listOf(e)))
            } else {
                OccurrenceLine(kindName(e.kind), e.limit?.let { stringResource(R.string.occ_limit, hours, value(e.kind, it)) } ?: hours, furthest(listOf(e)))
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
        val clock = rememberClock()
        val times = days.sumOf { it.second.size }
        val lines = days.map { (date, episodes) ->
            val kind = episodes.first().kind
            val hours = episodes.singleOrNull()?.let { hours(it, clock) } ?: counted(R.plurals.alerts_rules_times, episodes.size)
            if (what == Occurrences.RHYTHM) {
                OccurrenceLine(dayName(date), hours, lasted(episodes)) { x.openDay(date) }
            } else {
                OccurrenceLine(dayName(date), stringResource(R.string.today_sub, kindName(kind), hours), furthest(episodes)) { x.openDay(date) }
            }
        }
        val onDays = counted(R.plurals.count_days, days.distinctBy { it.first }.size)
        OccurrenceList(what, lines, stringResource(R.string.occ_times_in_days, counted(R.plurals.alerts_rules_times, times), onDays), marked = false)
    }
}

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

@Composable
internal fun kindName(kind: BandAlertKind): String = stringResource(
    when (kind) {
        BandAlertKind.HIGH_HEART_RATE -> R.string.occ_high_hr
        BandAlertKind.LOW_HEART_RATE -> R.string.occ_low_hr
        BandAlertKind.LOW_SPO2 -> R.string.occ_low_spo2
        BandAlertKind.HIGH_STRESS -> R.string.occ_high_stress
        BandAlertKind.IRREGULAR_RHYTHM -> R.string.occ_rhythm
    },
)

/** "14:02 – 14:42", or only when it began if the band didn't tell when it ended. */
@Composable
private fun hours(e: AlertEpisode, clock: Clock): String =
    if (e.end > e.start) stringResource(R.string.settings_time_range, clock.at(e.start), clock.at(e.end)) else clock.at(e.start)

/** "100 bpm", "90%" or the plain score of the stress. */
@Composable
private fun value(kind: BandAlertKind, value: Int): String = when (kind) {
    BandAlertKind.HIGH_HEART_RATE, BandAlertKind.LOW_HEART_RATE -> stringResource(R.string.today_bpm_value, value)
    BandAlertKind.LOW_SPO2 -> stringResource(R.string.today_percent, value)
    BandAlertKind.HIGH_STRESS, BandAlertKind.IRREGULAR_RHYTHM -> value.toString()
}

/** How far the worst of [episodes], all of one kind, went beyond the limit. */
@Composable
private fun furthest(episodes: List<AlertEpisode>): String? {
    val kind = episodes.first().kind
    val down = kind == BandAlertKind.LOW_HEART_RATE || kind == BandAlertKind.LOW_SPO2
    val most = if (down) episodes.mapNotNull { it.lowest }.minOrNull() else episodes.mapNotNull { it.highest }.maxOrNull()
    return most?.let { stringResource(if (down) R.string.occ_down_to else R.string.occ_up_to, value(kind, it)) }
}

/** How long [episodes] took together; null when the band didn't tell when any ended. */
private fun lasted(episodes: List<AlertEpisode>): String? = episodes.sumOf { it.end - it.start }.takeIf { it > 0 }?.let { formatMinutes(((it + 59) / 60).toInt()) }
