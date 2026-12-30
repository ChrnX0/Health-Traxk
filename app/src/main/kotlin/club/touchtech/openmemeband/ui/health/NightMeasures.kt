package club.touchtech.openmemeband.ui.health

import android.content.res.Resources
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.insideText

/*
 * What a number of the night is called and how it is drawn, on every page and in every notice: whoever sees "Oxigênio no sangue" on Hoje looks for these
 * very words in Histórico.
 */

@get:StringRes
internal val NightMetric.title: Int
    get() = when (this) {
        NightMetric.RESTING_HR -> R.string.trends_resting_hr
        NightMetric.HRV -> R.string.trends_hrv_title
        NightMetric.SPO2 -> R.string.today_blood_oxygen
        NightMetric.BREATHING -> R.string.truth_breathing
        NightMetric.SLEEP_MINUTES -> R.string.h_sleep
    }

/** In plain words what the number is. The night's length says so by its name. */
@get:StringRes
internal val NightMetric.meaning: Int?
    get() = when (this) {
        NightMetric.RESTING_HR -> R.string.ux_what_resting
        NightMetric.HRV -> R.string.ux_what_hrv
        NightMetric.SPO2 -> R.string.ux_what_spo2
        NightMetric.BREATHING -> R.string.ux_what_breathing
        NightMetric.SLEEP_MINUTES -> null
    }

@get:DrawableRes
internal val NightMetric.icon: Int
    get() = when (this) {
        NightMetric.RESTING_HR -> R.drawable.ic_favorite
        NightMetric.HRV -> R.drawable.ic_monitor_heart
        NightMetric.SPO2 -> R.drawable.ic_water_drop
        NightMetric.BREATHING -> R.drawable.ic_waves
        NightMetric.SLEEP_MINUTES -> R.drawable.ic_bedtime
    }

@Composable
internal fun NightMetric.tint(): Color = when (this) {
    NightMetric.RESTING_HR, NightMetric.HRV -> Omb.colors.heart
    NightMetric.SPO2 -> Omb.colors.water
    NightMetric.BREATHING, NightMetric.SLEEP_MINUTES -> Omb.colors.sleep
}

/** The order in which a night's numbers stand side by side. */
internal val NIGHT_ORDER = listOf(NightMetric.SLEEP_MINUTES, NightMetric.RESTING_HR, NightMetric.HRV, NightMetric.BREATHING, NightMetric.SPO2)

@Composable
internal fun metricName(metric: NightMetric, inside: Boolean = false): String = LocalResources.current.metricName(metric, inside)

/** The [title][NightMetric.title] of [metric], and [inside] a sentence as it is written there. */
internal fun Resources.metricName(metric: NightMetric, inside: Boolean = false): String = getString(metric.title).let { if (inside) it.insideText() else it }
