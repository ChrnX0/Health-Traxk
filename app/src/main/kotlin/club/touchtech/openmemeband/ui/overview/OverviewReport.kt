package club.touchtech.openmemeband.ui.overview

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.Report
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.health.whyUnusual
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.discovery.DayNumbers
import club.touchtech.openmemeband.protocol.overview.AreaView
import club.touchtech.openmemeband.protocol.overview.FourWeeks
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.NumberKind
import club.touchtech.openmemeband.protocol.overview.NumberView
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Reason
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.protocol.overview.Urgent
import club.touchtech.openmemeband.ui.trends.leastToNotice
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.Labelled
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OptionPill
import club.touchtech.openmemeband.ui.components.Options
import club.touchtech.openmemeband.ui.components.Pick
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.retainScope
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.pressure.DOT
import club.touchtech.openmemeband.ui.pressure.PressureReport
import club.touchtech.openmemeband.ui.pressure.pressures
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.theme.LightOmbColors
import club.touchtech.openmemeband.ui.today.ReviewedReport
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.firstInText
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.today.insideText
import club.touchtech.openmemeband.ui.today.rangeText
import club.touchtech.openmemeband.ui.today.shortDate
import club.touchtech.openmemeband.ui.trends.diaryFactorLabel
import club.touchtech.openmemeband.ui.trends.uiLocale
import club.touchtech.openmemeband.ui.workouts.timeOfDay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.Canvas as PaperCanvas

/** What a report is made of: all of it as it was when it was asked for, so that what is read before it is shared is what is shared. */
private class Asked(
    val state: OverviewViewModel.State,
    val chosen: Set<HealthArea>,
    /** The area whose page asked for it, where it is of that one alone. */
    val only: HealthArea?,
    val drawn: Boolean,
    val symptoms: List<Wellbeing.Symptom>,
    /** The days that no comparison counts, and why. */
    val unusual: Map<Long, Set<String>>,
    /** Each reading that the average of the blood pressure is of. */
    val pressures: Report.Part?,
    val note: String,
) {
    val overview: Overview get() = state.overview

    /** In the order in which the tab has them. */
    val views: List<AreaView> = AreaView.State.entries.flatMap { of -> overview.areas.filter { it.state == of && it.area in chosen } }

    /** Whether nothing that there is was left out. */
    val whole: Boolean get() = only == null && overview.areas.all { it.area in chosen || !it.hasAny }
}

/** Whether there is anything to say of it: of these weeks, or of long ago. */
internal val AreaView.hasAny: Boolean get() = state != AreaView.State.MISSING || old.isNotEmpty()

/**
 * All that these pages say, as a PDF to take to a doctor. Its parts are chosen here, then its words are read, then it is shared. Asked for on the page of an area,
 * it is of that [only].
 */
@Composable
internal fun OverviewReportSheet(state: OverviewViewModel.State, health: HealthViewModel, only: HealthArea? = null, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val locale = uiLocale()
    val scope = retainScope()
    var leftOut by rememberSaveable { mutableStateOf<Set<HealthArea>>(emptySet()) }
    var drawn by rememberSaveable { mutableStateOf(true) }
    var note by rememberSaveable { mutableStateOf("") }
    // Kept while the phone turns, and never written to disk: it is the user's health, in words.
    var asked by retain { mutableStateOf<Asked?>(null) }
    var preparing by retain { mutableStateOf(false) }
    val there = state.overview.areas.filter { if (only != null) it.area == only else it.hasAny }.map { it.area }
    val chosen = (there - leftOut).toSet()
    OmbSheet(onDismiss) {
        val reviewed = asked
        val intro = stringResource(if (only == null) R.string.ov_rep_intro else R.string.ov_rep_intro_area)
        SheetHead(stringResource(R.string.bp_report), intro.takeIf { reviewed == null }, about = stringResource(only?.title ?: R.string.ov_title))
        if (reviewed != null) {
            Reviewed(reviewed) { asked = null }
            return@OmbSheet
        }
        if (there.size > 1) {
            Labelled(stringResource(R.string.ov_rep_areas)) {
                Options {
                    there.forEach { area -> OptionPill(stringResource(area.title), area in chosen, Pick.ANY) { leftOut = if (area in leftOut) leftOut - area else leftOut + area } }
                }
            }
        }
        RowGroup { row { SwitchListRow(stringResource(R.string.ov_rep_drawings), stringResource(R.string.ov_rep_drawings_sub), checked = drawn) { drawn = it } } }
        OmbField(stringResource(R.string.phase9_report_context), note, { note = it }, hint = stringResource(R.string.ov_rep_hint), max = 500, breaks = true)
        BodyNote(stringResource(R.string.phase9_report_privacy))
        SheetFoot(
            stringResource(R.string.phase9_report_review),
            {
                preparing = true
                scope.launch {
                    val pressures = state.overview.standings.firstNotNullOfOrNull { it as? Standing.Pressure }?.let { of ->
                        val title = resources.getString(R.string.ov_rep_pressures)
                        PressureReport(context, resources, locale).each(title, of, health)
                    }
                    asked = withContext(Dispatchers.IO) { Asked(state, chosen, only, drawn, WellbeingStore.symptoms(context), whyUnusual(context), pressures, note.trim()) }
                    preparing = false
                }
            },
            enabled = !preparing && chosen.isNotEmpty(),
        ) { Cancel(onDismiss) }
    }
}

