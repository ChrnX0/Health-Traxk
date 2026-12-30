package club.touchtech.openmemeband.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.ListLine
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.fileSize
import club.touchtech.openmemeband.ui.components.saidWhenChanged
import club.touchtech.openmemeband.ui.control.momentText
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.openStorage
import club.touchtech.openmemeband.ui.update.inBrowser
import club.touchtech.openmemeband.ui.update.rememberUpdate
import club.touchtech.openmemeband.ui.update.stepText
import club.touchtech.openmemeband.update.UpdateFailure
import club.touchtech.openmemeband.update.UpdateLook
import club.touchtech.openmemeband.update.UpdateOffer
import club.touchtech.openmemeband.update.UpdateStep
import club.touchtech.openmemeband.updater

/** Updates of the app itself: the version installed, the newer one with what it changes, and the daily look for it. */
@Composable
internal fun UpdatesPage() {
    val navigator = nav
    val updater = LocalContext.current.updater
    val offer by updater.offer.collectAsStateWithLifecycle()
    val look by updater.look.collectAsStateWithLifecycle()
    val daily by updater.daily.collectAsStateWithLifecycle()

    PushedScreen(stringResource(R.string.upd_section), onBack = { navigator.back() }) {
        item(key = "installed") {
            RowGroup {
                row {
                    ListRow(
                        stringResource(R.string.upd_row_title, updater.version),
                        lookText(look, offer),
                        Modifier.saidWhenChanged(),
                        leading = { IconTile(R.drawable.ic_download) },
                        action = { PillButton(stringResource(R.string.upd_look), updater::lookAsked, style = PillStyle.TONAL, enabled = !look.running) },
                    )
                }
            }
        }
        val known = offer
        if (known != null) {
            // What there is to press comes before the changes, which can be more than the screen holds.
            item(key = "newer") { NewerVersion(known) }
            item(key = "note") { Footnote(stringResource(R.string.upd_note)) }
            if (known.info.changes.isNotEmpty()) item(key = "changes") { Changes(stringResource(R.string.upd_changes), known.info.changes) }
        } else if (updater.arrived.isNotEmpty()) {
            item(key = "arrived") { Changes(stringResource(R.string.upd_arrived), updater.arrived) }
        }
        item(key = "daily") {
            RowGroup {
                row {
                    SettingsSwitchRow(stringResource(R.string.upd_daily), stringResource(R.string.upd_daily_sub), daily, icon = R.drawable.ic_refresh, onChange = updater::setDaily)
                }
            }
        }
    }
}

@Composable
private fun lookText(look: UpdateLook, offer: UpdateOffer?): String {
    val at = look.at
    return when {
        look.running -> stringResource(R.string.upd_looking)
        look.failed -> stringResource(R.string.upd_no_answer)
        at == null -> stringResource(R.string.upd_never_looked)
        else -> stringResource(if (offer == null) R.string.upd_is_newest else R.string.upd_there_is_newer, momentText(at))
    }
}

@Composable
private fun NewerVersion(offer: UpdateOffer) {
    val context = LocalContext.current
    val updater = context.updater
    val update = rememberUpdate()
    val step = offer.step
    SettingsCard(stringResource(R.string.upd_version, offer.info.versionCode)) {
        when (step) {
            UpdateStep.Offered -> BodyNote(stringResource(R.string.upd_size, context.fileSize(offer.info.size)))
            is UpdateStep.Downloading -> LinearProgressIndicator(
                { step.percent / 100f }, Modifier.fillMaxWidth(), color = Omb.colors.primary, trackColor = Omb.colors.surface,
            )
            UpdateStep.Installing -> LinearProgressIndicator(Modifier.fillMaxWidth(), color = Omb.colors.primary, trackColor = Omb.colors.surface)
            is UpdateStep.Held, is UpdateStep.Failed -> Unit
        }
        // That it closes for a moment stands under this card.
        (if (step == UpdateStep.Installing) stringResource(R.string.upd_installing) else stepText(offer))?.let {
            // A percent read out at each step would drown all the rest.
            BodyNote(it, if (step is UpdateStep.Downloading) Modifier else Modifier.saidWhenChanged(), error = step is UpdateStep.Failed)
        }
        when (step) {
            UpdateStep.Offered -> PillButton(stringResource(R.string.upd_update), update)
            is UpdateStep.Downloading, is UpdateStep.Held -> LineButton(stringResource(R.string.cancel), updater::cancel)
            UpdateStep.Installing -> Unit
            is UpdateStep.Failed -> {
                PillButton(stringResource(R.string.upd_retry), update)
                when (step.why) {
                    UpdateFailure.NO_ROOM -> LineButton(stringResource(R.string.unsaved_free), context::openStorage)
                    UpdateFailure.REFUSED, UpdateFailure.UNVERIFIED -> LineButton(stringResource(R.string.upd_browser), { context.openSafely(offer.inBrowser()) })
                    UpdateFailure.NO_ANSWER, UpdateFailure.WRONG_FILE -> Unit
                }
            }
        }
    }
}

/** The newest first, so what is left out is the oldest. */
@Composable
private fun Changes(title: String, all: List<String>) = SettingsCard(title) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        all.take(CHANGES_SHOWN).forEach { ListLine(it) }
        if (all.size > CHANGES_SHOWN) BodyNote(counted(R.plurals.upd_more, all.size - CHANGES_SHOWN))
    }
}

/** More than this nobody reads, and what one looks for is among the newest. */
private const val CHANGES_SHOWN = 20
