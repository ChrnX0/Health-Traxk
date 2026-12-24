package club.touchtech.openmemeband.features

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * When the phone's next alarm rings, in milliseconds; null when there is none, and when what comes first is something else.
 *
 * Android keeps the time of whatever app asks for one, and on a Samsung that is often no alarm at all: the calendar, the reminders and
 * the routines ask for theirs the same way, and the clock itself does for the hour to go to bed. It tells the first of them only, so an
 * alarm behind one of these isn't known until that one is past.
 */
internal fun AlarmManager.nextPhoneAlarm(): Long? = nextAlarmClock?.takeIf { next ->
    val touched = next.showIntent ?: return@takeIf true
    // Before Android 12 nobody tells what a touch would open.
    isAnAlarm(touched.creatorPackage, opensPage = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || touched.isActivity)
}?.triggerTime

/** Something each time the phone's next alarm is another, as when someone sets one in its clock. */
internal fun Context.nextPhoneAlarmChanges(): Flow<Unit> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            trySend(Unit)
        }
    }
    val said = IntentFilter(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
    ContextCompat.registerReceiver(this@nextPhoneAlarmChanges, receiver, said, ContextCompat.RECEIVER_NOT_EXPORTED)
    awaitClose { unregisterReceiver(receiver) }
}

/**
 * Whether the time [app] asked for is an alarm's. A touch on an alarm of Samsung's clock opens the clock, and a touch on what else that
 * one keeps there opens nothing. [app] is null when Android hides who asked, as it does for an app with no icon among the others: the
 * reminders and routines come like that.
 */
internal fun isAnAlarm(app: String?, opensPage: Boolean): Boolean = when {
    app == null || app == SamsungClock.APP -> opensPage
    else -> app != CALENDAR && !app.startsWith("com.samsung.")
}

private const val CALENDAR = "com.android.providers.calendar"
