package club.touchtech.openmemeband.ui.cpap

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.airsense.AirSenseStep
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.health.MyAirTrouble
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.control.momentText
import club.touchtech.openmemeband.ui.omron.rememberOmronWay
import club.touchtech.openmemeband.ui.today.currentZone
import java.time.Instant
import java.time.LocalDate

/** Whether the machine may answer if it is looked for now. What only pairing it again gets past isn't tried again. */
internal val AirSenseReader.State.readable: Boolean get() = paired && trouble?.unpaired != true

/** Whether myAir may answer if it is asked now. What only a sign-in gets past isn't tried again. */
private val MyAirSyncer.State.readable: Boolean get() = signedIn && trouble?.stops != true

/**
 * How the readings of both ways go: what stands in the way of each, why last night isn't here, and the one button that reads all that is new. It is all
 * in one place, as whoever presses the button in the middle of the page sees nothing of what shows up at the top of it.
 * [missing]: the evening of last night, when it isn't among the nights that are here and the person didn't delete it.
 */
@Composable
internal fun CpapReading(
    machine: AirSenseReader.State, account: MyAirSyncer.State, missing: LocalDate?, signIn: MyAirSignIn, onPair: () -> Unit, onRead: () -> Unit,
) = Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
    val nearToo = rememberOmronWay(onRead)
    val step = machine.step
    // Until it is known to be over, what stood in the way last stays where it is: without it the button would jump from under the finger.
    val trouble = machine.trouble.takeIf { step !is AirSenseStep.Reading }
    // The first one, or one of many nights: it takes a while, and ends if somebody takes the phone away.
    val long = step?.takeIf { trouble == null && (machine.readAt == null || it is AirSenseStep.Reading && it.of > 1) }
    if (trouble != null) MachineTroubleBanner(trouble, trying = step != null, onPair)
    account.trouble?.let { AccountTroubleBanner(it, account, signIn) }
    // What one like that brings answers it, and there is no button to send anybody to meanwhile.
    if (missing != null && long == null) Late(machine, account, missing)
    when {
        long != null -> LongReading(long)
        step == null && account.running && account.readAt == null && account.trouble == null ->
            StatusBanner(Tone.INFO, Indicator.SPINNER, stringResource(R.string.cpap_reading), null, null, {})
        else -> {
            if (machine.readable || account.readable) {
                PillButton(
                    stringResource(R.string.cpap_read_now), if (machine.readable) nearToo else onRead, Modifier.fillMaxWidth(), PillStyle.TONAL,
                    enabled = step == null && !account.running, icon = R.drawable.ic_sync,
                )
            }
            lastReading(machine, account)?.let { Footnote(it) }
        }
    }
}

/** A reading of the machine that somebody waits for beside it. */
@Composable
private fun LongReading(step: AirSenseStep) {
    val title = when (step) {
        AirSenseStep.Looking -> R.string.airsense_looking
        AirSenseStep.Connecting, AirSenseStep.Code -> R.string.bn_connecting
        is AirSenseStep.Reading -> R.string.airsense_reading
    }
    val far = (step as? AirSenseStep.Reading)?.takeIf { it.of > 1 }
    val near = if (far == null) stringResource(R.string.airsense_reading_sub) else stringResource(R.string.airsense_reading_count, far.done, far.of)
    StatusBanner(Tone.INFO, Indicator.SPINNER, stringResource(title), near, null, {})
}

/** What the button is doing or, with nothing going on, what the last reading brought: that of the machine while it can be read, as it has every night first. */
@Composable
private fun lastReading(machine: AirSenseReader.State, account: MyAirSyncer.State): String? {
    val step = machine.step
    val own = machine.readable || !account.signedIn
    val readAt = if (own) machine.readAt else account.readAt
    val brought = machine.brought.takeIf { own }
    return when {
        step == AirSenseStep.Looking -> stringResource(R.string.airsense_looking_now)
        step != null && step !is AirSenseStep.Reading -> stringResource(R.string.bn_connecting)
        step != null || account.running -> stringResource(R.string.cpap_reading_now)
        own && machine.left > 0 -> counted(R.plurals.airsense_left, machine.left)
        readAt == null -> null
        else -> {
            val last = stringResource(R.string.cpap_read_at, momentText(readAt * 1000))
            if (brought == null) last else {
                stringResource(R.string.today_sub, last, if (brought == 0) stringResource(R.string.airsense_brought_none) else counted(R.plurals.airsense_brought, brought))
            }
        }
    }
}

/** [lastNight] isn't here, and one that was asked since it was over didn't have it. The CPAP itself knows best why. */
@Composable
private fun Late(machine: AirSenseReader.State, account: MyAirSyncer.State, lastNight: LocalDate) {
    val zone = currentZone()
    fun since(readAt: Long?) = readAt != null && MyAirSyncer.lastNight(Instant.ofEpochSecond(readAt).atZone(zone)) == lastNight
    when {
        since(machine.readAt) -> if (machine.trouble == null) {
            // Read too soon after they got up, it may have had no time to write the night down.
            val (says, why) = if (machine.early) R.string.airsense_soon to R.string.airsense_soon_sub else R.string.airsense_late to R.string.airsense_late_sub
            StatusBanner(Tone.INFO, Indicator.CLOCK, stringResource(says), stringResource(why), null, {})
        }
        // The CPAP sends a night there some time after the mask comes off.
        account.trouble == null && since(account.readAt) -> {
            val sent = account.machine?.sent
            val why = if (sent == null) stringResource(R.string.cpap_late_sub) else stringResource(R.string.cpap_late_sent, momentText(sent * 1000))
            StatusBanner(Tone.INFO, Indicator.CLOCK, stringResource(R.string.cpap_late), why, null, {})
        }
    }
}

/** What stands in the way of the account, with the way past it where only the person can go. */
@Composable
private fun AccountTroubleBanner(trouble: MyAirTrouble, state: MyAirSyncer.State, signIn: MyAirSignIn) {
    val why = trouble.why(state.until)
    val (action, act) = when {
        trouble == MyAirTrouble.CODE -> stringResource(R.string.cpap_get_code) to { signIn.openForCode() }
        trouble.stops -> stringResource(R.string.cpap_enter_again) to { signIn.open(state.email) }
        else -> null to {}
    }
    StatusBanner(
        Tone.WARN, if (state.running) Indicator.SPINNER else Indicator.ATTENTION, stringResource(trouble.title),
        if (trouble.stops) why else stringResource(R.string.cpap_by_itself, why.removeSuffix(".")), action, act, under = true,
    )
}
