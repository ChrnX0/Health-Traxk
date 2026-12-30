package club.touchtech.openmemeband.ui.hometest

import android.os.SystemClock
import android.os.VibrationEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.shake
import club.touchtech.openmemeband.protocol.hometest.StandTest
import club.touchtech.openmemeband.protocol.hometest.StandTest.Phase
import club.touchtech.openmemeband.protocol.hometest.StandTry
import club.touchtech.openmemeband.ui.components.*
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.workouts.Card
import club.touchtech.openmemeband.ui.workouts.Note
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The test of lying and standing itself: what to do, and all of the screen to lead through it. */
@Composable
internal fun StandRunScreen(vm: HomeTestsViewModel = viewModel()) {
    val n = nav
    var going by rememberSaveable { mutableStateOf(false) }
    var cut by rememberSaveable { mutableStateOf(false) }
    // Android ended the app in the middle of a test: what was heard is gone, and it is not begun again unasked.
    if (going && vm.standRun == null) {
        going = false
        cut = true
    }
    PushedScreen(stringResource(R.string.stand_try), onBack = { n.back() }) {
        if (cut) item(key = "cut") {
            StatusBanner(Tone.WARN, Indicator.ATTENTION, stringResource(R.string.stand_cut), stringResource(R.string.stand_cut_body), null, {}, Modifier.saidAsOne())
        }
        item(key = "steps") {
            Card { Steps(listOf(R.string.stand_step_wear, R.string.stand_step_lie, R.string.stand_step_measure, R.string.stand_step_up, R.string.stand_step_end).map { stringResource(it) }) }
        }
        item(key = "safe") {
            StatusBanner(Tone.WARN, Indicator.ATTENTION, stringResource(R.string.stand_safe), stringResource(R.string.stand_safe_body), null, {}, Modifier.saidAsOne())
        }
        item(key = "begin") {
            PillButton(
                stringResource(R.string.traxk_breath_start),
                {
                    vm.standRun = StandRun()
                    cut = false
                    going = true
                },
                Modifier.fillMaxWidth(), large = true,
            )
        }
    }
    val run = vm.standRun
    if (going && run != null) {
        StandCover(vm, run, onBack = {
            going = false
            vm.standRun = null
        }) { tried ->
            going = false
            vm.standRun = null
            vm.keepStand(tried)
            n.giveWay(Route.StandRun, Route.StandTest)
        }
    }
}

/** The moments are those of [SystemClock.elapsedRealtime]: they go on while the screen is dark. */
internal class StandRun {
    /** Buzzes the phone for so many milliseconds. Set by the screen that is up. */
    var shake: (Long) -> Unit = {}
    private val began = SystemClock.elapsedRealtime()
    private var stoodAt: Long? = null
    private var stoodSecond = 0L
    private val lying = ArrayList<Pair<Long, Int>>()
    private val standing = ArrayList<Pair<Long, Int>>()
    private var heard = 0L

    var phase by mutableStateOf(Phase.REST)
        private set

    /** What the ring counts down to, in seconds. */
    var left by mutableLongStateOf(StandTest.REST_MS / 1000)
        private set
    var pulse by mutableStateOf<Int?>(null)
        private set
    var dizzy by mutableStateOf(false)

    fun stand() {
        if (phase != Phase.LYING) return
        stoodAt = SystemClock.elapsedRealtime()
        stoodSecond = ScreenClock.millis() / 1000
        shake(BUZZ_MS)
        look(pulse)
    }

    /** A pulse that has just arrived from the band. */
    fun hear(bpm: Int) {
        val now = SystemClock.elapsedRealtime()
        if (bpm <= 0 || now - heard < 1000) return
        heard = now
        val up = stoodAt?.let { now - it }
        if (up == null) lying += (now - began) to bpm else standing += up to bpm
    }

