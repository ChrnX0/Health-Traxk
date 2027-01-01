package club.touchtech.openmemeband

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import club.touchtech.openmemeband.protocol.omron.OmronModel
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
    const val DAY_NOTES = "club.touchtech.openmemeband.OPEN_DAY_NOTES"

    const val QUESTIONS = "club.touchtech.openmemeband.OPEN_QUESTIONS"
    const val LIFE_MODE = "club.touchtech.openmemeband.OPEN_LIFE_MODE"
    const val DISCOVERIES = "club.touchtech.openmemeband.OPEN_DISCOVERIES"
    const val DRIVE_BACKUP = "club.touchtech.openmemeband.OPEN_DRIVE_BACKUP"
    const val PRESSURE = "club.touchtech.openmemeband.OPEN_PRESSURE"
    const val WALK_TEST = "club.touchtech.openmemeband.OPEN_WALK_TEST"
    const val WALK_RUN = "club.touchtech.openmemeband.OPEN_WALK_RUN"
    const val INTAKE = "club.touchtech.openmemeband.OPEN_INTAKE"
    const val SCALE = "club.touchtech.openmemeband.OPEN_SCALE"
    const val MONITOR = "club.touchtech.openmemeband.OPEN_PRESSURE_MONITOR"

    /** Opens the page and no more: the microphone is only ever turned on by the app's own buttons. */
    const val NIGHT_SOUNDS = "club.touchtech.openmemeband.OPEN_NIGHT_SOUNDS"

    /** With [HEART] or [SLEEP]: the day to open, in days since 1970. One that can't be is left out. */
    private const val DAY = "club.touchtech.openmemeband.DAY"

    private const val STRENGTH = "club.touchtech.openmemeband.OPEN_STRENGTH_SESSION"

    /** With [STRENGTH]: when the session began, in seconds. Without one that can be, all of them open. */
    private const val SESSION = "club.touchtech.openmemeband.SESSION"

    private val _pending = MutableStateFlow<Route?>(null)
    val pending: StateFlow<Route?> = _pending.asStateFlow()

    /** Opens what [action] names, on the [day] it tells of when there is one; without an action, the app as it was left. */
    fun intent(context: Context, action: String? = null, day: LocalDate? = null): Intent =
        Intent(context, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply { if (day != null) putExtra(DAY, day.toEpochDay()) }

    /** Opens the strength session that began at [start]. */
    fun session(context: Context, start: Long): Intent = intent(context, STRENGTH).putExtra(SESSION, start)

    /** What a tap on the notification or widget [id] does: see [intent]. */
    fun onTap(context: Context, id: Int, action: String? = null, day: LocalDate? = null): PendingIntent = onTap(context, id, intent(context, action, day))

    /**
     * What a tap on the notification [id] does, one of the intents made here. To Android two that differ only in the day or in the session are one and
     * the same, and without the update the first of them would go on opening the one it had.
     */
    fun onTap(context: Context, id: Int, intent: Intent): PendingIntent =
        PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun day(intent: Intent): LocalDate? =
        intent.getLongExtra(DAY, -1).takeIf { it in 0..LocalDate.now().toEpochDay() }?.let(LocalDate::ofEpochDay)

    private fun session(intent: Intent): Long? = intent.getLongExtra(SESSION, 0).takeIf { it in 1..System.currentTimeMillis() / 1000 }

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
            STRENGTH -> session(intent)?.let(Route::StrengthSession) ?: Route.StrengthLog
            PRESSURE -> Route.OtherAppMetric("pressure")
            WALK_TEST -> Route.WalkTest
            WALK_RUN -> Route.WalkRun
            SCALE -> Route.Omron(OmronModel.SCALE)
            MONITOR -> Route.Omron(OmronModel.PRESSURE)
            NIGHT_SOUNDS -> Route.NightSounds
            INTAKE -> Route.Intake
            DAY_NOTES -> Route.DayNotes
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
