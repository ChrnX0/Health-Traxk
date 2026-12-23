package club.touchtech.openmemeband.ui.band

import club.touchtech.openmemeband.ui.components.FitText
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.heightIn
import android.text.format.DateUtils
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LastSeen
import club.touchtech.openmemeband.data.LinkError
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.AlarmBook
import club.touchtech.openmemeband.protocol.features.Alarms
import club.touchtech.openmemeband.protocol.features.DeviceState
import club.touchtech.openmemeband.protocol.features.HolidayYear
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.setup.SetupUiState
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.currentZone
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZonedDateTime
import kotlin.math.roundToInt

/** What the device card shows, from the link and setup state. */
internal sealed interface CardMode {
    data object Connected : CardMode
    data object NotSetUp : CardMode

    /** The user turned the connection off. */
    data object Stopped : CardMode

    /** Connecting or between attempts; the connection banner under the card says how it's going. */
    data object Busy : CardMode

    /** Something failed; the card explains it and offers the fix. */
    data class Error(val error: LinkError) : CardMode
}

internal fun cardMode(state: SetupUiState): CardMode {
    if (!state.isReady) return CardMode.NotSetUp
    return when (val link = state.link) {
        is LinkState.Connected -> CardMode.Connected
        is LinkState.Failed -> CardMode.Error(link.error)
        is LinkState.Waiting -> if (link.lastError == LinkError.CANT_REACH) CardMode.Error(LinkError.CANT_REACH) else CardMode.Busy
        LinkState.Idle -> if (state.keepConnected) CardMode.Busy else CardMode.Stopped
        LinkState.Connecting, is LinkState.LoggingIn -> CardMode.Busy
    }
}

/** The error the link is in right now, if any. */
internal fun currentError(link: LinkState): LinkError? = when (link) {
    is LinkState.Failed -> link.error
    is LinkState.Waiting -> link.lastError
    else -> null
}

/** Ticks once every [periodMs], for clocks on screen. */
@Composable
internal fun rememberNow(periodMs: Long = 15_000L): ZonedDateTime = Instant.ofEpochMilli(rememberMillis(periodMs)).atZone(currentZone())

// ------------------------------------------------------------------ Device card

