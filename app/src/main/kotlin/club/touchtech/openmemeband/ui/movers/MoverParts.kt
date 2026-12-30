package club.touchtech.openmemeband.ui.movers

import android.icu.text.ListFormatter
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.discovery.Estimate
import club.touchtech.openmemeband.protocol.discovery.HeartMovers
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Kind
import club.touchtech.openmemeband.protocol.discovery.PersonalRange.Position
import club.touchtech.openmemeband.ui.alerts.Access
import club.touchtech.openmemeband.ui.alerts.AppIcon
import club.touchtech.openmemeband.ui.alerts.clockText
import club.touchtech.openmemeband.ui.alerts.rememberDenied
import club.touchtech.openmemeband.ui.components.FigureText
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeLines
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.formatInt
import club.touchtech.openmemeband.ui.today.rangeText
import club.touchtech.openmemeband.ui.trends.uiLocale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** What the pages show, from the one model of them all: any of them may be the first in sight, when Android brings the app back. Null until it is worked out. */
@Composable
internal fun HeartMoversViewModel.seen(denied: Set<Access> = rememberDenied()): MoversState? {
    LaunchedEffect(denied) { see(denied) }
    val seen by state.collectAsStateWithLifecycle()
    return seen
}

// ------------------------------------------------------------------ Words

/** What the app calls all of a kind, or says of one of them under its name. */
@get:StringRes
private val Kind.word: Int
    get() = when (this) {
        Kind.MEETINGS -> R.string.movers_all_meetings
        Kind.CALLS -> R.string.movers_all_calls
        Kind.MESSAGES -> R.string.movers_all_messages
        Kind.MUSIC -> R.string.movers_all_music
        Kind.OUT -> R.string.movers_all_out
        Kind.MEETING -> R.string.movers_kind_meeting
        Kind.MET -> R.string.movers_kind_met
        Kind.CALLED -> R.string.movers_kind_called
        Kind.WROTE -> R.string.movers_kind_wrote
        Kind.CHAT -> R.string.movers_kind_chat
        Kind.APP -> R.string.movers_kind_app
        Kind.PLACE -> R.string.movers_kind_place
        Kind.ARTIST -> R.string.movers_kind_artist
    }

/** "Ana", "Lugar das 8:00 às 18:00", "Ouvir música". */
@Composable
internal fun Mover.called(): String =
    name?.replace(IN_A_NUMBER, HOLD) ?: hours?.let { (from, until) -> stringResource(R.string.movers_place_hours, clockText(from), clockText(until)) } ?: stringResource(thing.kind.word)

/** Isn't seen, and keeps what comes after the dash of a phone number in one line with it. */
internal const val HOLD = "\uFEFF"
private val IN_A_NUMBER = Regex("(?<=\\d-)(?=\\d)")

/** "Ao telefone", or null where [called] says it already. */
@Composable
internal fun Mover.about(): String? = if (name == null) null else stringResource(thing.kind.word)

/** "Chamadas, músicas e lugares", as the phone's language puts a list together. */
@Composable
internal fun listed(all: List<String>): String = ListFormatter.getInstance(uiLocale()).format(all)

/** "Ana e Bia", or "Ana, Bia e mais 5". */
@Composable
private fun List<Mover>.named(): String {
    val names = map { it.called() }
    return listed(if (size <= MOST_NAMED) names else names.take(MOST_NAMED - 1) + stringResource(R.string.movers_and_more, size - MOST_NAMED + 1))
}

private const val MOST_NAMED = 3

internal val Mover.route: Route get() = Route.HeartMover(thing.kind, thing.key)

