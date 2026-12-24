package club.touchtech.openmemeband.features

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.os.Build

/**
 * Does what a touch on the phone would. An app in the background has to say that this may open a screen, or since Android 14 it
 * doesn't. Fails when the app it came from took it back.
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
