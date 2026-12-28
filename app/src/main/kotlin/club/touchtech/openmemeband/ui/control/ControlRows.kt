package club.touchtech.openmemeband.ui.control

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandPins
import club.touchtech.openmemeband.features.BandSettingsSync
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.Delivery
import club.touchtech.openmemeband.features.FeatureHub
import club.touchtech.openmemeband.features.PinEdit
import club.touchtech.openmemeband.features.SettingChange
import club.touchtech.openmemeband.features.SettingOutcome
import club.touchtech.openmemeband.features.SettingRecords
import club.touchtech.openmemeband.protocol.features.OffWristLock
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.opens
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.switched
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.features.tellsEndOf
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.theme.Omb

/** A line about where a value comes from, or how the last change to it ended. [problem] lines stand out. */
internal data class StatusLine(val text: String, val problem: Boolean = false)

private const val RECENT_MS = 24 * 60 * 60 * 1000L

/** "Confirmed · 14:02", "Sent · 14:02, no reply": how [outcome] reads, [at] being when it was sent or settled. */
@Composable
internal fun outcomeLine(outcome: SettingOutcome, at: Long): StatusLine = when (outcome) {
    SettingOutcome.WAITING -> StatusLine(stringResource(R.string.control_sending))
    SettingOutcome.CONFIRMED -> StatusLine(stringResource(R.string.control_confirmed, momentText(at)))
    SettingOutcome.REFUSED -> StatusLine(stringResource(R.string.control_refused, momentText(at)), problem = true)
    SettingOutcome.KEPT_OTHER -> StatusLine(stringResource(R.string.control_kept_other, momentText(at)), problem = true)
    SettingOutcome.NO_REPLY -> StatusLine(stringResource(R.string.control_no_reply, momentText(at)), problem = true)
    SettingOutcome.ON_PHONE -> StatusLine(stringResource(R.string.control_on_phone_at, momentText(at)))
}

@Composable
internal fun changeLine(change: SettingChange): StatusLine {
    val ended = change.endedAt ?: change.at
    return when {
        // Its yes says that it was understood, not that it is on: the band never tells that.
        change.key == BandSettingsSync.IRREGULAR_RHYTHM && change.outcome == SettingOutcome.CONFIRMED -> StatusLine(stringResource(R.string.control_accepted, momentText(change.at)))
        // A switch that is refused goes back. Here nothing moved: the band has the PIN that it had, or none.
        change.key == BandPins.KEY && change.outcome == SettingOutcome.REFUSED -> StatusLine(stringResource(R.string.pin_refused, momentText(ended)), problem = true)
        change.key == BandPins.KEY && change.outcome == SettingOutcome.KEPT_OTHER ->
            StatusLine(stringResource(if (change.after == PinEdit.REMOVE.name) R.string.pin_still_there else R.string.pin_still_none, momentText(ended)), problem = true)
        // "No reply" is told by when it was sent; the rest by when the answer came.
        else -> outcomeLine(change.outcome, if (change.outcome == SettingOutcome.NO_REPLY) change.at else ended)
    }
}

/** For what the band never sends back: with no reply it goes again at the next connection. */
@Composable
internal fun deliveryLine(key: String, d: Delivery?): StatusLine = when (d?.outcome) {
    null -> StatusLine(stringResource(R.string.control_never_sent))
    SettingOutcome.CONFIRMED -> StatusLine(stringResource(R.string.control_accepted, momentText(d.sentAt)))
    SettingOutcome.REFUSED -> StatusLine(stringResource(R.string.control_delivery_refused, momentText(d.sentAt)), problem = true)
    SettingOutcome.NO_REPLY ->
        if (key in FeatureHub.UNCONFIRMED) {
            StatusLine(stringResource(R.string.control_not_confirmed, momentText(d.sentAt)))
        } else {
            StatusLine(stringResource(R.string.control_no_reply_again, momentText(d.sentAt)), problem = true)
        }
    else -> outcomeLine(d.outcome, d.sentAt)
}

