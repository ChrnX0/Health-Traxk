package club.touchtech.openmemeband.ui.today

import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Tab

/**
 * Begins to read all that Today opens with while Android still puts up the window of [activity], for its first frame to have it. The page asks
 * for it itself, but only once it is composed, and then for one thing after another. It finds the same models and waits for the same readings.
 */
internal fun readTodayAhead(activity: ComponentActivity) {
    val models = ViewModelProvider(activity)
    // What was asked for from outside comes first. And Android may have ended the app with another tab open, and opens it there again.
    if (RouteRequest.pending.value != null || (RouteRequest.tab.value ?: models[Navigator::class].tab) != Tab.TODAY) return
    // The older page shows itself before its day is there.
    if (activity.application.features.state.value.todayClassic) return
    val health = models[HealthViewModel::class]
    val day = health.day.value
    models[TodayViewModel::class].warm(day)
    models[NewTodayViewModel::class].warm(day)
    health.warm(day)
    models[LightViewModel::class].warm(day)
}
