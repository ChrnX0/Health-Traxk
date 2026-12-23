package club.touchtech.openmemeband.ui.today

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.protocol.activity.ActiveDay
import club.touchtech.openmemeband.protocol.activity.ActiveMinutes
import club.touchtech.openmemeband.protocol.activity.ActiveWeek
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.DataTableSheet
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbTopBar
import club.touchtech.openmemeband.ui.components.QualityMark
import club.touchtech.openmemeband.ui.components.TableButton
import club.touchtech.openmemeband.ui.components.TableRow
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.goTo
import club.touchtech.openmemeband.ui.workouts.sportIcon
import java.time.LocalDate
import java.time.format.TextStyle
import kotlin.math.min
import kotlinx.coroutines.launch

/** Every amount here is in moderate minutes, a vigorous one counting as two: what is recommended is written that way. */
private const val MODERATE_ALPHA = 0.45f
private const val TRACK_ALPHA = 0.18f

/** A day's chart is never taller than this many minutes would make it, so that three of them don't look like an effort. */
private const val DAY_SCALE = 30

/** Workouts listed one by one; the others are added up in one row. */
private const val LISTED = 7

/** The week's active minutes held against what is recommended: by day, by where they came from, and beside the weeks before. */
@Composable
internal fun ActiveScreen(day: LocalDate?, vm: ActiveViewModel = viewModel()) {
    val navigator = nav
    val today = currentDate()
    val firstDay = remember { Period.firstDayOfWeek() }
    val still = LocalReduceMotion.current
    Column(Modifier.fillMaxSize().background(Omb.colors.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        // A fresh pager, should the screen stay open past midnight.
        key(today) {
            val pager = rememberPagerState(initialPage = Period.WEEK.pageOf(day ?: today, today, firstDay)) { Period.WEEK.pages }
            val scope = rememberCoroutineScope()
            val shown = Period.WEEK.startAt(pager.currentPage, today, firstDay)
            val dates = dateRange(shown, Period.WEEK.endOf(shown))
            val newest = pager.currentPage == Period.WEEK.last
            val show: (LocalDate) -> Unit = { first -> scope.launch { pager.goTo(Period.WEEK.pageOf(first, today, firstDay), still) } }
            OmbTopBar(
                title = stringResource(R.string.active_title),
                onBack = { navigator.back() },
                subtitle = if (newest) stringResource(R.string.today_sub, stringResource(R.string.today_this_week), dates) else dates,
                actions = {
                    PeriodArrows(Period.WEEK, canPrevious = pager.currentPage > 0, canNext = !newest) { step -> show(shown.plusWeeks(step.toLong())) }
                },
            )
            HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), key = { it }, verticalAlignment = Alignment.Top) { page ->
                WeekPage(vm, Period.WEEK.startAt(page, today, firstDay), show)
            }
        }
    }
}

@Composable
private fun WeekPage(vm: ActiveViewModel, first: LocalDate, onWeek: (LocalDate) -> Unit) {
    val flow = remember(first) { vm.page(first) }
    val page by flow.collectAsStateWithLifecycle(remember(first) { vm.cached(first) })
    var table by rememberSaveable { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val p = page ?: return@LazyColumn
        val read = p.week.past.any { it.minutes != null }
        val usable = read && p.week.quality.usable
        if (read) item(key = "total") { TotalCard(p) } else item(key = "empty") { NoDataCard(stringResource(R.string.today_no_data_week)) }
        if (usable) {
            item(key = "days") { DaysCard(p.week) }
            if (p.workouts.isNotEmpty()) item(key = "sources") { SourcesCard(p) }
        }
        if (p.weeks.dropLast(1).any { it.quality.usable }) item(key = "weeks") { WeeksCard(p.weeks, onWeek) }
        if (usable) item(key = "table") { TableButton({ table = true }) }
        item(key = "nav-bar") { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
    }
    val shown = page
    if (table && shown != null) {
        val strength = stringResource(R.string.active_strength)
        val rows = shown.week.past.map { TableRow(dayName(it.date), listOfNotNull(split(it.minutes), strength.takeIf { _ -> it.strength }).joinToString(" · ")) }
        DataTableSheet(stringResource(R.string.active_per_day), rows) { table = false }
    }
}

@Composable
private fun TotalCard(page: ActivePage) {
    val c = Omb.colors
    val week = page.week
    DetailCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.active_total), Modifier.weight(1f), style = Omb.text.cardTitle, color = c.text)
            QualityMark(week.quality)
        }
        if (!week.quality.usable) {
            Text(stringResource(R.string.active_not_enough), style = Omb.text.body, color = c.textSecondary)
        } else {
            FigureOf(formatInt(week.points), stringResource(R.string.active_of_minimum, ActiveWeek.MINIMUM), c.text)
            Meter(week.points)
            Text(verdict(week), style = Omb.text.body, color = c.text)
            HeroStats(
                c.text,
                stringResource(R.string.active_moderate) to minutesText(week.minutes.moderate),
                stringResource(R.string.active_vigorous) to minutesText(week.minutes.vigorous),
            )
            val notes = listOfNotNull(
                page.usual?.let { stringResource(R.string.active_usual, it.weeks, formatInt(it.points)) },
                week.unread.takeIf { it > 0 }?.let { counted(R.plurals.active_unread, it) },
                week.estimated.takeIf { it > 0 }?.let { counted(R.plurals.active_estimated, it) },
            )
            notes.forEach { Text(it, style = Omb.text.rowSub, color = c.textSecondary) }
        }
        Explain(
            stringResource(R.string.active_how_band), stringResource(R.string.active_how_who),
            stringResource(R.string.active_how_strength), stringResource(R.string.active_how_gaps),
        )
    }
}

