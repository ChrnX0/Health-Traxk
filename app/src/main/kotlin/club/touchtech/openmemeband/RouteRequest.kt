package club.touchtech.openmemeband

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A screen one of our notifications or widgets asks for. MainActivity puts it here and AppShell opens it, after
 * the app lock if there is one. Any app can send these intents, so they only open plain screens.
 */
object RouteRequest {
    const val BREATHING = "club.touchtech.openmemeband.OPEN_BREATHING"
    const val LIVE_WORKOUT = "club.touchtech.openmemeband.OPEN_LIVE_WORKOUT"
    const val HEART = "club.touchtech.openmemeband.OPEN_HEART"
    const val SLEEP = "club.touchtech.openmemeband.OPEN_SLEEP"
    const val TODAY = "club.touchtech.openmemeband.OPEN_TODAY"
    const val BAND = "club.touchtech.openmemeband.OPEN_BAND"

    const val QUESTIONS = "club.touchtech.openmemeband.OPEN_QUESTIONS"
    const val LIFE_MODE = "club.touchtech.openmemeband.OPEN_LIFE_MODE"
    const val DISCOVERIES = "club.touchtech.openmemeband.OPEN_DISCOVERIES"
    const val DRIVE_BACKUP = "club.touchtech.openmemeband.OPEN_DRIVE_BACKUP"

    /** With [HEART] or [SLEEP]: the day to open, in days since 1970. One that can't be is left out. */
    private const val DAY = "club.touchtech.openmemeband.DAY"

    private val _pending = MutableStateFlow<Route?>(null)
    val pending: StateFlow<Route?> = _pending.asStateFlow()

    /** Opens what [action] names, on the [day] it tells of when there is one; without an action, the app as it was left. */
    fun intent(context: Context, action: String? = null, day: LocalDate? = null): Intent =
        Intent(context, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply { if (day != null) putExtra(DAY, day.toEpochDay()) }

    /**
     * What a tap on the notification or widget [id] does: see [intent]. To Android two that differ only in the day are one and the same, and
     * without the update the first of them would go on opening the day it had.
     */
    fun onTap(context: Context, id: Int, action: String? = null, day: LocalDate? = null): PendingIntent =
        PendingIntent.getActivity(context, id, intent(context, action, day), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun day(intent: Intent): LocalDate? =
        intent.getLongExtra(DAY, -1).takeIf { it in 0..LocalDate.now().toEpochDay() }?.let(LocalDate::ofEpochDay)

    /** A whole tab instead of a screen on top of one. */
    private val _tab = MutableStateFlow<Tab?>(null)
    val tab: StateFlow<Tab?> = _tab.asStateFlow()

    /** The last one asked for counts, a tab or a screen. */
    fun take(intent: Intent?) {
        val tab = when (intent?.action) {
            LIVE_WORKOUT -> Tab.WORKOUTS
            TODAY -> Tab.TODAY
            BAND -> Tab.BAND
            else -> null
        }
        val route = when (intent?.action) {
            BREATHING -> Route.Breathing
            HEART -> Route.MetricDetail(Metric.HEART_RATE, day(intent))
            SLEEP -> Route.Sleep(day(intent))
            QUESTIONS -> Route.WristQuestions
            LIFE_MODE -> Route.LifeModes
            DISCOVERIES -> Route.Discoveries
            DRIVE_BACKUP -> Route.SettingsSub(SettingsPage.DRIVE_BACKUP)
            else -> null
        }
        if (tab == null && route == null) return
        _tab.value = tab
        _pending.value = route
    }

    fun consume() {
        _pending.value = null
        _tab.value = null
    }
}
