package club.touchtech.openmemeband.ui.settings

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonSkippableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ExternalKind
import club.touchtech.openmemeband.health.ExternalKinds
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.sleptOnce
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.measuredUntil
import club.touchtech.openmemeband.health.omronSource
import club.touchtech.openmemeband.health.once
import club.touchtech.openmemeband.protocol.data.ExternalDays
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.fitSideBySide
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.omron.title
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbColors
import club.touchtech.openmemeband.ui.today.ago
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.shortDate
import club.touchtech.openmemeband.ui.today.shortRange
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.trends.uiLocale
import club.touchtech.openmemeband.ui.workouts.dayName
import club.touchtech.openmemeband.ui.workouts.whenText
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

// Other apps' records, read from Health Connect. They are shown apart and never mixed with the band's.

/** Everything other apps recorded, by subject: the newest of each kind, who wrote it and when. */
@Composable
internal fun OtherAppsPage(health: HealthViewModel = viewModel()) {
    val navigator = nav
    val others by health.others.collectAsStateWithLifecycle()
    val enabled by health.healthConnectEnabledFlow.collectAsStateWithLifecycle()
    val newest by produceState<Map<String, ExternalRow>?>(null, others.version) { value = health.otherAppsNewest() }
    val tick = rememberSettingsResumeTick()
    val reading by produceState<Boolean?>(null, enabled, tick) { value = health.readsOthers() }
    // Whether this page has had them read. The first time takes a while, and until it ends nobody knows whether there is anything.
    val looked by produceState(false, reading) {
        val reads = reading ?: return@produceState
        health.readOthers().join()
        value = reads
    }
    var erasing by rememberSaveable { mutableStateOf(false) }
    PushedScreen(
        stringResource(R.string.hcx_others_title), onBack = { navigator.back() },
        subtitle = others.lastReadMillis?.let { stringResource(R.string.hcx_read_last, ago(it)) },
    ) {
        val rows = newest ?: return@PushedScreen
        val reads = reading ?: return@PushedScreen
        if (others.running) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = Omb.colors.primary, trackColor = Omb.colors.surfaceContainer) }
        if (rows.isEmpty()) {
            val title = when {
                !reads -> R.string.hcx_empty_off_title
                others.lastReadMillis != null -> R.string.hcx_empty_title
                looked -> R.string.hcx_failed
                else -> null
            }
            item {
                if (title == null) Footnote(stringResource(R.string.traxk_sources_reading))
                else SettingsCard(stringResource(title)) {
                    BodyNote(stringResource(R.string.hcx_empty_body))
                    PillButton(stringResource(R.string.hcx_open_page), { navigator.push(Route.SettingsSub(SettingsPage.HEALTH_CONNECT)) })
                }
            }
            return@PushedScreen
        }
        ExternalKind.Group.entries.forEach { group ->
            val kinds = ExternalKinds.ALL.filter { it.group == group && it.key in rows }
            if (kinds.isNotEmpty()) {
                item(key = group.name) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionTitle(groupName(group))
                        RowGroup {
                            kinds.forEach { kind ->
                                row {
                                    val row = rows.getValue(kind.key)
                                    FigureRow(
                                        externalName(kind.key),
                                        stringResource(R.string.today_sub, otherAppName(row.app), ago(row.start * 1000)),
                                        externalText(kind.key, row.value, row.value2),
                                        onClick = { navigator.push(Route.OtherAppMetric(kind.key)) },
                                        leading = { ExternalTile(kind) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            val empty = ExternalKinds.ALL.filter { it.key !in rows }
            if (empty.isNotEmpty()) Footnote(stringResource(R.string.hcx_still_empty, empty.map { externalName(it.key) }.joinToString()))
        }
        if (!reads) {
            item {
                RowGroup {
                    row {
                        ListRow(
                            stringResource(R.string.hcx_forget), stringResource(R.string.hcx_forget_sub), onClick = { erasing = true },
                            leading = { IconTile(R.drawable.ic_delete_outline, container = Omb.colors.roseContainer, content = Omb.colors.onRoseContainer) },
                        )
                    }
                }
            }
        }
        item { Explain(stringResource(R.string.hcx_why_apart), stringResource(R.string.hcx_why_kept), modifier = Modifier.onPage()) }
    }
    if (erasing) {
        ConfirmDialog(
            stringResource(R.string.hcx_forget_q), stringResource(R.string.hcx_forget_do),
            onConfirm = {
                erasing = false
                health.forgetOthers()
            },
            onDismiss = { erasing = false },
        )
    }
}

/** The span the chart shows: [count] points of [step] days. */
internal enum class Reach(val label: Int, val count: Int, val step: Int) {
    MONTH(R.string.hcx_days_30, 30, 1), QUARTER(R.string.hcx_days_90, 90, 1), YEAR(R.string.hcx_days_365, 52, 7);

    val days: Int get() = count * step
}

/** In the choice of who measured something, all of them. No app has such a name. */
internal const val TOGETHER = "*"

/**
 * Who of the [readings] can be chosen. Where an own device is one of several, all together come first: nothing that those measure adds up over a day,
 * so what an app had before makes one history with it.
 */
internal fun choices(readings: List<ExternalDays.Reading>): List<String> {
    val apps = ExternalDays.apps(readings)
    return if (apps.size > 1 && apps.any { omronSource(it) != null }) listOf(TOGETHER) + apps else apps
}

/** Those of who is [chosen] among the [choices]: of all together, each measurement once. */
internal fun List<ExternalRow>.of(chosen: String?, kind: String): List<ExternalRow> = if (chosen == TOGETHER) once(kind) else filter { it.app == chosen }

/** Why what others measured stands together with the own, or apart, for who is [chosen]. */
internal fun whyApart(chosen: String): List<Int> = when {
    chosen == TOGETHER -> listOf(R.string.omron_why_together, R.string.hcx_why_kept)
    omronSource(chosen) != null -> listOf(R.string.omron_why_apart)
    else -> listOf(R.string.hcx_one_app, R.string.hcx_why_apart, R.string.hcx_why_kept)
}

/** One kind from other apps and the own devices, together or one of them at a time: the newest value, its history, then the records themselves. */
@Composable
internal fun OtherAppMetricScreen(key: String, health: HealthViewModel = viewModel()) {
    val navigator = nav
    val kind = ExternalKinds.byKey(key) ?: return
    val others by health.others.collectAsStateWithLifecycle()
    val zone = currentZone()
    val today = currentDate()
    // Planned workouts are ahead of today; the chart ends with the last of them.
    val ahead = key == "planned"
    var reach by rememberSaveable { mutableStateOf(Reach.MONTH) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    val stored by health.changes.collectAsStateWithLifecycle()
    val newest by produceState<ExternalRow?>(null, others.version, stored) { value = health.lastMeasured(key) }
    val until = if (ahead) today.plusDays(PLANS_AHEAD) else today
    // Kept with the stretch they are of: until those of a year have come, what there is of a month isn't shown as a year.
    val read by produceState<Pair<Reach, List<ExternalRow>>?>(null, others.version, stored, reach, until) {
        // A night began the day before the one it counts for.
        val from = until.minusDays(reach.days.toLong()).atStartOfDay(zone).toEpochSecond()
        value = reach to health.recorded(key, from, maxOf(until.plusDays(1).atStartOfDay(zone).toEpochSecond(), measuredUntil()))
    }
    LaunchedEffect(Unit) { health.readOthers() }
    PushedScreen(externalName(key), onBack = { navigator.back() }) {
        val (within, all) = read ?: return@PushedScreen
        val readings = all.associateWith { it.reading(key, zone) }
        val apps = choices(readings.values.toList())
        val app = chosen?.takeIf { it in apps } ?: apps.firstOrNull()
        val mine = all.of(app, key)
        val open = today.toEpochDay().takeIf { kind.allDay }
        // The clock of an own device may be past midnight already.
        val end = maxOf(until.toEpochDay(), readings.values.maxOfOrNull { it.day } ?: 0)
        // The list shows every record there is; the sum of a night counts the time they repeat only once.
        val counted = if (key == "sleep") mine.sleptOnce().map { it.reading(key, zone) } else mine.map(readings::getValue)
        val days = ExternalDays.points(counted, end, within.days, 1, kind.day)
        val points = ExternalDays.points(counted, end, within.count, within.step, kind.day, open)
        item { Segmented(Reach.entries.map { it to stringResource(it.label) }, reach, { reach = it }) }
        if (apps.size > 1 && app != null) item { AppChoice(apps, app) { chosen = it } }
        if (app == null) {
            item {
                EmptyCard(stringResource(R.string.hcx_nothing_here), newest?.let { stringResource(R.string.hcx_newest_note, dateText(it, zone, inside = true)) })
            }
            return@PushedScreen
        }
        // A single record says little about a day that is added up; its last total does.
        val lastDay = if (kind.day == ExternalDays.Rule.TOTAL) days.lastOrNull { it != null } else null
        item { HistoryCard(kind, mine.first(), lastDay, points, days.filterNotNull(), open, within, zone, showNewest = !ahead) }
        // Kinds with many records a day are listed by day; one of their records alone says nothing.
        val byDay = if (kind.keepDays != null) points.filterNotNull().reversed() else null
        item { SectionTitle(stringResource(if (byDay == null) R.string.hcx_readings else if (within.step == 1) R.string.hcx_by_day else R.string.hcx_by_week)) }
        item {
            RowGroup {
                byDay?.take(shown)?.forEach { p ->
                    row {
                        val vigorous = p.second?.takeIf { key == "intensity" && it >= 1 }
                        FigureRow(
                            daysText(p), vigorous?.let { stringResource(R.string.hcx_vigorous, hm(it.roundToInt())) },
                            externalText(key, p.value, p.second),
                        )
                    }
                }
                if (byDay == null) mine.take(shown).forEach { r ->
                    row {
                        val name = r.detail ?: sportName(key, r)
                        val who = if (app == TOGETHER) otherAppName(r.app) else null
                        FigureRow(
                            name ?: dateText(r, zone), listOfNotNull(if (name != null) dateText(r, zone) else null, who, rowNote(key, r)).joinToString("\u00A0· ").ifEmpty { null },
                            externalText(key, r.value, r.value2),
                        )
                    }
                }
            }
        }
        if ((byDay?.size ?: mine.size) > shown) item { PillButton(stringResource(R.string.hcx_more), { shown += PAGE }, Modifier.fillMaxWidth(), style = PillStyle.TONAL) }
        item {
            val rule = when (kind.day) {
                ExternalDays.Rule.LATEST -> R.string.hcx_day_rule_latest
                ExternalDays.Rule.AVERAGE -> R.string.hcx_day_rule_average
                ExternalDays.Rule.TOTAL -> if (key == "sleep") R.string.hcx_day_rule_sleep else R.string.hcx_day_rule_total
            }
            Explain(*(listOf(rule, R.string.hcx_week_rule) + whyApart(app)).map { stringResource(it) }.toTypedArray(), modifier = Modifier.onPage())
        }
    }
}

@Composable
internal fun AppChoice(apps: List<String>, app: String, onPick: (String) -> Unit) = SettingsCard(null) {
    ChoicePills(apps.map { it to if (it == TOGETHER) stringResource(R.string.omron_together) else otherAppName(it) }, app, onSelect = onPick)
}

/** In a year the chart has a point a week; the figures under it always go by the [days], or a year would hide its highest one. */
@Composable
private fun HistoryCard(
    kind: ExternalKind, newest: ExternalRow, value: ExternalDays.Point?, points: List<ExternalDays.Point?>, days: List<ExternalDays.Point>, open: Long?,
    reach: Reach, zone: ZoneId, showNewest: Boolean,
) {
    val c = Omb.colors
    val total = kind.day == ExternalDays.Rule.TOTAL
    SettingsCard(null) {
        Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (showNewest) {
                Text(if (value != null) externalText(kind.key, value.value, value.second) else externalText(kind.key, newest.value, newest.value2), style = Omb.text.figureM, color = c.text)
                val at = if (value != null) dayName(LocalDate.ofEpochDay(value.to), inside = true) else dateText(newest, zone, inside = true)
                val source = stringResource(R.string.today_sub, otherAppName(newest.app), at)
                Text(source, style = Omb.text.rowSub, color = c.textSecondary)
            } else {
                Text(otherAppName(newest.app), style = Omb.text.cardTitle, color = c.text)
            }
        }
        if (days.isEmpty()) return@SettingsCard
        ExternalChart(kind, points)
        val over = days.filter { it.to != open }.ifEmpty { days }
        val average = over.map { it.value }.average()
        val second = over.mapNotNull { it.second }.takeIf { it.isNotEmpty() }?.average()
        val low = over.minBy { it.value }
        val high = days.maxBy { it.value }
        Figures(
            stringResource(if (total) R.string.hcx_average_day else R.string.hcx_average) to externalText(kind.key, average, second),
            stringResource(R.string.hcx_lowest) to externalText(kind.key, low.value, low.second),
            stringResource(R.string.hcx_highest) to externalText(kind.key, high.value, high.second),
        )
        if (over.size < days.size) BodyNote(stringResource(R.string.hcx_today_open))
        if (kind.day == ExternalDays.Rule.LATEST && days.size >= 2) {
            val change = days.last().value - days.first().value
            val sign = if (change < 0) "−" else "+"
            Text(stringResource(R.string.hcx_change, sign + externalText(kind.key, abs(change), null), dayName(LocalDate.ofEpochDay(days.first().from), inside = true)), style = Omb.text.body, color = c.text)
        }
        if (reach.step == 1) BodyNote(stringResource(R.string.hcx_days_with, days.size, counted(R.plurals.count_days, reach.count)))
    }
}

/** Each name over its value, side by side; one a line when a value is wider than its share: "121/78 mmHg", or any with large text. */
@Composable
@NonSkippableComposable
internal fun Figures(vararg figures: Pair<String, String>) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val gap = 12.dp
    val name = @Composable { text: String -> Text(text, style = Omb.text.meta, color = Omb.colors.textSecondary) }
    val value = @Composable { text: String -> Text(text, style = Omb.text.rowTitle, color = Omb.colors.text) }
    if (fitSideBySide(figures.map { it.second }, Omb.text.rowTitle, maxWidth, gap, labels = figures.map { it.first })) {
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            figures.forEach { (label, figure) ->
                Column(Modifier.weight(1f).saidAsOne(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    name(label)
                    value(figure)
                }
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            figures.forEach { (label, figure) -> BothEnds(Modifier.saidAsOne(), start = { name(label) }, end = { value(figure) }) }
        }
    }
}

/** Bars from zero for what adds up in a day; dots joined by a line for what is measured. */
@Composable
private fun ExternalChart(kind: ExternalKind, points: List<ExternalDays.Point?>) {
    DaysChart(points, kind.ink(), kind.day == ExternalDays.Rule.TOTAL, externalName(kind.key)) { i ->
        points[i]?.let { p -> "${daysText(p)}\u00A0· ${externalText(kind.key, p.value, p.second)}" }
    }
}

/** Bars from zero with [bars], or else dots joined by a line, one place for each of [points]: the chart, and the days under it. */
@Composable
internal fun DaysChart(points: List<ExternalDays.Point?>, ink: Color, bars: Boolean, name: String, tip: @Composable (Int) -> String?) {
    val c = Omb.colors
    val known = points.filterNotNull()
    val top = known.maxOf { it.value }
    val bottom = if (bars) 0.0 else known.minOf { it.value }
    val room = ((top - bottom) * 0.1).takeIf { it > 0 } ?: 1.0
    val high = top + if (bars) 0.0 else room
    val low = if (bars) 0.0 else bottom - room
    ChartScrub(
        slots = points.size,
        name = name,
        tip = tip,
        modifier = Modifier.fillMaxWidth().height(180.dp),
        guide = if (bars) null else c.text,
    ) { picked ->
        Canvas(Modifier.fillMaxSize()) {
            val slot = size.width / points.size
            fun y(v: Double) = (size.height * (1 - (v - low) / (high - low).coerceAtLeast(1e-9))).toFloat()
            fun x(i: Int) = slot * (i + 0.5f)
            drawLine(c.textSecondary.copy(alpha = 0.3f), Offset(0f, size.height), Offset(size.width, size.height), 1f)
            var last: Pair<Int, Double>? = null
            points.forEachIndexed { i, p ->
                if (p == null) return@forEachIndexed
                val tint = ink.dimmedUnless(picked == i, picked != null)
                if (bars) {
                    val width = (slot * 0.7f).coerceAtMost(18.dp.toPx())
                    drawRoundRect(tint, Offset(x(i) - width / 2, y(p.value)), Size(width, size.height - y(p.value)), CornerRadius(width / 3))
                } else {
                    // The line only helps the eye from one record to the next; the dots are what was measured.
                    last?.let { (j, v) -> drawLine(ink.copy(alpha = 0.35f), Offset(x(j), y(v)), Offset(x(i), y(p.value)), 2.dp.toPx(), StrokeCap.Round) }
                    drawCircle(tint, (if (picked == i) 5.dp else 3.dp).toPx(), Offset(x(i), y(p.value)))
                }
                last = i to p.value
            }
        }
    }
    ChartDays(points)
}

/** The first, the middle and the last day of a chart of [points], of which at least one has a value. */
@Composable
internal fun ChartDays(points: List<ExternalDays.Point?>, modifier: Modifier = Modifier) {
    val known = points.filterNotNull().first()
    val step = known.to - known.from + 1
    val start = known.from - points.indexOf(known) * step
    val days = listOf(start, start + points.size * step / 2, start + points.size * step - 1)
    LabelsAlong(days.map { shortDate(LocalDate.ofEpochDay(it)) }, Omb.text.meta, Omb.colors.textSecondary, modifier)
}

// ------------------------------------------------------------------ Names, units and colours

/** How many rows a list of records grows by. */
internal const val PAGE = 30
private const val PLANS_AHEAD = 14L

/** The local day a record counts for. Sleep belongs to the day it ended on. */
internal fun ExternalRow.reading(key: String, zone: ZoneId): ExternalDays.Reading {
    val day = Instant.ofEpochSecond(if (key == "sleep") end else start).atZone(clock(zone)).toLocalDate().toEpochDay()
    // Only this one has a second number of the same kind as the first.
    return ExternalDays.Reading(day, start, value, value2.takeIf { key == "intensity" }, app)
}

/** The day that a point of the chart stands for, or the days of its week. */
@Composable
internal fun daysText(point: ExternalDays.Point): String =
    if (point.from == point.to) dayName(LocalDate.ofEpochDay(point.to)) else dateRange(LocalDate.ofEpochDay(point.from), LocalDate.ofEpochDay(point.to))

/** When [row] was recorded, by the clock of that place: at seven in the morning, wherever that was. */
@Composable
internal fun dateText(row: ExternalRow, phone: ZoneId, inside: Boolean = false): String = whenText(row.start, row.clock(phone), inside)

/** Android counts steps by itself and signs them with a made-up package: "android", or a long code after this prefix. */
internal fun isPhoneItself(source: String): Boolean = source == "android" || source.startsWith("com.android.healthconnect.phone")

/**
 * Who measured something, by the name that the user knows: an app, this phone or one of the own devices. The name of an app that nobody knows is its address,
 * com.example.app, which is one word to a line: this one may go on in the next line after each dot.
 */
@Composable
internal fun otherAppName(source: String): String {
    val context = LocalContext.current
    omronSource(source)?.let { return stringResource(it.title) }
    if (isPhoneItself(source)) return stringResource(R.string.hcx_this_phone)
    return remember(source) { appName(context, source).let { if (it == source) it.replace(".", ".\u200B") else it } }
}

/** The name of another app: the one that Android shows for it or, where it isn't on this phone, the one that this app knows. */
internal fun appName(context: Context, source: String): String =
    runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(source, 0)).toString() } }.getOrNull() ?: KNOWN_APPS[source] ?: source

/** Who measured something and on which day, by the clock of [zone]: "Omron Connect · yesterday". */
@Composable
internal fun sourceText(app: String, at: Long, zone: ZoneId = currentZone()): String =
    stringResource(R.string.today_sub, otherAppName(app), dayName(at, zone, inside = true))

/** A weight as every page writes it, without its unit: always with its tenth, and half of one goes up, as in the field where it is typed. */
@Composable
internal fun weightText(kg: Float): String {
    val locale = uiLocale()
    return remember(kg, locale) {
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = 1
            maximumFractionDigits = 1
            roundingMode = RoundingMode.HALF_UP
            // As it is written: the Float itself is a hair less than 80.45.
        }.format(kg.toBigDecimal())
    }
}

