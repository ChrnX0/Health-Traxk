package club.touchtech.openmemeband.features

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageEventsQuery
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import club.touchtech.openmemeband.protocol.discovery.AppsInFront.Change
import club.touchtech.openmemeband.protocol.discovery.AppsInFront.What

/** Which app was in front and when, as Android notes it for some days. The person allows it on a page of Android's own. */
internal object AppUse {
    private const val SYSTEM_UI = "com.android.systemui"

    private val MEANS = mapOf(
        UsageEvents.Event.ACTIVITY_RESUMED to What.SHOWN,
        UsageEvents.Event.ACTIVITY_PAUSED to What.GONE,
        UsageEvents.Event.SCREEN_NON_INTERACTIVE to What.DARK,
        UsageEvents.Event.KEYGUARD_SHOWN to What.DARK,
        UsageEvents.Event.DEVICE_SHUTDOWN to What.DARK,
        UsageEvents.Event.DEVICE_STARTUP to What.DARK,
    )

    fun allowed(context: Context): Boolean = context.getSystemService(AppOpsManager::class.java)
        .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED

    /** What changed [from] then [until] then, in seconds, in its order. Null when Android doesn't say, as before the phone is unlocked for the first time. */
    fun changes(context: Context, from: Long, until: Long): List<Change>? {
        val usage = context.getSystemService(UsageStatsManager::class.java)
        val events: UsageEvents = (
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                usage.queryEvents(UsageEventsQuery.Builder(from * 1000, until * 1000).setEventTypes(*MEANS.keys.toIntArray()).build())
            } else {
                usage.queryEvents(from * 1000, until * 1000)
            }
            ) ?: return null
        val event = UsageEvents.Event()
        return buildList {
            while (events.getNextEvent(event)) MEANS[event.eventType]?.let { add(Change(event.timeStamp / 1000, event.packageName, it, event.className)) }
        }
    }

    /** Those that nobody uses for themselves: the home screens, Android's own bars, the calls, which are told of as such, and this app. */
    fun leftAside(context: Context): Set<String> =
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).mapTo(HashSet()) { it.activityInfo.packageName } +
            AppCall.phoneApps(context) + SYSTEM_UI + context.packageName
}
