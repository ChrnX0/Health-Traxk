package club.touchtech.openmemeband.data

import android.appwidget.AppWidgetManager
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAppWidgetManager

/**
 * The phone's home screen, which draws the widgets itself, in its own time. Robolectric draws each one at once, wherever the app changes it: in
 * the background, beside the screen that opens on the main thread. Both may then add to Android's list of view settings, which is made for one
 * thread. Once it is spoiled, every test after that fails as it ends: 140 of them did, and a version wasn't published.
 */
@Implements(AppWidgetManager::class)
class ShadowHomeScreen : ShadowAppWidgetManager() {
    @Implementation
    override fun updateAppWidget(appWidgetId: Int, views: RemoteViews) {
        val main = Looper.getMainLooper()
        if (main.isCurrentThread) super.updateAppWidget(appWidgetId, views) else Handler(main).post { super.updateAppWidget(appWidgetId, views) }
    }
}
