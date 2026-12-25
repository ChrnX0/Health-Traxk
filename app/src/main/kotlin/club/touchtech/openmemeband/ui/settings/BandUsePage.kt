package club.touchtech.openmemeband.ui.settings

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.bandNumber
import club.touchtech.openmemeband.health.usage
import club.touchtech.openmemeband.health.usageChanges
import club.touchtech.openmemeband.protocol.activity.BandUse
import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.ui.band.ConnectFirstStateRow
import club.touchtech.openmemeband.ui.components.BandCard
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.READ_SETTING_MS
import club.touchtech.openmemeband.ui.components.ReadWhileOpen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.countForm
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.CardHeader
import club.touchtech.openmemeband.ui.today.Clock
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.FigureOf
import club.touchtech.openmemeband.ui.today.Track
import club.touchtech.openmemeband.ui.today.WeekBar
import club.touchtech.openmemeband.ui.today.WeekBars
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.formatInt
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.today.noteStyle
import club.touchtech.openmemeband.ui.today.readingTime
import club.touchtech.openmemeband.ui.today.rememberClock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whole days that the page tells of, before today. */
private const val DAYS = 7L

/** How far back its charges go: that many of them say how long one lasts. */
private const val CHARGES_BACK = 180L

/** Of a long list, what is in sight until somebody asks for the others. */
private const val SHOWN = 5

private const val DAY_S = 86_400L

/** What a band noted, as the page tells it. */
private class Told(val use: BandUse.Summary, val charges: List<BandUse.Charge>, val power: List<BandUse.PowerEvent>)

private fun HealthStore.told(address: String?, today: LocalDate, zone: ZoneId): Told {
    fun start(day: LocalDate) = day.atStartOfDay(zone).toEpochSecond()
    val band = address?.let(::bandNumber)
    val end = start(today.plusDays(1))
    // Two days more: a day is only whole if something was noted before it.
    val lines = band?.let { usage(it, start(today.minusDays(DAYS + 2)), end) }.orEmpty()
    val changes = band?.let { usageChanges(it, start(today.minusDays(CHARGES_BACK)), end) }.orEmpty()
    return Told(BandUse.summary(lines, (DAYS downTo 0).map { start(today.minusDays(it)) }, changes), BandUse.charges(changes), BandUse.power(changes))
}

/** How the band was used, by its own notes: its screen, the wrist, its charges. */
@Composable
internal fun BandUsePage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val usage = context.features.usage
    val today = currentDate()
    val zone = currentZone()
    val clock = rememberClock()
    val saved by context.bandManager.settings.settings.collectAsStateWithLifecycle(null)
    val version by usage.version.collectAsStateWithLifecycle()
    val told by produceState<Told?>(null, saved, version, today, zone) {
        val settings = saved ?: return@produceState
        value = withContext(Dispatchers.IO) { context.features.health.store.told(settings.band?.address, today, zone) }
    }
    val records by features.settingRecords.collectAsStateWithLifecycle()
    ReadWhileOpen(bandConnected(), READ_SETTING_MS) { usage.refresh() }

    PushedScreen(stringResource(R.string.band_use_title), onBack = { navigator.back() }, actions = { if (BandListKeys.USAGE !in records.proven) TestingSeal() }) {
        val seen = told ?: return@PushedScreen
        val use = seen.use
        if (use.until == null) {
            item(key = "state") { NothingYet(features) }
        } else {
            item(key = "screen") { ScreenCard(use, today, clock) }
            item(key = "why") { WhyCard(use) }
            if (use.days.any { it != null }) item(key = "worn") { WornCard(use) }
        }
        rows("off", R.string.band_use_off, use.off) { i, span -> OffRow(span, still = i == 0 && use.offAtLast, zone, clock) }
        val every = BandUse.chargedEvery(seen.charges)
        rows("charges", R.string.band_use_charges, seen.charges.asReversed(), first = every?.let { { FigureRow(stringResource(R.string.band_use_charged_every), null, daysText(it)) } }) { _, charge ->
            ListRow(readingTime(charge.start, clock), stringResource(R.string.band_use_charge, charge.from, charge.to, lasted(charge.end - charge.start)))
        }
        rows("power", R.string.band_use_power, seen.power.asReversed()) { _, event ->
            ListRow(stringResource(powerName(event.power)), readingTime(event.at, clock))
        }
        item(key = "how") {
            Explain(
                stringResource(R.string.band_use_how_who), stringResource(R.string.band_use_how_day),
                stringResource(R.string.band_use_how_whole), stringResource(R.string.band_use_how_kept),
            )
        }
    }
}

