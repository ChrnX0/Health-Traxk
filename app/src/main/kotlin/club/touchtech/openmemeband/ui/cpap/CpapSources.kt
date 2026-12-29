package club.touchtech.openmemeband.ui.cpap

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.airsense.AirSenseVisit
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.FoldGroup
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.control.momentText
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.hm
import kotlin.math.abs
import kotlin.math.roundToInt

/** A clock that is wrong by less than this many minutes is one that somebody set by hand. */
private const val CLOCK_WRONG_MIN = 10

/** The machine itself, read by Bluetooth. [main] is what the page is for while no night has come. */
@Composable
internal fun MachineOffer(main: Boolean, onPair: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
    SectionTitle(stringResource(R.string.airsense_way))
    Offer(R.string.airsense_way_sub, R.string.airsense_risk, R.string.airsense_risk_sub, R.string.omron_pair, main, onPair)
}

/** The account of ResMed's app, read over the internet. */
@Composable
internal fun AccountOffer(onSignIn: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
    SectionTitle(stringResource(R.string.cpap_way))
    TheAccount(onSignIn)
}

/** The same beside a machine that is paired, which gives all but one thing of what the account has. */
@Composable
internal fun AccountToo(onSignIn: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    FoldGroup(
        stringResource(R.string.cpap_account), stringResource(R.string.cpap_account_more), R.drawable.ic_cloud, open, { open = !open },
        container = Omb.colors.sleepContainer, onContainer = Omb.colors.onSleepContainer,
    ) { TheAccount(onSignIn) }
}

@Composable
private fun TheAccount(onSignIn: () -> Unit) = Offer(R.string.cpap_way_sub, R.string.cpap_risk, R.string.cpap_risk_sub, R.string.cpap_sign_in, main = false, onSignIn)

/** What a way to the nights brings, then what it costs, and only then the button that begins it. */
@Composable
private fun Offer(@StringRes brings: Int, @StringRes risk: Int, @StringRes why: Int, @StringRes action: Int, main: Boolean, onAction: () -> Unit) {
    Text(stringResource(brings), Modifier.onPage(), style = Omb.text.body, color = Omb.colors.text)
    StatusBanner(Tone.WARN, Indicator.ATTENTION, stringResource(risk), stringResource(why), null, {})
    PillButton(stringResource(action), onAction, Modifier.fillMaxWidth(), if (main) PillStyle.FILLED else PillStyle.TONAL, large = main)
}

/** The machine that is paired with this phone. */
@Composable
internal fun Machine(state: AirSenseReader.State, onForget: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
    SectionTitle(stringResource(R.string.omron_device))
    RowGroup { row { ListRow(state.product ?: stringResource(R.string.airsense_eleven), null) } }
    // With one that is further off than that the app puts nothing right: it stores no night at all.
    val ahead = state.clockAhead?.takeIf { abs(it) <= AirSenseVisit.MOST_OFF_S }?.let { (it / 60.0).roundToInt() } ?: 0
    if (abs(ahead) >= CLOCK_WRONG_MIN) {
        val off = stringResource(if (ahead > 0) R.string.airsense_clock_ahead else R.string.airsense_clock_behind, hm(abs(ahead)))
        StatusBanner(Tone.INFO, Indicator.CLOCK, off, stringResource(R.string.airsense_clock_off_sub), null, {})
    }
    LineButton(stringResource(R.string.omron_forget), onForget, Modifier.onPage())
    Footnote(stringResource(R.string.cpap_sign_out_sub))
}

/** The account that is signed in. [beside] a machine that is read too, when it was read itself is said here. */
@Composable
internal fun Account(state: MyAirSyncer.State, beside: Boolean, onSignOut: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
    SectionTitle(stringResource(R.string.cpap_account))
    RowGroup {
        row {
            val read = if (state.running) stringResource(R.string.cpap_reading_now) else state.readAt?.let { stringResource(R.string.cpap_read_at, momentText(it * 1000)) }
            ListRow(state.email ?: stringResource(R.string.cpap_account), read.takeIf { beside })
        }
        state.machine?.let { machine ->
            row { ListRow(machine.name ?: stringResource(R.string.cpap_machine), machine.sent?.let { stringResource(R.string.cpap_sent_at, momentText(it * 1000)) }) }
        }
    }
    LineButton(stringResource(R.string.cpap_sign_out), onSignOut, Modifier.onPage())
    Footnote(stringResource(R.string.cpap_sign_out_sub))
}