@Composable
internal fun number(value: Double, decimals: Int): String {
    val locale = uiLocale()
    return remember(value, decimals, locale) {
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = decimals
            maximumFractionDigits = decimals
        }.format(value)
    }
}

/** The sport of another app's workout or plan, when this one knows it. */
@Composable
private fun sportName(key: String, row: ExternalRow): String? {
    if (key != "exercise" && key != "planned") return null
    val code = row.value2?.toInt() ?: return null
    return remember(code) { SportCodes.byHealthConnect(code) }?.let { stringResource(it.nameRes) }
}

/** What else a record says: the range of a series, the deep and REM sleep, what the food had. */
@Composable
private fun rowNote(key: String, row: ExternalRow): String? {
    val low = row.value2 ?: return null
    val high = row.value3
    return when (key) {
        "skin_temp" -> if (high == null || low == high) null else shortRange(number(low, 1), externalText(key, high, null))
        "sleep" -> high?.let { stringResource(R.string.hcx_sleep_note, hm(low.roundToInt()), hm(it.roundToInt())) }
        "food" -> high?.let { stringResource(R.string.hcx_food_note, number(low, 0), number(it, 0)) }
        else -> null
    }
}

/** [value] as the user reads it, with its unit. */
@Composable
internal fun externalText(key: String, value: Double, second: Double?): String = when (key) {
    "weight" -> stringResource(R.string.hcx_u_kg, weightText(value.toFloat()))
    "lean_mass", "body_water", "bone_mass" -> stringResource(R.string.hcx_u_kg, number(value, 1))
    "body_fat" -> stringResource(R.string.hcx_u_percent, number(value, 1))
    "spo2" -> stringResource(R.string.hcx_u_percent, number(value, 0))
    "height" -> stringResource(R.string.hcx_u_cm, number(value, 0))
    "bmr", "active_kcal", "total_kcal", "food" -> stringResource(R.string.hcx_u_kcal, number(value, 0))
    "pressure" -> stringResource(R.string.hcx_u_pressure, number(value, 0), number(second ?: 0.0, 0))
    "heart_rate", "resting_hr" -> stringResource(R.string.hcx_u_bpm, number(value, 0))
    "hrv" -> stringResource(R.string.hcx_u_ms, number(value, 0))
    "vo2" -> stringResource(R.string.hcx_u_vo2, number(value, 1))
    "breathing" -> stringResource(R.string.hcx_u_breaths, number(value, 1))
    "glucose" -> stringResource(R.string.hcx_u_glucose, number(value, 0))
    "body_temp", "basal_temp", "skin_temp" -> stringResource(R.string.hcx_u_celsius, number(value, 1))
    "distance" -> stringResource(R.string.hcx_u_km, number(value / 1000, 1))
    "climb" -> stringResource(R.string.hcx_u_m, number(value, 0))
    "speed" -> stringResource(R.string.hcx_u_kmh, number(value, 1))
    "cadence" -> stringResource(R.string.hcx_u_spm, number(value, 0))
    "pedaling" -> stringResource(R.string.hcx_u_rpm, number(value, 0))
    "power" -> stringResource(R.string.hcx_u_watts, number(value, 0))
    "water" -> stringResource(R.string.hcx_u_ml, number(value, 0))
    "sleep", "exercise", "planned", "mindfulness", "intensity" -> hm(value.roundToInt())
    else -> number(value, 0)
}

