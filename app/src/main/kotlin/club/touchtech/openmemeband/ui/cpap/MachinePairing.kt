package club.touchtech.openmemeband.ui.cpap

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.airsense.AirSenseNear
import club.touchtech.openmemeband.airsense.AirSenseOwner
import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.airsense.AirSenseSession
import club.touchtech.openmemeband.airsense.AirSenseStep
import club.touchtech.openmemeband.airsense.AirSenseTrouble
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NumbersOnly
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.components.Ways
import club.touchtech.openmemeband.ui.omron.ScreenStaysOn
import club.touchtech.openmemeband.ui.omron.Steps
import club.touchtech.openmemeband.ui.omron.rememberOmronWay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How many numbers the machine shows. */
private const val CODE_LENGTH = 4

/** The code is no number: a zero in front is part of it. */
private val CODE_ONLY = NumbersOnly(CODE_LENGTH)

/**
 * An AirSense 11 being paired: how far it is, what only the person can tell and what they typed. The page keeps it while the phone turns, and nothing of it
 * is ever written down. Closing the sheet gives up, unless the machine already has the code.
 */
internal class MachinePairing(private val reader: AirSenseReader) : RetainObserver {
    /** What the person is asked. */
    sealed interface Ask {
        /** Which of those that are [near] is theirs. */
        class Which(val near: StateFlow<List<AirSenseNear>>, val answer: CompletableDeferred<AirSenseNear>) : Ask

        /** The code that the machine shows. Null when they want another one. */
        class Code(val answer: CompletableDeferred<String?>) : Ask

        /** Whether they are ready for another code, after [trouble] with the one before. */
        class Another(val trouble: AirSenseTrouble, val answer: CompletableDeferred<Unit>) : Ask
    }

    var open by mutableStateOf(false)
        private set

    /** How far the pairing is. Null when none is going on. */
    var step by mutableStateOf<AirSenseStep?>(null)
        private set

    /** What stood in the way of the last try. */
    var no by mutableStateOf<AirSenseTrouble?>(null)
        private set
    var ask by mutableStateOf<Ask?>(null)
        private set

    /** The machine has shown a code. Whatever is waited for from then on, the sheet stays with the field for it. */
    var coding by mutableStateOf(false)
        private set

    // A new one for each code: a field also remembers what was taken back from it.
    var code by mutableStateOf(TextFieldState())
        private set

    /** The seconds that the machine still waits for the code. */
    var left by mutableIntStateOf(0)
        private set

    /** The machine has what was typed. Whoever leaves now doesn't undo it. */
    var proving by mutableStateOf(false)
        private set

    /** Whether something is going on that a dark screen would end. What waits for the person alone may wait for hours. */
    val busy: Boolean get() = step != null && ask.let { it == null || it is Ask.Code }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val owner = object : AirSenseOwner {
        override suspend fun which(near: StateFlow<List<AirSenseNear>>): AirSenseNear {
            val answer = CompletableDeferred<AirSenseNear>()
            return asking(Ask.Which(near, answer)) { answer.await() }
        }

        override suspend fun code(): String? {
            val answer = CompletableDeferred<String?>()
            val inTime = asking(Ask.Code(answer)) {
                code = TextFieldState()
                coding = true
                // The machine goes on counting while the phone sleeps.
                val end = SystemClock.elapsedRealtime() + AirSenseSession.CODE_MS
                var still = AirSenseSession.CODE_MS
                while (still > 0) {
                    left = ((still + 999) / 1_000).toInt()
                    if (withTimeoutOrNull((still - 1) % 1_000 + 1) { answer.join() } != null) return@asking true
                    still = end - SystemClock.elapsedRealtime()
                }
                false
            }
            if (inTime) return answer.await()
            ready(AirSenseTrouble.LATE_CODE)
            return null
        }

        override suspend fun ready(trouble: AirSenseTrouble) {
            val answer = CompletableDeferred<Unit>()
            asking(Ask.Another(trouble, answer)) { answer.await() }
        }
    }

    private suspend fun <T> asking(what: Ask, wait: suspend () -> T): T = withContext(Dispatchers.Main.immediate) {
        ask = what
        proving = false
        try {
            wait()
        } finally {
            // Whoever left may already be asked for something else.
            if (ask === what) ask = null
        }
    }

    fun open() {
        open = true
    }

    /** Waits for the machine to call, and has it show its code. */
    fun search() {
        if (!open || step != null) return
        no = null
        step = AirSenseStep.Looking
        scope.launch {
            // The reader tells of its steps from another thread. Taken over here, none of them comes after the search was left.
            val told = MutableStateFlow<AirSenseStep>(AirSenseStep.Looking)
            val shown = launch { told.collect { step = it } }
            val trouble = reader.pair(owner) { told.value = it }
            shown.cancel()
            if (trouble == null) close() else {
                rest()
                no = trouble
            }
        }
    }

    fun pick(near: AirSenseNear) {
        (ask as? Ask.Which)?.answer?.complete(near)
    }

    fun send() {
        val asked = ask as? Ask.Code ?: return
        if (code.text.length < CODE_LENGTH) return
        proving = true
        asked.answer.complete(code.text.toString())
    }

    /** Has the machine show another code. */
    fun another() {
        when (val asked = ask) {
            is Ask.Code -> asked.answer.complete(null)
            is Ask.Another -> asked.answer.complete(Unit)
            is Ask.Which, null -> return
        }
        code = TextFieldState()
    }

