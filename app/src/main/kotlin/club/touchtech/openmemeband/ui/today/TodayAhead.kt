package club.touchtech.openmemeband.ui.today

import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Tab

/**
 * Begins to read what Today opens with while Android still puts up the window of [activity]. The page asks for it itself, but only once its
 * first frame is on screen, and until then nothing was being read. The page finds the same models and waits for the same reading.
 */
internal fun readTodayAhead(activity: ComponentActivity) {
    val models = ViewModelProvider(activity)
    // Android ended the app with another tab open, and opens it there again.
    if (models[Navigator::class].tab != Tab.TODAY) return
    val health = models[HealthViewModel::class]
    val day = health.day.value
    models[TodayViewModel::class].warm(day)
    if (activity.application.features.state.value.todayClassic) health.warm(day) else models[NewTodayViewModel::class].warm(day)
}