/** From nothing to the top of what is recommended, in two halves that meet at the minimum. */
@Composable
private fun Meter(points: Int) {
    val c = Omb.colors
    val spoken = stringResource(R.string.active_meter, ActiveWeek.RANGE_END, ActiveWeek.MINIMUM)
    Column(Modifier.clearAndSetSemantics { contentDescription = spoken }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            val half = (ActiveWeek.RANGE_END - ActiveWeek.MINIMUM).toFloat()
            Track(points / ActiveWeek.MINIMUM.toFloat(), c.move.copy(alpha = TRACK_ALPHA), c.move, 12.dp, Modifier.weight(1f))
            Track((points - ActiveWeek.MINIMUM) / half, c.move.copy(alpha = TRACK_ALPHA), c.move, 12.dp, Modifier.weight(1f))
        }
        Ends("0", minutesText(ActiveWeek.MINIMUM), minutesText(ActiveWeek.RANGE_END))
    }
}

/** What is written under the start, the middle and the end of a chart. */
@Composable
private fun Ends(start: String, middle: String, end: String) {
    Row(Modifier.fillMaxWidth()) {
        listOf(start to TextAlign.Start, middle to TextAlign.Center, end to TextAlign.End).forEach { (text, align) ->
            Text(text, Modifier.weight(1f), style = Omb.text.meta, color = Omb.colors.textSecondary, textAlign = align)
        }
    }
}

@Composable
private fun verdict(week: ActiveWeek): String {
    val end = week.days.last().date
    val over = end.isBefore(week.today)
    val (low, high) = ActiveWeek.MINIMUM to ActiveWeek.RANGE_END
    return when (week.standing) {
        ActiveWeek.Standing.BELOW -> {
            val left = counted(R.plurals.active_left, week.left)
            val pace = week.perDay
            when {
                over || pace == null -> stringResource(R.string.active_was_below, week.left)
                end == week.today -> stringResource(R.string.active_left_last_day, left)
                else -> stringResource(R.string.active_left_pace, left, pace, end.dayOfWeek.getDisplayName(TextStyle.FULL, LocalConfiguration.current.locales[0]))
            }
        }
        ActiveWeek.Standing.WITHIN -> stringResource(if (over) R.string.active_was_within else R.string.active_within, low, high)
        ActiveWeek.Standing.ABOVE -> stringResource(if (over) R.string.active_was_above else R.string.active_above, high)
    }
}

@Composable
private fun DaysCard(week: ActiveWeek) {
    val c = Omb.colors
    val best = week.past.maxByOrNull { it.minutes?.points ?: 0 }?.takeIf { (it.minutes?.points ?: 0) > 0 }
    DetailCard {
        CardHeader(
            stringResource(R.string.today_each_day),
            best?.let { stringResource(R.string.active_best_day, shortDay(it.date), minutesText(it.minutes!!.points)) },
        )
        DayColumns(week)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LegendItem(c.move.copy(alpha = MODERATE_ALPHA), stringResource(R.string.active_moderate))
            LegendItem(c.move, stringResource(R.string.active_vigorous))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(painterResource(R.drawable.ic_fitness_center), null, Modifier.size(20.dp), tint = c.move)
            Text(strengthText(week.strengthDays), style = Omb.text.rowSub, color = c.text)
        }
    }
}