@Composable
internal fun DeviceCard(
    mode: CardMode,
    state: SetupUiState,
    lastSeen: LastSeen,
    wearing: Int?,
    bandState: DeviceState?,
    now: ZonedDateTime,
    finding: Boolean,
    onFind: () -> Unit,
    onRefresh: () -> Unit,
    onDisconnect: () -> Unit,
    onConnect: () -> Unit,
    onFix: (LinkError) -> Unit,
    onWhy: () -> Unit,
) {
    val c = Omb.colors
    val link = state.link as? LinkState.Connected
    val info = link?.info
    val battery = link?.battery?.levelPercent ?: lastSeen.battery
    val charging = if (link != null) link.battery?.charging == true else false
    val name = bandModelName(info?.model ?: lastSeen.model, state.band?.name) ?: stringResource(R.string.band_your_band)

    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.primaryContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                BandRender(if (mode == CardMode.Connected) clockText(now.hour, now.minute, is24Hour(), locale()).time else "– –")
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusChip(mode)
                    Text(name, style = Omb.text.cardTitle.copy(fontSize = 20.sp, lineHeight = 1.2.em), color = c.onPrimaryContainer)
                    // Connected with no reading yet, the line is still there to ask for one.
                    if (battery != null || link != null) {
                        val refreshLabel = stringResource(R.string.conn_refresh)
                        Row(
                            // While connected, the battery line is also how you ask the band for a fresh reading.
                            Modifier
                                .clip(CircleShape)
                                .then(if (link != null) Modifier.clickable(role = Role.Button, onClickLabel = refreshLabel, onClick = onRefresh) else Modifier)
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(Modifier.width(64.dp).height(12.dp).clip(CircleShape).background(c.surface)) {
                                if (battery != null) Box(Modifier.fillMaxWidth(battery.coerceIn(0, 100) / 100f).fillMaxHeight().clip(CircleShape).background(c.primary))
                            }
                            val ago = if (link == null) lastSeen.batteryAt?.let { at ->
                                DateUtils.getRelativeTimeSpanString(at, now.toInstant().toEpochMilli(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
                            } else null
                            Text(
                                (battery?.let { stringResource(R.string.conn_battery_value, it) } ?: "– –") + (ago?.let { " · $it" } ?: ""),
                                style = Omb.text.figureS.copy(fontSize = 15.sp, letterSpacing = 0.sp),
                                color = c.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (charging) Icon(painterResource(R.drawable.ic_bolt), stringResource(R.string.band_charging), Modifier.size(16.dp), tint = c.onPrimaryContainer)
                            if (link != null) Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(16.dp), tint = c.onPrimaryContainer.copy(alpha = 0.7f))
                        }
                    }
                    val meta = listOfNotNull(
                        (info?.firmware ?: lastSeen.firmware)?.let { stringResource(R.string.band_firmware, it) },
                        info?.serialNumber?.let(::serialTail) ?: lastSeen.serialTail,
                        wearing?.let { stringResource(wornAs(it)) },
                    )
                    if (meta.isNotEmpty()) Text(meta.joinToString(" · "), style = Omb.text.meta, color = c.onPrimaryContainer)
                    val doing = bandState?.let(::bandStateText)
                    if (link != null && doing != null) Text(stringResource(doing), style = Omb.text.meta, color = c.onPrimaryContainer)
                }
            }
        }
        val note = when (mode) {
            is CardMode.Error -> stringResource(errorNote(mode.error))
            CardMode.Stopped -> stringResource(R.string.bn_stopped_sub)
            else -> null
        }
        if (note != null) Text(note, style = Omb.text.rowSub, color = c.onPrimaryContainer)
        when (mode) {
            CardMode.Connected -> DeviceButtonPair(
                // Find band buzzes it until this is tapped again.
                { m ->
                    DeviceButton(
                        stringResource(if (finding) R.string.band_find_stop else R.string.feat_find_band), R.drawable.ic_vibration, onFind, m,
                        container = c.primary, content = c.onPrimary,
                    )
                },
                { m -> DeviceButton(stringResource(R.string.conn_disconnect), R.drawable.ic_link_off, onDisconnect, m, outlined = true) },
            )
            CardMode.Stopped -> DeviceButton(
                stringResource(R.string.conn_connect), R.drawable.ic_refresh, onConnect, Modifier.fillMaxWidth(),
                container = c.primary, content = c.onPrimary,
            )
            is CardMode.Error -> DeviceButtonPair(
                { m ->
                    DeviceButton(
                        stringResource(fixLabel(mode.error)), fixIcon(mode.error), { onFix(mode.error) }, m,
                        container = c.primary, content = c.onPrimary,
                    )
                },
                { m -> DeviceButton(stringResource(R.string.band_why), R.drawable.ic_help_outline, onWhy, m, outlined = true) },
            )
            CardMode.NotSetUp, CardMode.Busy -> Unit
        }
    }
}

/** The little band drawing with the time on its screen. */
@Composable
private fun BandRender(time: String) {
    val c = Omb.colors
    val strap = c.onPrimaryContainer.copy(alpha = 0.25f)
    val body = if (c.isDark) c.surface else c.onPrimaryContainer
    val screen = c.primary
    Box(Modifier.width(64.dp).height(112.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.width(64.dp).height(112.dp)) {
            val u = size.width / 64f
            drawRoundRect(strap, Offset(20 * u, 0f), Size(24 * u, 112 * u), CornerRadius(12 * u))
            drawRoundRect(body, Offset(8 * u, 20 * u), Size(48 * u, 72 * u), CornerRadius(20 * u))
            drawRoundRect(screen, Offset(13 * u, 25 * u), Size(38 * u, 62 * u), CornerRadius(16 * u))
        }
        // Part of the drawing: it keeps the drawing's size, whatever the text size.
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1f)) {
            Text(time, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = c.onPrimary, maxLines = 1)
        }
    }
}

@Composable
private fun StatusChip(mode: CardMode) {
    val c = Omb.colors
    val (bg, fg) = when (mode) {
        CardMode.Connected -> c.mintContainer to c.onMintContainer
        CardMode.NotSetUp, CardMode.Stopped -> c.sunContainer to c.onSunContainer
        is CardMode.Error -> c.roseContainer to c.onRoseContainer
        // The connection banner right under the card says how it is going.
        CardMode.Busy -> return
    }
    val text = when (mode) {
        CardMode.Connected -> stringResource(R.string.band_connected)
        CardMode.NotSetUp -> stringResource(R.string.bn_not_set_up)
        CardMode.Stopped -> stringResource(R.string.band_not_connected_chip)
        is CardMode.Error -> stringResource(errorTitle(mode.error))
        CardMode.Busy -> return
    }
    Box(Modifier.heightIn(min = 24.dp).clip(OmbShapes.inner).background(bg).padding(horizontal = 10.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
        Text(text, style = Omb.text.meta.copy(fontWeight = Omb.text.chip.fontWeight), color = fg)
    }
}

/** Two device buttons side by side, or one under the other when the text is large. */
@Composable
private fun DeviceButtonPair(first: @Composable (Modifier) -> Unit, second: @Composable (Modifier) -> Unit) {
    if (largeText) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            first(Modifier.fillMaxWidth())
            second(Modifier.fillMaxWidth())
        }
    } else {
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            first(Modifier.weight(1f).fillMaxHeight())
            second(Modifier.weight(1f).fillMaxHeight())
        }
    }
}

