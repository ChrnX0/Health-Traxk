package club.touchtech.openmemeband.ui.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.protocol.features.DayTime
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.band.ConnectFirstStateRow
import club.touchtech.openmemeband.ui.components.BandCard
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.OmbTimePickerDialog
import club.touchtech.openmemeband.ui.components.READ_SETTING_MS
import club.touchtech.openmemeband.ui.components.ReadWhileOpen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.RowGroupScope
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.opens
import club.touchtech.openmemeband.ui.components.switched
import club.touchtech.openmemeband.ui.control.AnswerText
import club.touchtech.openmemeband.ui.control.StatusText
import club.touchtech.openmemeband.ui.control.bandDetails
import club.touchtech.openmemeband.ui.control.bandStatus
import club.touchtech.openmemeband.ui.control.changeLine
import club.touchtech.openmemeband.ui.control.isNews
import club.touchtech.openmemeband.ui.control.lastRead
import club.touchtech.openmemeband.ui.control.touches
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.LocalTime

// ------------------------------------------------------------------ Small helpers

/** Counts resumes, so permission checks re-run when the user comes back from system settings. */
@Composable
internal fun rememberSettingsResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    return tick
}

internal fun Context.hasPermission(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

internal fun Context.openSafely(intent: Intent) {
    runCatching { startActivity(intent) }
}

internal fun Context.openAppDetails() =
    openSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

/**
 * Sooner than this nobody reads and answers a question. A permission refused for good before comes back as a no at once, with nothing asked:
 * only Android's settings can change that.
 */
internal const val NOBODY_ANSWERS_MS = 500L

internal fun Context.findActivity(): ComponentActivity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is ComponentActivity) return c
        c = c.baseContext
    }
    return null
}

@Composable
internal fun bandConnected(): Boolean {
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    return link is LinkState.Connected
}

@Composable
internal fun formatDayTime(t: DayTime): String =
    LocalTime.of(t.hour, t.minute).format(timeFormat())

// ------------------------------------------------------------------ Rows

/**
 * A Settings row that opens something: an optional [icon] tile, title, sub and the designs'
 * 20 dp chevron.
 */
@Composable
internal fun SettingsNavRow(
    title: String,
    subtitle: String?,
    @DrawableRes icon: Int? = null,
    iconContainer: Color = Omb.colors.primaryContainer,
    iconContent: Color = Omb.colors.onPrimaryContainer,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    ListRow(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        onClick = onClick,
        leading = icon?.let { { IconTile(it, container = iconContainer, content = iconContent) } },
        trailing = { Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = Omb.colors.textSecondary) },
    )
}

/**
 * A Settings row with a switch and an optional [icon] tile. Tapping the row runs [onRowClick]
 * when given (e.g. to open the times), otherwise it flips the switch.
 */
@Composable
internal fun SettingsSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    @DrawableRes icon: Int? = null,
    iconContainer: Color = Omb.colors.primaryContainer,
    iconContent: Color = Omb.colors.onPrimaryContainer,
    enabled: Boolean = true,
    onRowClick: (() -> Unit)? = null,
    mark: (@Composable () -> Unit)? = null,
    onChange: (Boolean) -> Unit,
) {
    ListRow(
        title = title,
        subtitle = subtitle,
        enabled = enabled,
        onClick = onRowClick ?: { onChange(!checked) },
        modifier = if (onRowClick == null) Modifier.switched(checked) else Modifier.opens(),
        leading = icon?.let { { IconTile(it, container = iconContainer, content = iconContent) } },
        trailing = { OmbSwitch(title.takeIf { onRowClick != null }, checked, onChange, enabled) },
        mark = mark,
    )
}

/** A titled group: eyebrow, then the rounded rows, 8 dp apart as in the design. */
internal fun LazyListScope.settingsSection(@StringRes title: Int, build: RowGroupScope.() -> Unit) {
    item { Section(stringResource(title), build) }
}

/** A group of rows under its title. */
@Composable
internal fun Section(title: String, build: RowGroupScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(title)
        RowGroup(build = build)
    }
}

/** What only has its place in a group: a switch or a time on its own in a card has no ground, and begins further in than all the rest of the card. */
internal object InnerRows

/** Rows inside a card, on the surface colour with hairlines between them. */
@Composable
internal fun InnerGroup(content: @Composable InnerRows.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(OmbShapes.inner).background(Omb.colors.surface)) { InnerRows.content() }
}

/** The hairline colour between inner rows; null means the container colour. */
internal val LocalInnerDivider = staticCompositionLocalOf<Color?> { null }

/** How far in the inner rows begin: less than those of a card, whose own margin comes before it. */
internal val LocalInnerMargin = staticCompositionLocalOf { 14.dp }

