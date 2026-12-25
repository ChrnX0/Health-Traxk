package club.touchtech.openmemeband.ui.omron

import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.PairedDevices
import club.touchtech.openmemeband.omron.OmronEntry
import club.touchtech.openmemeband.omron.OmronReader
import club.touchtech.openmemeband.omron.OmronStep
import club.touchtech.openmemeband.omron.OmronTrouble
import club.touchtech.openmemeband.omron.PhoneOmronAir
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronReading
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.settings.NOBODY_ANSWERS_MS
import club.touchtech.openmemeband.ui.settings.externalText
import club.touchtech.openmemeband.ui.settings.openAppDetails
import club.touchtech.openmemeband.ui.settings.openSafely
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.workouts.whenText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * The way to the person's own measurements: the device is paired with this phone, and then they say which of its people they are. The page keeps
 * it while the phone turns. What was read of everybody in the house is nowhere else, and closing the sheet lets go of it and of the search.
 */
internal class OmronPairing(private val reader: OmronReader) : RetainObserver {
    /** Another person was picked: [going] is how many measurements of the one before leave the phone. */
    class Change(val person: Int, val going: Int)

    val model: OmronModel get() = reader.model

    var open by mutableStateOf(false)
        private set

    /** Whether the device takes this phone only once its "P" blinks. When it already did, pressing its button is enough. */
    var pairs by mutableStateOf(true)
        private set

    /** How far the visit to the device is. Null when none is going on. */
    var step by mutableStateOf<OmronStep?>(null)
        private set

    /** What stood in the way of the last thing that was tried. */
    var no by mutableStateOf<OmronEntry.No?>(null)
        private set

    /** All that the device keeps, until the person says which part of it is theirs. */
    var who by mutableStateOf<OmronEntry.Who?>(null)
        private set
    var change by mutableStateOf<Change?>(null)
        private set

    /** Which of the device's people the person said that they were, counted from zero. */
    val me: Int? get() = reader.state.value.person

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var choosing = false

    fun open() {
        next()
        open = true
    }

    /** What has to be done from here on. */
    private fun next() {
        pairs = reader.state.value.run { !paired || trouble?.unpaired == true }
    }

    /** Waits for the device to call, and reads it. */
    fun search() {
        if (!open || step != null) return
        no = null
        step = OmronStep.Looking
        scope.launch {
            // The reader tells of its steps from another thread. Taken over here, none of them comes after the search was left.
            val told = MutableStateFlow<OmronStep>(OmronStep.Looking)
            val shown = launch { told.collect { step = it } }
            val entry = if (pairs) reader.pair { told.value = it } else reader.look { told.value = it }
            shown.cancel()
            step = null
            when (entry) {
                OmronEntry.In -> close()
                is OmronEntry.Who -> who = entry
                is OmronEntry.No -> {
                    no = entry
                    next()
                }
            }
        }
    }

    /** Leaves the search, and stays on the sheet. */
    fun leave() {
        scope.coroutineContext.cancelChildren()
        step = null
        next()
    }

    /** The person is this one. When that takes somebody's measurements off the phone, they are asked first. */
    fun pick(person: Int) = choose { who ->
        val going = reader.ofOthers(who, person)
        if (going > 0) change = Change(person, going) else keep(who, person)
    }

    fun changeAnyway() {
        val person = change?.person ?: return
        change = null
        choose { who -> keep(who, person) }
    }

    fun keepAsItIs() {
        change = null
    }

    private fun choose(what: suspend (OmronEntry.Who) -> Unit) {
        val who = who ?: return
        if (choosing) return
        choosing = true
        no = null
        scope.launch {
            try {
                what(who)
            } finally {
                choosing = false
            }
        }
    }

    private suspend fun keep(who: OmronEntry.Who, person: Int) {
        val trouble = reader.choose(who, person)
        if (trouble == null) close() else no = OmronEntry.No(trouble)
    }