@Composable
internal fun externalName(key: String): String = stringResource(externalNameRes(key))

/** The same name for who has no screen to write on: a notification. */
internal fun externalNameRes(key: String): Int =
    when (key) {
        "weight" -> R.string.hcx_k_weight
        "body_fat" -> R.string.hcx_k_body_fat
        "lean_mass" -> R.string.hcx_k_lean_mass
        "body_water" -> R.string.hcx_k_body_water
        "bone_mass" -> R.string.hcx_k_bone_mass
        "bmr" -> R.string.hcx_k_bmr
        "height" -> R.string.hcx_k_height
        "pressure" -> R.string.hcx_k_pressure
        "heart_rate" -> R.string.h_heart_rate
        "resting_hr" -> R.string.trends_resting_hr
        "hrv" -> R.string.hcx_k_hrv
        "vo2" -> R.string.hcx_k_vo2
        "spo2" -> R.string.today_blood_oxygen
        "breathing" -> R.string.hcx_k_breathing
        "glucose" -> R.string.hcx_k_glucose
        "body_temp" -> R.string.hcx_k_body_temp
        "basal_temp" -> R.string.hcx_k_basal_temp
        "skin_temp" -> R.string.hcx_k_skin_temp
        "steps" -> R.string.hcx_k_steps
        "distance" -> R.string.hcx_k_distance
        "active_kcal" -> R.string.hcx_k_active_kcal
        "total_kcal" -> R.string.hcx_k_total_kcal
        "floors" -> R.string.hcx_k_floors
        "climb" -> R.string.h_ascent
        "intensity" -> R.string.hcx_k_intensity
        "wheelchair" -> R.string.hcx_k_wheelchair
        "exercise" -> R.string.hcx_k_exercise
        "planned" -> R.string.hcx_k_planned
        "speed" -> R.string.hcx_k_speed
        "cadence" -> R.string.hcx_k_cadence
        "pedaling" -> R.string.hcx_k_pedaling
        "power" -> R.string.hcx_k_power
        "sleep" -> R.string.hcx_k_sleep
        "mindfulness" -> R.string.hcx_k_mindfulness
        "water" -> R.string.hcx_k_water
        "food" -> R.string.hcx_k_food
        else -> error(key)
    }

