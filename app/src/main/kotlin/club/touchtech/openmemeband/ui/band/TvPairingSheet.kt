package club.touchtech.openmemeband.ui.band

import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.backup.PhoneMove
import club.touchtech.openmemeband.protocol.tv.TvPairing
import club.touchtech.openmemeband.tv.FoundTv
import club.touchtech.openmemeband.tv.Pairing
import club.touchtech.openmemeband.tv.PairingTrouble
import club.touchtech.openmemeband.tv.SavedTv
import club.touchtech.openmemeband.tv.TvPairer
import club.touchtech.openmemeband.tv.TvSearch
import club.touchtech.openmemeband.tv.TvTrouble
import club.touchtech.openmemeband.tv.isAt
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.ScreenStaysOn
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.components.Ways
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.settings.NOBODY_ANSWERS_MS
import club.touchtech.openmemeband.ui.settings.openAppDetails
import club.touchtech.openmemeband.ui.settings.openSafely
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The way to a TV: which one it is, and the code that it shows. The page keeps it while the phone turns, and nothing of it is ever written down. Closing the
 * sheet takes the code off the TV and lets go of all that was typed.
 */
internal class TvPairingWay(private val pairer: TvPairer) : RetainObserver {
    var open by mutableStateOf(false)
        private set

    /** The person types where the TV is, as the network doesn't tell of it. */
    var byHand by mutableStateOf(false)
        private set

    /** The TVs that the network tells of. */
    var found by mutableStateOf<List<FoundTv>>(emptyList())
        private set

    // New ones each time: a field also remembers what was taken back from it.
    var address by mutableStateOf(TextFieldState())
        private set
    var code by mutableStateOf(TextFieldState())
        private set

    /** The code that the TV was last asked about: what it says of that one says nothing of another. */
    var tried by mutableStateOf<String?>(null)
        private set

    fun open() {
        open = true
    }

    /** Has [tv] show a code, for a sheet that is closed as well. */
    fun ask(tv: FoundTv) {
        code = TextFieldState()
        open = true
        pairer.begin(tv)
    }

    fun tryCode() = code.text.toString().let { typed ->
        tried = typed
        pairer.code(typed)
    }

    /** Back to telling which TV it is, [byHand] or out of those of the network. What went wrong before that is over. */
    fun choose(byHand: Boolean) {
        pairer.stop()
        this.byHand = byHand
    }

    /**
     * Looks for TVs until it is cancelled. Each stays in its row, and those of an earlier look stay until this one had time to find them too: a row
     * that went away for a moment would put another one under a finger on its way down.
     */
    suspend fun search(network: TvSearch) = coroutineScope {
        var now = emptyList<FoundTv>()
        var sure = false
        fun show() {
            val still = found.mapNotNull { before -> now.firstOrNull { it.name == before.name } ?: before.takeIf { !sure } }
            found = still + now.filter { new -> still.none { it.name == new.name } }
        }
        launch {
            delay(SURE_MS)
            sure = true
            show()
        }
        while (true) {
            network.around().collect {
                now = it
                show()
            }
            // Android gave up looking, which it does now and then.
            delay(AGAIN_MS)
        }
    }

    fun close() {
        pairer.stop()
        open = false
        byHand = false
        found = emptyList()
        address = TextFieldState()
        code = TextFieldState()
        tried = null
    }

    override fun onRetained() = Unit
    override fun onEnteredComposition() = Unit
    override fun onExitedComposition() = Unit
    override fun onRetired() = close()
    override fun onUnused() = close()

    private companion object {
        /** A TV that is on answers in less than one second. */
        const val SURE_MS = 3_000L
        const val AGAIN_MS = 2_000L
    }
}

