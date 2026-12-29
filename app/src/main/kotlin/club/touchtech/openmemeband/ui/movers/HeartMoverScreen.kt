package club.touchtech.openmemeband.ui.movers

import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import club.touchtech.openmemeband.protocol.discovery.HeartMovers
import club.touchtech.openmemeband.protocol.discovery.LifeThing
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Group
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Kind
import club.touchtech.openmemeband.protocol.discovery.StayPoints
import club.touchtech.openmemeband.ui.AppMessages
import club.touchtech.openmemeband.ui.alerts.openSafely
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbDialog
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.workouts.whenText
import java.time.Instant
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How many of the times are in sight, and how many more each touch brings. */
private const val TIMES_SHOWN = 10
private const val TIMES_MORE = 50

/** What takes a moment to reckon, for the one thing whose page is open. */
private class More(val course: HeartMovers.Course, val along: List<Pair<Mover, Double>>)

/** One thing of the person's days: what their pulse does with it, from before to after, what else is usually there, and each time that it was. */
@Composable
internal fun HeartMoverScreen(route: Route.HeartMover, model: HeartMoversViewModel = viewModel()) {
    val navigator = nav
    val messages: AppMessages = viewModel()
    val context = LocalContext.current
    val zone = currentZone()
    val state = model.seen()
    val thing = remember(route) { LifeThing(route.kind, route.key) }
    val mover = state?.movers?.get(thing)
    val more by produceState<More?>(null, state, thing) {
        val s = state?.takeIf { thing in it.movers }
        value = if (s == null) null else withContext(Dispatchers.Default) { More(s.course(thing), s.along(thing)) }
    }
    var shown by rememberSaveable { mutableIntStateOf(TIMES_SHOWN) }
    var naming by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }

    PushedScreen(mover?.called() ?: stringResource(R.string.movers_title), onBack = { navigator.back() }, subtitle = mover?.about(), gap = 0.dp) {
        val s = state
        when {
            s == null -> card("loading") { SettingsCard(null) { BodyNote(stringResource(R.string.movers_loading)) } }
            // It was left out, or is from too long ago by now.
            mover == null -> card("gone") { EmptyCard(stringResource(R.string.movers_gone), stringResource(R.string.movers_gone_sub)) }
            else -> {
                val found = mover.found
                card("answer") { Said(found) }
                mover.spot?.let { spot ->
                    card("place") {
                        val none = stringResource(R.string.movers_map_none)
                        PlaceTools(mover.name != null, onName = { naming = true }) { if (!context.openSafely(mapOf(spot))) messages.show(none) }
                    }
                }
                more?.course?.takeIf { it.drawn }?.let { course -> card("course") { CourseCard(course) } }
                others("along", R.string.movers_along, more?.along.orEmpty(), note = R.string.movers_along_note) { (other, share) ->
                    FigureRow(
                        other.called(), other.about(), stringResource(R.string.disc_unit_percent, "${(share * 100).roundToInt()}"),
                        onClick = { navigator.turnTo(other.route) }, leading = { MoverIcon(other) },
                    )
                }
                val same = s.movers.values.filter { thing.kind.group == Group.PERSON && it.thing.key == thing.key && it.thing.kind != thing.kind }
                val beats = Beats.of(same.mapNotNull { it.found.by })
                others("person", R.string.movers_person, same) { other -> MoverRow(Line(other), beats) { navigator.turnTo(other.route) } }
                val times = found.moments.filter { it.pulse != null }
                if (times.isNotEmpty()) {
                    card("times") { SectionTitle(stringResource(R.string.movers_times)) }
                    rowItems(times.take(shown), key = { "time-${it.span.start}" }, gap = CARD_GAP) { one ->
                        TimeRow(one) { navigator.push(Route.MetricDetail(Metric.HEART_RATE, Instant.ofEpochSecond(one.span.start).atZone(zone).toLocalDate())) }
                    }
                    if (times.size > shown) {
                        card("times-more") {
                            PillButton(stringResource(R.string.hcx_more), { shown += TIMES_MORE }, Modifier.fillMaxWidth(), style = PillStyle.TONAL)
                        }
                    }
                }
                if (thing.kind.group != Group.GENERAL) card("leave") { LineButton(stringResource(R.string.movers_leave), { leaving = true }, Modifier.onPage(), erases = true) }
            }
        }
    }

    if (mover == null) return
    if (naming) {
        NameDialog(mover.name.orEmpty(), onDismiss = { naming = false }) { name ->
            naming = false
            mover.spot?.let { model.namePlace(it.id, name) }
        }
    }
    if (leaving) {
        val name = mover.called()
        ConfirmDialog(
            question = stringResource(thing.kind.leaving, name),
            confirm = stringResource(R.string.movers_leave),
            onConfirm = {
                leaving = false
                model.leaveOut(mover, name)
                navigator.back()
            },
            onDismiss = { leaving = false },
        )
    }
}

