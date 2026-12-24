package club.touchtech.openmemeband.ui.today

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.AlertEpisode
import club.touchtech.openmemeband.protocol.activity.BandAlertKind

@get:StringRes
internal val BandAlertKind.label: Int
    get() = when (this) {
        BandAlertKind.HIGH_HEART_RATE -> R.string.occ_high_hr
        BandAlertKind.LOW_HEART_RATE -> R.string.occ_low_hr
        BandAlertKind.LOW_SPO2 -> R.string.occ_low_spo2
        BandAlertKind.HIGH_STRESS -> R.string.occ_high_stress
        BandAlertKind.IRREGULAR_RHYTHM -> R.string.occ_rhythm
    }

/** How what the band noticed is said, the same on the pages, in a notification and in the report for the doctor. */
internal class OccurrenceWords(private val resources: Resources, private val clock: Clock) {
    fun kind(kind: BandAlertKind): String = resources.getString(kind.label)

    /** "14:02 – 14:42", or only when it began if the band didn't tell when it ended. */
    fun hours(e: AlertEpisode): String =
        if (e.end > e.start) resources.getString(R.string.settings_time_range, clock.at(e.start), clock.at(e.end)) else clock.at(e.start)

    /** The [hours] and the limit that it went beyond, for those that have one. */
    fun hoursAndLimit(e: AlertEpisode): String = e.limit?.let { resources.getString(R.string.occ_limit, hours(e), value(e.kind, it)) } ?: hours(e)

    /** How far the worst of [episodes], all of one kind, went beyond the limit. */
    fun furthest(episodes: List<AlertEpisode>): String? {
        val kind = episodes.first().kind
        val down = kind == BandAlertKind.LOW_HEART_RATE || kind == BandAlertKind.LOW_SPO2
        val most = if (down) episodes.mapNotNull { it.lowest }.minOrNull() else episodes.mapNotNull { it.highest }.maxOrNull()
        return most?.let { resources.getString(if (down) R.string.occ_down_to else R.string.occ_up_to, value(kind, it)) }
    }

    /** "100 bpm", "90%" or the plain score of the stress. */
    private fun value(kind: BandAlertKind, value: Int): String = when (kind) {
        BandAlertKind.HIGH_HEART_RATE, BandAlertKind.LOW_HEART_RATE -> resources.getString(R.string.today_bpm_value, value)
        BandAlertKind.LOW_SPO2 -> resources.getString(R.string.today_percent, value)
        BandAlertKind.HIGH_STRESS, BandAlertKind.IRREGULAR_RHYTHM -> value.toString()
    }
}

@Composable
internal fun rememberOccurrenceWords(): OccurrenceWords {
    val resources = LocalResources.current
    val clock = rememberClock()
    return remember(resources, clock) { OccurrenceWords(resources, clock) }
}
