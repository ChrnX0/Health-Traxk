package club.touchtech.openmemeband.ui.discoveries

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.discovery.DiscoveryReport
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.onDays
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.health.metricName
import club.touchtech.openmemeband.ui.health.tint
import club.touchtech.openmemeband.ui.overview.about
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.shortDate
import club.touchtech.openmemeband.ui.today.startOfRange
import java.time.LocalDate

/** Nights drawn for each signal: the ones its usual range is made of. */
private const val NIGHTS_DRAWN = PersonalRange.WINDOW_DAYS

/** With fewer nights than this the drawing still spans two weeks, so three dots don't look like a whole history. */
private const val FEWEST_DRAWN = 14

private fun DiscoveryReport.Usual.position(): PersonalRange.Position? = range?.position(newest.value)

/** The answer first (what last night had out of the ordinary), then every signal with its last six weeks drawn. */
@Composable
internal fun UsualCard(report: DiscoveryReport, history: NightHistory) {
    val lastNight = report.usual.filter { it.newest.day == report.lastNight && it.range != null }
    val out = lastNight.filter { it.position() != PersonalRange.Position.WITHIN }
    val title = when {
        lastNight.isEmpty() -> stringResource(R.string.disc_usual_title)
        out.isEmpty() -> stringResource(R.string.ux_disc_all_usual)
        else -> stringResource(R.string.ux_disc_some_out, out.size, lastNight.size)
    }
    val apart = remember(report, history) { report.usual.associate { it.metric to history.apart(it.metric, it.newest.day) } }
    SettingsCard(title) {
        report.usual.forEach { SignalLine(it, history.readings[it.metric].orEmpty(), apart[it.metric].orEmpty(), old = it.newest.day != report.lastNight) }
        Explain(
            *listOfNotNull(
                stringResource(R.string.disc_usual_intro, PersonalRange.WINDOW_DAYS / 7),
                if (report.usual.any { it.range?.of != null }) stringResource(R.string.day_usual_kinds) else null,
                if (apart.values.any { it.isNotEmpty() }) stringResource(R.string.disc_usual_apart) else null,
            ).toTypedArray(),
        )
        val notes = report.usual.mapNotNull { about(it.metric.key) }
        if (notes.isNotEmpty()) Explain(*notes.map { stringResource(it) }.toTypedArray(), label = stringResource(R.string.links_what))
    }
}

/** The name the catalogue of numbers gives to a signal of the night. */
private val NightMetric.key: String
    get() = if (this == NightMetric.SLEEP_MINUTES) "sleep" else name.lowercase()

/** The nights drawn up to [day] that its range isn't made of: marked as unusual, of another device or, for the time asleep, before another kind of day. */
private fun NightHistory.apart(metric: NightMetric, day: Long): Set<Long> {
    val counted = counted(metric, day).mapTo(HashSet()) { it.day }
    return readings[metric].orEmpty().map { it.day }.filterTo(HashSet()) { it in day - NIGHTS_DRAWN + 1 until day && it !in counted }
}

