package club.touchtech.openmemeband.ui.today

import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.health.LightDay
import club.touchtech.openmemeband.ui.health.DayData
import club.touchtech.openmemeband.ui.health.HealthViewModel
import java.time.LocalDate
import kotlin.math.abs

/**
 * Keeps a day pager (last page = [today]) and the app's selected [day] in step. A swipe that
 * settles on another page selects its day through [onDay]; a day picked anywhere else (the week
 * strip, the arrows, another screen) scrolls the pager there. Only swipes report back, so a
 * scroll we started ourselves can never pick a day on its own.
 */
@Composable
fun SyncDayPager(pager: PagerState, day: LocalDate, today: LocalDate, onDay: (LocalDate) -> Unit) {
    val report by rememberUpdatedState(onDay)
    val still = LocalReduceMotion.current
    val swiped = remember { booleanArrayOf(false) }
    LaunchedEffect(pager) {
        pager.interactionSource.interactions.collect { if (it is DragInteraction.Start) swiped[0] = true }
    }
    LaunchedEffect(pager, today) {
        snapshotFlow { pager.isScrollInProgress }.collect { scrolling ->
            if (!scrolling && swiped[0]) {
                swiped[0] = false
                report(Period.DAY.startAt(pager.currentPage, today))
            }
        }
    }
    LaunchedEffect(pager, day, today) {
        val target = Period.DAY.pageOf(day, today)
        if (pager.currentPage != target) {
            if (!still && abs(target - pager.currentPage) <= 7) pager.animateScrollToPage(target) else pager.scrollToPage(target)
        }
    }
}

/**
 * One day's data for a pager page: what was loaded before shows at once (a day you've been on, or
 * one read ahead), then the page follows the store.
 */
@Composable
fun dayDataOf(health: HealthViewModel, date: LocalDate): DayData? = dayDataState(health, date).value

/** The same, to be read where it is shown: today's changes with each count of the band. */
@Composable
internal fun dayDataState(health: HealthViewModel, date: LocalDate): State<DayData?> {
    val flow = remember(health, date) { health.dayData(date) }
    return flow.collectAsStateWithLifecycle(remember(health, date) { health.cachedDay(date) })
}

/** The same for a day's extras (sleep, workouts, the week's bars, readiness). */
@Composable
fun dayExtrasOf(vm: TodayViewModel, date: LocalDate): DayExtras? {
    val flow = remember(vm, date) { vm.extras(date) }
    val initial = remember(vm, date) { vm.cachedExtras(date) }
    val extras by flow.collectAsStateWithLifecycle(initial)
    return extras
}

/** The light of [date] and of the night that ended on it, read apart from the rest of the day. Null until then. */
@Composable
internal fun lightDayOf(date: LocalDate, vm: LightViewModel = viewModel()): LightDay? {
    val flow = remember(vm, date) { vm.day(date) }
    val day by flow.collectAsStateWithLifecycle(remember(vm, date) { vm.cachedDay(date) })
    return day
}

/** Reads the days either side of [day] ahead, so a swipe or an arrow lands on a page that is already filled in. */
@Composable
fun WarmNeighbourDays(health: HealthViewModel, vm: TodayViewModel, day: LocalDate) {
    LaunchedEffect(health, vm, day) {
        health.warmAround(day)
        vm.warmAround(day)
    }
}
