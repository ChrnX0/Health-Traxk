package club.touchtech.openmemeband.features

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import club.touchtech.openmemeband.health.HealthHub
import club.touchtech.openmemeband.protocol.activity.PressureWeek
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal class PressureReminder(
    private val context: Context,
    private val scope: CoroutineScope,
    private val health: HealthHub,
    private val notifications: NotificationForwarder,
) {
    data class Week(val plan: PressureWeek.Plan, val reminds: Boolean)

    val week: StateFlow<Week?> = MutableStateFlow(null)

    fun keep(week: Week?) = Unit

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Unit
    }
}