    /** Leaves the search, and stays on the sheet. With the code already at the machine, what comes of it is told by the page. */
    fun leave() {
        if (proving) return close()
        scope.coroutineContext.cancelChildren()
        rest()
    }

    fun close() {
        scope.coroutineContext.cancelChildren()
        rest()
        no = null
        open = false
    }

    private fun rest() {
        step = null
        ask = null
        coding = false
        proving = false
        code.clearText()
        code = TextFieldState()
        left = 0
    }

    override fun onRetained() = Unit
    override fun onEnteredComposition() = Unit
    override fun onExitedComposition() = Unit
    override fun onRetired() = end()
    override fun onUnused() = end()

    private fun end() {
        close()
        scope.cancel()
    }
}

@Composable
internal fun MachinePairingSheet(pairing: MachinePairing) = OmbSheet(onDismiss = { pairing.close() }) {
    ScreenStaysOn(pairing.busy)
    when (val ask = pairing.ask) {
        is MachinePairing.Ask.Which -> WhichStep(pairing, ask.near)
        is MachinePairing.Ask.Another -> AnotherStep(pairing, ask.trouble)
        is MachinePairing.Ask.Code, null -> if (pairing.coding) CodeStep(pairing) else SearchStep(pairing)
    }
}

/** What to do with the machine, in sight until it shows its code: the person goes from one screen to the other. */
@Composable
private fun SearchStep(pairing: MachinePairing) {
    val search = rememberOmronWay { pairing.search() }
    SheetHead(stringResource(R.string.airsense_pair))
    Steps(listOf(R.string.airsense_step_near, R.string.airsense_step_myair, R.string.airsense_step_screen, R.string.airsense_step_code).map { stringResource(it) })
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        pairing.no?.let { MachineTroubleBanner(it) }
        when (pairing.step) {
            null -> SheetFoot(stringResource(if (pairing.no == null) R.string.omron_search else R.string.band_retry), search) { Cancel { pairing.close() } }
            AirSenseStep.Looking -> Waiting(stringResource(R.string.airsense_looking), stringResource(R.string.airsense_looking_sub)) { pairing.leave() }
            else -> Waiting(stringResource(R.string.bn_connecting), stringResource(R.string.airsense_connecting_sub)) { pairing.leave() }
        }
    }
}

@Composable
private fun Waiting(title: String, todo: String, onLeave: () -> Unit) {
    StatusBanner(Tone.INFO, Indicator.SPINNER, title, todo, null, {})
    Ways { Cancel(onLeave) }
}

/** Those that are near, told apart by the end of the number that is on each one. */
@Composable
private fun WhichStep(pairing: MachinePairing, near: StateFlow<List<AirSenseNear>>) {
    val machines by near.collectAsStateWithLifecycle()
    SheetHead(stringResource(R.string.airsense_which), stringResource(R.string.airsense_which_sub))
    RowGroup {
        machines.forEach { one ->
            row { ListRow(one.name ?: stringResource(R.string.airsense_nameless), one.address.takeLast(8).takeIf { one.name == null }, onClick = { pairing.pick(one) }, trailing = { Chevron() }) }
        }
    }
    Ways { Cancel { pairing.leave() } }
}

/** For the numbers on the machine's screen. The wait for them and all that comes of them stand in one place, so nothing moves under the finger. */
@Composable
private fun CodeStep(pairing: MachinePairing) {
    val waiting = pairing.ask is MachinePairing.Ask.Code
    val ready = waiting && pairing.code.text.length == CODE_LENGTH
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    SheetHead(stringResource(R.string.cpap_code), stringResource(R.string.airsense_code_sub))
    OmbField(
        stringResource(R.string.traxk_move_code), pairing.code, Modifier.focusRequester(focus), enabled = !pairing.proving, change = CODE_ONLY,
        keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Number, imeAction = ImeAction.Go), onKeyboardAction = { if (ready) pairing.send() },
    )
    // A screen reader that is told each second never gets to what it was saying.
    Column(if (waiting) Modifier else Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        if (waiting) {
            StatusBanner(Tone.INFO, Indicator.COUNTDOWN, stringResource(R.string.airsense_code_left, pairing.left), null, null, {}, count = "${pairing.left}")
        } else {
            val what = when {
                pairing.proving -> R.string.airsense_pairing
                pairing.step == AirSenseStep.Connecting -> R.string.bn_connecting
                else -> R.string.airsense_code_coming
            }
            StatusBanner(Tone.INFO, Indicator.SPINNER, stringResource(what), null, null, {})
        }
    }
    SheetFoot(stringResource(R.string.airsense_pair_do), { pairing.send() }, enabled = ready) {
        WayOut(stringResource(R.string.airsense_code_another), enabled = waiting) { pairing.another() }
        Cancel { pairing.leave() }
    }
}

/** Nothing came of the last code, and the machine shows another one only when the person is there for it. */
@Composable
private fun AnotherStep(pairing: MachinePairing, trouble: AirSenseTrouble) {
    SheetHead(stringResource(trouble.title), stringResource(trouble.why))
    SheetFoot(stringResource(if (trouble == AirSenseTrouble.LOST) R.string.band_retry else R.string.airsense_code_another), { pairing.another() }) { Cancel { pairing.leave() } }
}