/** One signal of the night on [night]'s day, for the page of its measure: the same line as in [UsualCard], with what [also] is known of that night. The reason begins with what the number is, [about] it. */
@Composable
internal fun SignalCard(name: String, metric: NightMetric, night: Reading, history: NightHistory, also: String? = null, about: String? = null) {
    val apart = remember(history, metric, night) { history.apart(metric, night.day) }
    val usual = remember(history, metric, night) { DiscoveryReport.Usual(metric, night, history.usual(metric, night.day), history.counted(metric, night.day).size) }
    DetailCard {
        SignalLine(usual, history.readings[metric].orEmpty(), apart, old = false, name = name)
        if (also != null) Text(also, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        Explain(
            *listOfNotNull(
                about,
                stringResource(R.string.disc_usual_how, PersonalRange.WINDOW_DAYS / 7),
                if (apart.isNotEmpty()) stringResource(R.string.disc_usual_apart) else null,
            ).toTypedArray(),
        )
    }
}

@Composable
private fun SignalLine(u: DiscoveryReport.Usual, readings: List<Reading>, apart: Set<Long>, old: Boolean, name: String = metricName(u.metric)) {
    val c = Omb.colors
    val range = u.range
    val value = amount(u.metric, u.newest.value)
    val state = if (range == null) {
        counted(R.plurals.day_nights_missing, PersonalRange.MIN_NIGHTS - u.nightsBefore)
    } else {
        val high = amount(u.metric, range.high)
        stringResource(
            when (range.position(u.newest.value)) {
                PersonalRange.Position.BELOW -> R.string.ux_disc_below
                PersonalRange.Position.WITHIN -> R.string.ux_disc_within
                PersonalRange.Position.ABOVE -> R.string.ux_disc_above
            },
            startOfRange(amount(u.metric, range.low), high), onDays(high, range.of),
        )
    }
    // A signal the newest night lacks shows an older one, so it carries its own date.
    val said = if (old) stringResource(R.string.disc_dated, dayText(u.newest.day), state) else state
    val outside = range != null && range.position(u.newest.value) != PersonalRange.Position.WITHIN
    val byDay = remember(readings, u.newest) { readings.filter { it.day in u.newest.day - NIGHTS_DRAWN + 1..u.newest.day }.associate { it.day to it.value } }
    // The dots say all of it themselves, one night alone has none.
    val drawn = byDay.size > 1
    val seen = if (drawn) Modifier.forTheEye() else Modifier
    Column(if (drawn) Modifier else Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TextWithSide(Modifier.fillMaxWidth(), side = { Text(value, seen, style = Omb.text.figureS, color = c.text) }) {
            Text(name, seen, style = Omb.text.rowTitle, color = c.text)
        }
        if (drawn) NightDots(u.metric, byDay, apart, u.newest, range, "$name: $value. $said", if (outside) c.energy else u.metric.tint())
        WholeText(said, style = Omb.text.rowSub, color = if (outside) c.energy else c.textSecondary, modifier = seen)
    }
}

/** One dot a night, hollow on the nights [apart] that the range isn't made of. Behind them the usual range as a band, and in full the newest night. */
@Composable
private fun NightDots(metric: NightMetric, byDay: Map<Long, Double>, apart: Set<Long>, newest: Reading, range: PersonalRange?, about: String, ink: Color) {
    val c = Omb.colors
    // A short history fills the width instead of huddling at the end of six empty weeks.
    val first = minOf(byDay.keys.min(), newest.day - FEWEST_DRAWN + 1)
    val nights = (newest.day - first + 1).toInt()
    val low = minOf(byDay.values.min(), range?.low ?: Double.MAX_VALUE)
    val high = maxOf(byDay.values.max(), range?.high ?: -Double.MAX_VALUE)
    val span = (high - low).takeIf { it > 0 } ?: 1.0
    ChartScrub(
        slots = nights,
        name = about,
        tip = { i ->
            byDay[first + i]?.let { "${dayText(first + i)}\u00A0· ${amount(metric, it)}" }
                ?.let { if (first + i in apart) stringResource(R.string.disc_usual_not_counted, it) else it }
        },
        modifier = Modifier.fillMaxWidth().height(56.dp),
        guide = c.text,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val pad = 6.dp.toPx()
            fun y(v: Double) = pad + (size.height - 2 * pad) * (1 - ((v - low) / span).toFloat())
            if (range != null) {
                val top = y(range.high)
                drawRoundRect(ink.copy(alpha = 0.12f), Offset(0f, top), Size(size.width, y(range.low) - top), CornerRadius(6.dp.toPx()))
            }
            drawLine(c.textSecondary.copy(alpha = 0.3f), Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            byDay.forEach { (day, v) ->
                val at = Offset(size.width * (day - first + 0.5f) / nights, y(v))
                when (day) {
                    newest.day -> drawCircle(ink, 5.dp.toPx(), at)
                    in apart -> drawCircle(ink.copy(alpha = 0.45f), 2.dp.toPx(), at, style = Stroke(1.dp.toPx()))
                    else -> drawCircle(ink.copy(alpha = 0.45f), 2.dp.toPx(), at)
                }
            }
        }
    }
    LabelsAlong(listOf(first, newest.day).map { shortDate(LocalDate.ofEpochDay(it)) }, Omb.text.meta, c.textSecondary)
}

/** What the screen rests on. Last, because it only matters to whoever doubts a result above. */
@Composable
internal fun CoverageNote(report: DiscoveryReport) = SettingsCard(counted(R.plurals.disc_coverage_title, report.nights)) {
    val parts = NightMetric.entries.filter { (report.coverage[it] ?: 0) > 0 }.mapIndexed { i, metric ->
        stringResource(R.string.disc_coverage_part, metricName(metric, inside = i > 0), report.coverage[metric] ?: 0)
    }
    BodyNote(parts.joinToString("\u00A0· "))
}
