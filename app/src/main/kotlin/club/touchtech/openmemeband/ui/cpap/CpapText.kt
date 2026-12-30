package club.touchtech.openmemeband.ui.cpap

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.health.MyAirTrouble
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.clockMinutes
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent.Kind
import club.touchtech.openmemeband.protocol.cpap.MaskSpan
import club.touchtech.openmemeband.protocol.cpap.at
import club.touchtech.openmemeband.ui.control.momentText
import club.touchtech.openmemeband.ui.trends.clock
import club.touchtech.openmemeband.ui.trends.everyStageLook
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.trends.lengthOf
import java.time.ZoneId
import kotlin.math.roundToInt

/** What stands in the way of the nights. */
@get:StringRes
internal val MyAirTrouble.title: Int
    get() = when (this) {
        MyAirTrouble.OFFLINE -> R.string.cpap_offline
        MyAirTrouble.DOWN -> R.string.cpap_down
        MyAirTrouble.REFUSED -> R.string.cpap_refused
        MyAirTrouble.LOCKED -> R.string.cpap_locked
        MyAirTrouble.NEW_PASSWORD -> R.string.cpap_new_password
        MyAirTrouble.CODE -> R.string.cpap_wants_code
        MyAirTrouble.WRONG_CODE -> R.string.cpap_wrong_code
        MyAirTrouble.UNFINISHED -> R.string.cpap_unfinished
        MyAirTrouble.STALE, MyAirTrouble.UNREADABLE -> R.string.cpap_unreadable
        MyAirTrouble.NOT_KEPT -> R.string.cpap_not_kept
        MyAirTrouble.ANOTHER -> R.string.cpap_another
        MyAirTrouble.NOT_STORED -> R.string.cpap_not_stored
    }

/** Why, or what the person can do about it. [until]: when a maintenance ends, Unix seconds. */
@Composable
internal fun MyAirTrouble.why(until: Long?): String = when (this) {
    MyAirTrouble.OFFLINE -> stringResource(R.string.cpap_offline_sub)
    MyAirTrouble.DOWN -> if (until != null) stringResource(R.string.cpap_down_until, momentText(until * 1000)) else stringResource(R.string.cpap_down_sub)
    MyAirTrouble.REFUSED -> stringResource(R.string.cpap_refused_sub)
    MyAirTrouble.LOCKED -> stringResource(R.string.cpap_locked_sub)
    MyAirTrouble.NEW_PASSWORD -> stringResource(R.string.cpap_new_password_sub)
    MyAirTrouble.CODE -> stringResource(R.string.cpap_wants_code_sub)
    MyAirTrouble.WRONG_CODE -> stringResource(R.string.cpap_wrong_code_sub)
    MyAirTrouble.UNFINISHED -> stringResource(R.string.cpap_unfinished_sub)
    MyAirTrouble.STALE, MyAirTrouble.UNREADABLE -> stringResource(R.string.cpap_unreadable_sub)
    MyAirTrouble.NOT_KEPT -> stringResource(R.string.cpap_not_kept_sub)
    MyAirTrouble.ANOTHER -> stringResource(R.string.cpap_another_sub)
    MyAirTrouble.NOT_STORED -> stringResource(R.string.cpap_not_stored_sub)
}

/** What nothing has shown yet of the nights that come by the way with this [proof]. */
@StringRes
internal fun unseenNote(proof: String): Int = if (proof == AirSenseReader.PROOF) R.string.airsense_note_unseen else R.string.cpap_note_unseen

/** The name beside its lane of the chart, which has room for one word. */
@get:StringRes
internal val Kind.lane: Int
    get() = when (this) {
        Kind.OBSTRUCTIVE -> R.string.cpap_lane_obstructive
        Kind.CENTRAL -> R.string.cpap_lane_central
        Kind.APNEA -> R.string.cpap_lane_apnea
        Kind.HYPOPNEA -> R.string.cpap_hypopnea
        Kind.RERA -> R.string.cpap_rera
        Kind.OTHER -> R.string.cpap_lane_other
    }

/** What happens to the breathing in it. */
@get:StringRes
internal val Kind.meaning: Int
    get() = when (this) {
        Kind.OBSTRUCTIVE -> R.string.cpap_obstructive_sub
        Kind.CENTRAL -> R.string.cpap_central_sub
        Kind.APNEA -> R.string.cpap_apnea_sub
        Kind.HYPOPNEA -> R.string.cpap_hypopnea_sub
        Kind.RERA -> R.string.cpap_rera_sub
        Kind.OTHER -> R.string.cpap_other_sub
    }

/** The whole name. A word that this version doesn't know stands as it came. */
@Composable
internal fun BreathingEvent.title(): String = when (kind) {
    Kind.OBSTRUCTIVE -> stringResource(R.string.cpap_obstructive)
    Kind.CENTRAL -> stringResource(R.string.cpap_central)
    Kind.APNEA -> stringResource(R.string.cpap_apnea)
    Kind.HYPOPNEA -> stringResource(R.string.cpap_hypopnea)
    Kind.RERA -> stringResource(R.string.cpap_rera)
    Kind.OTHER -> name
}

/** "02:10 · 18 s · Deep": when it began, how long it lasted and in which of these [stages]; what nobody knows isn't there, but for the hour. */
@Composable
internal fun BreathingEvent.facts(stages: List<SleepSegment>, zone: ZoneId): String = listOfNotNull(
    time?.let { clock(it, zone) } ?: stringResource(R.string.cpap_no_hour),
    length?.let { secondsText(it) },
    time?.let(stages::at)?.let { stringResource(everyStageLook().getValue(it).label) },
).joinToString("\u00A0· ")

/** "26 s", "1 min 21 s" or "1h 05m". */
@Composable
internal fun secondsText(seconds: Int): String = when {
    seconds < 60 -> stringResource(R.string.move_seconds, seconds)
    seconds < 3_600 -> stringResource(R.string.cpap_minutes, seconds / 60, seconds % 60)
    else -> hm((seconds / 60.0).roundToInt())
}

/** "23:50 – 03:10 · 3h 20m" */
@Composable
internal fun MaskSpan.text(zone: ZoneId): String {
    val off = end ?: return stringResource(R.string.cpap_mask_from, clock(start, zone))
    return listOf(stringResource(R.string.today_time_range, clock(start, zone), clock(off, zone)), lengthOf(clockMinutes(start, off))).joinToString("\u00A0· ")
}

/** "23:50 – 07:20": from when the mask first went on to when it last came off. Null when nobody knows. */
@Composable
internal fun List<MaskSpan>.text(zone: ZoneId): String? =
    lastOrNull()?.end?.let { off -> stringResource(R.string.today_time_range, clock(first().start, zone), clock(off, zone)) }