/** Before the band has told anything: what it will tell, and what that still takes. */
@Composable
private fun NothingYet(features: FeaturesViewModel) {
    val capabilities by features.capabilities.collectAsStateWithLifecycle()
    BandCard(stringResource(R.string.band_use_what), where = null) {
        BodyNote(stringResource(R.string.band_use_what_sub))
        when {
            !bandConnected() -> ConnectFirstStateRow(stringResource(R.string.band_use_connect_sub))
            capabilities?.usageRecord == false -> BandStateRow(BandState.NOT_OFFERED, stringResource(R.string.alerts_state_not_offered), stringResource(R.string.band_use_not_offered_sub), null) {}
            else -> BandStateRow(BandState.LOADING, stringResource(R.string.band_use_waiting), stringResource(R.string.band_use_waiting_sub), null) {}
        }
    }
}

@Composable
private fun ScreenCard(use: BandUse.Summary, today: LocalDate, clock: Clock) {
    val c = Omb.colors
    val zone = currentZone()
    val whole = use.days.filterNotNull()
    val until = use.until ?: return
    val heardToday = !Instant.ofEpochSecond(until).atZone(zone).toLocalDate().isBefore(today)
    DetailCard {
        CardHeader(stringResource(R.string.band_use_screen), if (whole.isEmpty()) null else pluralStringResource(R.plurals.band_use_mean, whole.size, whole.size))
        if (whole.isNotEmpty()) {
            FigureOf(lasted(whole.map { it.seconds }.average().roundToLong()), stringResource(R.string.band_use_a_day), c.text, size = 40)
            val often = whole.map { it.times }.average().roundToInt()
            if (often > 0) Text(times(often, R.plurals.band_use_times_a_day), style = noteStyle(), color = c.textSecondary)
            val bars = use.days.mapIndexed { i, day -> WeekBar(today.minusDays(DAYS - i), day?.seconds?.toInt(), c.primary) }
            WeekBars(bars, selected = today, height = 96.dp, description = stringResource(R.string.band_use_days)) { bar ->
                val day = use.days[bars.indexOf(bar)]
                if (day == null) {
                    stringResource(R.string.today_sub, dayName(bar.date), stringResource(R.string.band_use_day_missing))
                } else {
                    stringResource(R.string.band_use_day_tip, dayName(bar.date), lasted(day.seconds), times(day.times))
                }
            }
        } else if (heardToday) {
            FigureOf(lasted(use.today.seconds), stringResource(R.string.band_use_until, clock.at(until)), c.text, size = 40)
            Text(times(use.today.times), style = noteStyle(), color = c.textSecondary)
        }
        when {
            !heardToday -> BodyNote(stringResource(R.string.band_use_last, readingTime(until, clock)))
            whole.isNotEmpty() -> BodyNote(stringResource(R.string.band_use_today, clock.at(until), lasted(use.today.seconds), times(use.today.times)))
        }
        if (whole.isEmpty()) BodyNote(stringResource(R.string.band_use_first_day))
    }
}

@Composable
private fun WhyCard(use: BandUse.Summary) {
    val c = Omb.colors
    val whole = use.days.filterNotNull()
    val sum = if (whole.isEmpty()) use.today else BandUse.total(whole)
    if (sum.shares.isEmpty()) return
    val longest = sum.shares.maxOf { it.seconds }.coerceAtLeast(1L).toFloat()
    DetailCard {
        CardHeader(
            stringResource(R.string.band_use_why),
            if (whole.isEmpty()) stringResource(R.string.band_use_sum_today) else pluralStringResource(R.plurals.band_use_sum, whole.size, whole.size),
        )
        sum.shares.forEach { share ->
            Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BothEnds(
                    start = { WholeText(stringResource(causeName(share.cause)), style = Omb.text.rowTitle, color = c.text) },
                    // Lit for less than a second, it was lit all the same.
                    end = { Text(stringResource(R.string.today_sub, lasted(share.seconds.coerceAtLeast(1L)), times(share.times)), style = noteStyle(), color = c.textSecondary) },
                )
                Track(share.seconds / longest, c.surface, c.primary, 8.dp)
            }
        }
        if (sum.alwaysOn > 0) BodyNote(stringResource(R.string.band_use_always_on, lasted(sum.alwaysOn)))
    }
}

