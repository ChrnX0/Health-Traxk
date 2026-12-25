package club.touchtech.openmemeband.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.provider.Settings
import club.touchtech.openmemeband.features.BandNotificationListener
import org.robolectric.Shadows.shadowOf

/** Puts an app called [label] on the phone, with an icon on its home screen, as each one has that can be chosen for the band. If not [on], it was turned off in Android's settings. */
internal fun Context.putApp(name: String, label: String, on: Boolean = true) {
    val own = ApplicationInfo().also {
        it.packageName = name
        it.nonLocalizedLabel = label
        it.enabled = on
    }
    val main = ActivityInfo().also {
        it.packageName = name
        it.name = "$name.Main"
        it.applicationInfo = own
    }
    val phone = shadowOf(packageManager)
    phone.installPackage(PackageInfo().also { it.packageName = name; it.applicationInfo = own })
    phone.addOrUpdateActivity(main)
    phone.addIntentFilterForActivity(ComponentName(name, main.name), IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
}

/** Android's own page, where the person lets an app read the notifications of the others. */
internal fun Context.letReadNotifications(may: Boolean = true) {
    val listener = ComponentName(this, BandNotificationListener::class.java).flattenToString()
    Settings.Secure.putString(contentResolver, "enabled_notification_listeners", if (may) listener else "")
}