/** What the sheet shows follows from how far the [pairing] is, and nothing of that is kept twice. What is [barred] keeps the phone from every TV. */
@Composable
internal fun TvPairingSheet(way: TvPairingWay, pairing: Pairing, known: List<SavedTv>, network: TvSearch, barred: TvTrouble?, onAllow: () -> Unit) = OmbSheet(onDismiss = { way.close() }) {
    val failure = (pairing as? Pairing.Failed)?.why
    when {
        pairing is Pairing.Asking || pairing is Pairing.Code -> {
            CodeStep(way, pairing as? Pairing.Code)
            Ways {
                WayOut(stringResource(R.string.tv_choose_other)) { way.choose(byHand = false) }
                Cancel { way.close() }
            }
        }
        barred != null -> {
            SheetHead(stringResource(R.string.tv_which), stringResource(R.string.tv_which_sub))
            BarredBanner(barred, onAllow)
            Ways { Cancel { way.close() } }
        }
        way.byHand -> AddressStep(way, failure)
        else -> {
            WhichStep(way, failure, known, network)
            Ways {
                WayOut(stringResource(R.string.tv_by_hand)) { way.choose(byHand = true) }
                Cancel { way.close() }
            }
        }
    }
}

@Composable
private fun WhichStep(way: TvPairingWay, failure: PairingTrouble?, known: List<SavedTv>, network: TvSearch) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, way, network) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { way.search(network) } }
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(NONE_YET_MS)
        waited = true
    }
    SheetHead(stringResource(R.string.tv_which), stringResource(R.string.tv_which_sub))
    FailureBanner(failure, byHand = false)
    if (way.found.isNotEmpty()) RowGroup {
        way.found.forEach { tv ->
            row {
                val again = stringResource(R.string.tv_known).takeIf { known.any { it.isAt(tv) } }
                ListRow(tv.name ?: tv.host, again, onClick = { way.ask(tv) }, leading = { IconTile(R.drawable.ic_tv) }, trailing = { Chevron() })
            }
        }
    }
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().saidAsOne(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), Omb.colors.primary, strokeWidth = 2.dp)
            Text(stringResource(R.string.tv_looking), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
        if (waited && way.found.isEmpty()) Text(stringResource(R.string.tv_none_yet), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    }
}

@Composable
private fun AddressStep(way: TvPairingWay, failure: PairingTrouble?) {
    val host = ipv4(way.address.text)
    val go = { if (host != null) way.ask(FoundTv(null, host)) }
    SheetHead(stringResource(R.string.tv_address), stringResource(R.string.tv_address_sub))
    OmbField(
        stringResource(R.string.tv_address_field), way.address, placeholder = "192.168.0.20", change = AddressOnly,
        keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Go), onKeyboardAction = { go() },
        lines = TextFieldLineLimits.SingleLine,
    )
    FailureBanner(failure, byHand = true)
    SheetFoot(stringResource(R.string.going_continue), go, enabled = host != null) {
        WayOut(stringResource(R.string.tv_by_search)) { way.choose(byHand = false) }
        Cancel { way.close() }
    }
}

/** Null until the TV shows its [code]. With its last letter it is tried: there is nothing left to say with a button. */
@Composable
private fun CodeStep(way: TvPairingWay, code: Pairing.Code?) {
    val typed = way.code.text.toString()
    LaunchedEffect(typed) { if (typed.length == TvPairing.CODE_LETTERS) way.tryCode() }
    // The person looks at the TV, and not at a phone that goes dark meanwhile.
    ScreenStaysOn(true)
    SheetHead(stringResource(R.string.tv_code), stringResource(R.string.tv_code_sub))
    if (code == null) {
        StatusBanner(
            Tone.INFO, Indicator.SPINNER, stringResource(R.string.tv_asking), stringResource(R.string.tv_asking_sub), null, {},
            Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        )
    } else {
        val focus = remember { FocusRequester() }
        LaunchedEffect(focus) { focus.requestFocus() }
        OmbField(
            stringResource(R.string.traxk_move_code), way.code, Modifier.focusRequester(focus),
            hint = stringResource(if (code.checking) R.string.tv_checking else R.string.tv_code_hint),
            error = stringResource(R.string.tv_code_wrong).takeIf { code.wrong && typed == way.tried },
            change = CodeOnly,
            keyboard = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
            lines = TextFieldLineLimits.SingleLine,
        )
    }
}

