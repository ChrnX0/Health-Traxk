package club.touchtech.openmemeband.ui.hometest

import club.touchtech.openmemeband.features.shake
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.workouts.Card
import android.os.SystemClock
import android.os.VibrationEffect
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.hometest.ChairTry
import club.touchtech.openmemeband.ui.components.*
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** The five rises themselves: what to do, and all of the screen to keep the time on. */
@Composable
internal fun ChairTryScreen(vm: HomeTestsViewModel = viewModel()) {
    val n = nav
    var sitting by rememberSaveable { mutableStateOf(false) }
    PushedScreen(stringResource(R.string.chair_try), onBack = { n.back() }) {
        item(key = "steps") {
            Card { Steps(listOf(R.string.chair_step_chair, R.string.chair_step_sit, R.string.chair_step_hold, R.string.chair_step_go, R.string.chair_step_end).map { stringResource(it) }) }
        }
        item(key = "safe") {
            StatusBanner(Tone.WARN, Indicator.ATTENTION, stringResource(R.string.chair_safe), stringResource(R.string.chair_safe_body), null, {}, Modifier.saidAsOne())
        }
        item(key = "begin") { PillButton(stringResource(R.string.traxk_breath_start), { sitting = true }, Modifier.fillMaxWidth(), large = true) }
    }
    if (sitting) {
        ChairCover(onBack = { sitting = false }) { begun, seconds ->
            sitting = false
            vm.keepChair(ChairTry(begun, seconds))
            n.giveWay(Route.ChairTry, Route.ChairTest)
        }
    }
}

/**
 * The time of one test. A touch begins a count of three, felt in the hand as the screen can't be seen against the chest, and the next one after "go" ends
 * the time. The moments are those of [SystemClock.uptimeMillis], as Android gives them to a touch.
 */
private class Rising(private val shake: (Long) -> Unit, private val onMade: (Long, Double) -> Unit) {
    /** When the count began, and null before it did. */
    var asked by mutableStateOf<Long?>(null)
        private set

    /** What is left of the count, then 0 while the time runs. */
    var left by mutableIntStateOf(COUNT)
        private set
    var goneMs by mutableLongStateOf(0L)
        private set

    /** Why the last one was no test. */
    var why by mutableStateOf<Int?>(null)
        private set

    private val go get() = asked?.plus(COUNT * 1000L)

    fun touched(at: Long) {
        val from = go
        when {
            from == null -> {
                asked = at
                left = COUNT
                goneMs = 0
                why = null
                shake(TICK_MS)
            }
            // A graze while the phone finds its place against the chest.
            at < from -> Unit
            at - from < LEAST_MS -> none(R.string.chair_too_quick)
            else -> {
                // Of tenths, as it is read.
                val seconds = ((at - from) / 100.0).roundToInt() / 10.0
                asked = null
                onMade(from, seconds)
            }
        }
    }

    fun look(now: Long) {
        val from = go ?: return
        if (now >= from) {
            if (left > 0) shake(GO_MS)
            left = 0
            goneMs = now - from
            if (goneMs > MOST_MS) none(R.string.chair_too_long)
        } else {
            val still = ((from - now + 999) / 1000).toInt()
            if (still < left) {
                left = still
                shake(TICK_MS)
            }
        }
    }

    fun lost() {
        if (asked != null) none(R.string.chair_lost)
    }

    private fun none(@StringRes reason: Int) {
        asked = null
        why = reason
    }

    companion object {
        const val COUNT = 3

        /** Nobody rises five times in less. */
        private const val LEAST_MS = 3_000L
        private const val MOST_MS = 90_000L
        private const val TICK_MS = 100L
        private const val GO_MS = 600L
    }
}

/** [onMade] is told the second of "go" and how many seconds went by to the touch that ended it. */
@Composable
private fun ChairCover(onBack: () -> Unit, onMade: (begun: Long, seconds: Double) -> Unit) = WholeScreen(onBack) {
    val c = Omb.colors
    val context = LocalContext.current
    val made by rememberUpdatedState(onMade)
    val rising = remember {
        Rising(shake = { context.shake(VibrationEffect.createOneShot(it, VibrationEffect.DEFAULT_AMPLITUDE)) }) { from, seconds ->
            made((ScreenClock.millis() - (SystemClock.uptimeMillis() - from)) / 1000, seconds)
        }
    }
    ScreenDoesNotTurn()
    ScreenStaysOn(true)
    LifecycleStartEffect(rising) { onStopOrDispose { rising.lost() } }
    val asked = rising.asked
    LaunchedEffect(asked) {
        // There a delay goes by the clock of the touches.
        if (asked != null) withContext(Dispatchers.Main) {
            while (rising.asked != null) {
                rising.look(SystemClock.uptimeMillis())
                delay(50)
            }
        }
    }
    val name = stringResource(R.string.chair_try)
    val counting = asked != null && rising.left > 0
    val running = asked != null && rising.left == 0
    val does = stringResource(if (asked != null) R.string.traxk_breath_stop else R.string.traxk_breath_start)
    val seconds by remember { derivedStateOf { (rising.goneMs / 1000).toInt() } }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(c.surface)
            .systemGestureExclusion()
            .oneFinger({ rising.touched(it) }, onLift = {}, onLost = {})
            .semantics(mergeDescendants = true) {
                paneTitle = name
                onClick(does) {
                    rising.touched(SystemClock.uptimeMillis())
                    true
                }
            }
            .safeDrawingPadding(),
    ) {
        val ring = ringIn(maxWidth, maxHeight)
        Column(Modifier.fillMaxSize()) {
            if (asked == null) PillButton(stringResource(R.string.cancel), onBack, Modifier.padding(8.dp), PillStyle.TEXT)
            CoverMiddle {
                TimeRing(ring, c.move, { rising.goneMs / 30_000f }) {
                    when {
                        counting -> Text("${rising.left}", style = Omb.text.figureHero, color = c.text)
                        running -> Text("$seconds", Modifier.forTheEye(), style = Omb.text.figureHero, color = c.text)
                        else -> Icon(painterResource(R.drawable.ic_chair), null, Modifier.size(72.dp), tint = c.move)
                    }
                }
                CoverHeadline(
                    stringResource(
                        when {
                            counting -> R.string.chair_cover_wait
                            running -> R.string.chair_cover_stop
                            else -> R.string.chair_cover_touch
                        },
                    ),
                    Modifier.saidWhenChanged(),
                )
                rising.why?.let { CoverNote(stringResource(it), Modifier.saidWhenChanged()) }
            }
        }
    }
}