/**
 * The device card's buttons: filled, or outlined in the on-primary-container colour. Always tall enough for two
 * lines, because the height a label asks for beforehand can be a line short of what it takes once laid out.
 */
@Composable
private fun DeviceButton(
    text: String,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    outlined: Boolean = false,
    container: Color = Color.Transparent,
    content: Color = Omb.colors.onPrimaryContainer,
) {
    val style = Omb.text.chip.copy(lineHeight = 19.sp)
    val twoLines = with(LocalDensity.current) { (style.lineHeight * 2).toDp() }
    Row(
        modifier
            .heightIn(min = twoLines + 12.dp)
            .clip(CircleShape)
            .then(if (outlined) Modifier.border(BorderStroke(1.5.dp, content), CircleShape) else Modifier.background(container))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = content)
        Text(text, style = style, color = content, textAlign = TextAlign.Center, maxLines = 2, modifier = Modifier.weight(1f, fill = false))
    }
}

internal fun bandStateText(state: DeviceState): Int? = when {
    state.worn == false -> R.string.band_state_off
    state.asleep == true -> R.string.band_state_asleep
    state.worn == true -> R.string.band_state_on
    else -> null
}

internal fun wornAs(mode: Int): Int = when (mode) {
    0 -> R.string.band_worn_wrist
    1 -> R.string.band_worn_clip
    2 -> R.string.band_worn_necklace
    else -> R.string.band_worn_other
}

// ------------------------------------------------------------------ Quick actions

/** What stands in for a value the band hasn't sent, matching what the page behind it says. */
@Composable
internal fun unreadText(mode: CardMode): String = stringResource(
    when (mode) {
        CardMode.NotSetUp -> R.string.ux_needs_band
        CardMode.Connected -> R.string.band_reading
        else -> R.string.band_connect_to_read
    },
)