    fun look(bpm: Int?) {
        val now = SystemClock.elapsedRealtime()
        val up = stoodAt?.let { now - it }
        pulse = bpm
        val next = StandTest.phase(now - began, up)
        if (next != phase) {
            phase = next
            if (next != Phase.STANDING) shake(BUZZ_MS)
        }
        val until = when (next) {
            Phase.REST -> StandTest.REST_MS - (now - began)
            Phase.LYING, Phase.OVER -> 0
            Phase.STANDING -> StandTest.ONE_MS - up!!
            Phase.ONE -> StandTest.ONE_MS + StandTest.MEASURE_MS - up!!
            Phase.WAIT -> StandTest.THREE_MS - up!!
            Phase.THREE -> StandTest.THREE_MS + StandTest.MEASURE_MS - up!!
        }
        left = (until + 999) / 1000
    }

    fun tried(): StandTry {
        // Whoever lay past the five minutes: the last minute before getting up is the one that counts.
        val last = lying.lastOrNull()?.first ?: 0
        val rested = lying.map { (at, bpm) -> at - (last - StandTest.REST_MS).coerceAtLeast(0) to bpm }
        return StandTry(stoodSecond, StandTest.pulses(rested, standing), dizzy)
    }

    private companion object {
        const val BUZZ_MS = 600L
    }
}

@Composable
private fun StandCover(vm: HomeTestsViewModel, run: StandRun, onBack: () -> Unit, onMade: (StandTry) -> Unit) = WholeScreen(onBack) {
    val c = Omb.colors
    val context = LocalContext.current
    SideEffect { run.shake = { context.shake(VibrationEffect.createOneShot(it, VibrationEffect.DEFAULT_AMPLITUDE)) } }
    ScreenDoesNotTurn()
    ScreenStaysOn(true)
    DisposableEffect(vm) {
        vm.watchPulse(true)
        onDispose { vm.watchPulse(false) }
    }
    LaunchedEffect(run) { vm.pulses.collect { stats -> stats.heartRate?.let(run::hear) } }
    LaunchedEffect(run) {
        withContext(Dispatchers.Main) {
            while (run.phase != Phase.OVER) {
                run.look(vm.pulse)
                delay(250)
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(c.surface).safeDrawingPadding()) {
        val ring = ringIn(maxWidth, maxHeight)
        Column(Modifier.fillMaxSize()) {
            PillButton(stringResource(R.string.cancel), onBack, Modifier.padding(8.dp), PillStyle.TEXT)
            CoverMiddle {
                val phase = run.phase
                if (phase != Phase.LYING && phase != Phase.OVER) {
                    TimeRing(ring, c.move, { 0f }) { Text("%d:%02d".format(run.left / 60, run.left % 60), style = Omb.text.figureHero, color = c.text) }
                }
                CoverHeadline(
                    stringResource(
                        when (phase) {
                            Phase.REST -> R.string.stand_cover_rest
                            Phase.LYING -> R.string.stand_cover_lying
                            Phase.STANDING, Phase.WAIT -> R.string.stand_cover_stand
                            Phase.ONE -> R.string.stand_cover_one
                            Phase.THREE -> R.string.stand_cover_three
                            Phase.OVER -> R.string.stand_cover_over
                        },
                    ),
                    Modifier.saidWhenChanged(),
                )
                CoverNote(run.pulse?.let { stringResource(R.string.stand_cover_pulse, it) } ?: stringResource(R.string.stand_cover_no_pulse))
                if (phase == Phase.LYING) PillButton(stringResource(R.string.stand_cover_up), run::stand, Modifier.fillMaxWidth(), large = true)
                if (phase == Phase.OVER) {
                    SwitchListRow(stringResource(R.string.stand_dizzy), checked = run.dizzy) { run.dizzy = it }
                    PillButton(stringResource(R.string.stand_see), { onMade(run.tried()) }, Modifier.fillMaxWidth(), large = true)
                }
            }
        }
    }
}
