package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.OmbTopBar
import club.touchtech.openmemeband.ui.components.PageColumn
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.goTo
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.PeriodArrows
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.dateRange
import java.time.LocalDate
import kotlinx.coroutines.launch

/**
 * A pushed screen with a page for each calendar week, the running one last: swiped, or turned with the arrows beside the [title]. [page] draws the week that
 * begins on the day it's given, is told whether that is the running one, and gets a way to go to the week that another day is in.
 */
@Composable
internal fun WeekPages(title: String, page: @Composable (first: LocalDate, running: Boolean, onWeek: (LocalDate) -> Unit) -> Unit) {
    val n = nav
    val today = currentDate()
    val firstDay = remember { Period.firstDayOfWeek() }
    val still = LocalReduceMotion.current
    PageColumn(Modifier.background(Omb.colors.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        // A fresh pager, should the screen stay open past midnight.
        key(today) {
            val pager = rememberPagerState(initialPage = Period.WEEK.last) { Period.WEEK.pages }
            val scope = rememberCoroutineScope()
            val shown = Period.WEEK.startAt(pager.currentPage, today, firstDay)
            val dates = dateRange(shown, Period.WEEK.endOf(shown))
            val newest = pager.currentPage == Period.WEEK.last
            val show: (LocalDate) -> Unit = { day -> scope.launch { pager.goTo(Period.WEEK.pageOf(day, today, firstDay), still) } }
            Shows(shown)
            OmbTopBar(
                title = title,
                onBack = { n.back() },
                subtitle = if (newest) stringResource(R.string.today_sub, stringResource(R.string.today_this_week), dates) else dates,
                actions = { PeriodArrows(Period.WEEK, canPrevious = pager.currentPage > 0, canNext = !newest) { step -> show(shown.plusWeeks(step.toLong())) } },
            )
            HorizontalPager(pager, Modifier.page(), key = { it }, verticalAlignment = Alignment.Top) { i ->
                page(Period.WEEK.startAt(i, today, firstDay), i == Period.WEEK.last, show)
            }
        }
    }
}
