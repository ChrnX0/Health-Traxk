package club.touchtech.openmemeband

import android.content.Context
import android.content.Intent
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A screen one of our notifications asks for. MainActivity puts it here and AppShell opens it, after
 * the app lock if there is one. Any app can send these intents, so they only open plain screens.
 */
object RouteRequest {
    const val BREATHING = "club.touchtech.openmemeband.OPEN_BREATHING"
    const val LIVE_WORKOUT = "club.touchtech.openmemeband.OPEN_LIVE_WORKOUT"
    const val HEART = "club.touchtech.openmemeband.OPEN_HEART"

    const val QUESTIONS = "club.touchtech.openmemeband.OPEN_QUESTIONS"
    const val LIFE_MODE = "club.touchtech.openmemeband.OPEN_LIFE_MODE"
    const val DISCOVERIES = "club.touchtech.openmemeband.OPEN_DISCOVERIES"

    private val _pending = MutableStateFlow<Route?>(null)
    val pending: StateFlow<Route?> = _pending.asStateFlow()

    fun intent(context: Context, action: String): Intent =
        Intent(context, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    /** A whole tab instead of a screen on top of one. */
    private val _tab = MutableStateFlow<Tab?>(null)
    val tab: StateFlow<Tab?> = _tab.asStateFlow()

    fun take(intent: Intent?) {
        if (intent?.action == LIVE_WORKOUT) _tab.value = Tab.WORKOUTS
        _pending.value = when (intent?.action) {
            BREATHING -> Route.Breathing
            HEART -> Route.MetricDetail(Metric.HEART_RATE)
            QUESTIONS -> Route.WristQuestions
            LIFE_MODE -> Route.LifeModes
            DISCOVERIES -> Route.Discoveries
            else -> return
        }
    }

    fun consume() {
        _pending.value = null
        _tab.value = null
    }
}
