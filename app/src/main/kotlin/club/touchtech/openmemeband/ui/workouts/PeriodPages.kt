package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Columns
import club.touchtech.openmemeband.ui.components.OmbTopBar
import club.touchtech.openmemeband.ui.components.PageColumn
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.goTo
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.PeriodArrows
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.monthName
import java.time.LocalDate
import kotlinx.coroutines.launch

/**
 * A pushed screen with a page for each calendar week or month, by [period], the running one last: swiped, or turned with the arrows beside the [title].
 * It opens on the one that holds the day [opened], or on the running one. [page] draws the one that begins on the day it's given, is told whether that is
 * the running one, and gets a way to go to the one that another day is in.
 */
@Composable
internal fun PeriodPages(period: Period, title: String, opened: LocalDate? = null, page: @Composable (first: LocalDate, running: Boolean, onPeriod: (LocalDate) -> Unit) -> Unit) {
    val n = nav
    val today = currentDate()
    val firstDay = remember { Period.firstDayOfWeek() }
    val still = LocalReduceMotion.current
    PageColumn(title, Modifier.background(Omb.colors.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        // A fresh pager, should the screen stay open past midnight.
        key(today) {
            val pager = rememberPagerState(initialPage = opened?.let { period.pageOf(it, today, firstDay) } ?: period.last) { period.pages }
            val scope = rememberCoroutineScope()
            val shown = period.startAt(pager.currentPage, today, firstDay)
            val month = period == Period.MONTH
            val newest = pager.currentPage == period.last
            val name = if (month) monthName(shown, inside = newest) else dateRange(shown, period.endOf(shown))
            val show: (LocalDate) -> Unit = { day -> scope.launch { pager.goTo(period.pageOf(day, today, firstDay), still) } }
            Shows(shown)
            OmbTopBar(
                title = title,
                onBack = { n.back() },
                subtitle = if (newest) stringResource(R.string.today_sub, stringResource(if (month) R.string.today_this_month else R.string.today_this_week), name) else name,
                actions = { PeriodArrows(period, canPrevious = pager.currentPage > 0, canNext = !newest) { step -> show(period.shift(shown, step.toLong())) } },
            )
            HorizontalPager(pager, Modifier.page(), key = { it }, verticalAlignment = Alignment.Top) { i ->
                page(period.startAt(i, today, firstDay), i == period.last, show)
            }
        }
    }
}

/**
 * A bar for each period up to the one that is open, which is at the end in full colour, with what is [usual] as a band behind them. A value nobody knows
 * is a grey stub. [says] is what a touched one tells, and a second tap on one before the last calls [onOpen].
 */
@Composable
internal fun PeriodBars(values: List<Int?>, name: String, says: @Composable (Int) -> String?, onOpen: (Int) -> Unit, usual: IntRange? = null) {
    val c = Omb.colors
    val top = maxOf(values.maxOf { it ?: 0 }, usual?.last ?: 0, 1).toFloat()
    ChartScrub(
        slots = values.size,
        name = name,
        // The arrow says that a second tap opens it.
        tip = { i -> says(i)?.let { if (i == values.lastIndex) it else "$it ›" } },
        modifier = Modifier.fillMaxWidth(),
        mirrorInRtl = true,
        onOpen = { i -> if (i in 0 until values.lastIndex) onOpen(i) },
    ) { picked ->
        Box {
            if (usual != null) {
                Canvas(Modifier.matchParentSize()) {
                    val tall = (size.height * (usual.last - usual.first) / top).coerceAtLeast(2.dp.toPx())
                    drawRoundRect(c.move.copy(alpha = USUAL_ALPHA), Offset(0f, size.height * (1 - usual.last / top)), Size(size.width, tall), CornerRadius(6.dp.toPx()))
                }
            }
            Columns(values.size, 110.dp, 5.dp) { i ->
                val color = when {
                    values[i] == null -> c.textSecondary.copy(alpha = 0.3f)
                    i == values.lastIndex -> c.move
                    else -> c.move.copy(alpha = 0.45f)
                }
                listOf((values[i] ?: 0) / top to color.dimmedUnless(i == picked, picked != null))
            }
        }
    }
}

internal const val USUAL_ALPHA = 0.16f
