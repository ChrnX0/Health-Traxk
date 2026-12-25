package club.touchtech.openmemeband.features

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.os.Build

/** Whether a touch opens a page, and isn't just told to the app it came from. Before Android 12 nobody says: it may. */
internal val PendingIntent.opensPage: Boolean get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || isActivity

/**
 * Does what a touch on the phone would. An app in the background has to say that this may open a page, or since Android 14 it
 * doesn't. With no band registered with Android ([club.touchtech.openmemeband.data.CompanionLink]) the page doesn't open all the
 * same, and nobody says so. Fails when the app it came from took it back.
 */
internal fun PendingIntent.touch(context: Context) {
    val options = ActivityOptions.makeBasic()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
        options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS)
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        @Suppress("DEPRECATION") // replaced by ALLOW_ALWAYS in API 36
        options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
    }
    send(context, 0, null, null, null, null, options.toBundle())
}