@Composable
internal fun AlarmsTile(book: AlarmBook?, readAt: () -> LocalDateTime?, daysOff: List<HolidayYear>, mode: CardMode, modifier: Modifier, onClick: () -> Unit) {
    val c = Omb.colors
    val now = rememberNow().toLocalDateTime()
    val alarms = Alarms.asOf(book?.alarms.orEmpty(), readAt(), now)
    val next = alarms.mapNotNull { a -> a.nextRing(daysOff, now)?.let { a to it } }.minByOrNull { it.second }?.first
    val on = alarms.count { it.enabled }
    val nextClock = next?.let { clockText(it.hour, it.minute, is24Hour(), locale()) }
    Column(
        modifier.clip(OmbShapes.tile).background(c.surfaceContainer).clickable(role = Role.Button, onClick = onClick).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(R.drawable.ic_alarm), null, Modifier.size(18.dp), tint = c.primary)
            Text(stringResource(R.string.band_alarms), style = Omb.text.chip, color = c.text)
        }
        when {
            book == null -> Unit
            nextClock == null -> FitText(stringResource(R.string.band_off), Omb.text.figureL.copy(letterSpacing = 0.sp), c.text)
            else -> Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(nextClock.time, style = Omb.text.figureL.copy(letterSpacing = 0.sp), color = c.text, maxLines = 1, softWrap = false)
                if (nextClock.amPm != null) {
                    Text(
                        nextClock.amPm,
                        style = Omb.text.figureS.copy(fontSize = 15.sp, letterSpacing = 0.sp),
                        color = c.text,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        when {
            book == null -> Text(unreadText(mode), style = Omb.text.meta, color = c.textSecondary)
            next == null -> Text(stringResource(R.string.band_no_alarms_on), style = Omb.text.meta, color = c.textSecondary)
            else -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                alarmRepeatText(next)?.let {
                    Text(it, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    pluralStringResource(R.plurals.band_alarms_on, on, on),
                    style = Omb.text.meta,
                    color = c.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
internal fun FacesTile(
    faces: List<club.touchtech.openmemeband.protocol.features.WatchFace>?,
    previews: Map<String, club.touchtech.openmemeband.features.Picture>,
    appCount: Int?,
    mode: CardMode,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val c = Omb.colors
    val current = faces?.firstOrNull { it.current }
    val preview = current?.let { previews[it.id] }
    val figure = when {
        faces == null -> ""
        current == null -> "–"
        else -> faceName(current)
    }
    val sub = if (faces == null) {
        unreadText(mode)
    } else {
        listOfNotNull(
            counted(R.plurals.band_faces, faces.size),
            appCount?.let { counted(R.plurals.band_apps, it) },
        ).joinToString(" · ")
    }
    Column(
        modifier.clip(OmbShapes.tile).background(c.surfaceContainer).clickable(role = Role.Button, onClick = onClick).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(painterResource(R.drawable.ic_nav_band), null, Modifier.size(18.dp), tint = c.primary)
            Text(
                stringResource(R.string.band_row_faces), Modifier.weight(1f, fill = false),
                style = Omb.text.chip, color = c.text,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (current != null && preview != null) {
                FaceThumb(picture = preview, current = false, swatch = c.surface, screenWidth = 24.dp)
            }
            if (figure.isNotEmpty()) Text(
                figure,
                style = Omb.text.figureM.copy(fontSize = 19.sp, lineHeight = 23.sp, letterSpacing = (-0.0105).em),
                color = c.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.weight(1f))
        Text(
            sub,
            style = Omb.text.meta,
            color = c.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** A face's name, or "Face 2F1A" when the band has none for it. */
@Composable
internal fun faceName(face: club.touchtech.openmemeband.protocol.features.WatchFace): String =
    face.name.trim().ifEmpty { stringResource(R.string.band_face_unnamed, face.id.takeLast(4).uppercase()) }

// ------------------------------------------------------------------ Subtitles

@Composable
internal fun alertsSubtitle(on: Boolean, apps: Int, quiet: Boolean, quietStart: Int, quietEnd: Int): String {
    if (!on) return stringResource(R.string.band_off)
    val parts = mutableListOf(counted(R.plurals.band_apps, apps))
    if (quiet) {
        val is24 = is24Hour()
        val loc = locale()
        val from = clockText(quietStart / 60, quietStart % 60, is24, loc).toString()
        val to = clockText(quietEnd / 60, quietEnd % 60, is24, loc).toString()
        parts += stringResource(R.string.band_quiet_range, from, to)
    }
    return parts.joinToString(" · ")
}

/** "3 open · next Fri 16:00", "All done" or "None set". */
@Composable
internal fun tasksSubtitle(book: club.touchtech.openmemeband.features.TaskBook): String {
    if (book.tasks.isEmpty()) return stringResource(R.string.band_none_set)
    val open = book.tasks.filter { !it.done }
    if (open.isEmpty()) return stringResource(R.string.band_tasks_all_done)
    val now = ZonedDateTime.now()
    val next = open.mapNotNull { r -> r.nextFire(now) }.minOrNull()
    val count = pluralStringResource(R.plurals.band_tasks_open, open.size, open.size)
    if (next == null) return count
    val clock = clockText(next.hour, next.minute, is24Hour(), locale()).toString()
    return count + " · " + stringResource(R.string.band_next_at, shortDate(next.toLocalDate()) + " " + clock)
}

@Composable
internal fun clocksSubtitle(codes: List<String>, cities: Map<String, club.touchtech.openmemeband.features.City>, now: ZonedDateTime): String {
    if (codes.isEmpty()) return stringResource(R.string.band_none_yet)
    val is24 = is24Hour()
    val loc = locale()
    return codes.take(2).joinToString(" · ") { code ->
        val city = cities[code] ?: return@joinToString code
        val t = now.withZoneSameInstant(city.zone)
        city.name + " " + clockText(t.hour, t.minute, is24, loc)
    }
}

@Composable
internal fun weatherSubtitle(on: Boolean, place: String?, tempC: Int?, fahrenheit: Boolean, music: Boolean): String {
    val weather = when {
        !on -> stringResource(R.string.band_weather_off)
        place != null && tempC != null -> {
            val t = if (fahrenheit) (tempC * 9 / 5.0 + 32).roundToInt() else tempC
            "$place $t°"
        }
        place != null -> place
        else -> stringResource(R.string.band_weather_on)
    }
    return weather + " · " + stringResource(if (music) R.string.band_music_on else R.string.band_music_off)
}