/** Every reading of the days that the average [of] the blood pressure is of, as the guidelines want a doctor to get them. From where on it is high is told with the rest. */
private suspend fun PressureReport.each(title: String, of: Standing.Pressure, health: HealthViewModel): Report.Part {
    val zone = ZoneId.systemDefault()
    val until = of.period.to
    return Report.Part(title, part(health.pressures(of.source, until, HomePressure.WEEK, zone), until, HomePressure.WEEK, zone, limit = false).lines)
}

/** By itself, so that it is written once and not each time that something is measured behind it. */
@Composable
private fun ColumnScope.Reviewed(asked: Asked, onEdit: () -> Unit) = ReviewedReport(written(asked), onEdit)

// ---------------------------------------------------------------- What it says

@Composable
private fun written(asked: Asked): Report {
    val today = LocalDate.ofEpochDay(asked.overview.today)
    return Report(
        title = stringResource(R.string.ov_rep_title, stringResource(asked.only?.title ?: R.string.ov_title)),
        period = stringResource(R.string.phase9_report_range, ReadOn.PAPER.day(today.minusDays(FourWeeks.DAYS - 1L)), ReadOn.PAPER.day(today)),
        about = listOfNotNull(
            stringResource(R.string.phase9_report_limits),
            if (asked.whole || asked.only != null) null else stringResource(R.string.ov_rep_chosen, listed(asked.views.map { stringResource(it.area.title).insideText() })),
            if (asked.views.any { asked.draws(it) }) stringResource(R.string.ov_how_drawing) else null,
        ),
        // What is read first comes first: the whole on one page, and what the user has to say.
        parts = listOfNotNull(
            if (asked.only == null) summary(asked) else null,
            if (asked.note.isEmpty()) null else Report.Part(stringResource(R.string.phase9_report_context_label), asked.note.lines().map { Report.Line(it) }),
            // On the pages of one area each number says so itself.
            if (asked.only == null) changed(asked) else null,
            advised(asked),
        ) + asked.views.flatMap { listOfNotNull(area(asked, it), if (it.area == HealthArea.PRESSURE) asked.pressures else null) } +
            listOfNotNull(symptoms(asked), unusual(asked), explained(asked)),
    )
}

/** Each area in a line, as the tab has them, under what can't wait. */
@Composable
private fun summary(asked: Asked): Report.Part {
    val lines = buildList {
        if (asked.whole) add(Report.Line(knownParts(asked.overview)))
        asked.views.forEach { addAll(urgent(asked, it)) }
        asked.views.forEach { view ->
            val told = view.told(asked.state.vo2, ReadOn.PAPER)
            val figure = told.figure
            add(Report.Line(figure ?: told.line, of = stringResource(view.area.title), note = stringResource(view.state.word), more = told.line.takeIf { figure != null }))
        }
        val nothing = asked.overview.areas.filter { !it.hasAny }.map { stringResource(it.area.title) }
        if (asked.whole && nothing.isNotEmpty()) add(Report.Line(stringResource(R.string.control_value, stringResource(R.string.ov_state_missing), listed(nothing.map { it.insideText() }))))
    }
    val says = asked.whole && asked.overview.headline != Overview.Headline.NOTHING
    return Report.Part(if (says) headline(asked.overview) else stringResource(R.string.ov_rep_summary), lines, whole = true)
}