/** What there is to say of it, with how sure that is. */
@Composable
private fun Said(found: HeartMovers.Found) {
    val by = found.by
    if (by == null) {
        return Answered(
            stringResource(R.string.movers_open),
            if (found.nearlyAlways) stringResource(R.string.movers_always_note) else stringResource(R.string.movers_few_note, counted(R.plurals.count_days, found.days), HeartMovers.MIN_DAYS),
        )
    }
    val days = counted(R.plurals.count_days, by.nights)
    val margin = by.margin(found.told)
    val beats = beatsText(abs(by.value))
    when (found.answer) {
        Answer.HIGHER -> Answered(stringResource(R.string.movers_quicker, beats), stringResource(R.string.movers_told_note, days, margin))
        Answer.LOWER -> Answered(stringResource(R.string.movers_slower, beats), stringResource(R.string.movers_told_note, days, margin))
        Answer.ALIKE -> Answered(stringResource(R.string.movers_no_change), stringResource(R.string.movers_no_change_note, days, margin))
        Answer.UNKNOWN -> Answered(stringResource(R.string.movers_open), stringResource(R.string.movers_open_note, days, margin))
    }
}

/** Other things that have to do with this one, with a [note] over them where one is needed. */
private fun <T> LazyListScope.others(key: String, @StringRes title: Int, all: List<T>, @StringRes note: Int? = null, row: @Composable (T) -> Unit) {
    if (all.isEmpty()) return
    card("$key-title") { SectionTitle(stringResource(title)) }
    card(key) {
        RowGroup {
            all.forEach { one -> row { row(one) } }
            if (note != null) row { Text(stringResource(note), Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = Omb.text.rowSub, color = Omb.colors.textSecondary) }
        }
    }
}

/** One time that it was there: how far the pulse was from what is usual, how long it took and where that falls. */
@Composable
private fun TimeRow(one: HeartMovers.Moment, onClick: () -> Unit) {
    val lasted = formatMinutes((one.span.seconds / 60f).roundToInt().coerceAtLeast(1))
    val about = stringResource(R.string.today_sub, lasted, beatsText(one.pulse ?: return))
    val title = whenText(one.span.start)
    val sub = listOfNotNull(about, one.place()).joinToString("\n")
    val by = one.by
    if (by == null) ListRow(title, sub, trailing = { Chevron() }, onClick = onClick) else FigureRow(title, sub, difference(by), onClick = onClick)
}

// ------------------------------------------------------------------ A place

@Composable
private fun PlaceTools(named: Boolean, onName: () -> Unit, onMap: () -> Unit) = RowGroup {
    row { ListRow(stringResource(naming(named)), leading = { IconTile(R.drawable.ic_edit) }, onClick = onName) }
    row {
        ListRow(
            stringResource(R.string.movers_map), stringResource(R.string.movers_map_sub), leading = { IconTile(R.drawable.ic_gps_fixed) },
            trailing = { Icon(painterResource(R.drawable.ic_open_in_new), null, Modifier.size(20.dp), tint = Omb.colors.textSecondary) }, onClick = onMap,
        )
    }
}

@StringRes
private fun naming(named: Boolean): Int = if (named) R.string.movers_rename else R.string.movers_name

/** For whichever app of the phone shows maps. */
private fun mapOf(spot: StayPoints.Place): Intent {
    val at = String.format(Locale.ROOT, "%.5f,%.5f", spot.lat, spot.lon)
    return Intent(Intent.ACTION_VIEW, "geo:$at?q=$at".toUri())
}

@Composable
private fun NameDialog(now: String, onDismiss: () -> Unit, onName: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(now) }
    OmbDialog(
        onDismiss = onDismiss,
        title = { Text(stringResource(naming(now.isNotEmpty()))) },
        confirmButton = { PillButton(stringResource(R.string.traxk_save), { onName(name) }, style = PillStyle.TEXT) },
        dismissButton = { PillButton(stringResource(R.string.cancel), onDismiss, style = PillStyle.TEXT) },
    ) { OmbField(stringResource(R.string.movers_name_field), name, { name = it }, placeholder = stringResource(R.string.movers_name_example), max = 40) }
}

// ------------------------------------------------------------------ Leaving out

/** The question before one of this kind is left out: what is forgotten with it, and what isn't. */
@get:StringRes
private val Kind.leaving: Int
    get() = when (this) {
        Kind.MEETING -> R.string.movers_leave_event_q
        Kind.MET, Kind.CALLED, Kind.WROTE -> R.string.movers_leave_person_q
        else -> R.string.movers_leave_q
    }