/**
 * Still worth telling: not settled, or settled in the last day. And only while the band has said nothing else since, for the same setting
 * can be changed on the wrist: what was confirmed then would be said of a value nobody confirmed. [part] as in [ControlItem.part].
 */
internal fun SettingRecords.isNews(change: SettingChange, part: ((ByteArray) -> Any?)? = null): Boolean {
    val recent = System.currentTimeMillis() - (change.endedAt ?: change.at) < RECENT_MS
    return when (change.outcome) {
        SettingOutcome.WAITING -> true
        SettingOutcome.NO_REPLY -> (values[change.key]?.readAt ?: 0) <= (change.endedAt ?: change.at)
        SettingOutcome.CONFIRMED -> recent && hasTaken(change, part) != false
        SettingOutcome.KEPT_OTHER, SettingOutcome.REFUSED -> recent && hasTaken(change, part) != true
        SettingOutcome.ON_PHONE -> recent
    }
}

/** The status line of a setting the band keeps under [key]: the news about [change], else when the value was read. */
@Composable
internal fun bandStatus(records: SettingRecords, connected: Boolean, key: String, change: SettingChange?, part: ((ByteArray) -> Any?)? = null): StatusLine {
    val readAt = records.values[key]?.readAt
    return when {
        change != null && records.isNews(change, part) -> changeLine(change)
        readAt == null -> StatusLine(stringResource(if (connected) R.string.control_not_answered else R.string.control_never_read))
        connected -> StatusLine(stringResource(R.string.control_on_band, momentText(readAt)))
        else -> StatusLine(stringResource(R.string.control_last_read, momentText(readAt)))
    }
}

/** [changeLine] of the last thing done with the band's PIN, where it can be done again: one changed for another without an answer is nobody's to know. */
@Composable
internal fun pinLine(change: SettingChange): StatusLine =
    if (change.outcome == SettingOutcome.NO_REPLY && change.after == PinEdit.CHANGE.name) {
        StatusLine(stringResource(R.string.pin_which, momentText(change.at)), problem = true)
    } else {
        changeLine(change)
    }

/** The status line of the band's PIN: the news about the last thing done with it from here, else when the band last told whether it has one. */
@Composable
internal fun pinStatus(records: SettingRecords, connected: Boolean): StatusLine {
    val change = records.lastChange(BandPins.KEY)?.takeIf(records::isPinNews)
    return if (change != null) pinLine(change) else bandStatus(records, connected, BandSupport.setting(SettingKind.OFF_WRIST_LOCK), change = null)
}

/** As [isNews]. Whether there is a PIN is read under the key of the lock: once [change] is done there is one or there isn't, and until then all is as it was. */
private fun SettingRecords.isPinNews(change: SettingChange): Boolean {
    if (change.outcome == SettingOutcome.WAITING) return true
    val has = lastRead(SettingKind.OFF_WRIST_LOCK)?.let { OffWristLock.read(it).enabled } ?: return false
    val edit = PinEdit.valueOf(change.after)
    val told = if (change.outcome == SettingOutcome.CONFIRMED) edit != PinEdit.REMOVE else edit != PinEdit.CREATE
    return has == told && System.currentTimeMillis() - (change.endedAt ?: change.at) < RECENT_MS
}

@Composable
private fun ControlItem.status(f: ControlFacts): StatusLine? = when {
    blocked(f) -> StatusLine(stringResource(R.string.control_not_allowed), problem = true)
    // Its value already says that nothing was ever chosen.
    delivery != null && delivery == key && delivery !in f.records.deliveries -> null
    delivery != null -> deliveryLine(delivery, f.records.deliveries[delivery])
    onPhone -> StatusLine(stringResource(R.string.control_on_phone))
    key == BandPins.KEY -> pinStatus(f.records, f.connected)
    key != null -> bandStatus(f.records, f.connected, key, lastChange(f), part)
    else -> null
}