@Composable
private fun strengthText(days: Int): String = when {
    days == 0 -> stringResource(R.string.active_strength_none)
    days < ActiveWeek.STRENGTH_DAYS -> counted(R.plurals.active_strength_some, days)
    else -> counted(R.plurals.active_strength_done, days)
}

/** A column per day: moderate minutes at the foot and vigorous ones, twice as tall for what they count, on top. */
@Composable
private fun DayColumns(week: ActiveWeek) {
    val c = Omb.colors
    val days = week.days
    val top = maxOf(days.maxOf { it.minutes?.points ?: 0 }, DAY_SCALE).toFloat()
    val spoken = stringResource(R.string.active_per_day)
    val strength = stringResource(R.string.active_strength)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ChartScrub(
            slots = days.size,
            tip = { i -> days.getOrNull(i)?.takeIf { !it.date.isAfter(week.today) }?.let { stringResource(R.string.today_sub, shortDay(it.date), split(it.minutes)) } },
            modifier = Modifier.fillMaxWidth(),
            mirrorInRtl = true,
        ) { picked ->
            Columns(days.size, 140.dp, DAY_GAP, spoken) { i ->
                val minutes = days[i].minutes
                fun Color.lit() = dimmedUnless(i == picked, picked != null)
                when {
                    days[i].date.isAfter(week.today) -> emptyList()
                    minutes == null -> listOf(0f to c.textSecondary.copy(alpha = 0.3f).lit())
                    minutes.total == 0 -> listOf(0f to c.move.copy(alpha = MODERATE_ALPHA).lit())
                    else -> listOf(minutes.moderate / top to c.move.copy(alpha = MODERATE_ALPHA).lit(), 2 * minutes.vigorous / top to c.move.lit()).filter { it.first > 0 }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(DAY_GAP)) {
            days.forEach { day ->
                val isToday = day.date == week.today
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        weekdayLetter(day.date),
                        style = Omb.text.meta.copy(fontWeight = if (isToday) FontWeight.ExtraBold else FontWeight.Bold),
                        color = if (isToday) c.primary else c.textSecondary,
                    )
                    if (day.strength && !day.date.isAfter(week.today)) Icon(painterResource(R.drawable.ic_fitness_center), strength, Modifier.size(14.dp), tint = c.move)
                }
            }
        }
    }
}

private val DAY_GAP = 8.dp

/**
 * [count] columns side by side, each piled up from what [pile] gives: shares of the height with their colour, the lowest
 * first. A share of nothing is a stub; no shares leave the place empty.
 */
@Composable
private fun Columns(count: Int, height: Dp, gap: Dp, description: String, line: Float? = null, pile: (Int) -> List<Pair<Float, Color>>) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dashes = Omb.colors.textSecondary.copy(alpha = 0.7f)
    Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        val wide = (size.width - gap.toPx() * (count - 1)) / count
        repeat(count) { i -> column((if (rtl) count - 1 - i else i) * (wide + gap.toPx()), wide, pile(i)) }
        if (line != null) {
            val y = size.height * (1 - line)
            drawLine(dashes, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
        }
    }
}

private fun DrawScope.column(x: Float, wide: Float, pile: List<Pair<Float, Color>>) {
    var foot = size.height
    pile.forEachIndexed { i, (share, color) ->
        val last = i == pile.lastIndex
        val tall = maxOf(share * size.height, 3.dp.toPx())
        // The line between two pieces is the card showing through.
        val head = foot - tall + if (last) 0f else 2.dp.toPx()
        val round = if (last) CornerRadius(min(4.dp.toPx(), wide / 2)) else CornerRadius.Zero
        drawPath(Path().apply { addRoundRect(RoundRect(x, min(head, foot), x + wide, foot, topLeftCornerRadius = round, topRightCornerRadius = round)) }, color)
        foot -= tall
    }
}

/** What each recorded workout brought, and what came from everything else. */
@Composable
private fun SourcesCard(page: ActivePage) {
    val navigator = nav
    val clock = rememberClock()
    val brought = page.week.workouts
    val workouts = page.workouts.values.map { it to (brought[it.start] ?: ActiveMinutes.NONE) }.sortedWith(compareByDescending<Pair<*, ActiveMinutes>> { it.second.points })
    val listed = if (workouts.size > LISTED) workouts.take(LISTED - 1) else workouts
    val rest = workouts.drop(listed.size)
    val elsewhere = page.week.elsewhere
    val others = rest.fold(ActiveMinutes.NONE) { sum, (_, minutes) -> sum + minutes }
    val most = maxOf(listed.firstOrNull()?.second?.points ?: 0, elsewhere.points, others.points, 1).toFloat()
    DetailCard {
        CardHeader(stringResource(R.string.active_sources))
        listed.forEach { (workout, minutes) ->
            val sport = Sports.of(workout)
            Source(sportIcon(sport), stringResource(sport.nameRes), readingTime(workout.start, clock), minutes, most) { navigator.push(Route.Workout(workout.start)) }
        }
        if (rest.isNotEmpty()) Source(R.drawable.ic_directions_run, counted(R.plurals.active_more_workouts, rest.size), null, others, most)
        Source(R.drawable.ic_directions_walk, stringResource(R.string.active_elsewhere), null, elsewhere, most)
    }
}