@Composable
private fun groupName(group: ExternalKind.Group): String = stringResource(
    when (group) {
        ExternalKind.Group.BODY -> R.string.hcx_group_body
        ExternalKind.Group.HEART -> R.string.hcx_group_heart
        ExternalKind.Group.VITALS -> R.string.hcx_group_vitals
        ExternalKind.Group.ACTIVITY -> R.string.hcx_group_activity
        ExternalKind.Group.WORKOUTS -> R.string.hcx_group_workouts
        ExternalKind.Group.REST -> R.string.hcx_group_rest
        ExternalKind.Group.FOOD -> R.string.hcx_group_food
    },
)

@Composable
internal fun ExternalKind.ink(): Color = ink(Omb.colors)

/** The app's one hue per subject, of the colours [c]; steps, oxygen and water share the blue. */
internal fun ExternalKind.ink(c: OmbColors): Color = when {
    key in setOf("steps", "distance", "spo2", "water", "body_water") -> c.water
    group == ExternalKind.Group.HEART -> c.heart
    group == ExternalKind.Group.REST -> c.sleep
    group == ExternalKind.Group.ACTIVITY || group == ExternalKind.Group.WORKOUTS || key == "food" -> c.move
    else -> c.primary
}

@get:DrawableRes
internal val ExternalKind.icon: Int
    get() = when (key) {
        "steps" -> R.drawable.ic_directions_walk
        "distance", "height" -> R.drawable.ic_straighten
        "active_kcal", "total_kcal", "bmr" -> R.drawable.ic_local_fire_department
        "climb" -> R.drawable.ic_terrain
        "floors" -> R.drawable.ic_stairs
        "pressure", "heart_rate" -> R.drawable.ic_monitor_heart
        "body_temp", "basal_temp", "skin_temp" -> R.drawable.ic_thermostat
        "glucose", "spo2", "water", "body_water" -> R.drawable.ic_water_drop
        "planned" -> R.drawable.ic_calendar_today
        "mindfulness", "breathing" -> R.drawable.ic_self_improvement
        "pedaling" -> R.drawable.ic_directions_bike
        "power" -> R.drawable.ic_bolt
        else -> when (group) {
            ExternalKind.Group.BODY -> R.drawable.ic_accessibility
            ExternalKind.Group.HEART -> R.drawable.ic_favorite
            ExternalKind.Group.VITALS -> R.drawable.ic_monitor_heart
            ExternalKind.Group.ACTIVITY, ExternalKind.Group.WORKOUTS -> R.drawable.ic_fitness_center
            ExternalKind.Group.REST -> R.drawable.ic_bedtime
            ExternalKind.Group.FOOD -> R.drawable.ic_event_note
        }
    }

@Composable
internal fun ExternalTile(kind: ExternalKind) = IconTile(kind.icon, container = Omb.colors.surface, content = kind.ink())