    fun close() {
        scope.coroutineContext.cancelChildren()
        open = false
        step = null
        no = null
        who = null
        change = null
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
internal fun OmronPairingSheet(pairing: OmronPairing) {
    OmbSheet(onDismiss = { pairing.close() }) {
        val who = pairing.who
        if (who == null) VisitStep(pairing) else WhoStep(pairing, who)
    }
    pairing.change?.let { change ->
        ConfirmDialog(
            question = counted(R.plurals.omron_change, change.going, pairing.model.kept),
            confirm = stringResource(R.string.omron_change_do),
            onConfirm = { pairing.changeAnyway() },
            onDismiss = { pairing.keepAsItIs() },
        )
    }
}

/** What to do with the device, in sight all the while: the person has it in one hand and the phone in the other. */
@Composable
private fun VisitStep(pairing: OmronPairing) {
    val model = pairing.model
    val search = rememberOmronWay { pairing.search() }
    ScreenStaysOn(pairing.step != null)
    Text(
        stringResource(if (pairing.pairs) model.pick(R.string.omron_pair_scale, R.string.omron_pair_monitor) else R.string.omron_person),
        Modifier.semantics { heading() }, style = Omb.text.sheetTitle, color = Omb.colors.text,
    )
    Steps(
        listOfNotNull(
            stringResource(R.string.omron_step_near),
            stringResource(R.string.omron_step_search),
            stringResource(
                if (pairing.pairs) model.pick(R.string.omron_step_hold_scale, R.string.omron_step_hold_monitor) else model.pick(R.string.omron_step_press_scale, R.string.omron_step_press_monitor),
            ),
            stringResource(R.string.omron_step_accept).takeIf { pairing.pairs },
        ),
    )
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        pairing.no?.let { no -> OmronTroubleBanner(no.trouble, no.trouble.why(model, no.name, pairing.pairs)) }
        val step = pairing.step
        if (step != null) OmronVisit(step, model, pairing.pairs, onLeave = { pairing.leave() }) else {
            PillButton(stringResource(if (pairing.no == null) R.string.omron_search else R.string.band_retry), search, Modifier.fillMaxWidth(), large = true)
        }
    }
}

/** How far a visit to the device is and what the person has to do meanwhile, with the way out of it. */
@Composable
internal fun OmronVisit(step: OmronStep, model: OmronModel, pairing: Boolean, onLeave: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    StatusBanner(Tone.INFO, Indicator.SPINNER, step.title(model), step.todo(model, pairing), null, {})
    PillButton(stringResource(R.string.cancel), onLeave, Modifier.fillMaxWidth(), PillStyle.TEXT, large = true)
}

/** The [steps] in the order that they are done. */
@Composable
private fun Steps(steps: List<String>) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    steps.forEachIndexed { i, step ->
        Row(Modifier.saidAsOne(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${i + 1}", Modifier.widthIn(min = 16.dp).alignByBaseline(), style = Omb.text.figureS, color = Omb.colors.primary)
            Text(step, Modifier.weight(1f).alignByBaseline(), style = Omb.text.body, color = Omb.colors.text)
        }
    }
}

/** What stood in the way, with the way to Android's own settings where only they can move it on. */
@Composable
internal fun OmronTroubleBanner(trouble: OmronTrouble, why: String) {
    val context = LocalContext.current
    val settings = when (trouble) {
        OmronTrouble.BOND_LOST -> R.string.omron_bond_open to Settings.ACTION_BLUETOOTH_SETTINGS
        OmronTrouble.LOCATION_OFF -> R.string.omron_location_open to Settings.ACTION_LOCATION_SOURCE_SETTINGS
        else -> null
    }
    StatusBanner(Tone.WARN, Indicator.DOT, stringResource(trouble.title), why, settings?.let { stringResource(it.first) }, { settings?.let { context.openSafely(Intent(it.second)) } }, under = true)
}

/** Everybody that the device knows by a number alone, told apart by what they measured last. */
@Composable
private fun WhoStep(pairing: OmronPairing, who: OmronEntry.Who) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.omron_who), Modifier.semantics { heading() }, style = Omb.text.sheetTitle, color = Omb.colors.text)
        Text(stringResource(R.string.omron_who_sub), style = Omb.text.body, color = Omb.colors.textSecondary)
    }
    RowGroup {
        who.people.forEach { (person, found) ->
            row { PersonRow(person, found.records.lastOrNull()?.reading, person == pairing.me) { pairing.pick(person) } }
        }
    }
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        pairing.no?.let { no -> OmronTroubleBanner(no.trouble, no.trouble.why(pairing.model)) }
    }
}

@Composable
private fun PersonRow(person: Int, newest: OmronReading?, me: Boolean, onPick: () -> Unit) {
    val facts = listOfNotNull(
        stringResource(R.string.omron_user_you).takeIf { me },
        newest?.let { whenText(it.at.atZone(currentZone()).toEpochSecond(), inside = me) } ?: stringResource(R.string.omron_user_none),
        when (newest) {
            is BodyReading -> newest.height?.let { stringResource(R.string.omron_height, externalText("height", it * 100, null)) }
            is PressureReading -> stringResource(R.string.today_bpm_value, newest.pulse)
            null -> null
        },
    )
    FigureRow(stringResource(R.string.omron_user, person + 1), facts.joinToString("\u00A0· "), newest?.figure().orEmpty(), onClick = onPick)
}

/** A dark screen would end the search: Android looks for nothing in particular only while somebody is looking at it. */
@Composable
internal fun ScreenStaysOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * The way to a search, for a button to begin: what is missing for it, which is the person's yes to Bluetooth or Bluetooth itself, is asked for
 * first, and [go] comes after the answer. After a no as well, as the search is what tells that it can't be done without.
 */
@Composable
internal fun rememberOmronWay(go: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val goOn by rememberUpdatedState(go)
    var askedAt by rememberSaveable { mutableLongStateOf(0) }
    val turnOn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { goOn() }
    val withBluetooth = {
        if (PairedDevices.isBluetoothOn(context)) goOn() else try {
            turnOn.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } catch (_: ActivityNotFoundException) {
            goOn()
        }
    }
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { given ->
        when {
            PhoneOmronAir.isAllowed(context) -> withBluetooth()
            // Touched twice: the first question is still there.
            given.isEmpty() -> Unit
            else -> {
                if (SystemClock.elapsedRealtime() - askedAt < NOBODY_ANSWERS_MS) context.openAppDetails()
                goOn()
            }
        }
    }
    return {
        if (PhoneOmronAir.isAllowed(context)) withBluetooth() else {
            askedAt = SystemClock.elapsedRealtime()
            allow.launch(PhoneOmronAir.permissions.toTypedArray())
        }
    }
}