@get:DrawableRes
private val Kind.icon: Int
    get() = when (this) {
        Kind.MEETINGS -> R.drawable.ic_calendar_today
        Kind.MEETING -> R.drawable.ic_event_note
        Kind.CALLS, Kind.CALLED -> R.drawable.ic_phone
        Kind.MESSAGES, Kind.WROTE, Kind.CHAT -> R.drawable.ic_sms
        Kind.MUSIC, Kind.ARTIST -> R.drawable.ic_music_note
        Kind.OUT -> R.drawable.ic_navigation
        Kind.PLACE -> R.drawable.ic_gps_fixed
        Kind.MET -> R.drawable.ic_contacts
        Kind.APP -> R.drawable.ic_apps
    }

@Composable
internal fun MoverIcon(mover: Mover) = if (mover.thing.kind == Kind.APP) AppIcon(mover.thing.key, 40.dp, CircleShape) else IconTile(mover.thing.kind.icon)

/** The answer of a page in a sentence, and in [note] what it stands on. */
@Composable
internal fun Answered(title: String, note: String) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.roseContainer).saidAsOne().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WholeText(title, style = Omb.text.hero, color = c.onRoseContainer)
        Text(note, style = Omb.text.body, color = c.onRoseContainer)
    }
}

// ------------------------------------------------------------------ Numbers

/** "+8", "−3" or "0". */
internal fun signed(beats: Int): String = if (beats == 0) "0" else (if (beats < 0) "−" else "+") + formatInt(abs(beats))

/** "+8 bpm". */
@Composable
internal fun difference(beats: Double): String = stringResource(R.string.disc_unit_bpm, signed(beats.roundToInt()))

/** Both ends of where the difference should be, in whole beats. Of one that is [told], the margin leaves zero out, also once it is rounded. */
internal fun Estimate.ends(told: Boolean): Pair<Int, Int> {
    val (from, until) = low.roundToInt() to high.roundToInt()
    return if (!told) from to until else if (value > 0) from.coerceAtLeast(1) to until else from to until.coerceAtMost(-1)
}

/** "−1 a +7 bpm". */
@Composable
internal fun Estimate.margin(told: Boolean = false): String {
    val (from, until) = ends(told)
    return rangeText(stringResource(R.string.disc_unit_bpm, signed(from)), stringResource(R.string.disc_unit_bpm, signed(until)))
}

/** "82 bpm". */
@Composable
internal fun beatsText(pulse: Double): String = beatsText(pulse.roundToInt())

@Composable
private fun beatsText(pulse: Int): String = stringResource(R.string.today_bpm_value, pulse)

/** "Acima do seu normal: 64 a 78 bpm", or null while too few days tell what that is. */
@Composable
internal fun HeartMovers.Moment.place(): String? {
    val usual = whole ?: return null
    val where = when (position) {
        Position.ABOVE -> R.string.trends_hrv_above
        Position.BELOW -> R.string.trends_hrv_below
        else -> R.string.trends_hrv_within
    }
    return stringResource(R.string.disc_usual_hours_range, stringResource(where), rangeText(beatsText(usual.first), beatsText(usual.last)))
}

// ------------------------------------------------------------------ The chart of differences

/** A scale in beats a minute that holds [first] to [last], with a mark at each [step]. Zero, which is what is usual, is always one of them. */
internal class Beats private constructor(private val first: Int, private val last: Int, private val step: Int) {
    val marks: List<Int> get() = (first..last step step).toList()

    /** Where [value] is, 0 at the beginning and 1 at the end. */
    fun at(value: Double): Float = ((value - first) / (last - first)).toFloat().coerceIn(0f, 1f)