@Composable
private fun Source(@DrawableRes icon: Int, name: String, whenText: String?, minutes: ActiveMinutes, most: Float, onOpen: (() -> Unit)? = null) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().clip(OmbShapes.small).then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Disc(icon, c.move.copy(alpha = TRACK_ALPHA), c.text)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, Modifier.weight(1f), style = Omb.text.rowTitle, color = c.text)
                Text(minutesText(minutes.points), style = Omb.text.rowTitle.copy(fontWeight = FontWeight.Bold), color = c.text)
            }
            Track(minutes.points / most, c.move.copy(alpha = TRACK_ALPHA), c.move, 6.dp)
            val parts = split(minutes)
            Text(if (whenText != null) stringResource(R.string.today_sub, whenText, parts) else parts, style = Omb.text.rowSub, color = c.textSecondary)
        }
        if (onOpen != null) Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = c.textSecondary) else Spacer(Modifier.size(20.dp))
    }
}

/** The weeks up to this one, which is at the end in full colour, with the recommended minimum across them. */
@Composable
private fun WeeksCard(weeks: List<ActiveWeek>, onWeek: (LocalDate) -> Unit) {
    val c = Omb.colors
    val locale = LocalConfiguration.current.locales[0]
    val top = maxOf(weeks.maxOf { if (it.quality.usable) it.points else 0 }, ActiveWeek.MINIMUM).toFloat()
    DetailCard {
        CardHeader(stringResource(R.string.active_by_week), stringResource(R.string.active_minimum, ActiveWeek.MINIMUM))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ChartScrub(
                slots = weeks.size,
                tip = { i ->
                    weeks.getOrNull(i)?.let { week ->
                        val says = stringResource(R.string.today_sub, dateRange(week.days.first().date, week.days.last().date), weekText(week))
                        // The arrow says a second tap opens the week.
                        if (i == weeks.lastIndex) says else "$says ›"
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                mirrorInRtl = true,
                onOpen = { i -> if (i in 0 until weeks.lastIndex) onWeek(weeks[i].days.first().date) },
            ) { picked ->
                Columns(weeks.size, 110.dp, 5.dp, stringResource(R.string.active_by_week_spoken, weeks.size), line = ActiveWeek.MINIMUM / top) { i ->
                    val color = when {
                        !weeks[i].quality.usable -> c.textSecondary.copy(alpha = 0.3f)
                        i == weeks.lastIndex -> c.move
                        else -> c.move.copy(alpha = MODERATE_ALPHA)
                    }
                    listOf((if (weeks[i].quality.usable) weeks[i].points / top else 0f) to color.dimmedUnless(i == picked, picked != null))
                }
            }
            val day = ShortDate.DAY.format(locale)
            Ends(day.format(weeks.first().days.first().date), day.format(weeks[weeks.size / 2].days.first().date), day.format(weeks.last().days.first().date))
        }
    }
}

/** "96 min", or why there is no number. */
@Composable
internal fun weekText(week: ActiveWeek): String = when {
    week.quality.usable -> minutesText(week.points)
    week.past.any { it.minutes != null } -> stringResource(R.string.active_few)
    else -> stringResource(R.string.today_no_readings)
}

/** Always in minutes: what is recommended is, and "2h 30m" beside "150 min" has to be worked out. */
@Composable
internal fun minutesText(minutes: Int): String = stringResource(R.string.active_min, formatInt(minutes))

/** "30 moderados, 10 intensos", in minutes as measured. */
@Composable
private fun split(minutes: ActiveMinutes?): String {
    if (minutes == null) return stringResource(R.string.today_no_readings)
    val moderate = minutes.moderate.takeIf { it > 0 }?.let { counted(R.plurals.active_n_moderate, it) }
    val vigorous = minutes.vigorous.takeIf { it > 0 }?.let { counted(R.plurals.active_n_vigorous, it) }
    return if (moderate != null && vigorous != null) stringResource(R.string.active_and, moderate, vigorous) else moderate ?: vigorous ?: stringResource(R.string.active_none)
}