@Composable
internal fun InnerRows.InnerDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(LocalInnerDivider.current ?: Omb.colors.surfaceContainer))
}

/** [texts] in the middle of a row of an [InnerGroup], which [modifier] makes as tall as it has to be, and [side] at their right or under them. */
@Composable
internal fun InnerRow(modifier: Modifier, side: @Composable () -> Unit, texts: @Composable () -> Unit) =
    Box(modifier.fillMaxWidth().padding(horizontal = LocalInnerMargin.current, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
        TextWithSide(Modifier.fillMaxWidth(), side = side, texts = texts)
    }

/** A compact switch row for inside a card's [InnerGroup]. */
@Composable
internal fun InnerRows.InnerSwitch(title: String, subtitle: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    InnerRow(Modifier.heightIn(min = 60.dp).switched(checked).clickable(enabled = enabled) { onChange(!checked) }, side = { OmbSwitch(null, checked, onChange, enabled) }) {
        Column {
            val alpha = if (enabled) 1f else 0.5f
            WholeText(title, style = Omb.text.rowTitle, color = Omb.colors.text.copy(alpha = alpha))
            if (subtitle != null) WholeText(subtitle, style = Omb.text.rowSub, color = Omb.colors.textSecondary.copy(alpha = alpha))
        }
    }
}

/** A label above a chip choice, inside a card. */
@Composable
internal fun ChoiceLabel(text: String) {
    Text(text, style = Omb.text.chip, color = Omb.colors.text)
}

/** Round ends for a choice of one line. Those of a circle would cut the letters of a second one. */
private val ChoiceShape = RoundedCornerShape(18.dp)

/** A wrapping row of pill choices: the selected one filled in primary. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> ChoicePills(options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier
                    .heightIn(min = 36.dp)
                    .clip(ChoiceShape)
                    .background(if (on) Omb.colors.primary else Omb.colors.surface)
                    // On the page itself the surface colour can't be seen.
                    .then(if (on) Modifier else Modifier.border(1.dp, Omb.colors.textSecondary.copy(alpha = 0.4f), ChoiceShape))
                    .selectable(selected = on, enabled = enabled, role = Role.RadioButton) { if (!on) onSelect(value) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                val fg = if (on) Omb.colors.onPrimary else Omb.colors.text
                Text(label, style = Omb.text.chip, color = if (enabled) fg else fg.copy(alpha = 0.5f))
            }
        }
    }
}

/** A "From 09:00" row that opens the time picker. */
@Composable
internal fun InnerRows.TimePickRow(label: String, time: DayTime, enabled: Boolean = true, onChange: (DayTime) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val alpha = if (enabled) 1f else 0.5f
    InnerRow(
        Modifier.heightIn(min = 56.dp).clickable(enabled = enabled) { picking = true },
        side = { Text(formatDayTime(time), style = Omb.text.figureS, color = Omb.colors.primary.copy(alpha = alpha)) },
    ) {
        WholeText(label, style = Omb.text.rowTitle, color = Omb.colors.text.copy(alpha = alpha))
    }
    if (picking) {
        OmbTimePickerDialog(
            hour = time.hour,
            minute = time.minute,
            onPick = { h, m ->
                picking = false
                val picked = DayTime(h, m)
                if (picked != time) onChange(picked)
            },
            onDismiss = { picking = false },
        )
    }
}

// ------------------------------------------------------------------ Band-backed cards

/** Where a band setting stands, for the card's state row or a row's subtitle. */
internal enum class BandValueState { NOT_CONNECTED, CONNECTING, NO_ANSWER, REFUSED, READING, READY }

/** The raw bytes the band sent for [kind] (null until it has), and why there are none. */
@Composable
internal fun rememberBandSetting(kind: SettingKind, features: FeaturesViewModel): Pair<BandValueState, ByteArray?> {
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val values by features.bandSettings.collectAsStateWithLifecycle()
    val unsupported by features.unsupportedSettings.collectAsStateWithLifecycle()
    val noAnswer by features.noAnswerSettings.collectAsStateWithLifecycle()
    val saidNo by features.refusedSettings.collectAsStateWithLifecycle()
    ReadWhileOpen(link is LinkState.Connected, READ_SETTING_MS) { features.readAgain(kind) }
    val raw = values[kind]
    val state = when {
        link !is LinkState.Connected -> when (link) {
            LinkState.Connecting, is LinkState.LoggingIn -> BandValueState.CONNECTING
            else -> BandValueState.NOT_CONNECTED
        }
        raw == null && kind in saidNo -> BandValueState.REFUSED
        raw == null && (kind in unsupported || kind in noAnswer) -> BandValueState.NO_ANSWER
        raw == null -> BandValueState.READING
        else -> BandValueState.READY
    }
    return state to raw.takeIf { state == BandValueState.READY }
}

/** The subtitle a Settings row shows while its band value isn't there. */
@Composable
internal fun BandValueState.rowNote(): String = stringResource(
    when (this) {
        BandValueState.NOT_CONNECTED -> R.string.settings_note_connect
        BandValueState.CONNECTING -> R.string.settings_note_connecting
        BandValueState.NO_ANSWER -> R.string.settings_note_no_answer
        BandValueState.REFUSED -> R.string.band_state_refused
        BandValueState.READING, BandValueState.READY -> R.string.set_reading
    },
)

/**
 * A card for one band setting: the state row until the band has answered, then [content] with
 * the raw bytes it sent. [content] writes back with `features.changeSetting(kind) { View.read(it).copy(…).applyTo(it) }`: from what
 * the band has then, not from the bytes drawn here.
 */
@Composable
internal fun BandSettingCard(
    title: String,
    kind: SettingKind,
    features: FeaturesViewModel,
    /** What this card is about, for when the band is away and only the last values can be told. */
    details: @Composable (raw: ByteArray) -> List<Pair<String, String>> = { bandDetails(kind, it) },
    /** False when [content] says with [AnswerLine] how each change ended: then the card's last line is only when it was read. */
    tellsAnswer: Boolean = true,
    /** What of the message this card is about, when it shares it with other cards. */
    part: ((raw: ByteArray) -> Any?)? = null,
    content: @Composable ColumnScope.(raw: ByteArray) -> Unit,
) {
    val (state, raw) = rememberBandSetting(kind, features)
    BandCard(title) {
        when (state) {
            BandValueState.NOT_CONNECTED -> ConnectFirstRow()
            BandValueState.CONNECTING -> BandStateRow(BandState.LOADING, stringResource(R.string.bn_connecting), stringResource(R.string.settings_state_connecting_sub), null) {}
            BandValueState.NO_ANSWER -> BandStateRow(
                BandState.DIDNT_ANSWER,
                stringResource(R.string.settings_state_no_answer),
                stringResource(R.string.settings_state_no_answer_sub),
                stringResource(R.string.set_try_again),
            ) { features.retrySetting(kind) }
            BandValueState.REFUSED -> RefusedRow { features.retrySetting(kind) }
            BandValueState.READING -> BandStateRow(BandState.LOADING, stringResource(R.string.set_reading), null, null) {}
            BandValueState.READY -> {
                content(raw!!)
                val records by features.settingRecords.collectAsStateWithLifecycle()
                val key = BandSupport.setting(kind)
                val change = records.lastChange(key)?.takeIf { tellsAnswer && (part == null || it.touches(part)) }
                AnswerText(bandStatus(records, connected = true, key, change, part), key.takeIf { change != null }, features)
            }
        }
        if (state == BandValueState.NOT_CONNECTED || state == BandValueState.CONNECTING) LastRead(kind, features, details)
    }
}

/** How the last change to [kind] ended, right under the options it was made with: shown when it touched what [part] reads. */
@Composable
internal fun AnswerLine(kind: SettingKind, features: FeaturesViewModel, part: (raw: ByteArray) -> Any?) {
    val records by features.settingRecords.collectAsStateWithLifecycle()
    val key = BandSupport.setting(kind)
    val change = records.lastChange(key)?.takeIf { records.isNews(it, part) && it.touches(part) } ?: return
    AnswerText(changeLine(change), key, features)
}

/** The band said no when asked for a setting: this firmware may not have it. */
@Composable
internal fun RefusedRow(onRetry: () -> Unit) = BandStateRow(
    BandState.NOT_OFFERED,
    stringResource(R.string.band_state_refused),
    stringResource(R.string.setting_refused_sub),
    stringResource(R.string.set_try_again),
    onRetry,
)

/** What the band had when it was last read, so a card still says something while it's away. */
@Composable
private fun LastRead(kind: SettingKind, features: FeaturesViewModel, details: @Composable (ByteArray) -> List<Pair<String, String>>) {
    val records by features.settingRecords.collectAsStateWithLifecycle()
    val key = BandSupport.setting(kind)
    val raw = records.lastRead(kind) ?: return
    InnerGroup {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            details(raw).forEach { (name, value) ->
                Text(stringResource(R.string.control_value, name, value), style = Omb.text.rowSub, color = Omb.colors.text)
            }
            StatusText(bandStatus(records, connected = false, key, change = null))
        }
    }
}

/** "Connect to change this": connects, asks for Nearby devices first, or opens Setup. */
@Composable
internal fun ConnectFirstRow() = ConnectFirstStateRow(stringResource(R.string.settings_state_connect_sub))