    companion object {
        /** A margin that goes on after this only says that hardly anything is known, and would leave the others no room. */
        private const val WIDEST = 20.0

        private val STEPS = listOf(5, 10, 20, 50)
        private const val MOST_STEPS = 4

        /** One for all of the [estimates], and at least [least] to both sides. */
        fun of(estimates: List<Estimate>, least: Int = 0): Beats {
            val low = estimates.minOfOrNull { minOf(it.value, it.low.coerceAtLeast(-WIDEST)) }?.coerceAtMost(-least.toDouble()) ?: -least.toDouble()
            val high = estimates.maxOfOrNull { maxOf(it.value, it.high.coerceAtMost(WIDEST)) }?.coerceAtLeast(least.toDouble()) ?: least.toDouble()
            fun first(step: Int) = floor(low / step).toInt() * step
            fun last(step: Int) = ceil(high / step).toInt() * step
            val step = STEPS.firstOrNull { (last(it) - first(it)) / it <= MOST_STEPS } ?: STEPS.last()
            return Beats(first(step), last(step).coerceAtLeast(first(step) + step), step)
        }
    }
}

/** Where the difference should be, as a bar with a dot at what was found. [said] is what a screen reader has of it, null where the texts tell it. */
@Composable
internal fun MarginBar(estimate: Estimate, beats: Beats, said: String?) {
    val c = Omb.colors
    Canvas(Modifier.fillMaxWidth().height(16.dp).then(if (said == null) Modifier.forTheEye() else Modifier.semantics { contentDescription = said })) {
        fun x(value: Double) = size.width * beats.at(value)
        val middle = size.height / 2
        drawLine(
            c.textSecondary, Offset(x(0.0), 0f), Offset(x(0.0), size.height), 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx())),
        )
        val thick = 6.dp.toPx()
        drawRoundRect(
            c.heart.copy(alpha = MARGIN_ALPHA), Offset(x(estimate.low), middle - thick / 2), Size(x(estimate.high) - x(estimate.low), thick), CornerRadius(thick / 2),
        )
        val dot = Offset(x(estimate.value), middle)
        drawCircle(c.surfaceContainer, 7.dp.toPx(), dot)
        drawCircle(c.heart, 5.dp.toPx(), dot)
    }
}

/** How much of the colour of the heart is left where a chart shows from where to where a difference should be. */
internal const val MARGIN_ALPHA = 0.3f

/** The scale of the bars over it or under it, and the first time how to read them. */
@Composable
internal fun BeatsLine(beats: Beats, explained: Boolean = true) = Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    LabelsAlong(beats.marks.map(::signed), Omb.text.meta, Omb.colors.textSecondary)
    if (explained) Text(stringResource(R.string.movers_scale), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
}

/** One of the things with what was found of it: how much where there is a difference to tell, and always where it should be. */
@Composable
internal fun MoverRow(line: Line, beats: Beats, onClick: () -> Unit) {
    val c = Omb.colors
    val mover = line.mover
    val by = mover.found.by
    val told = mover.found.told
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MoverIcon(mover)
            TextWithSide(Modifier.weight(1f), side = { if (by != null && told) FigureText(difference(by.value), Omb.text.figureS, c.text) }) {
                Column {
                    WholeText(mover.called(), style = Omb.text.rowTitle, color = c.text)
                    WholeLines(mover.facts(), style = Omb.text.rowSub, color = c.textSecondary)
                    if (line.with.isNotEmpty()) Text(stringResource(R.string.movers_always_with, line.with.named()), style = Omb.text.rowSub, color = c.textSecondary)
                }
            }
        }
        if (by != null) MarginBar(by, beats, if (told) stringResource(R.string.traxk_exp_margin, by.margin(told)) else null)
    }
}

/** "Compromisso · 12 dias", and where the difference should be when there is none to tell. */
@Composable
private fun Mover.facts(): String = listOfNotNull(
    about(),
    when {
        found.by != null -> counted(R.plurals.count_days, found.days)
        found.nearlyAlways -> stringResource(R.string.movers_always)
        else -> stringResource(R.string.movers_days_of, found.days, HeartMovers.MIN_DAYS)
    },
    if (found.told) null else found.by?.margin(),
).joinToString("\u00A0· ")

/** It was there on enough days, but hardly any other day tells how those hours are without it. */
internal val HeartMovers.Found.nearlyAlways: Boolean get() = by == null && days + alone >= HeartMovers.MIN_DAYS
