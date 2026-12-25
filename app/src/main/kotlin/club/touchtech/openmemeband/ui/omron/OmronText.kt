package club.touchtech.openmemeband.ui.omron

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.omron.OmronModel

/** One text for each device, where the two aren't told in the same words. */
@StringRes
internal fun OmronModel.pick(@StringRes scale: Int, @StringRes monitor: Int): Int = if (this == OmronModel.SCALE) scale else monitor

@get:StringRes
internal val OmronModel.title: Int get() = pick(R.string.omron_scale, R.string.omron_monitor)

@get:DrawableRes
internal val OmronModel.icon: Int get() = if (this == OmronModel.SCALE) R.drawable.ic_monitor_weight else R.drawable.ic_monitor_heart
