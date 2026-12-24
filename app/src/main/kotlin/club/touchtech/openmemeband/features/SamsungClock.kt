package club.touchtech.openmemeband.features

import android.content.Context
import android.content.Intent

/**
 * The clock that comes with Samsung's phones. What it shows while an alarm rings has no buttons and doesn't say to other apps that it
 * rings, but the clock itself does: it tells all of them when one begins and stops, and while one rings it obeys two messages from any.
 *
 * Read in version 12.6.06.2 and promised by nobody, so what other clocks are known by goes on counting for it.
 */
internal object SamsungClock {
    const val APP = "com.sec.android.app.clockpackage"

    /** The alarm is on the phone's screen. Said again each time it comes back there. */
    const val BEGINS = "com.samsung.sec.android.clockpackage.alarm.ALARM_STARTED_IN_ALERT"

    /** Turned off, put off or given up: it doesn't say which. */
    const val ENDS = "com.samsung.sec.android.clockpackage.alarm.ALARM_STOPPED_IN_ALERT"

    fun isHere(context: Context) = runCatching { context.packageManager.getPackageInfo(APP, 0) }.isSuccess

    /** Does what this button of the alarm that rings does. With none on the screen nobody hears it. */
    fun touch(button: AlarmButton): Intent = Intent(if (button == AlarmButton.OFF) "AlarmStopAlert" else "AlarmSnooze").setPackage(APP)
}