@Composable
private fun WornCard(use: BandUse.Summary) {
    val known = use.worn.filterNotNull()
    DetailCard {
        CardHeader(stringResource(R.string.band_use_worn), if (known.isEmpty()) null else pluralStringResource(R.plurals.band_use_mean, known.size, known.size))
        if (known.isEmpty()) {
            BodyNote(stringResource(R.string.band_use_worn_unknown))
        } else {
            FigureOf(lasted(known.average().roundToLong()), stringResource(R.string.band_use_a_day), Omb.colors.text, size = 40)
            if (use.off.isEmpty()) BodyNote(stringResource(R.string.band_use_never_off))
        }
    }
}

/** "Yesterday", with "22:00 – 06:30" under it, or since when the band is off if it hasn't been put on again. */
@Composable
private fun OffRow(span: WearLog.Span, still: Boolean, zone: ZoneId, clock: Clock) {
    val day = dayName(Instant.ofEpochSecond(span.start).atZone(zone).toLocalDate())
    val from = clock.at(span.start)
    val to = if (span.end - span.start < DAY_S) clock.at(span.end) else readingTime(span.end, clock)
    FigureRow(
        if (still) stringResource(R.string.band_use_off_since, day, from) else day,
        if (still) stringResource(R.string.band_use_off_still, readingTime(span.end, clock)) else stringResource(R.string.today_time_range, from, to),
        lasted(span.end - span.start),
    )
}

/** A titled list with the newest [all] first, the first few in sight. */
private fun <T> LazyListScope.rows(key: String, @StringRes title: Int, all: List<T>, first: (@Composable () -> Unit)? = null, row: @Composable (Int, T) -> Unit) {
    if (all.isEmpty()) return
    item(key = "$key-title") { SectionTitle(stringResource(title)) }
    item(key = key) {
        var open by rememberSaveable { mutableStateOf(false) }
        RowGroup {
            first?.let { row { OneText(it) } }
            all.take(if (open) all.size else SHOWN).forEachIndexed { i, one -> row { OneText { row(i, one) } } }
            if (!open && all.size > SHOWN) {
                row {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        PillButton(stringResource(R.string.band_use_more, all.size - SHOWN), { open = true }, style = PillStyle.TONAL)
                    }
                }
            }
        }
    }
}

/** A row that opens nothing: a screen reader says its texts together, and not one by one. */
@Composable
private fun OneText(row: @Composable () -> Unit) = Box(Modifier.semantics(mergeDescendants = true) {}) { row() }

@StringRes
private fun causeName(cause: BandUse.Cause) = when (cause) {
    BandUse.Cause.WRIST -> R.string.band_use_cause_wrist
    BandUse.Cause.TOUCH -> R.string.band_use_cause_touch
    BandUse.Cause.PHONE -> R.string.band_use_cause_phone
    BandUse.Cause.CALL -> R.string.band_use_cause_call
    BandUse.Cause.ALARM -> R.string.band_use_cause_alarm
    BandUse.Cause.REMINDER -> R.string.band_use_cause_reminder
    BandUse.Cause.HEALTH -> R.string.band_use_cause_health
    BandUse.Cause.WORKOUT -> R.string.band_use_cause_workout
    BandUse.Cause.BATTERY -> R.string.band_use_cause_battery
    BandUse.Cause.OTHER -> R.string.band_use_cause_other
}

@StringRes
private fun powerName(power: BandUse.Power) = when (power) {
    BandUse.Power.OFF -> R.string.band_use_power_off
    BandUse.Power.EMPTY -> R.string.band_use_power_empty
    BandUse.Power.RESTART -> R.string.band_use_power_restart
}

/** "1,204 times": a week can have more than a thousand of them. */
@Composable
private fun times(n: Int, @PluralsRes noun: Int = R.plurals.band_use_times): String = pluralStringResource(noun, countForm(n), formatInt(n))

@Composable
private fun lasted(seconds: Long): String =
    if (seconds in 1 until 60) stringResource(R.string.bed_under_a_minute) else formatMinutes((seconds / 60.0).roundToInt())

/** "6.5 days", or in hours when it is less than two of them. */
@Composable
private fun daysText(seconds: Long): String {
    if (seconds < 2 * DAY_S) return lasted(seconds)
    val days = seconds / DAY_S.toDouble()
    return pluralStringResource(R.plurals.band_use_every_days, days.toInt(), rememberDecimals().format(days))
}
