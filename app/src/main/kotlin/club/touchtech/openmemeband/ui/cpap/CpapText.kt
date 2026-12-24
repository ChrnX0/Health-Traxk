package club.touchtech.openmemeband.ui.cpap

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.MyAirTrouble
import club.touchtech.openmemeband.ui.control.momentText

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