/** The colours of a group's icons. */
@Composable
internal fun ControlGroup.colors(): Pair<Color, Color> {
    val c = Omb.colors
    return when (this) {
        ControlGroup.SCREEN, ControlGroup.CONNECTION -> c.primaryContainer to c.onPrimaryContainer
        ControlGroup.ALERTS, ControlGroup.MEASURES -> c.roseContainer to c.onRoseContainer
        ControlGroup.CARRIES, ControlGroup.APP -> c.mintContainer to c.onMintContainer
        ControlGroup.YOU -> c.sunContainer to c.onSunContainer
    }
}

/** The "being tested" seal: sent the way the band expects, never seen working on this firmware. */
@Composable
internal fun TestingSeal() {
    Box(Modifier.clip(OmbShapes.label).background(Omb.colors.sunContainer).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(stringResource(R.string.control_testing), style = Omb.text.meta, color = Omb.colors.onSunContainer)
    }
}

@Composable
internal fun StatusText(line: StatusLine, modifier: Modifier = Modifier) {
    WholeText(line.text, style = Omb.text.meta, color = if (line.problem) Omb.colors.error else Omb.colors.textSecondary, modifier = modifier)
}

/** [line] as the place where the end of a change to [key] is told (null: it isn't about a change). */
@Composable
internal fun AnswerText(line: StatusLine, key: String?, vm: FeaturesViewModel) = StatusText(line, Modifier.tellsEndOf(key, vm))

/**
 * One setting: its value, where it lives and how the last change went, with the switch when it is
 * only on or off. [value] is for rows whose value the tab works out. In the search ([found]) the
 * row also says which group it belongs to, or where it is on the wrist when only the band changes it,
 * and explains itself when the band doesn't offer it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ControlRow(item: ControlItem, f: ControlFacts, vm: FeaturesViewModel, value: String?, found: Boolean, onOpen: (Opens) -> Unit) {
    val offered = item.visible(f)
    val flip = item.flip?.takeIf { offered }
    val on = flip?.read?.invoke(f)
    val wrist = item.onWrist(f)
    val opens = if (wrist != null) Opens.Screen(Route.OnlyOnBand(wrist.menu)) else item.opens.takeIf { offered }
    val canTap = when (opens) {
        null -> false
        Opens.Nothing -> on != null
        Opens.SendLanguage, Opens.EraseBand -> f.connected
        else -> true
    }
    val (container, content) = item.group.colors()
    // Where a tap opens a page instead, the switch is a stop of its own.
    val switched = opens == Opens.Nothing && on != null
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .then(if (switched) Modifier.switched(on == true) else if (canTap && on != null) Modifier.opens() else Modifier)
            .then(
                if (!canTap) Modifier.saidAsOne() else Modifier.clickable {
                    if (opens == Opens.Nothing) flip?.write?.invoke(vm, f, on != true) else onOpen(opens!!)
                },
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconTile(item.icon, container, content)
        TextWithSide(
            Modifier.weight(1f),
            side = {
                if (flip != null && on != null) {
                    OmbSwitch(if (switched) null else stringResource(item.title), on, { flip.write(vm, f, it) })
                } else if (canTap) {
                    Icon(
                        painterResource(if (opens == Opens.SendLanguage) R.drawable.ic_send else R.drawable.ic_chevron_right),
                        null, Modifier.size(20.dp), tint = Omb.colors.textSecondary,
                    )
                }
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    WholeText(stringResource(item.title), style = Omb.text.rowTitle, color = Omb.colors.text)
                    if (offered && item.testing(f)) TestingSeal()
                }
                if (!offered) {
                    WholeText(stringResource(if (wrist != null) R.string.only_band_refused else item.missing), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
                } else {
                    val text = if (item.blocked(f)) null else value ?: item.value?.invoke(f)
                    if (!text.isNullOrEmpty()) WholeText(text, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
                    item.status(f)?.let { StatusText(it) }
                }
                val where = if (wrist != null) stringResource(R.string.only_band_where, wristPath(wrist)) else if (found) stringResource(item.group.title) else null
                if (where != null) WholeText(where, style = Omb.text.meta, color = Omb.colors.primary)
            }
        }
    }
}