/** What of an area can't wait. A night is told by its date, and what was measured once has it in its sentence. */
@Composable
private fun urgent(asked: Asked, view: AreaView): List<Report.Line> = view.reasons.mapNotNull { (it as? Reason.Now)?.urgent }.map { urgent ->
    val night = (urgent as? Urgent.Night)?.alert?.worst?.day
    Report.Line(urgentFact(urgent, asked.state.history, ReadOn.PAPER).removeSuffix("."), of = urgentTitle(urgent), note = night?.let { ReadOn.PAPER.day(LocalDate.ofEpochDay(it)) }, figure = true)
}

/** The numbers that surely changed, the furthest first, and how many didn't. */
@Composable
private fun changed(asked: Asked): Report.Part? {
    val changes = asked.overview.changes.filter { it.kind.area in asked.chosen }
    if (changes.isEmpty()) return null
    val told = changes.filter { it.told }.map { Report.Line(changedBy(it).removeSuffix("."), of = numberName(it.kind), more = marginText(it).removeSuffix(".")) }
    return Report.Part(stringResource(R.string.ov_changes), told + Report.Line(compared(changes)))
}

@Composable
private fun advised(asked: Asked): Report.Part? {
    val standings = asked.views.flatMap { it.reasons }.mapNotNull { (it as? Reason.Limit)?.standing }
    if (standings.isEmpty()) return null
    return Report.Part(
        stringResource(R.string.ov_advice),
        standings.map { standing ->
            val verdict = stringResource(standing.verdict)
            val value = standingValue(standing)
            Report.Line(
                value ?: verdict, of = standingName(standing), note = standing.goal?.let { stringResource(it) },
                more = listOfNotNull(verdict.takeIf { value != null }, standingNote(standing)).joinToString("\n").ifEmpty { null },
            )
        },
    )
}

/** An area as its page has it. */
@Composable
private fun area(asked: Asked, view: AreaView): Report.Part {
    val today = asked.overview.today
    val lines = buildList {
        add(Report.Line(listOfNotNull(stringResource(view.state.word), closing(view)).let { if (it.size > 1) "${it.first()}. ${it.last()}" else it.first() }))
        // Of several areas the first page has them all.
        if (asked.only != null) addAll(urgent(asked, view))
        view.numbers.forEach { number ->
            val period = view.period(number.kind)
            val plot = view.plot(number, today)
            val drawing = plot.takeIf { asked.drawn && it.days.size > 1 }
            val says = listOfNotNull(asked.state.vo2.takeIf { number.kind == HealthNumbers.VO2 }?.let { ratingText(it) }, reach(number, plot)) +
                beside(number, view) + listOfNotNull(drawing?.limit?.let { limitText(number.kind, it) })
            add(
                Report.Line(
                    number.figure().orEmpty(), of = numberName(number.kind), note = number.origin(period, ReadOn.PAPER),
                    more = says.joinToString("\n") { it.removeSuffix(".") }.ifEmpty { null }, drawing = drawing?.let { drawing(it, number.kind) }, figure = true,
                ),
            )
            number.others.forEach { add(Report.Line(it.figure().orEmpty(), of = numberName(it.kind), note = it.origin(on = ReadOn.PAPER))) }
        }
        view.old.forEach { known ->
            add(Report.Line(known.told(ReadOn.PAPER).figure.orEmpty(), of = numberName(known.kind), note = known.origin(ReadOn.PAPER), more = stringResource(R.string.ov_old)))
        }
    }
    return Report.Part(stringResource(view.area.title), lines)
}

/** From where to where the days go that a number is of. Null where they are all alike, or only counted. */
@Composable
private fun reach(number: NumberView, plot: DayPlot): String? {
    val kind = number.kind
    val days = plot.days.filterKeys { it in plot.averaged }.values
    if (kind.told == NumberKind.Told.DAYS || days.size < 2) return null
    val low = numberText(kind, days.min(), number.source)
    val high = numberText(kind, days.max(), number.source)
    return if (low == high) null else stringResource(if (kind.ofClock) R.string.ov_rep_range_clock else R.string.ov_rep_range, rangeText(low, high))
}

