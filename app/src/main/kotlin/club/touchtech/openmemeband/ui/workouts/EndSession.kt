package club.touchtech.openmemeband.ui.workouts

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.PhoneGps
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.ui.AppMessages
import club.touchtech.openmemeband.ui.band.undoable
import club.touchtech.openmemeband.ui.health.HealthViewModel

// How a session of the strength log ends: with the workout that is recorded meanwhile, or because who trains says so, on its page and in the log.

/** Whether the app hears of the end of the workout that goes on, and the session of its sets is over with it. Then nobody is asked to end it by hand. */
@Composable
internal fun rememberTellsItsEnd(health: HealthViewModel): Boolean {
    val live = health.workout.collectAsStateWithLifecycle()
    return remember(live) { derivedStateOf { live.value.tellsItsEnd() } }.value
}

/** Out of the band's reach nobody knows whether a workout of the wrist still goes on. One begun on the phone goes on there, and is ended on its card. */
internal fun PhoneGps.State.tellsItsEnd(): Boolean = mayHaveSets() && (lostAt == null || byPhone)

/**
 * Ends the session that goes by the first start, which the page of the second one goes on showing. It is done at once, and a message has the way back.
 * False when there was nothing to end any more.
 */
@Composable
internal fun rememberSessionEnd(): (start: Long, page: Long) -> Boolean {
    val messages: AppMessages = viewModel()
    val resources = LocalResources.current
    // The app's: the way back stays for its time after the page is gone.
    val context = LocalContext.current.applicationContext
    return { start, page ->
        var ends = false
        StrengthLogStore.change(context, start, kept = true) { s ->
            ends = s.setCount > 0 && !s.ended
            if (ends) StrengthLog.finish(s, System.currentTimeMillis() / 1000, page) else s
        }
        if (ends) messages.show(undoable(R.string.going_ended) { resumeSession(context, start) }, resources)
        ends
    }
}

/** The session that goes by [start] goes on after all, and so does the rest after its last set. */
internal fun resumeSession(context: Context, start: Long) {
    StrengthLogStore.change(context, start, kept = true) { StrengthLog.resume(it) }
    context.features.rests.goOn(start)
}