/** Why the TV that was asked last wasn't paired. What bars the phone from all of them is told by itself. */
@Composable
private fun FailureBanner(why: PairingTrouble?, byHand: Boolean) = Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
    @StringRes fun way(@StringRes found: Int, @StringRes typed: Int) = if (byHand) typed else found
    val (title, sub) = when (why) {
        PairingTrouble.AWAY -> R.string.tv_not_away to way(R.string.tv_not_away_found, R.string.tv_not_away_typed)
        PairingTrouble.CODE_GONE -> R.string.tv_not_code to way(R.string.tv_not_code_found, R.string.tv_not_code_typed)
        PairingTrouble.NOT_A_TV -> R.string.tv_not_a_tv to R.string.tv_not_a_tv_sub
        PairingTrouble.PHONE -> R.string.tv_not_kept to R.string.tv_not_kept_sub
        PairingTrouble.PERMISSION, PairingTrouble.NO_NETWORK, null -> return@Column
    }
    StatusBanner(Tone.WARN, Indicator.ATTENTION, stringResource(title), stringResource(sub), null, {}, Modifier.saidAsOne())
}

/** What of this phone keeps it from any TV, with the way out of it. */
@Composable
internal fun BarredBanner(barred: TvTrouble, onAllow: () -> Unit) {
    val context = LocalContext.current
    if (barred == TvTrouble.PERMISSION) {
        StatusBanner(Tone.WARN, Indicator.KEY, stringResource(R.string.tv_permission), stringResource(R.string.tv_permission_sub), stringResource(R.string.band_allow), onAllow, under = true)
    } else {
        StatusBanner(
            Tone.WARN, Indicator.LINK_OFF, stringResource(R.string.tv_no_wifi), stringResource(R.string.tv_no_wifi_sub),
            stringResource(R.string.tv_wifi_open), { context.openSafely(Intent(Settings.ACTION_WIFI_SETTINGS)) }, under = true,
        )
    }
}

/** What a button to the TVs begins with: Android's yes to the network of the house is asked for where it is missing, and [go] comes after the answer, whichever it is. */
@Composable
internal fun rememberNetworkWay(go: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val goOn by rememberUpdatedState(go)
    var askedAt by rememberSaveable { mutableLongStateOf(0) }
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { given ->
        // Touched twice: the first question is still there.
        if (given.isEmpty()) return@rememberLauncherForActivityResult
        if (PhoneMove.needsPermission(context) && SystemClock.elapsedRealtime() - askedAt < NOBODY_ANSWERS_MS) context.openAppDetails()
        goOn()
    }
    return {
        if (!PhoneMove.needsPermission(context)) goOn() else {
            askedAt = SystemClock.elapsedRealtime()
            allow.launch(arrayOf(PhoneMove.LOCAL_NETWORK))
        }
    }
}

/** The address of a device of the house, as its own settings show it, or null while [typed] isn't one. */
internal fun ipv4(typed: CharSequence): String? =
    IPV4.matchEntire(typed)?.destructured?.toList()?.map { it.toInt() }?.takeIf { all -> all.all { it <= 255 } }?.joinToString(".")

private val IPV4 = Regex(List(4) { "([0-9]{1,3})" }.joinToString("\\."))

/** The numbers of an address and the dots between them, for which some keyboards have only a comma. */
private object AddressOnly : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        for (i in length - 1 downTo 0) when {
            charAt(i) == ',' -> replace(i, i + 1, ".")
            charAt(i) !in '0'..'9' && charAt(i) != '.' -> replace(i, i + 1, "")
        }
        if (length > MOST) replace(MOST, length, "")
    }

    private const val MOST = 15
}

/** The letters and numbers that a TV shows, as it writes them. */
private object CodeOnly : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        for (i in length - 1 downTo 0) charAt(i).toString().let { typed -> TvPairing.clean(typed).let { if (it != typed) replace(i, i + 1, it) } }
        if (length > TvPairing.CODE_LETTERS) replace(TvPairing.CODE_LETTERS, length, "")
    }
}

private const val NONE_YET_MS = 8_000L
