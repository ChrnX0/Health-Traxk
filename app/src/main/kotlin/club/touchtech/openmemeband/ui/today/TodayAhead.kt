package club.touchtech.openmemeband.ui.today

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.ui.FirstFrame
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Begins to read all that Today opens with while Android still puts up the window of [activity], for its first frame to have it. The page asks
 * for it itself, but only once it is composed, and then for one thing after another. It finds the same models and waits for the same readings.
 */
internal fun readTodayAhead(activity: ComponentActivity) {
    val models = ViewModelProvider(activity)
    // What was asked for from outside comes first. And Android may have ended the app with another tab open, and opens it there again.
    if (RouteRequest.pending.value != null || (RouteRequest.tab.value ?: models[Navigator::class].tab) != Tab.TODAY) return
    // The older page shows itself before its day is there.
    if (activity.application.features.state.value.todayClassic) return
    val health = models[HealthViewModel::class]
    val day = health.day.value
    health.viewModelScope.launch {
        readAll(day, models[TodayViewModel::class]::know, models[NewTodayViewModel::class]::know, health::know, models[LightViewModel::class]::know)
    }
}

/** Has every one of [readers] read [day], all at the same time, and waits for the last. */
internal suspend fun readAll(day: LocalDate, vararg readers: suspend (LocalDate) -> Unit) = coroutineScope { readers.forEach { launch { it(day) } } }

/**
 * The day to show: [asked], once it is [read], and until then the one shown before, whole. A day that takes longer than a moment to read is shown
 * all the same, for the page to say that it is being read. The days gone past meanwhile are never shown.
 */
@Composable
internal fun shownDay(asked: LocalDate, today: LocalDate, read: suspend (LocalDate) -> Unit): LocalDate {
    var shown by remember { mutableStateOf(asked) }
    var before by remember { mutableStateOf(asked) }
    LaunchedEffect(asked) {
        val step = ChronoUnit.DAYS.between(before, asked)
        before = asked
        if (asked == shown) return@LaunchedEffect
        val reading = launch { read(asked) }
        // The time of the screen, as in the first frame: the one of the effects goes on by itself.
        withContext(Dispatchers.Main) { withTimeoutOrNull(FirstFrame.LONGEST_MS) { reading.join() } }
        shown = asked
        reading.join()
        // Who goes day by day goes on the same way.
        val next = asked.plusDays(step)
        if (abs(step) == 1L && next <= today) read(next)
    }
    return shown
}

/**
 * What a flow says of [thing], beginning with what is [known] of it. With `collectAsStateWithLifecycle` alone what was said of the thing before
 * would stay under the name of this one, until its own flow says something.
 */
@Composable
internal fun <T> stateOf(thing: Any?, known: () -> T, flow: () -> Flow<T>): State<T> =
    key(thing) { remember { flow() }.collectAsStateWithLifecycle(remember { known() }) }