/** What the user wrote down in the four weeks, oldest first. */
@Composable
private fun symptoms(asked: Asked): Report.Part? {
    if (HealthArea.MIND !in asked.chosen) return null
    val zone = currentZone()
    val days = asked.overview.today.let { it - FourWeeks.DAYS + 1..it }
    val felt = asked.symptoms.map { it to Instant.ofEpochSecond(it.start).atZone(zone).toLocalDate() }.filter { (_, day) -> day.toEpochDay() in days }.sortedBy { (it) -> it.start }
    if (felt.isEmpty()) return null
    return Report.Part(
        stringResource(R.string.ov_n_symptoms),
        felt.map { (it, day) ->
            val how = listOfNotNull(stringResource(R.string.traxk_symptom_level, it.intensity).firstInText(), it.minutes?.let(::formatMinutes)).joinToString(DOT)
            Report.Line(it.name, of = ReadOn.PAPER.day(day), note = timeOfDay(it.start, zone), more = listOf(how, it.note.trim()).filter { said -> said.isNotEmpty() }.joinToString("\n"))
        },
    )
}

/** The days of the eight weeks that no comparison counts, by what the user said of them. */
@Composable
private fun unusual(asked: Asked): Report.Part? {
    val span = asked.overview.today.let { it - FourWeeks.BOTH + 1..it }
    val lines = SleepDiaryStore.Factor.entries.mapNotNull { factor ->
        val days = asked.unusual.filter { (day, why) -> day in span && factor.key in why }.keys
        if (days.isEmpty()) return@mapNotNull null
        val said = stretches(days).map { of ->
            val first = LocalDate.ofEpochDay(of.first)
            if (of.first == of.last) shortDate(first) else dateRange(first, LocalDate.ofEpochDay(of.last))
        }
        Report.Line(listed(said), of = stringResource(diaryFactorLabel(factor)))
    }
    return if (lines.isEmpty()) null else Report.Part(stringResource(R.string.ov_rep_unusual), lines)
}

/** [days] in their order, those that follow each other as one. */
internal fun stretches(days: Collection<Long>): List<LongRange> = buildList {
    days.sorted().forEach { day -> if (lastOrNull()?.last == day - 1) add(removeAt(lastIndex).first..day) else add(day..day) }
}

/** What stands behind it all, for whoever wants to know, and where what is said of each area comes from. */
@Composable
private fun explained(asked: Asked): Report.Part {
    val days = counted(R.plurals.count_days, DayNumbers.MIN_DAYS)
    val all = listOfNotNull(
        stringResource(R.string.ov_how_lead, days), stringResource(R.string.ov_how_attention), stringResource(R.string.ov_how_mean),
        stringResource(R.string.ov_how_change, days), stringResource(R.string.traxk_exp_how_sure), leastToNotice(),
        if (asked.only == null) stringResource(R.string.ov_how_score) else null,
    ).map { Report.Line(it) }
    val each = asked.views.mapNotNull { view ->
        val said = sources(view.area).map { it.words().replace("\n\n", "\n") }
        if (said.isEmpty()) null else Report.Line(said.joinToString("\n"), of = stringResource(view.area.title))
    }
    return Report.Part(stringResource(R.string.ux_explain), all + each, fine = true)
}

// ---------------------------------------------------------------- What it draws

/** Whether any number of [view] has days enough for a drawing. */
private fun Asked.draws(view: AreaView): Boolean = drawn && view.numbers.any { view.plot(it, overview.today).days.size > 1 }

/** The days of a number on paper, half as large as on a screen: no finger has to find one among them. */
private fun drawing(plot: DayPlot, kind: NumberKind) = Report.Drawing(WIDE, HIGH) { paper ->
    CanvasDrawScope().draw(Density(0.5f), LayoutDirection.Ltr, PaperCanvas(paper), Size(WIDE.toFloat(), HIGH.toFloat())) { drawDays(plot, kind, kind.ink(LightOmbColors), LightOmbColors) }
}

/** In points. */
private const val WIDE = 150
private const val HIGH = 40
